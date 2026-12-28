// Lo común a los dos servidores: aceptar solo gente de la red local, la clave y el registro de actividad
package com.tiosistemas.vitrina

import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class Evento(val t: Long, val ip: String, val texto: String)

class Registro {
    private val eventos = ArrayDeque<Evento>()
    private val hace = HashMap<String, Long>()
    val enviado = AtomicLong(); val recibido = AtomicLong(); val activas = AtomicInteger()
    val clientes = ConcurrentHashMap<String, Long>()

    @Synchronized fun apunta(ip: String, texto: String) {
        // Un vídeo se pide a trozos: se apunta una vez por minuto
        val ya = System.currentTimeMillis(); val k = "$ip|$texto"
        if (ya - (hace[k] ?: 0) < 60_000) return
        if (hace.size > 500) hace.clear()
        hace[k] = ya
        eventos.addFirst(Evento(ya, ip, texto)); while (eventos.size > 200) eventos.removeLast()
    }
    @Synchronized fun ultimos(n: Int) = eventos.take(n)
    fun conectados(ya: Long = System.currentTimeMillis()) = clientes.values.count { ya - it < 120_000 }
}

/** La clave. Tras varios fallos seguidos, esa dirección espera un minuto. */
class Guardia(@Volatile private var clave: String?) {
    private class Fallos(var n: Int = 0, var hasta: Long = 0)
    private val fallos = HashMap<String, Fallos>()
    private val sesiones = ConcurrentHashMap<String, Long>()
    val pide get() = clave != null

    @Synchronized fun cambia(nueva: String?) { if (nueva != clave) { clave = nueva; sesiones.clear(); fallos.clear() } }

    /** true si entra, false si no; null si tiene que esperar. */
    @Synchronized fun prueba(ip: String, dada: String, ya: Long = System.currentTimeMillis()): Boolean? {
        val c = clave ?: return true
        val f = fallos[ip]
        if (f != null && ya < f.hasta) return null
        if (MessageDigest.isEqual(c.toByteArray(), dada.toByteArray())) { fallos.remove(ip); return true }
        if (fallos.size > 1000) fallos.clear()
        fallos.getOrPut(ip) { Fallos() }.let { if (++it.n >= MAX) { it.n = 0; it.hasta = ya + 60_000 } }
        return false
    }
    fun sesion(): String {
        val ya = System.currentTimeMillis()
        sesiones.values.removeIf { it < ya }
        return aleatorio(32, HEX).also { sesiones[it] = ya + 12 * 3600_000L }
    }
    fun vale(s: String?) = !pide || s != null && (sesiones[s] ?: 0) > System.currentTimeMillis()

    companion object {
        const val MAX = 6
        private const val HEX = "0123456789abcdef"
        private val azar = SecureRandom()
        fun aleatorio(n: Int, letras: String) = String(CharArray(n) { letras[azar.nextInt(letras.length)] })
        /** Sin letras que se confundan (0/o, 1/l/i). */
        fun claveNueva() = aleatorio(8, "abcdefghjkmnpqrstuvwxyz23456789")
    }
}

abstract class Servidor(private val nombre: String, private val reg: Registro) {
    private var oreja: ServerSocket? = null
    private val abiertos: MutableSet<Socket> = ConcurrentHashMap.newKeySet()
    val puerto get() = oreja?.localPort ?: 0

    /** Prueba el puerto pedido y, si está ocupado, los nueve siguientes. */
    fun abre(pedido: Int): Int {
        var ultimo: IOException? = null
        for (p in if (pedido == 0) 0..0 else pedido..minOf(pedido + 9, 65535)) {
            val s = ServerSocket()
            try { s.reuseAddress = !System.getProperty("os.name").orEmpty().startsWith("Windows"); s.bind(InetSocketAddress(p), 50) }
            catch (e: IOException) { s.close(); ultimo = e; continue }
            oreja = s
            Thread({ escucha(s) }, nombre).start()
            return s.localPort
        }
        throw ultimo ?: IOException("Sin puerto")
    }

    fun cierra() {
        try { oreja?.close() } catch (_: IOException) {}
        abiertos.forEach { try { it.close() } catch (_: IOException) {} }
    }

    private fun escucha(s: ServerSocket) {
        while (!s.isClosed) {
            val c = try { s.accept() } catch (_: IOException) { if (s.isClosed) return; Thread.sleep(100); continue }
            if (abiertos.size >= 80 || !Red.deCasa(c)) { try { c.close() } catch (_: IOException) {}; continue }
            abiertos += c
            if (s.isClosed) { c.close(); abiertos -= c; return }
            Thread({
                try {
                    c.tcpNoDelay = true
                    val ip = c.inetAddress.hostAddress.orEmpty()
                    reg.clientes[ip] = System.currentTimeMillis()
                    atiende(c, ip)
                } catch (_: IOException) {} catch (_: RuntimeException) {}
                finally { abiertos -= c; try { c.close() } catch (_: IOException) {} }
            }, "$nombre-cliente").start()
        }
    }

    protected abstract fun atiende(c: Socket, ip: String)
}

object Red {
    // Datos móviles y VPN: por ahí nunca se comparte
    private val FUERA = Regex("^(rmnet|v4-rmnet|r_rmnet|ccmni|pdp|wwan|tun|ppp|ipsec|dummy|clat|v4-).*")

    fun local(a: InetAddress) = a.isLoopbackAddress || a.isSiteLocalAddress || a.isLinkLocalAddress ||
        a is Inet6Address && a.address[0].toInt() and 0xFE == 0xFC
    fun deCasa(c: Socket): Boolean {
        if (!local(c.inetAddress)) return false
        val i = try { NetworkInterface.getByInetAddress(c.localAddress) } catch (_: IOException) { null }
        return i == null || !FUERA.matches(i.name)
    }
    /** Direcciones para dar a los demás; la del Wi-Fi primero. */
    fun direcciones(): List<String> = try {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback && !FUERA.matches(it.name) }
            .sortedBy { if (it.name == "wlan0") 0 else 1 }
            .flatMap { i -> i.inetAddresses.toList().filterIsInstance<Inet4Address>().filter { it.isSiteLocalAddress }.map { it.hostAddress.orEmpty() } }
    } catch (_: IOException) { emptyList() }
}
