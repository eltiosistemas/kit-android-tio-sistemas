// Lógica pura: montar preguntas y entender respuestas de DNS/mDNS, NetBIOS, UPnP, SNMP, SMB y banners.
package com.tiosistemas.escanearred

fun u8(b: ByteArray, o: Int) = b[o].toInt() and 255
fun u16(b: ByteArray, o: Int) = (u8(b, o) shl 8) or u8(b, o + 1)
private fun l16(b: ByteArray, o: Int) = if (o + 2 <= b.size) u8(b, o) or (u8(b, o + 1) shl 8) else 0
private fun l32(b: ByteArray, o: Int) = l16(b, o) or (l16(b, o + 2) shl 16)
private fun hex(b: ByteArray, o: Int) = (0..5).joinToString(":") { fmt("%02X", u8(b, o + it)) }
private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
fun limpia(t: String, max: Int = 140) = t.map { if (it < ' ' || it == '\u007F' || it == '\uFFFD') ' ' else it }.joinToString("").trim().replace(Regex(" {2,}"), " ").take(max)

// ------------------------------------------------------------------ DNS
class Rec(val nombre: String, val tipo: Int, private val b: ByteArray, val o: Int, val n: Int) {
    fun destino() = nombreDns(b, o).first
    fun datos() = b.copyOfRange(o, o + n)
    fun textos(): List<String> { val r = ArrayList<String>(); var i = o; while (i < o + n) { val l = u8(b, i); if (i + 1 + l > o + n) break; r += String(b, i + 1, l); i += 1 + l }; return r }
}
fun preguntaDns(nombres: List<String>, tipo: Int = 12, id: Int = 0, recursiva: Boolean = false, unicast: Boolean = false): ByteArray {
    val o = java.io.ByteArrayOutputStream()
    fun p(v: Int) { o.write(v shr 8); o.write(v) }
    p(id); p(if (recursiva) 0x100 else 0); p(nombres.size); p(0); p(0); p(0)
    for (n in nombres) { for (e in n.split('.')) { val x = e.toByteArray(); o.write(x.size); o.write(x) }; o.write(0); p(tipo); p(if (unicast) 0x8001 else 1) }
    return o.toByteArray()
}
private fun nombreDns(b: ByteArray, desde: Int): Pair<String, Int> {
    val s = StringBuilder(); var i = desde; var fin = -1; var saltos = 0
    while (true) {
        val l = u8(b, i)
        if (l == 0) { if (fin < 0) fin = i + 1; break }
        if (l and 0xC0 == 0xC0) { if (fin < 0) fin = i + 2; if (++saltos > 20) break; i = u16(b, i) and 0x3FFF; continue }
        if (s.isNotEmpty()) s.append('.')
        s.append(String(b, i + 1, l)); i += l + 1
    }
    return s.toString() to fin
}
fun leerDns(b: ByteArray): List<Rec> = try {
    val r = ArrayList<Rec>(); var i = 12
    repeat(u16(b, 4)) { i = nombreDns(b, i).second + 4 }
    repeat(u16(b, 6) + u16(b, 8) + u16(b, 10)) { val (n, f) = nombreDns(b, i); val l = u16(b, f + 8); if (f + 10 + l > b.size) return r; r += Rec(n, u16(b, f), b, f + 10, l); i = f + 10 + l }
    r
} catch (_: IndexOutOfBoundsException) { emptyList() }
fun inversa(ip: Int) = ip4(ip).split('.').reversed().joinToString(".") + ".in-addr.arpa"

val TIPOS_MDNS = listOf("_googlecast" to "Chromecast / TV", "_androidtvremote2" to "Android TV", "_airplay" to "AirPlay", "_raop" to "AirPlay (audio)", "_companion-link" to "Apple", "_ipp" to "Impresora", "_printer" to "Impresora",
    "_pdl-datastream" to "Impresora", "_smb" to "Carpetas compartidas", "_hap" to "HomeKit", "_spotify-connect" to "Spotify Connect", "_ssh" to "SSH", "_http" to "Página web", "_adb-tls-connect" to "Android (ADB)", "_workstation" to "Linux")
private val MAC_TXT = Regex("([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}")

