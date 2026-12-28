package com.tiosistemas.centrored

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.Collections
import java.util.TreeMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/** El motor contra servidores de verdad en este PC, haciendo de «app» con un TCP pequeño escrito aquí. */
class PruebasMotor {
    private val yo = byteArrayOf(10, 111, 222.toByte(), 1)
    private val pc = byteArrayOf(127, 0, 0, 1)
    private val llega = LinkedBlockingQueue<Paquete>()
    private val nombres = Collections.synchronizedList(ArrayList<String>())
    private val cerrados = Collections.synchronizedList(ArrayList<Flujo>())
    @Volatile private var deja = true
    @Volatile private var sigue = true
    @Volatile private var entra = 0L
    @Volatile private var sale = 0L
    private val oye = object : Oyente {
        override fun nuevo(f: Flujo) = deja
        override fun trafico(f: Flujo, entra: Boolean, n: Int) { if (entra) this@PruebasMotor.entra += n else sale += n }
        override fun dns(respuesta: ByteArray) {}
        override fun nombre(f: Flujo, sitio: String) = nombres.add(sitio) && sitio != "malo.com"
        override fun sigue(f: Flujo) = sigue
        override fun pregunta(sitio: String) = sitio != "malo.com"
        override fun cerrado(f: Flujo) { cerrados.add(f) }
    }
    private val motor = Motor({ b ->
        val p = leerPaquete(b, b.size)!!
        assertEquals("suma mala", 0, sumaL4(p.ver, p.proto, p.src, p.dst, b, p.l4, p.fin - p.l4))
        llega.add(p)
    }, oye).also { thread(isDaemon = true) { it.run() } }
    @After fun fin() = motor.parar()

    private fun recibe(ms: Long = 5000) = llega.poll(ms, TimeUnit.MILLISECONDS) ?: throw AssertionError("el motor no contesta")

    private inner class App(val dp: Int, val sp: Int = 40000, val ventana: Int = 65535) {
        var seq = 1000; var ack = 0
        fun manda(flags: Int, d: ByteArray = NADA, opc: ByteArray = NADA, s: Int = seq, v: Int = ventana) = motor.meter(armarTcp(4, yo, pc, sp, dp, s, ack, flags, v, opc, d))
        fun conecta(): Paquete {
            manda(F_SYN, opc = byteArrayOf(2, 4, 5, 0xB4.toByte(), 1, 3, 3, 4))
            val r = recibe()
            if (r.flags and F_RST != 0) return r
            assertEquals(F_SYN or F_ACK, r.flags); assertEquals(seq + 1, r.ack)
            seq++; ack = r.seq + 1
            manda(F_ACK, v = ventana shr 4)
            return r
        }
    }

