// Lo que toca la red de Android: en qué red estamos, ping, preguntas UDP a muchos y averiguar qué hay en un puerto.
package com.tiosistemas.escanearred

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructCmsghdr
import android.system.StructMsghdr
import android.system.StructPollfd
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.PortUnreachableException
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread

/** Red local en la que estamos. [net] es nulo cuando el móvil reparte su propia Wi-Fi. */
class Red(val net: Network?, val medio: String, val ip: Int, val prefijo: Int, val router: Int, val dns: List<InetAddress>) {
    private val mascara = if (prefijo == 0) 0 else -1 shl (32 - prefijo)
    val base get() = ip and mascara
    val cidr get() = "${ip4(base)}/$prefijo"
    val clave get() = "$cidr>${ip4(router)}"
    fun dentro(x: Int) = x and mascara == base
    /** En redes enormes, solo el trozo de 1024 donde está el móvil. */
    val barrible get() = if (prefijo >= 22) cidr else "${ip4(ip and (-1 shl 10))}/22"
    fun ata(s: Socket) { net?.bindSocket(s) }
    fun ata(s: DatagramSocket) { net?.bindSocket(s) }

    /** Una VPN que tapa la red: Android no deja ni atar un socket a la Wi-Fi ni mandar nada por ella. */
    fun tapada(): Boolean = try { DatagramSocket().use { s -> ata(s); if (net == null) s.connect(direccion(router.takeIf { it != 0 } ?: ip), 9) }; false } catch (_: IOException) { true }

    fun conecta(ip: Int, p: Int, ms: Int): Socket { val s = Socket(); try { ata(s); s.connect(InetSocketAddress(direccion(ip), p), ms); return s } catch (e: IOException) { s.close(); throw e } }

    /** Ping a todas a la vez. [llega] recibe (ip, ms, ttl); TTL 0 si Android no lo da (antes de Android 13). */
    fun ping(ips: List<Int>, vueltas: Int, para: () -> Boolean, sonda: () -> Unit, llega: (Int, Int, Int) -> Unit) {
        val s = try { Os.socket(OsConstants.AF_INET, OsConstants.SOCK_DGRAM, OsConstants.IPPROTO_ICMP) } catch (_: ErrnoException) { return }
        val salio = ConcurrentHashMap<Int, Long>(); val ya = ConcurrentHashMap.newKeySet<Int>(); var sigue = true
        try {
            net?.bindSocket(s)
            if (Build.VERSION.SDK_INT >= 33) try { Os.setsockoptInt(s, OsConstants.IPPROTO_IP, 12, 1) } catch (_: ErrnoException) {} // 12 = IP_RECVTTL
            val oye = thread(name = "ping") {
                val b = ByteArray(256); val de = InetSocketAddress(0)
                while (sigue) try {
                    val espera = StructPollfd().apply { fd = s; events = OsConstants.POLLIN.toShort() }; if (Os.poll(arrayOf(espera), 100) <= 0) continue
                    var ttl = 0; val quien: InetAddress?
                    if (Build.VERSION.SDK_INT >= 33) {
                        val m = StructMsghdr(InetSocketAddress(0), arrayOf(ByteBuffer.allocate(256)), arrayOf(StructCmsghdr(OsConstants.IPPROTO_IP, 2, ByteArray(64))), 0)
                        Os.recvmsg(s, m, 0); quien = (m.msg_name as? InetSocketAddress)?.address
                        m.msg_control?.firstOrNull { it.cmsg_level == OsConstants.IPPROTO_IP && it.cmsg_type == 2 }?.let { ttl = it.cmsg_data[0].toInt() and 255 }
                    } else { Os.recvfrom(s, b, 0, b.size, 0, de); quien = de.address }
                    val ip = quien?.address?.takeIf { it.size == 4 }?.let { ByteBuffer.wrap(it).int } ?: continue
                    val t = salio[ip] ?: continue
                    if (ya.add(ip)) llega(ip, ((System.nanoTime() - t) / 1_000_000).toInt(), ttl)
                } catch (_: ErrnoException) {} catch (_: IOException) {}
            }
            try {
                for (v in 1..vueltas) {
                    ips.forEachIndexed { i, ip ->
                        if (ip in ya || para()) return@forEachIndexed
                        val p = ByteArray(40); p[0] = 8; p[6] = (i shr 8).toByte(); p[7] = i.toByte()
                        salio[ip] = System.nanoTime(); sonda()
                        try { Os.sendto(s, p, 0, p.size, 0, direccion(ip), 0) } catch (_: ErrnoException) {} catch (_: IOException) {}
                        if (i % 16 == 15) Thread.sleep(4)
                    }
                    val fin = System.nanoTime() + 900_000_000
                    while (System.nanoTime() < fin && ya.size < ips.size && !para()) Thread.sleep(20)
                    if (ya.size == ips.size || para()) break
                }
            } finally { sigue = false; oye.join() }
        } catch (_: ErrnoException) {} catch (_: IOException) {
        } finally { try { Os.close(s) } catch (_: ErrnoException) {} }
    }