/** Nombre, modelo, servicios y, a veces, la MAC que el propio equipo cuenta de sí mismo. */
fun leerMdns(b: ByteArray, h: Host) {
    try {
        for (r in leerDns(b)) {
            when (r.tipo) {
                12 -> if (r.nombre.equals(inversa(h.ip), true) && h.mdns.isEmpty()) h.mdns = limpia(r.destino().removeSuffix(".local"), 60)
                1 -> if (r.n == 4 && r.nombre.endsWith(".local") && nIp4(r.datos().joinToString(".") { (it.toInt() and 255).toString() }) == h.ip && h.mdns.isEmpty()) h.mdns = limpia(r.nombre.removeSuffix(".local"), 60)
                28 -> if (r.n == 16) r.datos().let { d -> // fe80::…ff:fe…: la MAC va dentro de la dirección IPv6
                    if (u8(d, 0) == 0xFE && u8(d, 1) == 0x80 && u8(d, 11) == 0xFF && u8(d, 12) == 0xFE) h.ponMac(hex(byteArrayOf((d[8].toInt() xor 2).toByte(), d[9], d[10], d[13], d[14], d[15]), 0)) }
                16 -> for (t in r.textos()) { val v = limpia(t.substringAfter('=', ""), 60); if (v.isNotEmpty()) when (t.substringBefore('=').lowercase()) { "fn" -> h.mdns = v; "md", "model", "ty", "am" -> if (h.modelo.isEmpty()) h.modelo = v; "deviceid" -> if (MAC_TXT.matches(v)) h.ponMac(v.uppercase()) } }
            }
            val s = if (r.tipo == 12) r.nombre + " " + r.destino() else r.nombre
            TIPOS_MDNS.firstOrNull { "${it.first}._" in s }?.let { h.servicios += it.second }
            if ("_workstation._" in s) MAC_TXT.find(s)?.let { h.ponMac(it.value.uppercase()) }
        }
    } catch (_: IndexOutOfBoundsException) {}
}

// ------------------------------------------------------------------ NetBIOS y sondas UDP
val NETBIOS = bytes(0x13, 0x37, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0x20, 'C'.code, 'K'.code) + ByteArray(30) { 'A'.code.toByte() } + bytes(0, 0, 0x21, 0, 1)
fun leerNetbios(r: ByteArray, h: Host): Boolean {
    if (r.size <= 57) return false
    val n = u8(r, 56); val m = 57 + n * 18
    if (m > r.size) return false
    for (i in 0 until n) { val o = 57 + i * 18; if (r[o + 15].toInt() == 0 && u16(r, o + 16) and 0x8000 == 0) { h.nb = limpia(String(r, o, 15), 15); break } }
    if (m + 6 <= r.size) h.ponMac(hex(r, m))
    h.servicios += "Windows / Samba"
    return h.nb.isNotEmpty()
}
val BUSCA_UPNP = "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 1\r\nST: ssdp:all\r\n\r\n".toByteArray()
private val OID = bytes(0x2b, 6, 1, 2, 1, 1, 1, 0)
fun sondaUdp(p: Int): ByteArray = when (p) {
    53 -> preguntaDns(listOf("version.bind"), 16, 0x1337, true).also { it[it.size - 1] = 3 }
    123 -> ByteArray(48).also { it[0] = 0x1b }
    137 -> NETBIOS
    161 -> bytes(0x30, 0x29, 2, 1, 0, 4, 6) + "public".toByteArray() + bytes(0xa0, 0x1c, 2, 4, 0x13, 0x37, 0x13, 0x37, 2, 1, 0, 2, 1, 0, 0x30, 0x0e, 0x30, 0x0c, 6, 8) + OID + bytes(5, 0)
    1900 -> BUSCA_UPNP
    5353 -> preguntaDns(listOf("_services._dns-sd._udp.local"), unicast = true)
    69 -> bytes(0, 1) + "escanearred\u0000octet\u0000".toByteArray()
    1194 -> bytes(0x38, 0x13, 0x37, 0x13, 0x37, 0x13, 0x37, 0x13, 0x37, 0, 0, 0, 0, 0)
    else -> ByteArray(1)
}
private fun donde(b: ByteArray, q: ByteArray, desde: Int = 0): Int { for (i in desde..b.size - q.size) if (q.indices.all { b[i + it] == q[it] }) return i; return -1 }
fun diceUdp(p: Int, r: ByteArray): String = when (p) {
    123 -> if (r.size >= 2) "NTP v${u8(r, 0) shr 3 and 7}, estrato ${u8(r, 1)}" else "NTP"
    137 -> Host(0).let { if (leerNetbios(r, it)) "NetBIOS: ${it.nb}" + (if (it.mac.isEmpty()) "" else "  (MAC ${it.mac})") else "NetBIOS" }
    161 -> { val o = donde(r, OID); if (o >= 0 && o + 10 <= r.size && r[o + 8].toInt() == 4) { var n = u8(r, o + 9); var s = o + 10; if (n == 0x81 && s < r.size) n = u8(r, s++); "SNMP public: " + limpia(String(r, s, minOf(n, r.size - s)), 120) } else "SNMP (responde a «public»)" }
    1900 -> cabecera(String(r), "server").let { if (it.isEmpty()) "SSDP / UPnP" else "UPnP: ${limpia(it)}" }
    53 -> "Servidor DNS" + (leerDns(r).firstOrNull { it.tipo == 16 }?.textos()?.firstOrNull()?.let { ": ${limpia(it, 60)}" } ?: "")
    5353 -> "mDNS / Bonjour"; 69 -> "TFTP"; 1194 -> "OpenVPN"; else -> limpia(String(r), 80)
}

