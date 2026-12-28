// Motor de captura: recibe los paquetes de las apps (por la VPN local) y los lleva a internet
// con conexiones normales, contando quién habla con quién. No guarda el contenido.
// Sin dependencias de Android (se prueba en app/src/test)
package com.tiosistemas.centrored

import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.DatagramChannel
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Una conexión de una app con un equipo de fuera. */
class Flujo(val ver: Int, val proto: Int, val local: ByteArray, val lp: Int, val remoto: ByteArray, val rp: Int) {
    @Volatile var uid = -1
    @Volatile var app = ""
    var intentos = 0
    @Volatile var motivo = ""       // por qué lo cortó el firewall
    @Volatile var par: Par? = null
    @Volatile var nombre = ""
    @Volatile var estado = "Conectando…"
    @Volatile var entra = 0L
    @Volatile var sale = 0L
    @Volatile var cerrado = false
    val inicio = System.currentTimeMillis()
    @Volatile var ultimo = inicio
    val ip: String = InetAddress.getByAddress(remoto).hostAddress.orEmpty()
}

interface Oyente {
    /** Dice de qué app es y si se deja pasar. */
    fun nuevo(f: Flujo): Boolean
    /** No se supo de qué app era; puede que ahora sí. Dice si se deja seguir. */
    fun reintentar(f: Flujo) = true
    /** Cambiaron las reglas: ¿puede seguir esta conexión? */
    fun sigue(f: Flujo) = true
    /** Una app pregunta por la IP de un sitio. */
    fun pregunta(sitio: String) = true
    fun trafico(f: Flujo, entra: Boolean, n: Int)
    fun dns(respuesta: ByteArray)
    /** Ya se sabe a qué sitio va. Dice si se deja seguir. */
    fun nombre(f: Flujo, sitio: String): Boolean
    fun cerrado(f: Flujo)
}

private const val MTU = 1500
private const val CABEN = 256 * 1024       // lo que se acepta de la app sin haberlo enviado
private const val VUELO = 1024 * 1024      // lo que se manda a la app sin confirmar
private const val ESCALA = 7

class Motor(private val salida: (ByteArray) -> Unit, private val oye: Oyente) : Runnable {
    private val sel = Selector.open()
    private val cola = ArrayBlockingQueue<ByteArray>(2048)
    private val avisado = AtomicBoolean()
    @Volatile private var vivo = true
    private val tcps = HashMap<ByteBuffer, Tcp>()
    private val udps = LinkedHashMap<ByteBuffer, Udp>(64, 0.75f, true)
    private val debenAck = LinkedHashSet<Tcp>()
    private val buf = ByteBuffer.allocateDirect(65536)
    private val lee = ByteArray(65536)
    private val pings = Executors.newFixedThreadPool(4)
    private val azar = java.util.Random()

    /** Un paquete que sale de una app. */
    fun meter(p: ByteArray) {
        while (vivo && !cola.offer(p, 200, TimeUnit.MILLISECONDS)) { /* esperar sitio */ }
        if (avisado.compareAndSet(false, true)) sel.wakeup()
    }

    fun parar() { vivo = false; sel.wakeup() }

    /** Cambiaron las reglas del firewall: se cierran las conexiones que ya no pueden seguir. */
    fun revisar() { repasar = true; sel.wakeup() }
    @Volatile private var repasar = false

    override fun run() {
        var repaso = System.currentTimeMillis()
        try {
            while (vivo) {
                if (cola.isEmpty()) sel.select(500) else sel.selectNow()
                avisado.set(false)
                if (repasar) {
                    repasar = false
                    tcps.values.toList().forEach { if (!oye.sigue(it.f)) it.cortar() }
                    udps.values.toList().forEach { if (!oye.sigue(it.f)) it.cortar() }
                }
                for (i in 0 until 512) {
                    val b = cola.poll() ?: break
                    try { leerPaquete(b, b.size)?.let(::deApp) } catch (_: IndexOutOfBoundsException) { }   // paquete roto
                }
                val it = sel.selectedKeys().iterator()
                while (it.hasNext()) {
                    val k = it.next(); it.remove()
                    if (k.isValid) when (val s = k.attachment()) { is Tcp -> s.listo(k); is Udp -> s.recibir() }
                }
                if (debenAck.isNotEmpty()) {
                    val l = debenAck.toList()   // confirmar() se quita de la lista
                    debenAck.clear()
                    l.forEach { if (!it.muerto) it.confirmar() }
                }
                val ya = System.currentTimeMillis()
                if (ya - repaso >= 500) {
                    repaso = ya
                    tcps.values.toList().forEach { it.reloj(ya) }
                    udps.values.toList().forEach { if (ya - it.f.ultimo > if (it.f.rp == 53) 15_000 else 120_000) it.cerrar() }
                }
            }
        } finally {
            vivo = false
            tcps.values.toList().forEach { it.cerrar(false) }
            udps.values.toList().forEach { it.cerrar() }
            pings.shutdownNow()
            sel.close()
        }
    }