    /** Manda varias preguntas UDP desde un socket y recoge lo que llegue durante [ms]. */
    fun pregunta(manda: List<Triple<ByteArray, InetAddress, Int>>, ms: Int, para: () -> Boolean, recibe: (Int, ByteArray) -> Unit) {
        try { DatagramSocket().use { s ->
            ata(s)
            manda.forEachIndexed { i, (d, a, p) -> try { s.send(DatagramPacket(d, d.size, a, p)) } catch (_: IOException) {}; if (i % 32 == 31) Thread.sleep(5) }
            val fin = System.nanoTime() + ms * 1_000_000L; val b = ByteArray(9000)
            while (!para()) {
                val q = ((fin - System.nanoTime()) / 1_000_000).toInt(); if (q <= 0) break
                s.soTimeout = minOf(q, 300); val p = DatagramPacket(b, b.size)
                try { s.receive(p) } catch (_: SocketTimeoutException) { continue } catch (_: PortUnreachableException) { continue }
                val a = p.address.address; if (a.size == 4) recibe(ByteBuffer.wrap(a).int, b.copyOf(p.length))
            }
        } } catch (_: IOException) {}
    }

    fun udp(ip: Int, p: Int, ms: Int, para: () -> Boolean, sonda: () -> Unit): Pair<Estado, ByteArray> {
        try { DatagramSocket().use { s ->
            ata(s); s.connect(direccion(ip), p); s.soTimeout = ms; val d = sondaUdp(p); val b = ByteArray(4096)
            repeat(2) {
                if (para()) return Estado.ABIERTO_FILTRADO to ByteArray(0)
                sonda()
                try { s.send(DatagramPacket(d, d.size)); val r = DatagramPacket(b, b.size); s.receive(r); return Estado.ABIERTO to b.copyOf(r.length) } catch (_: PortUnreachableException) { return Estado.CERRADO to ByteArray(0) } catch (_: SocketTimeoutException) {}
            }
        } } catch (_: IOException) {}
        return Estado.ABIERTO_FILTRADO to ByteArray(0)
    }

    // ------------------------------------------------------------------ qué hay detrás de un puerto
    private fun lee(s: Socket, ms: Int, max: Int, basta: (ByteArray) -> Boolean = { false }): ByteArray {
        val o = ByteArrayOutputStream(); val b = ByteArray(4096); val fin = System.nanoTime() + ms * 1_000_000L
        try { while (o.size() < max) { val q = ((fin - System.nanoTime()) / 1_000_000).toInt(); if (q <= 0) break; s.soTimeout = if (o.size() > 0) minOf(q, 500) else q; val n = s.getInputStream().read(b); if (n < 0) break; o.write(b, 0, n); if (basta(o.toByteArray())) break } } catch (_: IOException) {}
        return o.toByteArray()
    }
    private fun pide(ip: Int) = "GET / HTTP/1.0\r\nHost: ${ip4(ip)}\r\nUser-Agent: EscanearRed/$VERSION\r\nAccept: */*\r\nConnection: close\r\n\r\n".toByteArray()

