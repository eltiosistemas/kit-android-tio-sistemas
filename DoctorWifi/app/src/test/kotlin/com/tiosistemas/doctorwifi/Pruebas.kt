package com.tiosistemas.doctorwifi

import org.junit.Assert.*
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.sin

class Pruebas {
    // Andar a [hz] pasos por segundo: rebote vertical más ruido del sensor
    private fun anda(p: Pasos, s: Int, hz: Double, fuerza: Double, t0: Long = 1000, r: Random = Random(4)): Int { var n = 0; for (i in 0 until s * 50) { val t = i / 50.0; n += p.mide(r.nextGaussian().toFloat() * .15f, r.nextGaussian().toFloat() * .15f, (9.81 + fuerza * sin(2 * PI * hz * t) + r.nextGaussian() * .15).toFloat(), t0 + i * 20) }; return n }
    @Test fun cuentaPasos() { for ((hz, f) in listOf(1.5 to 1.8, 1.9 to 3.0, 2.4 to 4.0)) { val n = anda(Pasos(), 20, hz, f); assertEquals("$hz", 20 * hz, n.toDouble(), 3.0) } }
    @Test fun quietoNoCuenta() { assertEquals(0, anda(Pasos(), 60, 1.0, 0.0)); assertEquals(0, anda(Pasos(), 60, .2, .5)) }
    @Test fun unMeneoNoCuenta() { val p = Pasos(); var n = 0; for (i in 0 until 300) n += p.mide(0f, 0f, if (i in 100..106) 15f else 9.81f, 1000L + i * 20); assertEquals(0, n) }

    private fun recorre(rx: Float, ry: Float, ruido: Double, r: Random, vararg tramos: Pair<Double, Int>): Camino {
        val c = Camino(); for ((g, n) in tramos) { c.rumbo = Math.toRadians(g).toFloat(); repeat(n) { i -> c.anda(1); if (i % 3 == 0) c.marca((-42 - 30 * log10(maxOf(hypot(c.x - rx, c.y - ry), .7f)) + r.nextGaussian() * ruido).toFloat()) } }; return c
    }
    /** 200 casas al azar: devuelve el error de las que la app enseñaría. */
    private fun casas(vararg tramos: Pair<Double, Int>): List<Float> = (1..200).mapNotNull { s ->
        val r = Random(s.toLong()); val rx = r.nextFloat() * 22 - 10; val ry = r.nextFloat() * 22 - 6
        Camino.busca(recorre(rx, ry, 4.0, r, *tramos).marcas, 5180)?.takeIf { it.duda < Camino.DUDA }?.let { hypot(it.x - rx, it.y - ry) }
    }.sorted()
    @Test fun encuentraElRouter() {
        val e = casas(0.0 to 12, 90.0 to 8, 0.0 to 8, 270.0 to 14, 180.0 to 14)
        println("casa: enseña ${e.size}/200, error mediano ${e[e.size / 2]}, 9 de cada 10 bajo ${e[e.size * 9 / 10]}"); assertTrue("${e.size}", e.size > 120); assertTrue(e[e.size / 2] < 2.5f && e[e.size * 9 / 10] < 6f)
    }
    @Test fun enLineaRectaCalla() { val e = casas(0.0 to 20); println("recta: enseña ${e.size}/200"); assertTrue("${e.size}", e.size < 80) }
    @Test fun sinDatosNoInventa() { assertNull(Camino.busca(emptyList(), 2412)); val c = Camino(); repeat(30) { c.marca(-50f) }; assertEquals(1, c.marcas.size); assertNull(Camino.busca(c.marcas, 2412)) }
    @Test fun direcciones() {
        assertEquals("delante de ti", Camino.haciaDonde(0f, 5f, 0f)); assertEquals("a tu derecha", Camino.haciaDonde(5f, 0f, 0f)); assertEquals("a tu izquierda", Camino.haciaDonde(-5f, 0f, 0f))
        assertEquals("detrás de ti", Camino.haciaDonde(0f, -5f, 0f)); assertEquals("delante de ti", Camino.haciaDonde(5f, 0f, (PI / 2).toFloat())); assertEquals("a tu izquierda", Camino.haciaDonde(0f, 5f, (PI / 2 + 4 * PI).toFloat()))
    }
    @Test fun calorYDistancia() {
        assertTrue(Senal.calor(-40f) > Senal.calor(-60f)); assertEquals("Tibio", Senal.palabra(-65f)); assertEquals("a menos de 2 m", Senal.metrosTexto(-35f, 2437))
        for (f in listOf(2412, 5180, 6115)) for (d in -95..-20) assertFalse(Senal.metrosTexto(d.toFloat(), f).contains("entre 0"))
        assertEquals(6, Senal.canal(2437)); assertEquals(36, Senal.canal(5180)); assertEquals(1, Senal.canal(5955)); assertEquals(14, Senal.canal(2484))
    }
    @Test fun rumboDeLaSenal() { val p = Pulso(); for (d in listOf(-75, -70, -64, -58)) p.entra(d); assertEquals(1, p.rumbo()); for (d in listOf(-62, -68, -75)) p.entra(d); assertEquals(-1, p.rumbo()); repeat(8) { p.entra(-75) }; assertEquals(0, p.rumbo()) }