    private fun clave(p: Paquete): ByteBuffer {
        val a = p.src.size
        val k = ByteArray(a * 2 + 5)
        p.src.copyInto(k); p.dst.copyInto(k, a); p16(k, a * 2, p.sp); p16(k, a * 2 + 2, p.dp); k[a * 2 + 4] = p.proto.toByte()
        return ByteBuffer.wrap(k)
    }

    private fun deApp(p: Paquete) {
        when (p.proto) {
            TCP -> {
                val k = clave(p)
                var s = tcps[k]
                val syn = p.flags and (F_SYN or F_ACK) == F_SYN
                if (syn && s != null && p.seq != s.isnApp) { s.cerrar(false); s = null }   // puerto reutilizado
                if (s != null) s.deApp(p)
                else if (syn) abrir(p, k)
                else if (p.flags and F_RST == 0) rechazar(p)
            }
            UDP -> {
                val k = clave(p)
                if (p.dp == 53) {
                    val q = p.b.copyOfRange(p.datos, p.fin)
                    val n = nombrePreguntado(q)
                    if (n.isNotEmpty() && !oye.pregunta(n)) { val d = negarDns(q); salida(armarUdp(p.ver, p.dst, p.src, p.dp, p.sp, d, d.size)); return }
                }
                val s = udps[k] ?: abrirUdp(p, k) ?: return
                s.enviar(p)
            }
            else -> if (esPing(p)) {
                val f = Flujo(p.ver, p.proto, p.src, 0, p.dst, 0)
                if (!oye.nuevo(f)) return
                oye.trafico(f, false, p.fin)
                try {
                    pings.execute {
                        try {
                            if (InetAddress.getByAddress(p.dst).isReachable(3000) && vivo) { salida(armarPong(p)); oye.trafico(f, true, p.fin) }
                        } catch (_: IOException) { }
                        f.cerrado = true; oye.cerrado(f)
                    }
                } catch (_: java.util.concurrent.RejectedExecutionException) { }
            }
        }
    }

    private fun rechazar(p: Paquete) {
        val n = p.largo + (if (p.flags and F_SYN != 0) 1 else 0) + (if (p.flags and F_FIN != 0) 1 else 0)
        salida(if (p.flags and F_ACK != 0) armarTcp(p.ver, p.dst, p.src, p.dp, p.sp, p.ack, 0, F_RST, 0)
               else armarTcp(p.ver, p.dst, p.src, p.dp, p.sp, 0, p.seq + n, F_RST or F_ACK, 0))
    }

    private fun abrir(p: Paquete, k: ByteBuffer) {
        val f = Flujo(p.ver, TCP, p.src, p.sp, p.dst, p.dp)
        if (!oye.nuevo(f)) { f.estado = "Bloqueada"; f.cerrado = true; oye.cerrado(f); rechazar(p); return }
        val ch = try { SocketChannel.open() } catch (_: IOException) { f.cerrado = true; oye.cerrado(f); rechazar(p); return }
        try {
            ch.configureBlocking(false)
            ch.socket().tcpNoDelay = true
            val ya = ch.connect(InetSocketAddress(InetAddress.getByAddress(p.dst), p.dp))
            val s = Tcp(f, k, ch, p)
            s.llave = ch.register(sel, if (ya) 0 else SelectionKey.OP_CONNECT, s)
            tcps[k] = s
            oye.trafico(f, false, p.fin)
            if (ya) s.conectado()
        } catch (_: Exception) {   // sin red, dirección imposible...
            try { ch.close() } catch (_: IOException) { }
            f.estado = "Sin respuesta"; f.cerrado = true; oye.cerrado(f); rechazar(p)
        }
    }

    private class Trozo(val seq: Int, val d: ByteArray, val fin: Boolean) { val sig get() = seq + d.size + if (fin) 1 else 0 }

