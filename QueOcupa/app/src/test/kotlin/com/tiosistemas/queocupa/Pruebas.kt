package com.tiosistemas.queocupa

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class Pruebas {
    @get:Rule val tmp = TemporaryFolder()
    private fun pon(r: String, b: ByteArray, fecha: Long = 1_700_000_000_000) = File(tmp.root, r).apply { parentFile!!.mkdirs(); writeBytes(b); setLastModified(fecha) }
    private fun bytes(n: Int, s: Int) = ByteArray(n).also { java.util.Random(s.toLong()).nextBytes(it) }

    @Test fun repetidosDeVerdad() { val a = bytes(300_000, 1); val casi = a.copyOf().also { it[150_000] = (it[150_000] + 1).toByte() } // solo cambia un byte del medio
        pon("DCIM/Camera/a.jpg", a, 1_700_000_000_000); pon("Download/a (1).jpg", a, 1_600_000_000_000); pon("WhatsApp/x.jpg", a, 1_650_000_000_000); pon("casi.jpg", casi); pon("otro.jpg", bytes(300_000, 2)); pon("p1.txt", bytes(100, 3)); pon("p2.txt", bytes(100, 3)); pon("b1", bytes(20_000, 4)); pon("b2", bytes(20_000, 4)); pon(".thumbnails/b3", bytes(20_000, 4))
        val g = repetidos(recorre(tmp.root).todo()); assertEquals(2, g.size); assertEquals(setOf("a.jpg", "a (1).jpg", "x.jpg"), g[0].l.map { it.nombre }.toSet()); assertEquals(600_000, g[0].sobra); assertEquals("se queda la de la cámara", "a.jpg", g[0].buena.nombre); assertEquals(2, g[0].copias.size); assertEquals(setOf("b1", "b2"), g[1].l.map { it.nombre }.toSet())
        assertTrue(seQuedanSin(g, g[0].copias.toSet()).isEmpty()); assertEquals(1, seQuedanSin(g, g[0].l.toSet()).size); assertTrue(repetidos(recorre(tmp.root).todo(), sigue = { false }).isEmpty()) }
    @Test fun laMasAntiguaSiNoHayCamara() { pon("Android/media/w", bytes(20_000, 1), 1_400_000_000_000); pon("Download/n", bytes(20_000, 1), 1_500_000_000_000); pon("X/viejo", bytes(20_000, 1), 1_600_000_000_000); pon("X/nuevo", bytes(20_000, 1), 1_700_000_000_000); assertEquals("viejo", repetidos(recorre(tmp.root).todo()).single().buena.nombre) }
    @Test fun cambio() { val f = pon("a", bytes(20_000, 1)); val n = recorre(tmp.root).todo().single(); assertTrue(igual(n)); f.appendText("x"); assertFalse(igual(n)); f.delete(); assertFalse(igual(n)) }
    @Test fun mapaExacto() { val p = listOf(600L, 300, 60, 30, 10); for ((w, h) in listOf(100f to 60f, 60f to 100f, 100f to 100f)) { val r = reparte(p, w, h); assertEquals(5, r.size); for ((i, x) in r.withIndex()) { assertEquals(p[i] / 1000f * w * h, x.w * x.h, .5f); assertTrue(x.x >= -.01f && x.y >= -.01f && x.x + x.w <= w + .01f && x.y + x.h <= h + .01f) }
        for (i in r.indices) for (j in 0 until i) { val a = r[i]; val b = r[j]; val sx = minOf(a.x + a.w, b.x + b.w) - maxOf(a.x, b.x); val sy = minOf(a.y + a.h, b.y + b.h) - maxOf(a.y, b.y); assertFalse("no se pisan", sx > .01f && sy > .01f) } }; assertTrue(reparte(emptyList(), 10f, 10f).isEmpty()); assertTrue(reparte(listOf(5L), 0f, 10f).isEmpty()) }
    @Test fun ideas() { val r = Nodo(null, "/s", true, 0, 0); val hoy = 1000 * DIA; fun d(p: Nodo, n: String) = Nodo(p, n, true, 0, 0).also { p.hijos += it }
        val dl = d(r, "Download"); val ca = d(d(r, "Pictures"), "Screenshots"); dl.hijos += Nodo(dl, "a.apk", false, 50, hoy); dl.hijos += Nodo(dl, "viejo.pdf", false, 9, hoy - 100 * DIA); dl.hijos += Nodo(dl, "nuevo.pdf", false, 9, hoy - DIA); ca.hijos += Nodo(ca, "c.png", false, 7, hoy - 40 * DIA)
        val i = ideas(r.todo(), hoy).associate { it.titulo.substringBefore(' ') to it.l.map { n -> n.nombre } }; assertEquals(mapOf("Instaladores" to listOf("a.apk"), "Descargas" to listOf("viejo.pdf"), "Capturas" to listOf("c.png")), i) }
    @Test fun colorDeCarpeta() { val r = Nodo(null, "/s", true, 0, 0); r.hijos += Nodo(r, "a.mp4", false, 50, 0); r.hijos += Nodo(r, "a.jpg", false, 5, 0); assertEquals(Tipo.VIDEO, domina(r)); assertEquals(Tipo.FOTO, domina(r.hijos[1])) }
    @Test fun papelera() { val p = Papelera(listOf(tmp.root)); val f = pon("d/a.txt", "uno".toByteArray()); p.tira(f); assertFalse(f.exists()); assertEquals("la papelera no se mide", 0, recorre(tmp.root).cuantos); val t = p.ver().single(); p.restaura(t); assertEquals("uno", f.readText()); p.tira(f); p.borra(p.ver().single()); assertTrue(p.ver().isEmpty()); val g = pon("b", ByteArray(3)); try { p.borra(Tirado(g, "", 0, 3)); fail() } catch (_: IOException) {}; assertTrue(g.exists()) }
}
