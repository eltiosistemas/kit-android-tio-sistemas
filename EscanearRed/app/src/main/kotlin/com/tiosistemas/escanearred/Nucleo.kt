// Lógica pura (sin Android): objetivos, puertos, tablas, sistema estimado e informe estilo nmap. Viene del EscanearRed de escritorio.
package com.tiosistemas.escanearred

import java.util.Locale
import java.util.concurrent.ConcurrentSkipListMap
import java.util.concurrent.ConcurrentSkipListSet

const val VERSION = "1.0"
const val CREDITO = "Created by @tio.sistemas (TikTok)"
const val MAX_OBJETIVOS = 4096

enum class Tipo(val titulo: String, val flag: String, val explica: String) {
    DESCUBRE("Descubrir equipos", "-sn", "Quién está encendido: ping + ARP indirecto + nombres. No mira puertos."),
    ARP("Barrido ARP (indirecto)", "-PR", "Hace que Android pregunte por ARP a cada IP. Encuentra equipos que no contestan al ping. Solo tu red."),
    PING("Barrido ping", "-sn -PE", "Ping clásico. Muy rápido, pero los Windows con firewall no contestan."),
    TCP("TCP Connect", "-sT", "Conecta a los ~100 puertos más comunes, o a los que tú pongas."),
    RAPIDO("Rápido (30 puertos)", "-F", "Los 30 puertos más comunes. Ideal para toda la red."),
    TODOS("Todos los puertos", "-p-", "Los 65535 puertos TCP. Úsalo con un equipo o pocos."),
    UDP("UDP", "-sU", "Sondas de verdad: DNS, NTP, NetBIOS, SNMP, UPnP, mDNS… Sin respuesta = abierto|filtrado."),
    VERSIONES("Versiones de servicios", "-sV", "TCP Connect y además averigua qué programa hay en cada puerto abierto."),
    INTENSO("Intenso", "-A", "Puertos 1-1024 y comunes, versiones, nombres y sistema estimado."),
    LISTA("Lista (sin tocarlos)", "-sL", "Solo busca los nombres en el DNS. No manda nada a los equipos.");
    val soloHosts get() = this == DESCUBRE || this == ARP || this == PING || this == LISTA
    val conVersiones get() = this == VERSIONES || this == INTENSO
}

/** inicio y tope: conexiones a la vez por equipo; espera y minimo en ms. */
enum class Velocidad(val titulo: String, val flag: String, val inicio: Int, val tope: Int, val espera: Int, val minimo: Int, val reintentos: Int, val pausa: Int) {
    T1("T1 Sigiloso", "-T1", 1, 1, 3000, 1000, 3, 400), T2("T2 Educado", "-T2", 4, 16, 2000, 600, 3, 15), T3("T3 Normal", "-T3", 10, 100, 1200, 300, 2, 0),
    T4("T4 Agresivo", "-T4", 24, 200, 800, 250, 2, 0), T5("T5 Locura", "-T5", 64, 400, 500, 150, 1, 0)
}

enum class Estado(val texto: String) { ABIERTO("abierto"), CERRADO("cerrado"), FILTRADO("filtrado"), ABIERTO_FILTRADO("abierto|filtrado"), SIN_RUTA("sin equipo") }

class Puerto(val num: Int, val udp: Boolean, val estado: Estado) { @Volatile var servicio = servicio(num, udp); @Volatile var version = "" }

class Host(val ip: Int) {
    val texto = ip4(ip)
    @Volatile var dns = ""; @Volatile var nb = ""; @Volatile var mdns = ""; @Volatile var modelo = ""; @Volatile var mac = ""; @Volatile var marca = ""
    @Volatile var ms = -1; @Volatile var ttl = 0; @Volatile var vivo = false; @Volatile var perdido = false; @Volatile var yo = false; @Volatile var router = false
    @Volatile var visto = 0L; @Volatile var cerrados = 0; @Volatile var inferidos = 0; @Volatile var filtrados = 0; @Volatile var udpCerrados = 0; @Volatile var udpMudos = 0
    val metodos = ConcurrentSkipListSet<String>(); val servicios = ConcurrentSkipListSet<String>(); val puertos = ConcurrentSkipListMap<Int, Puerto>()
    fun pon(p: Puerto) { puertos[if (p.udp) p.num + 65536 else p.num] = p }
    fun abierto(n: Int) = puertos[n]?.estado == Estado.ABIERTO
    val abiertos get() = puertos.values.filter { it.estado == Estado.ABIERTO }
    val nombre get() = mdns.ifEmpty { nb.ifEmpty { dns } }
    fun ponMac(m: String) { if (mac.isEmpty() && m.length == 17 && m != "00:00:00:00:00:00" && m != "FF:FF:FF:FF:FF:FF") { mac = m; marca = fabricante(m) } }
}