// ------------------------------------------------------------------ banners
fun cabecera(r: String, k: String) = Regex("\n$k: *([^\r\n]*)", RegexOption.IGNORE_CASE).find(r)?.groupValues?.get(1)?.trim().orEmpty()
fun titulo(r: String) = limpia(Regex("<title[^>]*>([^<]*)", RegexOption.IGNORE_CASE).find(r)?.groupValues?.get(1).orEmpty(), 90)

/** (servicio, versión) según lo que dijo el puerto; cadenas vacías si no se entiende. */
fun interpreta(b: ByteArray, puerto: Int): Pair<String, String> {
    if (b.isEmpty()) return "" to ""
    val s = String(b); val l = limpia(s.substringBefore('\n'))
    fun es(p: String) = s.startsWith(p)
    return when {
        es("HTTP/") || es("RTSP/") -> { val srv = limpia(cabecera(s, "server"), 80); val t = titulo(s); (if (es("RTSP")) "rtsp" else "http") to (srv.ifEmpty { "HTTP" } + l.split(' ').getOrElse(1) { "" }.let { if (it.isEmpty()) "" else "  [$it]" } + (if (t.isEmpty()) "" else "  «$t»")) }
        es("SSH-") -> "ssh" to l
        es("RFB ") -> "vnc" to "VNC protocolo ${l.drop(4)}"
        es("+OK") -> "pop3" to l
        es("* OK") -> "imap" to l
        es("@RSYNCD:") -> "rsync" to l
        es("AMQP") -> "amqp" to "AMQP"
        es("220") -> (if (puerto == 21 || l.contains("ftp", true)) "ftp" else if (puerto == 25 || puerto == 587 || l.contains("smtp", true) || l.contains("mail", true)) "smtp" else "") to l.drop(3).trim(' ', '-')
        es("-ERR") || es("-NOAUTH") || es("-DENIED") -> "redis" to l
        b.size > 6 && b[4].toInt() == 0x0A && b[3].toInt() == 0 -> { val f = b.indexOf2(0, 5); if (f in 6..65) "mysql" to "MySQL/MariaDB ${limpia(String(b, 5, f - 5))}" else "" to "" }
        else -> { val n = minOf(b.size, 64); val leg = (0 until n).count { val c = b[it].toInt(); c in 32..126 || c == 13 || c == 10 || c == 9 }; "" to (if (leg * 100 < n * 85 || l.length < 3) "" else l) }
    }
}
private fun ByteArray.indexOf2(v: Int, desde: Int): Int { for (i in desde until size) if (this[i].toInt() == v) return i; return -1 }