    private inner class Tcp(val f: Flujo, val k: ByteBuffer, val ch: SocketChannel, syn: Paquete) {
        lateinit var llave: SelectionKey
        val isnApp = syn.seq
        var muerto = false
        private var rcv = syn.seq + 1            // lo siguiente que esperamos de la app
        private val isn = azar.nextInt()
        private var una = isn                    // lo más viejo sin confirmar por la app
        private var nxt = isn
        private var vent = syn.vent.toLong()
        private val escalaApp: Int
        private val mss: Int
        private var hecho = false                // conectado con el servidor
        private var finApp = false; private var finRed = false; private var salidaCerrada = false
        private val haciaRed = ArrayDeque<ByteBuffer>()
        private var pend = 0
        private val vuelo = ArrayDeque<Trozo>()
        private var repes = 0
        private var progreso = System.currentTimeMillis()
        private var espera = 1000L
        private var cerradaVent = false
        private var saludo: java.io.ByteArrayOutputStream? = java.io.ByteArrayOutputStream()

        init {
            val (m, e) = syn.opciones()
            escalaApp = e
            mss = m.coerceIn(500, MTU - if (f.ver == 4) 40 else 60)
        }

        private fun manda(flags: Int, seq: Int, d: ByteArray = NADA, opc: ByteArray = NADA) {
            val libre = (CABEN - pend).coerceAtLeast(0)
            val v = if (flags and F_SYN != 0 || escalaApp < 0) libre.coerceAtMost(65535) else libre shr ESCALA
            cerradaVent = v == 0
            val b = armarTcp(f.ver, f.remoto, f.local, f.rp, f.lp, seq, rcv, flags, v, opc, d)
            salida(b)
            oye.trafico(f, true, b.size)
            debenAck.remove(this)
        }

        fun confirmar() = manda(F_ACK, nxt)

        private fun synAck() {
            val m = MTU - if (f.ver == 4) 40 else 60
            val o = byteArrayOf(2, 4, (m shr 8).toByte(), m.toByte()) + if (escalaApp >= 0) byteArrayOf(1, 3, 3, ESCALA.toByte()) else NADA
            manda(F_SYN or F_ACK, isn, opc = o)
        }

        fun conectado() {
            hecho = true; f.estado = "Conectado"; progreso = System.currentTimeMillis()
            synAck(); nxt = isn + 1
            interes()
        }

        /** Qué esperar del socket: leer si a la app le cabe, escribir si queda algo pendiente. */
        private fun interes() {
            if (muerto || !llave.isValid) return
            var o = 0
            if (hecho && !finRed && una != isn && cabe() > 0) o = o or SelectionKey.OP_READ
            if (haciaRed.isNotEmpty()) o = o or SelectionKey.OP_WRITE
            if (llave.interestOps() != o) llave.interestOps(o)
        }

        private fun cabe() = (minOf(vent, VUELO.toLong()) - (nxt - una)).toInt()

        fun listo(k: SelectionKey) {
            try {
                if (k.isConnectable) { ch.finishConnect(); conectado(); return }
                if (k.isWritable) escribir()
                if (!muerto && k.isValid && k.isReadable) leer()
                interes()
            } catch (_: IOException) {
                if (!hecho) f.estado = "Rechazada"
                cerrar(true)
            }
        }

        private fun leer() {
            val n0 = minOf(cabe(), buf.capacity())
            if (n0 <= 0 || finRed) return
            buf.clear(); buf.limit(n0)
            val n = ch.read(buf)
            if (n < 0) {
                finRed = true; f.estado = "Cerrando"
                envia(Trozo(nxt, NADA, true))
            } else if (n > 0) {
                buf.flip()
                while (buf.hasRemaining()) { val d = ByteArray(minOf(mss, buf.remaining())); buf.get(d); envia(Trozo(nxt, d, false)) }
            }
        }

        private fun envia(t: Trozo) {
            if (vuelo.isEmpty()) { progreso = System.currentTimeMillis(); espera = 1000 }
            vuelo.addLast(t); nxt = t.sig
            repite(t)
        }
        private fun repite(t: Trozo) = manda(F_ACK or if (t.fin) F_FIN else F_PSH, t.seq, t.d)

        private fun escribir() {
            while (true) {
                val b = haciaRed.firstOrNull() ?: break
                pend -= ch.write(b)
                if (b.hasRemaining()) break
                haciaRed.removeFirst()
            }
            if (haciaRed.isEmpty() && finApp && !salidaCerrada) { salidaCerrada = true; ch.shutdownOutput() }
            if (cerradaVent && pend < CABEN / 2) debenAck.add(this)   // vuelve a haber sitio
        }

        fun deApp(p: Paquete) {
            oye.trafico(f, false, p.fin)
            if (f.uid < 0 && !oye.reintentar(f)) { cortar(); return }
            if (p.flags and F_RST != 0) { cerrar(false); return }
            if (p.flags and F_SYN != 0) { if (hecho && una == isn) synAck(); return }
            if (!hecho) return
            try {
                if (p.flags and F_ACK != 0) {
                    val v = p.vent.toLong() shl escalaApp.coerceAtLeast(0)
                    if (p.ack - una > 0 && p.ack - nxt <= 0) {
                        una = p.ack; repes = 0; progreso = System.currentTimeMillis(); espera = 1000
                        while (vuelo.isNotEmpty() && vuelo.first().sig - una <= 0) vuelo.removeFirst()
                    } else if (p.ack == una && p.largo == 0 && v == vent && vuelo.isNotEmpty() && ++repes == 3) repite(vuelo.first())
                    vent = v
                }
                val fin = p.flags and F_FIN != 0
                val ya = rcv - p.seq                      // bytes de este paquete que ya teníamos
                if (p.largo > 0 || fin || ya != 0) {
                    debenAck.add(this)
                    if (ya >= 0) {
                        if (ya < p.largo && !finApp) {
                            val d = ByteBuffer.wrap(p.b, p.datos + ya, p.largo - ya)
                            if (!mirar(d)) { cortar(); return }
                            rcv += d.remaining(); pend += d.remaining()
                            haciaRed.addLast(d)
                        }
                        if (fin && !finApp && p.seq + p.largo == rcv) { rcv++; finApp = true }
                        escribir()
                    }
                }
                if (finApp && finRed && una == nxt && haciaRed.isEmpty()) { confirmar(); cerrar(false) } else interes()
            } catch (_: IOException) { cerrar(true) }
        }

        /** Primeros bytes: de ahí sale el nombre del sitio. */
        private fun mirar(d: ByteBuffer): Boolean {
            val s = saludo ?: return true
            s.write(d.array(), d.position(), d.remaining())
            val n = nombreDeSitio(s.toByteArray(), s.size())
            if (n != null) { saludo = null; if (n.isNotEmpty()) return oye.nombre(f, n) } else if (s.size() > 8192) saludo = null
            return true
        }

        fun reloj(ya: Long) {
            val quieto = ya - progreso
            when {
                !hecho -> if (quieto > 75_000) { f.estado = "Sin respuesta"; cerrar(true) }
                vuelo.isNotEmpty() -> if (quieto > espera) {
                    if (espera > 60_000) cerrar(true) else { progreso = ya; espera *= 2; repite(vuelo.first()) }
                }
                // La app dijo «no me cabe más»: preguntar si ya hay sitio
                !finRed && una != isn && cabe() <= 0 -> if (quieto > 2000) { progreso = ya; manda(F_ACK, una - 1) }
                (finApp || finRed) && ya - f.ultimo > 120_000 -> cerrar(true)
                ya - f.ultimo > 4 * 3600_000L -> cerrar(true)
            }
        }

        fun cortar() { f.estado = "Bloqueada"; cerrar(true) }

        fun cerrar(avisar: Boolean) {
            if (muerto) return
            if (avisar) manda(F_RST or F_ACK, nxt)
            muerto = true
            tcps.remove(k)
            try { ch.close() } catch (_: IOException) { }
            if (f.estado == "Conectado" || f.estado == "Cerrando") f.estado = "Cerrada"
            f.cerrado = true
            oye.cerrado(f)
        }
    }

