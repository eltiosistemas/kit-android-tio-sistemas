// Busca los equipos de la red local: ping a todos, toque TCP a los callados y sus nombres
// por mDNS, NetBIOS y UPnP. Solo mira la red en la que está el teléfono.
package com.tiosistemas.centrored

import android.net.Network
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructTimeval
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Datos de la red Wi-Fi o por cable en la que estamos. */
class RedLocal(val net: Network, val tipo: String, val ip: String, val prefijo: Int, val router: String, val dns: List<String>, val v6: Boolean) {
    val clave get() = "$router/$prefijo"
    fun ips(): List<String> {
        val p = prefijo.coerceIn(22, 32)
        if (p > 30) return listOf(ip)
        val m = -1 shl (32 - p)
        val base = nIp4(ip)!! and m
        return (1 until m.inv()).map { ip4(base or it) }
    }
}

val PUERTOS_COMUNES = listOf(21, 22, 23, 25, 53, 80, 81, 135, 139, 443, 445, 554, 631, 1080, 1433, 1883, 3306, 3389, 5000, 5432, 5555, 5900, 6379,
    7000, 8000, 8008, 8009, 8022, 8080, 8443, 9100, 27017, 32400, 62078)

private fun conecta(net: Network, ip: String, p: Int, espera: Int): Boolean? = try {
    Socket().use { net.bindSocket(it); it.connect(InetSocketAddress(ip, p), espera) }
    true
} catch (e: java.net.ConnectException) {
    // «Rechazado» quiere decir que hay alguien; «no se llega» no
    if (e.message.orEmpty().contains("ECONNREFUSED")) false else null
} catch (_: IOException) { null }

fun puertosDe(net: Network, ip: String): List<Int> {
    val pool = Executors.newFixedThreadPool(16)
    val r = PUERTOS_COMUNES.map { p -> pool.submit<Int?> { if (conecta(net, ip, p, 900) == true) p else null } }.mapNotNull { it.get() }
    pool.shutdown()
    return r
}

private fun hacerPing(red: RedLocal, ips: List<String>, vivos: MutableSet<String>) {
    val s = try { Os.socket(OsConstants.AF_INET, OsConstants.SOCK_DGRAM, OsConstants.IPPROTO_ICMP) } catch (_: ErrnoException) { return }
    try {
        red.net.bindSocket(s)
        Os.setsockoptTimeval(s, OsConstants.SOL_SOCKET, OsConstants.SO_RCVTIMEO, StructTimeval.fromMillis(100))
        val buf = ByteArray(1500)
        val de = InetSocketAddress(0)
        fun recoger(ms: Long) {
            val fin = System.nanoTime() + ms * 1_000_000
            do {
                try { if (Os.recvfrom(s, buf, 0, buf.size, 0, de) > 0) de.address?.hostAddress?.let { vivos.add(it) } } catch (_: ErrnoException) { }
            } while (System.nanoTime() < fin)
        }
        for (vuelta in 1..2) {
            ips.filter { it !in vivos }.forEachIndexed { i, ip ->
                val p = ByteArray(16); p[0] = 8; p16(p, 6, i)
                try { Os.sendto(s, p, 0, p.size, 0, InetAddress.getByName(ip), 0) } catch (_: ErrnoException) { } catch (_: IOException) { }
                if (i % 32 == 31) recoger(1)
            }
            recoger(900)
        }
    } catch (_: ErrnoException) { } catch (_: IOException) {
    } finally { try { Os.close(s) } catch (_: ErrnoException) { } }
}

private fun preguntar(red: RedLocal, manda: List<Triple<ByteArray, String, Int>>, ms: Int, recibe: (String, ByteArray) -> Unit) {
    try {
        DatagramSocket().use { s ->
            red.net.bindSocket(s)
            manda.forEachIndexed { i, (d, ip, p) ->
                try { s.send(DatagramPacket(d, d.size, InetAddress.getByName(ip), p)) } catch (_: IOException) { }
                if (i % 32 == 31) Thread.sleep(5)
            }
            val fin = System.currentTimeMillis() + ms
            val b = ByteArray(9000)
            while (true) {
                val q = (fin - System.currentTimeMillis()).toInt()
                if (q <= 0) break
                s.soTimeout = q
                val p = DatagramPacket(b, b.size)
                try { s.receive(p) } catch (_: SocketTimeoutException) { break }
                try { recibe(p.address.hostAddress.orEmpty(), b.copyOf(p.length)) } catch (_: IndexOutOfBoundsException) { }
            }
        }
    } catch (_: IOException) { }
}