fun ip4(n: Int) = "${n ushr 24}.${n ushr 16 and 255}.${n ushr 8 and 255}.${n and 255}"
fun nIp4(s: String): Int? {
    val p = s.split('.')
    if (p.size != 4) return null
    return p.fold(0) { a, x -> if (x.length !in 1..3) return null; val v = x.toIntOrNull() ?: return null; if (v !in 0..255) return null; (a shl 8) or v }
}
fun privada(ip: Int): Boolean { val a = ip ushr 24; val b = ip ushr 16 and 255; return a == 10 || a == 127 || a == 172 && b in 16..31 || a == 192 && b == 168 || a == 169 && b == 254 || a == 100 && b in 64..127 }
private fun corto(n: Int) = n.toLong() and 0xFFFFFFFFL

/** «192.168.1.0/24», «192.168.1.1-50», «a-b», varios separados por coma o espacio, o un nombre. */
fun objetivos(t: String, resuelve: (String) -> Int?): List<Int> {
    val r = LinkedHashSet<Int>()
    fun rango(a: Long, b: Long) { require(b >= a) { "El rango va al revés" }; require(b - a < MAX_OBJETIVOS && r.size + (b - a) < MAX_OBJETIVOS) { "Demasiados equipos: el máximo es $MAX_OBJETIVOS (una red /20)" }; for (x in a..b) r += x.toInt() }
    val partes = t.split(',', ' ', ';', '\n').filter { it.isNotBlank() }
    require(partes.isNotEmpty()) { "Escribe un objetivo" }
    for (p in partes) {
        if ('/' in p) {
            val ip = nIp4(p.substringBefore('/')); val n = p.substringAfter('/').toIntOrNull()
            require(ip != null && n != null && n in 0..32) { "No entiendo «$p»" }
            val m = if (n == 0) 0 else -1 shl (32 - n); val base = corto(ip and m); val fin = corto(ip or m.inv())
            if (n >= 31) rango(base, fin) else rango(base + 1, fin - 1)
            continue
        }
        nIp4(p)?.let { rango(corto(it), corto(it)); null } ?: run {
            val a = if ('-' in p) nIp4(p.substringBefore('-')) else null
            if (a != null) {
                val f = p.substringAfter('-')
                val b = nIp4(f) ?: f.toIntOrNull()?.takeIf { it in 0..255 }?.let { a and 0xFF.inv() or it }
                require(b != null) { "No entiendo «$p»" }
                rango(corto(a), corto(b))
            } else if (nIp4(p) == null) { require(p.any { it.isLetter() }) { "No entiendo «$p»" }; val x = resuelve(p); require(x != null) { "No encuentro «$p»" }; rango(corto(x), corto(x)) }
        }
    }
    return r.toList()
}

fun puertos(t: String, udp: Boolean): IntArray {
    val r = LinkedHashSet<Int>()
    for (p in t.lowercase().split(',', ' ', ';').filter { it.isNotBlank() }) {
        if (p == "top") { r += (if (udp) TOP_UDP else TOP_TCP).toList(); continue }
        if (p == "all" || p == "-") { r += 1..65535; continue }
        val a = p.substringBefore('-').let { if (it.isEmpty()) 1 else it.toIntOrNull() }
        val b = if ('-' in p) p.substringAfter('-').let { if (it.isEmpty()) 65535 else it.toIntOrNull() } else a
        require(a != null && b != null && a in 1..65535 && b in a..65535) { "Puertos: no entiendo «$p»" }
        r += a..b
    }
    return r.toIntArray()
}
fun puertosDe(t: Tipo, escrito: String): IntArray = when {
    t.soloHosts -> IntArray(0)
    escrito.isNotBlank() -> puertos(escrito, t == Tipo.UDP)
    else -> when (t) { Tipo.RAPIDO -> TOP_TCP.copyOf(30); Tipo.TODOS -> puertos("all", false); Tipo.UDP -> TOP_UDP; Tipo.INTENSO -> (TOP_TCP.toList() + (1..1024)).distinct().toIntArray(); else -> TOP_TCP }
}