    @Test fun descargaGrandeConVentanaYPerdidas() {
        val datos = ByteArray(3_000_000).also { java.util.Random(7).nextBytes(it) }
        val s = ServerSocket(0, 5, InetAddress.getByAddress(pc))
        thread(isDaemon = true) { s.accept().use { c -> val b = ByteArray(100); c.getInputStream().read(b); c.getOutputStream().write(datos) } }
        val a = App(s.localPort); a.conecta()
        a.manda(F_ACK or F_PSH, "GET / HTTP/1.1\r\nHost: ejemplo.com\r\n\r\n".toByteArray(), v = 65535 shr 4); a.seq += 37
        val o = java.io.ByteArrayOutputStream(); var perdidos = 0; val azar = java.util.Random(3)
        val guardados = TreeMap<Int, ByteArray>(); val ini = a.ack; var fin = false
        while (!fin) {
            val p = recibe()
            if (p.largo > 0 && azar.nextInt(200) == 0 && perdidos < 40) { perdidos++; continue }   // se «pierde»
            assertTrue("se pasó de la ventana", p.seq + p.largo - a.ack <= 65535)
            if (p.largo > 0) guardados[p.seq - ini] = p.b.copyOfRange(p.datos, p.fin)
            while (true) { val d = guardados.remove(a.ack - ini) ?: break; o.write(d); a.ack += d.size }
            guardados.headMap(a.ack - ini).clear()
            if (p.flags and F_FIN != 0 && p.seq + p.largo == a.ack) { a.ack++; fin = true }
            if (p.largo > 0 || fin) a.manda(F_ACK, v = 65535 shr 4)
        }
        assertTrue(perdidos > 5)
        assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(datos), MessageDigest.getInstance("SHA-256").digest(o.toByteArray()))
        a.manda(F_FIN or F_ACK); a.seq++
        do { val r = recibe() } while (r.ack != a.seq)
        Thread.sleep(200)
        assertEquals(listOf("ejemplo.com"), nombres); assertEquals("Cerrada", cerrados.single().estado)
        assertTrue(entra > datos.size && sale > 0)
    }

    @Test fun subidaConRepetidosYDesorden() {
        val datos = ByteArray(600_000).also { java.util.Random(9).nextBytes(it) }
        val s = ServerSocket(0, 5, InetAddress.getByAddress(pc)); val r = LinkedBlockingQueue<ByteArray>()
        thread(isDaemon = true) { s.accept().use { c -> Thread.sleep(500); r.add(c.getInputStream().readBytes()); c.getOutputStream().write("ok".toByteArray()) } }
        val a = App(s.localPort); a.conecta()
        val ini = a.seq; var hecho = 0; var vent = 65535; var n = 0
        while (hecho < datos.size) {
            var e = hecho
            while (e < datos.size && e - hecho + 1400 <= minOf(vent, 60000)) {
                val k = minOf(1400, datos.size - e)
                a.manda(F_ACK, datos.copyOfRange(e, e + k), s = ini + e)
                if (n++ % 50 == 0) a.manda(F_ACK, datos.copyOfRange(e, e + k), s = ini + e)               // repetido
                if (n % 70 == 0) a.manda(F_ACK, ByteArray(100), s = ini + e + k + 5000)                      // con un hueco: se ignora
                e += k
            }
            var p = recibe(); while (true) { hecho = maxOf(hecho, p.ack - ini); vent = p.vent shl 7; p = llega.poll(if (hecho >= e && vent > 1400) 0 else 300, TimeUnit.MILLISECONDS) ?: break }
        }
        a.seq = ini + datos.size; a.manda(F_FIN or F_ACK); a.seq++
        assertArrayEquals(datos, r.poll(5, TimeUnit.SECONDS))
        val o = java.io.ByteArrayOutputStream(); var p: Paquete
        do { p = recibe(); o.write(p.b, p.datos, p.largo); if (p.largo > 0) { a.ack = p.seq + p.largo; a.manda(F_ACK) } } while (p.flags and F_FIN == 0)
        a.ack = p.seq + p.largo + 1; a.manda(F_ACK)
        assertEquals("ok", o.toString()); Thread.sleep(200); assertEquals(1, cerrados.size)
    }

    @Test fun muchasALaVez() {
        val s = ServerSocket(0, 100, InetAddress.getByAddress(pc))
        thread(isDaemon = true) { while (true) { val c = s.accept(); thread(isDaemon = true) { c.use { val b = it.getInputStream().readBytes(); it.getOutputStream().write(b) } } } }
        val n = 60; val g = 20
        val apps = List(n) { App(s.localPort, 41000 + it) }
        apps.forEach { it.manda(F_SYN, opc = byteArrayOf(2, 4, 5, 0xB4.toByte(), 1, 3, 3, 4)) }
        val recibido = HashMap<Int, java.io.ByteArrayOutputStream>(); val fines = HashSet<Int>()
        while (fines.size < n) {
            val p = recibe(); val a = apps[p.dp - 41000]
            assertEquals(0, p.flags and F_RST)
            if (p.flags and F_SYN != 0) {
                a.seq++; a.ack = p.seq + 1; a.manda(F_ACK)
                repeat(g) { val d = ByteArray(1000) { i -> (a.sp + i + it).toByte() }; a.manda(F_ACK, d); a.seq += d.size }
                a.manda(F_FIN or F_ACK); a.seq++
            } else if (p.seq == a.ack && (p.largo > 0 || p.flags and F_FIN != 0)) {
                recibido.getOrPut(a.sp) { java.io.ByteArrayOutputStream() }.write(p.b, p.datos, p.largo)
                a.ack += p.largo
                if (p.flags and F_FIN != 0) { a.ack++; fines.add(a.sp) }
                a.manda(F_ACK)
            }
        }
        for (a in apps) assertArrayEquals(ByteArray(g * 1000) { (a.sp + it % 1000 + it / 1000).toByte() }, recibido[a.sp]!!.toByteArray())
        Thread.sleep(300); assertEquals(n, cerrados.size)
    }

    @Test fun ventanaCerradaYReabierta() {
        val s = ServerSocket(0, 5, InetAddress.getByAddress(pc))
        thread(isDaemon = true) { s.accept().getOutputStream().write(ByteArray(5000)) }
        val a = App(s.localPort, ventana = 1000); a.conecta()
        var t = 0
        while (t < 992) { val p = recibe(); t += p.largo }
        a.ack += t; a.manda(F_ACK, v = 0)
        // Sin sitio no llega nada, pero al rato pregunta; con sitio, sigue
        val sonda = recibe(6000); assertEquals(0, sonda.largo); assertEquals(a.ack - 1, sonda.seq)
        a.manda(F_ACK, v = 4096)
        while (t < 5000) { val p = recibe(); t += p.largo }
        assertEquals(5000, t)
    }

    @Test fun rechazadoBloqueadoYDesconocido() {
        val libre = ServerSocket(0).use { it.localPort }
        assertTrue(App(libre).conecta().flags and F_RST != 0)
        deja = false
        val r = App(80, 40001).conecta(); assertTrue(r.flags and F_RST != 0); assertEquals(1001, r.ack)
        App(80, 40002).manda(F_ACK, "x".toByteArray()); assertTrue(recibe().flags and F_RST != 0)
        motor.meter(ByteArray(7)); motor.meter(ByteArray(60) { 0x45 })   // basura
        deja = true; assertTrue(App(libre, 40003).conecta().flags and F_RST != 0)
    }

    @Test fun cortaLasAbiertasYLosSitios() {
        val s = ServerSocket(0, 5, InetAddress.getByAddress(pc)); val r = LinkedBlockingQueue<Int>()
        thread(isDaemon = true) { while (true) { val c = s.accept(); thread(isDaemon = true) { r.add(try { c.getInputStream().readBytes().size } catch (_: java.io.IOException) { 0 }) } } }
        // Sitio bloqueado: el servidor no llega a recibir ni un byte
        val a = App(s.localPort); a.conecta()
        a.manda(F_ACK or F_PSH, "GET / HTTP/1.1\r\nHost: malo.com\r\n\r\n".toByteArray())
        assertTrue(recibe().flags and F_RST != 0); assertEquals(0, r.poll(5, TimeUnit.SECONDS)); assertEquals("Bloqueada", cerrados.single().estado)
        // Una conexión ya abierta se corta al cambiar las reglas; si puede seguir, ni se entera
        val b = App(s.localPort, 40010); b.conecta()
        motor.revisar(); assertNull(llega.poll(700, TimeUnit.MILLISECONDS))
        sigue = false; motor.revisar()
        assertTrue(recibe().flags and F_RST != 0); assertEquals("Bloqueada", cerrados.last().estado)
        // DNS de un sitio bloqueado: «no existe», con la misma pregunta
        val q = preguntaDns(listOf("malo.com"), 1); q[0] = 7; q[2] = 1
        motor.meter(armarUdp(4, yo, pc, 5003, 53, q + byteArrayOf(9, 9, 9), q.size + 3))
        val p = recibe(); val d = p.b.copyOfRange(p.datos, p.fin)
        assertEquals(53, p.sp); assertEquals(q.size, d.size); assertEquals(7, u8(d, 0)); assertEquals(3, u8(d, 3) and 15); assertEquals("malo.com", leerDns(d)!!.first)
        assertEquals("", nombrePreguntado(d))
    }

    @Test fun udpYPing() {
        val s = DatagramSocket(0, InetAddress.getByAddress(pc))
        thread(isDaemon = true) { val b = DatagramPacket(ByteArray(2000), 2000); while (true) { s.receive(b); s.send(DatagramPacket(b.data.copyOf(b.length).reversedArray(), b.length, b.socketAddress)) } }
        for (n in listOf(1, 512, 1400)) {
            val d = ByteArray(n) { it.toByte() }
            motor.meter(armarUdp(4, yo, pc, 5001, s.localPort, d, n))
            val p = recibe(); assertEquals(s.localPort, p.sp); assertArrayEquals(d.reversedArray(), p.b.copyOfRange(p.datos, p.fin))
        }
        val e = ByteArray(28); e[0] = 0x45; e[3] = 28; e[9] = 1; yo.copyInto(e, 12); pc.copyInto(e, 16); e[20] = 8; e[27] = 9
        motor.meter(e)
        val p = recibe(); assertEquals(1, p.proto); assertEquals(0, u8(p.b, p.l4)); assertEquals(9, u8(p.b, p.l4 + 7))
    }

    @Test fun ipv6() {
        val l = ByteArray(16).also { it[15] = 1 }; val a = ByteArray(16).also { it[0] = 0xFD.toByte(); it[15] = 1 }
        val s = DatagramSocket(0, InetAddress.getByAddress(l))
        thread(isDaemon = true) { val b = DatagramPacket(ByteArray(2000), 2000); s.receive(b); s.send(b) }
        motor.meter(armarUdp(6, a, l, 5002, s.localPort, "hola".toByteArray(), 4))
        val p = recibe(); assertEquals(6, p.ver); assertEquals("hola", String(p.b, p.datos, p.largo))
        assertArrayEquals(a, p.dst)
    }

    @Test fun nombresDeSitios() {
        // ClientHello de verdad, hecho por Java
        val c = javax.net.ssl.SSLContext.getDefault().createSSLEngine("www.ejemplo.org", 443).apply {
            useClientMode = true; sslParameters = sslParameters.apply { serverNames = listOf(javax.net.ssl.SNIHostName("www.ejemplo.org")) } }
        val o = java.nio.ByteBuffer.allocate(20000); c.wrap(java.nio.ByteBuffer.allocate(0), o)
        val b = o.array().copyOf(o.position())
        assertEquals("www.ejemplo.org", nombreDeSitio(b, b.size))
        for (n in 0 until b.size) nombreDeSitio(b, n).let { assertTrue(it == null || it == "www.ejemplo.org") }
        assertEquals("", nombreDeSitio("SSH-2.0-x".toByteArray(), 9))

        // DNS: pregunta, CNAME comprimido y A
        val q = preguntaDns(listOf("a.com"), 1); q[2] = 0x81.toByte(); q[7] = 2
        val r = q + byteArrayOf(0xC0.toByte(), 12, 0, 5, 0, 1, 0, 0, 0, 9, 0, 4, 1, 'b'.code.toByte(), 0xC0.toByte(), 14) + byteArrayOf(0xC0.toByte(), 12, 0, 1, 0, 1, 0, 0, 0, 9, 0, 4, 1, 2, 3, 4)
        val (p, l) = leerDns(r)!!
        assertEquals("a.com", p); assertEquals("b.com", l[0].destino()); assertArrayEquals(byteArrayOf(1, 2, 3, 4), l[1].ip())
        for (n in 0 until r.size) try { leerDns(r.copyOf(n)) } catch (_: IndexOutOfBoundsException) { }
        assertNull(leerDns(preguntaDns(listOf("a.com"))))
    }
}
