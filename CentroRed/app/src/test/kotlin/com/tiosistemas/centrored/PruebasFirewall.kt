package com.tiosistemas.centrored

import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class PruebasFirewall {
    @Test fun reglas() {
        val f = Cortafuegos()
        fun m(uid: Int, proto: Int = TCP, ip: String = "1.2.3.4", rp: Int = 443) = f.motivo(uid, proto, ip, rp)
        assertNull(m(10100)); assertNull(m(-1))
        f.cortadas = setOf(10100); f.soloWifi = setOf(10200)
        assertNotNull(m(10100)); assertNull(m(10200)); assertNull(m(10300))
        f.enWifi = false; assertNotNull(m(10200)); assertNull(m(10300))
        // Estricto: solo las permitidas; el sistema y los pings siguen, lo desconocido no
        f.estricto = true; f.permitidas = setOf(10300)
        assertNull(m(10300)); assertNotNull(m(10400)); assertNotNull(m(-1)); assertNull(m(1051)); assertNull(m(-1, 1))
        f.estricto = false; f.malos = true
        assertNotNull(m(10300, rp = 4444)); assertNull(m(10300, UDP, rp = 4444))
        f.sitios = setOf("5.6.7.8"); assertNotNull(m(0, ip = "5.6.7.8"))
        f.activo = false; assertNull(m(10100))
        // El pánico manda sobre todo, hasta con el firewall apagado
        f.panico = true; for (u in listOf(-1, 0, 1051, 10300)) for (p in listOf(TCP, UDP, 1, 58)) assertNotNull(m(u, p))
    }

    @Test fun sitios() {
        val f = Cortafuegos(); f.sitios = setOf("anuncios.com")
        assertEquals("anuncios.com", f.sitio("X.Anuncios.com.")); assertEquals("anuncios.com", f.sitio("anuncios.com"))
        assertNull(f.sitio("misanuncios.com")); assertNull(f.sitio("anuncios.com.ar")); assertNull(f.sitio("com"))
        f.activo = false; assertNull(f.sitio("anuncios.com"))
        assertEquals("facebook.com", limpiarSitio(" https://www.Facebook.com/algo?x=1 ")); assertEquals("a.b.co", limpiarSitio("a.b.co:8080"))
        assertEquals("8.8.8.8", limpiarSitio("8.8.8.8")); assertEquals("2001:db8:0:0:0:0:0:1", limpiarSitio("[2001:db8::1]"))
        for (x in listOf("", "com", "hola mundo", "300.1.1.1", "1.2.3", "a..com", "-", "zz::1")) assertNull(x, limpiarSitio(x))
    }

    @Test fun pings() {
        val c = Central(Files.createTempDirectory("ping").toFile())
        val r = "192.168.1.1 dev wlan0 lladdr aa:aa:aa:aa:aa:aa REACHABLE;fe80::1 dev wlan0 lladdr aa:aa:aa:aa:aa:aa router REACHABLE;"
        c.pings(4, r + "192.168.1.5 dev wlan0 lladdr bb:bb:bb:bb:bb:bb STALE;fe80::5 dev wlan0 lladdr bb:bb:bb:bb:bb:bb REACHABLE;192.168.1.6 dev wlan0 lladdr cc:cc:cc:cc:cc:cc STALE;", "192.168.1.1", 1_000_000)
        assertEquals("Te hicieron ping: probablemente 192.168.1.5", c.alertas()[0].titulo)
        c.pings(1, r + "192.168.1.5 dev wlan0 lladdr bb:bb:bb:bb:bb:bb DELAY;192.168.1.6 dev wlan0 lladdr cc:cc:cc:cc:cc:cc REACHABLE;", "192.168.1.1", 2_000_000)
        assertEquals("Te hicieron ping", c.alertas()[0].titulo); assertTrue("192.168.1.5, 192.168.1.6" in c.alertas()[0].detalle)
        c.pings(1, "", "", 3_000_000); assertTrue("router o algo de fuera" in c.alertas()[0].detalle)
        // Seguidos: un solo aviso
        var n = 0; c.alAvisar = { n++ }; for (i in 0..50) c.pings(1, "", "", 4_000_000L + i * 1000); assertEquals(1, n)
    }
}