val TOP_TCP = intArrayOf(80, 443, 22, 21, 23, 25, 53, 445, 139, 135, 3389, 110, 143, 8080, 3306, 8443, 5900, 993, 995, 1723, 111, 587, 465, 8000, 8888, 5432, 6379, 1433, 27017, 9100,
    81, 88, 113, 119, 179, 389, 514, 515, 548, 554, 631, 636, 873, 902, 990, 1025, 1080, 1194, 1521, 1883, 2000, 2049, 2082, 2083, 2222, 2375, 2376, 3000, 3128, 3268, 3690, 4443, 4444, 5000, 5001, 5060, 5222,
    5357, 5555, 5601, 5672, 5800, 5901, 5985, 5986, 6000, 6443, 7000, 7070, 7547, 8008, 8009, 8022, 8081, 8086, 8088, 8181, 8200, 8291, 9000, 9001, 9042, 9090, 9091, 9200, 9300, 9443, 9999, 10000, 10250, 11211,
    32400, 49152, 49153, 62078)
val TOP_UDP = intArrayOf(53, 67, 69, 123, 137, 138, 161, 500, 514, 520, 1194, 1900, 4500, 5353, 5355)
val DE_PING = intArrayOf(443, 22, 445, 3389, 139, 8080, 53, 5000, 62078)

private fun tabla(t: String) = t.trim().split(Regex("\\s+")).associate { it.substringBefore('=').toInt() to it.substringAfter('=') }
private val S_UDP = tabla("53=domain 67=dhcps 68=dhcpc 69=tftp 123=ntp 137=netbios-ns 138=netbios-dgm 161=snmp 162=snmptrap 500=isakmp 514=syslog 520=rip 1194=openvpn 1900=upnp-ssdp 3702=ws-discovery 4500=ipsec-nat-t 5353=mdns 5355=llmnr 51820=wireguard")
private val S_TCP = tabla("""21=ftp 22=ssh 23=telnet 25=smtp 53=domain 80=http 81=http-alt 88=kerberos 110=pop3 111=rpcbind 113=ident 119=nntp 135=msrpc 139=netbios-ssn 143=imap 179=bgp 389=ldap 443=https
    445=microsoft-ds 465=smtps 514=shell 515=printer 548=afp 554=rtsp 587=submission 631=ipp 636=ldaps 853=domain-s 873=rsync 902=vmware-auth 990=ftps 993=imaps 995=pop3s 1025=msrpc-alt 1080=socks 1194=openvpn 1433=ms-sql-s
    1521=oracle 1723=pptp 1883=mqtt 2000=cisco-sccp 2049=nfs 2082=cpanel 2083=cpanel-ssl 2222=ssh-alt 2375=docker 2376=docker-ssl 3000=http-dev 3128=squid-http 3268=globalcat 3306=mysql 3389=ms-wbt-server 3690=svn
    4443=https-alt 4444=krb524 5000=upnp 5001=commplex 5060=sip 5222=xmpp 5357=wsdapi 5432=postgresql 5555=adb 5601=kibana 5672=amqp 5800=vnc-http 5900=vnc 5901=vnc-1 5985=winrm 5986=winrm-ssl 6000=x11 6379=redis
    6443=kubernetes 7000=airplay 7070=realserver 7547=tr-069 8000=http-alt 8008=http 8009=googlecast 8022=ssh-termux 8080=http-proxy 8081=http-alt 8086=influxdb 8088=http-alt 8181=http-alt 8200=http-alt 8291=winbox 8443=https-alt
    8888=http-alt 9000=cslistener 9001=tor-orport 9042=cassandra 9090=http-admin 9091=transmission 9100=jetdirect 9200=elasticsearch 9300=elastic-node 9443=https-alt 9999=abyss 10000=webmin 10250=kubelet 11211=memcached
    27017=mongodb 32400=plex 49152=unknown-rpc 49153=unknown-rpc 62078=iphone-sync""")
fun servicio(p: Int, udp: Boolean = false) = (if (udp) S_UDP else S_TCP)[p].orEmpty()
val CON_TLS = setOf(443, 465, 636, 853, 990, 993, 995, 2083, 2376, 4443, 5986, 6443, 8009, 8443, 9443, 10250)
val CON_HTTP = setOf(80, 81, 591, 2082, 2375, 3000, 3128, 5000, 5357, 5800, 7070, 8000, 8008, 8080, 8081, 8086, 8088, 8181, 8200, 8888, 9000, 9090, 9091, 9200, 10000, 32400)