    /** (texto del certificado, lo que contestó por dentro), o nulo si no habla TLS. */
    private fun tls(s: Socket, ip: Int, p: Int, get: Boolean): Pair<String, ByteArray>? = try {
        (TODO_VALE.socketFactory.createSocket(s, ip4(ip), p, true) as SSLSocket).use { t ->
            t.soTimeout = 3000; t.enabledProtocols = t.supportedProtocols; t.startHandshake()
            val c = t.session.peerCertificates.firstOrNull() as? X509Certificate
            fun cn(n: String?) = Regex("CN=([^,]+)").find(n.orEmpty())?.groupValues?.get(1)?.trim() ?: n.orEmpty().take(50)
            val de = cn(c?.subjectX500Principal?.name); val por = cn(c?.issuerX500Principal?.name)
            val dias = c?.let { (it.notAfter.time - System.currentTimeMillis()) / 86_400_000 }
            val txt = t.session.protocol + (if (de.isEmpty()) "" else " · cert. ${limpia(de, 60)}") + (if (c == null) "" else if (c.subjectX500Principal == c.issuerX500Principal) " [autofirmado]" else " · emisor ${limpia(por, 50)}") + (if (dias == null) "" else if (dias < 0) " · CADUCADO" else " · caduca en $dias días")
            if (get) t.outputStream.write(pide(ip))
            txt to lee(t, 2000, 16384)
        }
    } catch (_: IOException) { null } catch (_: IllegalArgumentException) { null }
    private fun mensajeSmb(s: Socket) = lee(s, 3000, 65536) { it.size >= 4 && it.size >= 4 + (u8(it, 1) shl 16 or u16(it, 2)) }.let { if (it.size > 4) it.copyOfRange(4, it.size) else ByteArray(0) }

    fun averigua(ip: Int, x: Puerto, h: Host) {
        val p = x.num
        fun conTls(r: Pair<String, ByteArray>) { val (s, v) = interpreta(r.second, p); x.servicio = if (s == "http") "https" else if (x.servicio.startsWith("ssl/") || x.servicio == "https") x.servicio else "ssl/" + s.ifEmpty { x.servicio.ifEmpty { "?" } }; x.version = (if (v.isEmpty()) "" else "$v · ") + r.first }
        fun pon(r: Pair<String, String>) { if (r.first.isNotEmpty()) x.servicio = r.first; x.version = r.second }
        try {
            if (p in CON_TLS) { tls(conecta(ip, p, 1500), ip, p, p !in setOf(465, 990, 993, 995, 8009))?.let { conTls(it); return } }
            if (p == 445) { conecta(ip, p, 1500).use { s ->
                s.getOutputStream().write(SMB_HOLA); val r = mensajeSmb(s)
                if (esSmb(r)) { x.version = diceSmb(r); s.getOutputStream().write(SMB_QUIEN); val (t, n) = diceNtlm(mensajeSmb(s)); x.version += t; if (n.isNotEmpty() && h.nb.isEmpty()) h.nb = n }
            }; return }
            if (p == 3389) { val s = conecta(ip, p, 1500); s.getOutputStream().write(RDP_HOLA); val r = lee(s, 2000, 19) { it.size >= 19 }; x.version = diceRdp(r)
                if ("NLA" in x.version) tls(s, ip, p, false)?.let { x.version += " · ${it.first}" } else s.close(); return }
            var b = conecta(ip, p, 1500).use { s -> if (p in CON_HTTP) s.getOutputStream().write(pide(ip)); lee(s, if (p in CON_HTTP) 2500 else 1500, 16384) }
            if (b.isEmpty() && p !in CON_HTTP) b = conecta(ip, p, 1500).use { s -> s.getOutputStream().write(if (p == 554) "OPTIONS * RTSP/1.0\r\nCSeq: 1\r\n\r\n".toByteArray() else pide(ip)); lee(s, 1500, 16384) }
            pon(interpreta(b, p))
            if (x.version.isEmpty()) when (p) { 135 -> x.version = "Microsoft Windows RPC"; 139 -> x.version = "NetBIOS de Windows o Samba" }
            // Un web que protesta con «esto era HTTPS», o un puerto mudo: probar TLS
            if (x.version.isEmpty() || "[400]" in x.version) tls(conecta(ip, p, 1500), ip, p, true)?.let { conTls(it) }
        } catch (_: IOException) {}
    }