// Servicios de mDNS que dicen qué es el equipo
private val TIPOS = listOf("_googlecast" to "Chromecast / TV", "_androidtvremote2" to "Android TV", "_airplay" to "AirPlay", "_raop" to "AirPlay (audio)",
    "_companion-link" to "Apple", "_ipp" to "Impresora", "_printer" to "Impresora", "_pdl-datastream" to "Impresora", "_smb" to "Carpetas compartidas",
    "_hap" to "HomeKit", "_spotify-connect" to "Spotify Connect", "_ssh" to "SSH", "_http" to "Página web", "_adb-tls-connect" to "Android (ADB)", "_workstation" to "Linux")

/** Saca nombre, tipo y servicios de una respuesta mDNS. */
fun leerMdns(b: ByteArray, h: Hallado) {
    val (_, l) = leerDns(b) ?: return
    for (r in l) {
        when (r.tipo) {
            12 -> if (r.nombre.endsWith("in-addr.arpa") && h.nombre.isEmpty()) h.nombre = r.destino().removeSuffix(".local")
            1 -> if (r.n == 4 && r.nombre.endsWith(".local") && java.net.InetAddress.getByAddress(r.ip()).hostAddress == h.ip && h.nombre.isEmpty()) h.nombre = r.nombre.removeSuffix(".local")
            16 -> r.textos().forEach { t ->
                val v = t.substringAfter('=', "")
                if (v.isNotEmpty() && '\uFFFD' !in v) when (t.substringBefore('=')) { "fn" -> h.nombre = v; "md", "model", "ty" -> if (h.marca.isEmpty()) h.marca = v }
            }
        }
        val s = if (r.tipo == 12 && r.nombre.startsWith("_services._dns-sd")) r.destino() else r.nombre
        TIPOS.firstOrNull { "${it.first}._" in s }?.let { h.servicios.add(it.second) }
    }
}

/** Nombre y MAC que da un equipo con Windows o Samba (NetBIOS). */
fun leerNetbios(r: ByteArray, h: Hallado) {
    if (r.size <= 57) return
    val n = u8(r, 56)
    for (i in 0 until n) {
        val o = 57 + i * 18
        if (o + 18 > r.size) return
        if (r[o + 15].toInt() == 0 && u16(r, o + 16) and 0x8000 == 0) { if (h.nombre.isEmpty()) h.nombre = String(r, o, 15).trim(); break }
    }
    val m = 57 + n * 18
    if (m + 6 <= r.size && (0..5).any { r[m + it].toInt() != 0 }) {
        h.mac = (0..5).joinToString(":") { fmt("%02X", u8(r, m + it)) }
        if (h.marca.isEmpty()) h.marca = fabricante(h.mac)
    }
    h.servicios.add("Windows / Samba")
}

private val NETBIOS = byteArrayOf(0x13, 0x37, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0x20, 'C'.code.toByte(), 'K'.code.toByte()) +
    ByteArray(30) { 'A'.code.toByte() } + byteArrayOf(0, 0, 0x21, 0, 1)