    // ------------------------------------------------------------------ redes cercanas
    private fun t(id: Int, ext: Int, vararg b: Int) = Trozo(id, ext, ByteArray(b.size) { b[it].toByte() })
    private fun rsn(vararg akm: Int) = t(48, 0, 1, 0, 0, 0xF, 0xAC, 4, 1, 0, 0, 0xF, 0xAC, 4, akm.size, 0, *akm.flatMap { listOf(0, 0xF, 0xAC, it) }.toIntArray(), 0, 0)
    private fun wps(vararg c: Pair<Int, String>) = t(221, 0, 0, 0x50, 0xF2, 4, *c.flatMap { (k, v) -> listOf(k shr 8, k and 255, 0, v.length) + v.map { it.code } }.toIntArray())
    private fun seg(vararg x: Trozo, c: String = "") = Anuncio.lee(x.toList(), c)
    @Test fun leeLaSeguridad() {
        assertEquals("WPA2-Personal, AES", seg(rsn(2)).seguridad); assertEquals("WPA2/WPA3-Personal, AES", seg(rsn(2, 8)).seguridad); assertEquals("WPA3-Personal, AES", seg(rsn(8)).seguridad)
        assertEquals("WPA2-Enterprise, AES", seg(rsn(1)).seguridad); assertEquals("WPA3-Enterprise, AES", seg(rsn(12)).seguridad); assertEquals(3, seg(rsn(18)).nivel)
        val vieja = t(221, 0, 0, 0x50, 0xF2, 1, 1, 0, 0, 0x50, 0xF2, 2, 1, 0, 0, 0x50, 0xF2, 2); assertEquals("WPA (vieja), TKIP", seg(vieja).seguridad); assertEquals("WPA/WPA2-Personal, AES y TKIP", seg(vieja, rsn(2)).seguridad)
        assertEquals(1, seg(c = "[WEP][ESS]").nivel); assertEquals("Abierta (sin clave)", seg(c = "[ESS]").seguridad)
        assertEquals("WPA2-Personal, AES", seg(c = "[WPA2-PSK-CCMP][RSN-PSK-CCMP][ESS]").seguridad); assertEquals("WPA3-Personal, AES", seg(c = "[RSN-SAE-CCMP][ESS]").seguridad)
        for (n in 0..30) seg(Trozo(48, 0, rsn(2, 8).d.copyOf(minOf(n, 26))), Trozo(221, 0, wps(0x1021 to "Marca").d.copyOf(minOf(n, 13)))) // anuncios cortados
    }
    @Test fun leeRouterYEstandar() {
        assertEquals("TP-Link Archer C6", seg(wps(0x1021 to "TP-Link", 0x1023 to "Archer C6", 0x1024 to "Archer C6")).router); assertEquals("MiCasa", seg(wps(0x1011 to "MiCasa")).router); assertEquals("", seg().router)
        assertEquals(6, seg(t(45, 0), t(191, 0), t(255, 35)).estandar); assertEquals("Wi‑Fi 6E", Anuncio.nombre(6, 6115)); assertEquals("Wi‑Fi 7", Anuncio.nombre(seg(t(255, 108)).estandar, 5180)); assertEquals("802.11b/g", Anuncio.nombre(0, 2412))
    }
    @Test fun leeLosDetalles() {
        fun caps(a: Int) = Trozo(48, 0, rsn(8).d.also { it[it.size - 2] = a.toByte() })
        assertEquals("obligatorio", seg(caps(0xC0)).x.pmf); assertEquals("opcional", seg(caps(0x80)).x.pmf); assertEquals("no", seg(rsn(2)).x.pmf)
        assertEquals(listOf("PSK", "SAE"), seg(rsn(2, 8)).x.claves); assertEquals("WPA2/WPA3", seg(rsn(2, 8)).x.wpa); assertEquals("WPA3", seg(rsn(8)).x.wpa); assertEquals("WPA2", seg(rsn(2)).x.wpa); assertEquals("AES-CCMP", seg(rsn(2)).x.grupo)
        assertEquals("WPA3-Enterprise, AES", seg(Trozo(48, 0, rsn(5).d.also { it[it.size - 2] = 0xC0.toByte() })).seguridad); assertEquals("WPA2", seg(rsn(5)).x.wpa)
        assertNull(seg().x.wps); assertEquals("1.0", seg(wps(0x1021 to "X")).x.wps)
        val w = seg(t(221, 0, 0, 0x50, 0xF2, 4, 0x10, 0x57, 0, 1, 1, 0x10, 0x08, 0, 2, 0x01, 0x88, 0x10, 0x49, 0, 6, 0, 0x37, 0x2A, 0, 1, 0x20)).x; assertEquals("2.0", w.wps); assertTrue(w.wpsCerrado); assertEquals(listOf("botón", "PIN"), w.wpsModos)
        val c = seg(t(11, 0, 7, 0, 128, 0, 0), t(7, 0, 'B'.code, 'O'.code, 32), t(5, 0, 0, 3)).x; assertEquals(7, c.clientes); assertEquals(50, c.carga); assertEquals("BO", c.pais); assertEquals(3, c.dtim)
        val v = seg(t(191, 0, 0, 0, 0, 0, 0xFA, 0xFF)); assertEquals(2, v.x.antenas); assertEquals(866, Anuncio.tope(v, 80)); assertEquals(300, Anuncio.tope(seg(t(45, 0, 0, 0, 0, 255, 255, 0, 0)), 40))
        assertEquals(listOf("Broadcom"), seg(t(221, 0, 0, 0x10, 0x18, 2), t(221, 0, 0, 0x90, 0x4C, 4)).x.chips)
        val azar = java.util.Random(7); repeat(3000) { seg(Trozo(intArrayOf(1, 5, 7, 11, 45, 48, 127, 191, 221, 244, 255)[it % 11], 35, ByteArray(azar.nextInt(40)).also { b -> azar.nextBytes(b); if (it % 2 == 0 && b.size > 3) { b[0] = 0; b[1] = 0x50; b[2] = 0xF2.toByte(); b[3] = 4 } })) } // basura no la tumba
    }
    @Test fun avisaYApunta() {
        assertEquals(1, seg(rsn(2)).avisos.size); assertEquals(0, seg(Trozo(48, 0, rsn(8).d.also { it[it.size - 2] = 0xC0.toByte() })).avisos.size); assertTrue(seg(rsn(2), wps(0x1021 to "X")).avisos.any { "WPS" in it })
        val r = Radar { 0 }; r.entra(listOf(p("A2", "Casa", -50, 2412, 1), p("B1", "Casa", -60, 2437, 1, 0)), 1); assertTrue("copia" in r.avisos(r.redes["A2"]!!)[0]); assertFalse(r.avisos(r.redes["B1"]!!).any { "copia" in it }); assertTrue(r.redes["A2"]!!.p.virtual); assertFalse(r.redes["B1"]!!.p.virtual)
        r.entra(listOf(p("A2", "Casa", -50, 2462, 60_000, 0)), 60_000); assertEquals(5, r.registro.size); assertTrue("canal 1 al 11" in r.registro[2]); assertTrue("se fue" in r.registro[0])
        assertEquals(Radar.COLUMNAS.size, r.fila(r.redes["A2"]!!, 60_000, null).size); assertEquals("SEGURIDAD", r.informe(r.redes["A2"]!!, 60_000, null)[0].first)
    }
    private fun p(mac: String, n: String, dbm: Int, mhz: Int, visto: Long, nivel: Int = 3) = Punto(mac, n, dbm, mhz, 20, Anuncio(if (nivel == 0) "Abierta (sin clave)" else "WPA2-Personal, AES", nivel, 4, ""), visto)
    @Test fun nuevasYLasQueSeFueron() {
        val r = Radar { 0 }; r.entra(listOf(p("A", "Casa", -50, 2412, 1000), p("B", "Vecino", -70, 2437, 1000)), 1000)
        r.entra(listOf(p("A", "Casa", -52, 2412, 60_000), p("B", "Vecino", -70, 2437, 1000), p("C", "Café", -80, 5180, 60_000, 0), p("D", "vieja", -80, 5180, 2000)), 60_000)
        fun e(m: String) = r.estado(r.redes[m]!!, 61_000, "A")
        assertEquals("Conectada", e("A")); assertEquals("Se fue hace 1 min", e("B")); assertEquals("Nueva", e("C")); assertFalse("D" in r.redes)
        r.entra(listOf(p("A", "Casa", -52, 2412, 90_000), p("B", "Vecino", -60, 2437, 90_000), p("C", "Café", -80, 5180, 60_000, 0)), 110_000); assertEquals("", r.estado(r.redes["B"]!!, 110_000, "A")); assertEquals("", r.estado(r.redes["C"]!!, 110_000, "A")); assertEquals(-50, r.redes["A"]!!.mejor)
    }
    @Test fun buscaFiltraYOrdena() {
        val r = Radar { 0 }; r.entra(listOf(p("AA", "Casa", -50, 2412, 1), p("BB", "Café", -70, 5180, 1, 0), p("CC", "", -60, 5955, 1)), 1)
        fun l(t: String = "", b: Int = 0, o: Orden = Orden.SENAL, i: Boolean = false) = r.lista(t, b, true, o, i, 1, null).joinToString("") { it.p.mac.take(1) }
        assertEquals("ACB", l()); assertEquals("BCA", l(i = true)); assertEquals("B", l("cafe")); assertEquals("AC", l("-abierta")); assertEquals("B", l("5 ghz -oculta")); assertEquals("A", l("2.4")); assertEquals("A", l("2,4 wpa2"))
        assertEquals("B", l(b = 5)); assertEquals("C", l(b = 6)); assertEquals("A", l(b = 2)); assertEquals("ABC", l(o = Orden.CANAL)); assertEquals("BAC", l(o = Orden.SEGURIDAD)); assertEquals("", l("nada"))
        assertTrue("1 sin clave" in r.resumen()); assertEquals(8, r.tabla(r.lista("", 0, true, Orden.SENAL, false, 1, null), 1, null).trim().lines().size)
    }
    @Test fun canalLibre() { val r = Radar { 0 }; assertNull(r.libre()); r.entra(listOf(p("A", "a", -40, 2412, 1), p("B", "b", -45, 2437, 1), p("C", "c", -90, 2462, 1)), 1); assertEquals(11, r.libre()) }
    @Test fun turnosDeEscaneo() { val q = Turnos(); for (i in 0..3) { assertEquals(0, q.falta(i * 1000L)); q.usa(i * 1000L) }; assertEquals(117_000, q.falta(4000)); assertEquals(0, q.falta(121_000)) }

