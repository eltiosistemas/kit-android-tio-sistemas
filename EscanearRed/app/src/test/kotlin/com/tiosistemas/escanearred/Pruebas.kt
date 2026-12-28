package com.tiosistemas.escanearred

import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket

class Pruebas {
    private fun ob(t: String) = objetivos(t) { if (it == "router.lan") nIp4("10.0.0.1") else null }.map { ip4(it) }
    private fun falla(f: () -> Unit) = assertThrows(IllegalArgumentException::class.java) { f() }
    private val lo = nIp4("127.0.0.1")!!

    @Test fun redes() { ob("192.168.1.77/24").let { assertEquals(254, it.size); assertEquals("192.168.1.1", it.first()); assertEquals("192.168.1.254", it.last()) }; assertEquals(listOf("10.0.0.0", "10.0.0.1"), ob("10.0.0.0/31")); assertEquals(listOf("1.2.3.4"), ob("1.2.3.4/32")); assertEquals(4094, ob("10.0.0.0/20").size) }
    @Test fun rangos() { assertEquals(50, ob("192.168.1.1-50").size); assertEquals(77, ob("192.168.1.200-192.168.2.20").size); assertEquals(listOf("200.1.1.1", "10.0.0.1"), ob("200.1.1.1, router.lan 200.1.1.1")) }
    @Test fun objetivosMalos() { for (t in listOf("", "10.0.0.0/8", "0.0.0.0/0", "1.2.3", "300.1.1.1", "1.1.1.9-3", "noexiste.lan", "10.0.0.0/33", "10.0.0.0/20,10.1.0.0/20")) falla { ob(t) } }
    @Test fun puertosEscritos() { assertArrayEquals(intArrayOf(22, 80, 81, 82), puertos("22, 80-82,80", false)); assertEquals(65535, puertos("all", false).size); assertEquals(65535, puertos("-", false).size); assertEquals(65535 - 7999, puertos("8000-", false).size); assertEquals(TOP_UDP.size, puertos("top", true).size); for (t in listOf("0", "70000", "9-3", "x")) falla { puertos(t, false) } }
    @Test fun puertosPorTipo() { assertEquals(30, puertosDe(Tipo.RAPIDO, "").size); assertEquals(0, puertosDe(Tipo.DESCUBRE, "22").size); assertArrayEquals(intArrayOf(22), puertosDe(Tipo.INTENSO, "22")); assertEquals(TOP_TCP.size, TOP_TCP.toSet().size); assertTrue(1024 in puertosDe(Tipo.INTENSO, "")) }
    @Test fun privadas() { for (t in listOf("192.168.0.1", "10.1.1.1", "172.31.0.1", "169.254.1.1")) assertTrue(privada(nIp4(t)!!)); for (t in listOf("8.8.8.8", "172.32.0.1", "192.169.0.1")) assertFalse(privada(nIp4(t)!!)) }
    @Test fun ordenDeNmap() = assertEquals("nmap -sT -T4 -Pn -p 22,80 10.0.0.1", comando(Tipo.TCP, Velocidad.T4, "22 80", true, " 10.0.0.1 "))