/** Ficha UPnP. Solo se pide al mismo equipo que contestó. */
private fun fichaUpnp(red: RedLocal, h: Hallado, url: String) {
    val m = Regex("^http://([0-9.]+):?([0-9]*)(/.*)?$").find(url) ?: return
    if (m.groupValues[1] != h.ip) return
    try {
        Socket().use { s ->
            red.net.bindSocket(s)
            s.connect(InetSocketAddress(h.ip, m.groupValues[2].toIntOrNull() ?: 80), 800); s.soTimeout = 800
            s.getOutputStream().write("GET ${m.groupValues[3].ifEmpty { "/" }} HTTP/1.0\r\nHost: ${h.ip}\r\n\r\n".toByteArray())
            val o = java.io.ByteArrayOutputStream(); val b = ByteArray(4096)
            try { while (o.size() < 48_000) { val n = s.getInputStream().read(b); if (n < 0) break; o.write(b, 0, n) } } catch (_: SocketTimeoutException) { }
            val x = o.toString("UTF-8")
            fun campo(t: String) = Regex("<$t>([^<]{1,80})</$t>").find(x)?.groupValues?.get(1)?.trim().orEmpty().replace("&amp;", "&")
            if (h.nombre.isEmpty()) h.nombre = campo("friendlyName")
            if (h.marca.isEmpty()) h.marca = campo("modelName").let { m -> val f = campo("manufacturer"); if (m.startsWith(f, true)) m else "$f $m".trim() }
            h.servicios.add("UPnP")
        }
    } catch (_: IOException) { }
}

fun barrer(red: RedLocal, progreso: (Int) -> Unit): List<Hallado> {
    val ips = red.ips().filter { it != red.ip }
    val vivos: MutableSet<String> = ConcurrentHashMap.newKeySet()
    val fichas = ConcurrentHashMap<String, Hallado>()
    fun ficha(ip: String) = fichas.getOrPut(ip) { Hallado(ip) }
    val dentro = ips.toSet()
    val pool = Executors.newFixedThreadPool(48)

    // UPnP y mDNS mientras se hace el ping
    val urls = ConcurrentHashMap<String, String>()
    val busca = "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 1\r\nST: ssdp:all\r\n\r\n".toByteArray()
    val f1 = pool.submit { preguntar(red, List(2) { Triple(busca, "239.255.255.250", 1900) }, 2000) { ip, b ->
        if (ip in dentro) { vivos.add(ip); Regex("(?i)\nlocation: *(\\S+)").find(String(b))?.let { urls.putIfAbsent(ip, it.groupValues[1]) } } } }
    val servicios = preguntaDns(TIPOS.take(12).map { it.first + "._tcp.local" } + "_services._dns-sd._udp.local", unicast = true)
    val f2 = pool.submit { preguntar(red, List(2) { Triple(servicios, "224.0.0.251", 5353) }, 2000) { ip, b -> if (ip in dentro) { vivos.add(ip); synchronized(ficha(ip)) { leerMdns(b, ficha(ip)) } } } }

    progreso(5)
    hacerPing(red, ips, vivos)
    progreso(35)
    // Los que no contestan al ping: un toque a unos pocos puertos
    val callados = ips.filter { it !in vivos }
    val hechos = java.util.concurrent.atomic.AtomicInteger()
    callados.map { ip -> pool.submit {
        for (p in intArrayOf(80, 62078, 445)) if (conecta(red.net, ip, p, 350) != null) { vivos.add(ip); break }
        progreso(35 + hechos.incrementAndGet() * 45 / callados.size)
    } }.forEach { it.get() }
    f1.get(); f2.get()
    progreso(82)

    // Nombres
    val lista = vivos.filter { it in dentro }
    lista.forEach { ficha(it) }
    val nb = pool.submit { preguntar(red, lista.map { Triple(NETBIOS, it, 137) }, 900) { ip, b -> fichas[ip]?.let { synchronized(it) { leerNetbios(b, it) } } } }
    val inversa = pool.submit { preguntar(red, lista.map { ip -> Triple(preguntaDns(listOf(ip.split('.').reversed().joinToString(".") + ".in-addr.arpa"), unicast = true), "224.0.0.251", 5353) }, 900) { ip, b ->
        fichas[ip]?.let { synchronized(it) { leerMdns(b, it) } } } }
    nb.get(); inversa.get()
    urls.map { (ip, u) -> pool.submit { fichas[ip]?.let { synchronized(it) { fichaUpnp(red, it, u) } } } }.forEach { it.get() }
    pool.shutdown(); pool.awaitTermination(5, TimeUnit.SECONDS)
    progreso(100)
    fichas.values.forEach { it.tipo = it.servicios.sorted().joinToString(", ") }
    return fichas.values.filter { it.ip in vivos } + Hallado(red.ip, nombre = "Este teléfono")
}