    /** Ficha UPnP: solo se pide al mismo equipo que contestó. */
    fun ficha(h: Host, url: String) {
        val m = Regex("^http://([0-9.]+):?([0-9]*)(/.*)?$").find(url) ?: return
        if (m.groupValues[1] != h.texto) return
        try { conecta(h.ip, m.groupValues[2].toIntOrNull()?.takeIf { it in 1..65535 } ?: 80, 1000).use { s ->
            s.getOutputStream().write("GET ${m.groupValues[3].ifEmpty { "/" }} HTTP/1.0\r\nHost: ${h.texto}\r\n\r\n".toByteArray()); val x = String(lee(s, 1500, 48_000))
            fun campo(t: String) = limpia(Regex("<$t>([^<]{1,80})</$t>").find(x)?.groupValues?.get(1).orEmpty().replace("&amp;", "&"), 60)
            if (h.mdns.isEmpty()) h.mdns = campo("friendlyName")
            if (h.modelo.isEmpty()) { val f = campo("manufacturer"); val o = campo("modelName"); h.modelo = if (o.startsWith(f, true)) o else "$f $o".trim() }
            h.servicios += "UPnP"
        } } catch (_: IOException) {}
    }

    companion object {
        /** Acepta cualquier certificado porque solo se LEE (como nmap): por aquí no se manda ningún dato del usuario. */
        private val TODO_VALE = SSLContext.getInstance("TLS").apply { init(null, arrayOf(@SuppressLint("CustomX509TrustManager") object : X509TrustManager {
            @SuppressLint("TrustAllX509TrustManager") override fun checkClientTrusted(c: Array<out X509Certificate>?, a: String?) {}
            @SuppressLint("TrustAllX509TrustManager") override fun checkServerTrusted(c: Array<out X509Certificate>?, a: String?) {}
            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
        }), null) }

        @Suppress("DEPRECATION") // allNetworks: hace falta ver también la Wi-Fi que hay debajo de una VPN
        fun actual(c: Context): Red? {
            val cm = c.getSystemService(ConnectivityManager::class.java)
            for (n in cm.allNetworks) {
                val k = cm.getNetworkCapabilities(n) ?: continue
                if (k.hasTransport(NetworkCapabilities.TRANSPORT_VPN) || !k.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !k.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) continue
                val l = cm.getLinkProperties(n) ?: continue; val a = l.linkAddresses.firstOrNull { it.address is Inet4Address } ?: continue
                val r = l.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.address?.let { ByteBuffer.wrap(it).int } ?: 0
                return Red(n, if (k.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) "Wi‑Fi" else "Cable", ByteBuffer.wrap(a.address.address).int, a.prefixLength, r, l.dnsServers.filterIsInstance<Inet4Address>())
            }
            // El móvil repartiendo internet: esa red no sale en la lista de Android
            try { for (i in NetworkInterface.getNetworkInterfaces()) if (i.isUp && Regex("^(ap|swlan|wlan|softap|rndis|bt-pan).*").matches(i.name)) for (a in i.interfaceAddresses) if (a.address is Inet4Address && a.address.isSiteLocalAddress) return Red(null, "Compartida por el móvil", ByteBuffer.wrap(a.address.address).int, a.networkPrefixLength.toInt(), 0, emptyList()) } catch (_: IOException) {}
            return null
        }
    }
}