    private fun respuesta(vararg r: Triple<String, Int, ByteArray>): ByteArray { val o = java.io.ByteArrayOutputStream(); fun p(v: Int) { o.write(v shr 8); o.write(v) }; p(0); p(0x8400); p(0); p(r.size); p(0); p(0); for ((n, t, d) in r) { o.write(nom(n)); p(t); p(1); p(0); p(120); p(d.size); o.write(d) }; return o.toByteArray() }
    private fun nom(n: String) = n.split('.').fold(ByteArray(0)) { a, e -> a + e.length.toByte() + e.toByteArray() } + 0
    private fun txt(vararg t: String) = t.fold(ByteArray(0)) { a, e -> a + e.length.toByte() + e.toByteArray() }
    @Test fun mdns() {
        val h = Host(nIp4("192.168.1.5")!!)
        leerMdns(respuesta(Triple("_googlecast._tcp.local", 12, nom("tele._googlecast._tcp.local")), Triple("tele._googlecast._tcp.local", 16, txt("fn=Sala", "md=Chromecast", "deviceid=f4:f5:d8:01:02:03"))), h)
        assertEquals("Sala", h.mdns); assertEquals("Chromecast", h.modelo); assertEquals("F4:F5:D8:01:02:03", h.mac); assertEquals("Google", h.marca); assertEquals("Chromecast / Google TV", sistema(h))
        val i = Host(nIp4("192.168.1.6")!!); leerMdns(respuesta(Triple("pi.local", 1, byteArrayOf(-64, -88, 1, 6)), Triple("pi.local", 28, byteArrayOf(-2, -128, 0, 0, 0, 0, 0, 0, 0xba.toByte(), 0x27, 0xeb.toByte(), -1, -2, 1, 2, 3))), i)
        assertEquals("pi", i.mdns); assertEquals("B8:27:EB:01:02:03", i.mac); assertEquals("Raspberry Pi", i.marca)
    }
    @Test fun basuraNoRompe() { val a = java.util.Random(7); repeat(3000) { val b = ByteArray(a.nextInt(200)).also { x -> a.nextBytes(x) }; val h = Host(1); leerMdns(b, h); leerNetbios(b, h); leerDns(b); interpreta(b, 80); for (p in TOP_UDP) diceUdp(p, b); diceNtlm("NTLMSSP\u0000\u0002\u0000\u0000\u0000".toByteArray() + b); diceRdp(b); if (esSmb(b)) diceSmb(b) } }
    @Test fun preguntaIdaYVuelta() { val q = preguntaDns(listOf(inversa(nIp4("192.168.1.5")!!)), id = 7); assertEquals(7, u16(q, 0)); assertEquals("5.1.168.192.in-addr.arpa", inversa(nIp4("192.168.1.5")!!)) }
    @Test fun netbios() { val h = Host(1); val b = ByteArray(57) + "PC-DE-OFICINA  ".toByteArray() + byteArrayOf(0, 4, 0) + byteArrayOf(0, 0x15, 0x5D, 1, 2, 3); b[56] = 1; assertTrue(leerNetbios(b, h)); assertEquals("PC-DE-OFICINA", h.nb); assertEquals("Microsoft Hyper-V", h.marca) }
    @Test fun banners() {
        assertEquals("ssh" to "SSH-2.0-OpenSSH_9.6", interpreta("SSH-2.0-OpenSSH_9.6\r\n".toByteArray(), 22))
        assertEquals("http" to "nginx  [200]  «Mi router»", interpreta("HTTP/1.1 200 OK\r\nServer: nginx\r\n\r\n<html><title>Mi router</title>".toByteArray(), 80))
        assertEquals("ftp", interpreta("220 Bienvenido FTP\r\n".toByteArray(), 2121).first); assertEquals("mysql" to "MySQL/MariaDB 8.0.1", interpreta(byteArrayOf(60, 0, 0, 0, 10) + "8.0.1\u0000zz".toByteArray(), 3306)); assertEquals("" to "", interpreta(byteArrayOf(1, 2, 3, 4), 9))
    }
    @Test fun sondasBienFormadas() { assertEquals(50, NETBIOS.size); val s = sondaUdp(161); assertEquals(s.size - 2, s[1].toInt()); assertEquals(SMB_HOLA.size - 4, u16(SMB_HOLA, 2)); assertEquals(SMB_QUIEN.size - 4, u16(SMB_QUIEN, 2)) }
    @Test fun sistemas() { fun h(f: Host.() -> Unit): String { return sistema(Host(1).apply(f)) }
        assertEquals("Windows", h { ttl = 128 }); assertEquals("Linux / Android / Apple", h { ttl = 64 }); assertEquals("Windows", h { pon(Puerto(3389, false, Estado.ABIERTO)) }); assertEquals("Móvil probable (MAC privada)", h { ponMac("26:00:00:01:02:03") }); assertEquals("", h {}) }

    @Test fun motorDistingueAbiertoYCerrado() {
        val s = List(3) { ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")) }; val ab = s.map { it.localPort }.toSet(); val libre = ServerSocket(0).use { it.localPort }
        val r = java.util.concurrent.ConcurrentHashMap<Int, Estado>(); Motor({}, { false }, {}).corre(listOf(lo), { (ab + libre).toIntArray() }, Velocidad.T3, fija = 5000, reintentos = 0) { _, p, e, _ -> assertNull(r.put(p, e)) }
        s.forEach { it.close() }; for (p in ab) assertEquals(Estado.ABIERTO, r[p]); assertEquals(Estado.CERRADO, r[libre])
    }
    @Test fun motorCuentaTodosUnaVez() { val v = IntArray(65536); val s = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")); val ps = ((20000..20400).toList() + s.localPort).distinct().toIntArray(); var ab = false; val m = Motor({}, { false }, {})
        m.corre(listOf(lo), { ps }, Velocidad.T5) { _, p, e, _ -> v[p]++; if (p == s.localPort) ab = e == Estado.ABIERTO }; s.close(); assertTrue(ps.all { v[it] == 1 }); assertEquals(ps.size, v.sum()); assertTrue(ab); assertEquals(ps.size + m.reintentadas, m.enviadas) }
    @Test fun motorSeDetiene() { var n = 0; val t = System.nanoTime(); Motor({}, { n >= 5 }, {}).corre(listOf(lo), { puertos("all", false) }, Velocidad.T1) { _, _, _, _ -> n++ }; assertTrue(n < 20 && System.nanoTime() - t < 30_000_000_000) }
    @Test fun errores() { assertEquals(Estado.SIN_RUTA, Motor.clase(java.net.NoRouteToHostException("x"))); assertEquals(Estado.CERRADO, Motor.clase(java.net.ConnectException("failed (Connection refused)"))); assertEquals(Estado.FILTRADO, Motor.clase(java.net.ConnectException("Connection timed out"))) }
    @Test fun informeCompleto() {
        val h = Host(nIp4("10.0.0.5")!!).apply { vivo = true; ms = 3; ttl = 64; metodos += "ICMP"; pon(Puerto(23, false, Estado.ABIERTO)); cerrados = 29 }
        val t = informe(Pedido("10.0.0.5", listOf(h.ip), Tipo.RAPIDO, Velocidad.T4, "", TOP_TCP.copyOf(30), false), listOf(h, Host(9).apply { vivo = true }), 1500)
        for (x in listOf("nmap -F -T4 10.0.0.5", "Informe de 10.0.0.5", "23/tcp", "telnet", "29 tcp cerrados", "! 23:", "(1 equipo activo) en 1.5 s")) assertTrue(x, x in t); assertFalse("0.0.0.9" in t)
    }
}