    private fun peor(m: Medidas) = Dictamen.saca(m).first()
    @Test fun culpaAQuienToca() {
        assertEquals("Tu Wi‑Fi está sana", Dictamen.resumen(Dictamen.saca(Medidas(-50, 5180, 866, 4f, 0f, 20f, 3f, 0f, 20f, 300f, 50f))))
        assertTrue(peor(Medidas(-50, 5180, 866, 4f, 0f, 300f, 90f, .3f, 20f)).consejo.contains("compañía"))
        assertEquals("El fallo está en tu Wi‑Fi", Dictamen.saca(Medidas(-82, 2437, 20, 120f, .4f, 200f, 90f, .3f, 20f)).first { it.titulo.startsWith("El fallo") }.titulo)
        assertEquals("No hay internet", peor(Medidas(-50, 5180, 866, 4f)).titulo); assertEquals("Falta iniciar sesión", peor(Medidas(-50, 5180, 866, 4f, portal = true)).titulo)
        assertTrue(Dictamen.saca(Medidas(-50, 2437, 72, 4f, 0f, 20f, 3f, 0f, 20f, vecinas = 7, hay5 = true)).count { it.nivel == 1 } == 2)
        assertEquals("Red sin clave", peor(Medidas(-50, 5180, 866, 4f, 0f, 20f, 3f, 0f, 20f, abierta = true)).titulo)
    }
    @Test fun conVpnAvisa() { val l = Dictamen.saca(Medidas(-50, 5180, 866, null, 0f, 40f, 3f, 0f, 20f, 90f, 20f, vpn = true)); assertEquals("Tienes una VPN encendida", l.first().titulo); assertFalse(l.any { "router responde" in it.titulo }) }
    @Test fun consejoDeCuartos() {
        val s = Cuarto("Sala", -45, 800, 5180)
        assertTrue(Dictamen.cuartos(listOf(s)).startsWith("Mide dos")); assertTrue("bien a todos" in Dictamen.cuartos(listOf(s, Cuarto("Cocina", -60, 400, 5180))))
        assertTrue("repetidor" in Dictamen.cuartos(listOf(s, Cuarto("Patio", -85, 20, 5180)))); assertTrue("todas partes" in Dictamen.cuartos(listOf(Cuarto("A", -72, 9, 5180), Cuarto("B", -78, 9, 5180))))
    }
}
