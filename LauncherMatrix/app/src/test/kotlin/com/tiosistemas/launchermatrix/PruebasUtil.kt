package com.tiosistemas.launchermatrix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PruebasUtil {
    @Test fun calculadora() {
        assertEquals(8.0, calcular("2+2*3")!!, 0.0)
        assertEquals(12.0, calcular("(2 + 2) x 3")!!, 0.0)
        assertEquals(-4.0, calcular("-2^2")!!, 0.0)
        assertEquals(512.0, calcular("2^3^2")!!, 0.0)
        assertEquals(0.25, calcular("2^-2")!!, 0.0)
        assertEquals(3.5, calcular("7/2")!!, 0.0)
        for (mal in listOf("", "2+", "(2", "2)", "1/0", "1..2", "abc")) assertNull(mal, calcular(mal))
        assertEquals("8", numero(8.0)); assertEquals("0.1", numero(0.1)); assertEquals("100", numero(100.0))
    }

    @Test fun busquedaDeApps() {
        val l = listOf("Mensajes", "Telegram", "Cámara", "YT Studio", "Google Play Store")
        fun primera(b: String) = buscar(l, b) { it }.firstOrNull()?.first
        assertEquals("Cámara", primera("camara"))
        assertEquals("Telegram", primera("TELE"))
        assertEquals("YT Studio", primera("stud"))
        assertEquals("Telegram", primera("tlg"))
        assertNull(primera("zzz"))
        assertEquals(0, encaje("Cámara", "cámara"))
    }

    @Test fun usosDockYAlias() {
        var u = emptyMap<String, Double>()
        repeat(3) { u = sumarUso(u, "a") }
        u = sumarUso(u, "b")
        assertTrue(u["a"]!! > u["b"]!!)
        repeat(250) { u = sumarUso(u, "b") }
        assertTrue("a" !in u)
        assertEquals("Teléfono", buscar(listOf("Telegram", "Teléfono"), "tel", { if (it == "Teléfono") 1.0 else 0.0 }) { it }.first().first)
        val l = listOf("a", "b", "c")
        assertEquals(listOf("b", "a", "c"), mover(l, "b", -1)); assertEquals(l, mover(l, "a", -1))
        assertEquals(l, mover(l, "c", 1)); assertEquals(l, mover(l, "z", 1))
        val al = mapOf("t" to "telegram", "telegram" to "t", "g" to "buscar gatos")
        assertEquals("telegram", expandir(" T ", al)); assertEquals("buscar gatos negros", expandir("g negros", al)); assertEquals("x y", expandir("x y", al))
        assertEquals(al, aMapa(aTexto(al))); assertEquals(emptyMap<String, String>(), aMapa(null))
    }

    @Test fun medidoresYTextos() {
        assertEquals("██████░░░░░░", medidor(50.0))
        assertEquals("░░░░", medidor(-5.0, 4)); assertEquals("████", medidor(140.0, 4))
        assertEquals("hola", descifrando("hola", 1.0) { 0 })
        assertEquals("ho00 0", descifrando("hola x", 0.34) { 0 })
        assertEquals(Tema.AMBAR, Tema.de("Ámbar")); assertNull(Tema.de("gris"))
        assertTrue(Tema.entries.last().siguiente() == Tema.entries.first())
    }
}