/** Consejo corto si ese puerto suele ser un problema. */
fun riesgo(p: Puerto): String = if (p.estado != Estado.ABIERTO) "" else if (p.udp) (if (p.num == 161) "SNMP con la clave «public»: cámbiala" else "") else when (p.num) {
    21 -> "FTP manda las claves sin cifrar"; 23 -> "Telnet manda las claves sin cifrar: ciérralo si puedes"; 445 -> if ("NO obligatoria" in p.version) "Carpetas compartidas sin firma obligatoria" else ""
    2375 -> "Docker sin clave: da control total del equipo"; 3389 -> "Escritorio remoto: que no se vea desde internet"; 5555 -> "ADB por red: cualquiera de tu Wi‑Fi podría intentar controlarlo"; 5900, 5901 -> "VNC: pon una clave fuerte"
    6379, 11211, 27017, 9200 -> "Base de datos a la vista: suele venir sin clave"; 7547 -> "Lo usa la compañía para gestionar el router"; 4444 -> "Puerto típico de Metasploit: averigua qué es"; else -> "" }

private val MARCAS: Map<String, String> = mapOf("VMware" to "005056 000C29 000569", "VirtualBox" to "080027", "Microsoft Hyper-V" to "00155D", "Parallels" to "001C42", "QEMU / KVM" to "525400",
    "Raspberry Pi" to "B827EB DCA632 E45F01 28CDC1 2CCF67", "Philips Hue" to "001788", "Espressif (ESP)" to "ECFABC 240AC4 30AEA4 A4CF12 84F3EB", "Realtek" to "00E04C", "Cisco" to "00000C", "Cisco-Linksys" to "001D7E 001839",
    "Aruba" to "000B86", "Fortinet" to "00090F", "TP-Link" to "F81A67 50C7BF 14CC20 C04A00 98DED0", "Ubiquiti" to "00156D 002722 24A43C 0418D6 DC9FDB 802AA8", "Netgear" to "00095B 00146C 001B2F 204E7F A040A0",
    "MikroTik" to "000C42 4C5E0C 6C3B6B D4CA6D E48D8C", "Synology" to "001132", "QNAP" to "00089B", "Sonos" to "000E58 5CAAFD 949F3E", "Roku" to "B0A737 DC3A5E", "Google" to "001A11 F4F5D8 3C5AB4", "Amazon" to "44650D 74C246 F0272D 6837E9",
    "Apple" to "001B63 000393 ACBC32 F01898 3C22FB 001EC2 286ABA A483E7", "Samsung" to "0000F0 001632 5C0A5B 8C7712", "Intel" to "001B21 0024D7 A0369F 3C970E", "ASUS" to "04D4C4 00E018 2C56DC 001A92 00248C B06EBF",
    "Dell" to "001422 00219B F8BC12 001E4F", "HP" to "3CD92B 00215A 0025B3", "NVIDIA" to "00044B", "Microsoft" to "001DD8 7C1E52 0050F2 000D3A", "Huawei" to "00E0FC 001882 4846FB", "Xiaomi" to "640980 286C07", "Nintendo" to "0009BF 001F32",
    "Brother" to "008077", "Canon" to "000085 001E8F", "Epson" to "000048", "LG Electronics" to "00E091").flatMap { (m, l) -> l.split(' ').map { it to m } }.toMap()
fun fabricante(mac: String): String = MARCAS[mac.replace(":", "").take(6).uppercase()] ?: if ((mac.take(2).toIntOrNull(16) ?: 0) and 2 != 0) "MAC privada / aleatoria" else ""

fun sistema(h: Host): String {
    val m = h.marca; val s = h.servicios
    return when {
        h.yo -> "Este móvil (Android)"
        m in setOf("VMware", "VirtualBox", "Microsoft Hyper-V", "QEMU / KVM", "Parallels") -> "Máquina virtual ($m)"
        h.router -> "Router / puerta de enlace"
        h.abierto(62078) -> "iOS (iPhone / iPad)"
        h.abierto(3389) || h.abierto(445) && h.abierto(135) || h.puertos[445]?.version?.contains("Windows ") == true -> "Windows"
        h.abierto(8291) -> "MikroTik RouterOS"
        "Impresora" in s || h.abierto(9100) || h.abierto(515) -> "Impresora"
        "Chromecast / TV" in s || h.abierto(8008) && h.abierto(8009) -> "Chromecast / Google TV"
        "Android TV" in s -> "Android TV"
        "Android (ADB)" in s || h.abierto(5555) -> "Android (depuración encendida)"
        h.abierto(548) -> "macOS"
        "Apple" in s || m == "Apple" -> "Apple (iOS / macOS)"
        h.abierto(554) -> "Cámara IP / vídeo"
        m.startsWith("Espressif") -> "Aparato inteligente (ESP)"
        m == "Raspberry Pi" -> "Linux (Raspberry Pi)"
        h.ttl in 1..64 -> if (h.abierto(22)) "Linux / Unix (SSH)" else "Linux / Android / Apple"
        h.ttl in 65..128 -> "Windows"
        h.ttl > 128 -> "Equipo de red"
        "Windows / Samba" in s -> "Windows / Samba"
        h.abierto(22) -> "Linux / Unix (SSH)"
        m.startsWith("MAC privada") -> "Móvil probable (MAC privada)"
        else -> ""
    }
}