// ------------------------------------------------------------------ SMB: dialecto, firma y versión de Windows, sin iniciar sesión
private fun smb(cmd: Int, msg: Int, cuerpo: ByteArray): ByteArray {
    val h = ByteArray(64); h[0] = 0xFE.toByte(); "SMB".toByteArray().copyInto(h, 1); h[4] = 64; h[12] = cmd.toByte(); h[14] = 1; h[24] = msg.toByte()
    val t = h + cuerpo; return bytes(0, t.size shr 16, t.size shr 8, t.size) + t
}
val SMB_HOLA = smb(0, 0, ByteArray(36).also { it[0] = 36; it[2] = 4; it[4] = 1; for (i in 0..15) it[12 + i] = (0x5A xor i).toByte() } + bytes(2, 2, 0x10, 2, 0, 3, 2, 3))
val SMB_QUIEN = run { val n = "NTLMSSP\u0000".toByteArray() + bytes(1, 0, 0, 0, 0x97, 0x82, 8, 0xe2) + ByteArray(16) + bytes(10, 0, 0x61, 0x4a, 0, 0, 0, 15); smb(1, 1, ByteArray(24).also { it[0] = 25; it[3] = 1; it[12] = 88; it[14] = n.size.toByte() } + n) }
fun esSmb(r: ByteArray) = r.size >= 72 && u8(r, 0) == 0xFE && r[1] == 'S'.code.toByte()
fun diceSmb(r: ByteArray): String { val d = l16(r, 68); return "SMB ${d shr 8}.${d shr 4 and 15}.${d and 15}" + if (l16(r, 66) and 2 != 0) " (firma obligatoria)" else " (firma NO obligatoria)" }
fun ventanas(ma: Int, mi: Int, b: Int) = when {
    ma == 10 && b >= 26100 -> "Windows 11 24H2 / Server 2025"; ma == 10 && b >= 22000 -> "Windows 11"; ma == 10 && b >= 20348 -> "Windows Server 2022"; ma == 10 && b >= 17763 -> "Windows 10 / Server 2019"; ma == 10 -> "Windows 10 / Server 2016"
    ma == 6 && mi == 3 -> "Windows 8.1 / Server 2012 R2"; ma == 6 && mi == 2 -> "Windows 8 / Server 2012"; ma == 6 && mi == 1 -> "Windows 7 / Server 2008 R2"; ma == 6 -> "Windows Vista / Server 2008"; else -> "Windows $ma.$mi"
}
/** Devuelve (texto, nombre del equipo). */
fun diceNtlm(r: ByteArray): Pair<String, String> {
    val p = donde(r, "NTLMSSP\u0000".toByteArray() + bytes(2, 0, 0, 0)); if (p < 0) return "" to ""
    val c = r.copyOfRange(p, r.size); if (c.size < 48) return "" to ""
    val n = HashMap<Int, String>(); var q = l32(c, 44); val fin = q + l16(c, 40)
    while (q in 0 until minOf(fin, c.size - 3)) { val id = l16(c, q); val l = l16(c, q + 2); if (id == 0) break; if (q + 4 + l <= c.size) n[id] = limpia(String(c, q + 4, l, Charsets.UTF_16LE), 60); q += 4 + l }
    var t = ""
    if (c.size >= 56 && l32(c, 20) and 0x02000000 != 0) { val b = l16(c, 50); t = if (b != 0) " · ${ventanas(u8(c, 48), u8(c, 49), b)} (build $b)" else " · Samba / no Windows" }
    val eq = n[1].orEmpty(); val dom = n[4].orEmpty(); val gr = n[2].orEmpty()
    if (eq.isNotEmpty()) t += " · equipo $eq"
    if (dom.isNotEmpty() && dom != eq) t += " · dominio $dom" else if (gr.isNotEmpty() && gr != eq) t += " · grupo $gr"
    return t to eq
}
val RDP_HOLA = bytes(3, 0, 0, 0x13, 0x0e, 0xe0, 0, 0, 0, 0, 0, 1, 0, 8, 0, 3, 0, 0, 0)
fun diceRdp(r: ByteArray) = if (r.size < 4 || r[0].toInt() != 3) "" else "Escritorio remoto (RDP)" + if (r.size >= 19 && r[11].toInt() == 2) { val s = l32(r, 15); if (s and 2 != 0) "  con NLA" else if (s and 1 != 0) "  TLS sin NLA" else "  seguridad clásica (débil)" } else ""