    private fun abrirUdp(p: Paquete, k: ByteBuffer): Udp? {
        val f = Flujo(p.ver, UDP, p.src, p.sp, p.dst, p.dp)
        f.estado = "Activa"
        var ch: DatagramChannel? = null
        if (oye.nuevo(f)) try {
            if (udps.size > 1500) udps.values.first().cerrar()
            ch = DatagramChannel.open()
            ch.configureBlocking(false)
            ch.connect(InetSocketAddress(InetAddress.getByAddress(p.dst), p.dp))
            return Udp(f, k, ch).also { ch.register(sel, SelectionKey.OP_READ, it); udps[k] = it }
        } catch (_: Exception) { try { ch?.close() } catch (_: IOException) { } }
        else f.estado = "Bloqueada"
        f.cerrado = true; oye.cerrado(f)
        return null
    }

    private inner class Udp(val f: Flujo, val k: ByteBuffer, val ch: DatagramChannel) {
        fun enviar(p: Paquete) {
            if (f.uid < 0 && !oye.reintentar(f)) { cortar(); return }
            oye.trafico(f, false, p.fin)
            try { ch.write(ByteBuffer.wrap(p.b, p.datos, p.largo)) }
            catch (_: java.net.PortUnreachableException) { cerrar() }
            catch (_: IOException) { }   // demasiado grande o sin red: se pierde, como en cualquier red
        }
        fun recibir() {
            try {
                for (i in 0 until 32) {
                    buf.clear()
                    val n = ch.read(buf)
                    if (n <= 0 && buf.position() == 0) break
                    buf.flip(); buf.get(lee, 0, n)
                    if (f.rp == 53) oye.dns(lee.copyOf(n))
                    val b = armarUdp(f.ver, f.remoto, f.local, f.rp, f.lp, lee, n)
                    salida(b)
                    oye.trafico(f, true, b.size)
                }
            } catch (_: IOException) { cerrar() }
        }
        fun cortar() { cerrar(); f.estado = "Bloqueada" }
        fun cerrar() {
            udps.remove(k)
            try { ch.close() } catch (_: IOException) { }
            f.estado = "Cerrada"; f.cerrado = true
            oye.cerrado(f)
        }
    }
}