class Pedido(val texto: String, val ips: List<Int>, val tipo: Tipo, val vel: Velocidad, val puertosTxt: String, val puertos: IntArray, val sinPing: Boolean)
fun comando(tipo: Tipo, vel: Velocidad, puertos: String, sinPing: Boolean, objetivo: String) =
    listOf("nmap", tipo.flag, vel.flag, if (sinPing && !tipo.soloHosts) "-Pn" else "", if (puertos.isNotBlank() && !tipo.soloHosts) "-p " + puertos.trim().replace(Regex("[ ;]+"), ",").replace("all", "-") else "", objetivo.trim()).filter { it.isNotEmpty() }.joinToString(" ")

fun fmt(f: String, vararg a: Any?): String = String.format(Locale.US, f, *a)

fun informe(p: Pedido?, hosts: Collection<Host>, ms: Long): String = buildString {
    if (p == null) { append("EscanearRed $VERSION: todavía no has hecho ningún escaneo.\n\n") } else append("EscanearRed $VERSION — ${p.tipo.titulo}\n${comando(p.tipo, p.vel, p.puertosTxt, p.sinPing, p.texto)}\n\n")
    val mios = p?.ips?.toSet(); val salen = hosts.filter { mios == null || it.ip in mios }
    for (h in salen) {
        append("Informe de ").append(if (h.nombre.isEmpty()) h.texto else "${h.nombre} (${h.texto})").append(if (h.yo) "  [este móvil]" else if (h.router) "  [router]" else "").append('\n')
        if (!h.vivo) { append("Solo listado, sin tocarlo.\n\n"); continue }
        append("Activo").append(if (h.ms >= 0) " (${h.ms} ms)" else "").append(". Detectado por: ${h.metodos.joinToString(", ")}").append(if (h.perdido) "  ** ya no responde **" else "").append('\n')
        if (h.mac.isNotEmpty()) append("MAC: ${h.mac}").append(if (h.marca.isEmpty()) "" else " (${h.marca})").append('\n')
        if (h.modelo.isNotEmpty()) append("Modelo: ${h.modelo}\n")
        if (h.servicios.isNotEmpty()) append("Anuncia: ${h.servicios.joinToString(", ")}\n")
        if (h.cerrados + h.inferidos + h.filtrados > 0) append("No se muestran: ${h.cerrados + h.inferidos} tcp cerrados").append(if (h.inferidos > 0) " (${h.inferidos} deducidos: el equipo limita sus respuestas)" else "").append(", ${h.filtrados} filtrados\n")
        if (h.udpCerrados + h.udpMudos > 0) append("UDP: ${h.udpCerrados} cerrados, ${h.udpMudos} sin respuesta (abierto|filtrado)\n")
        if (h.puertos.isNotEmpty()) { append(fmt("%-10s %-9s %-15s %s\n", "PUERTO", "ESTADO", "SERVICIO", "VERSIÓN")); for (x in h.puertos.values) append(fmt("%-10s %-9s %-15s %s", "${x.num}/${if (x.udp) "udp" else "tcp"}", x.estado.texto, x.servicio, x.version).trimEnd()).append('\n') }
        for (x in h.puertos.values) riesgo(x).let { if (it.isNotEmpty()) append("  ! ${x.num}: $it\n") }
        sistema(h).let { if (it.isNotEmpty()) append("Sistema estimado: $it").append(if (h.ttl > 0) "  (TTL ${h.ttl})" else "").append('\n') }
        append('\n')
    }
    if (p != null) salen.count { it.vivo }.let { n -> append(fmt("Terminado: %d %s (%d %s) en %.1f s\n", p.ips.size, if (p.ips.size == 1) "dirección" else "direcciones", n, if (n == 1) "equipo activo" else "equipos activos", ms / 1000.0)) }
}
