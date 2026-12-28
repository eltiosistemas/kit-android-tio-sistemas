package com.tiosistemas.monitorsistema

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PruebasUtil {
    @Test fun buscadorExigeTodasYExcluye() {
        assertTrue(Filtro("chrome google").pasa("Google Chrome 443"))
        assertFalse(Filtro("chrome -443").pasa("Google Chrome 443"))
        assertTrue(Filtro("  - ").pasa("lo que sea"))
    }

    @Test fun formatos() {
        assertEquals("512 B", bytes(512L))
        assertEquals("1.5 KB", bytes(1536L))
        assertEquals("2 h 5 min", duracion(125 * 60000L))
        assertEquals(200.0 * 1024, topeRedondo(150.0 * 1024), 0.01)
        assertEquals("CRÍTICO", nivelTexto(90.0, 75.0, 90.0))
    }

    @Test fun tiempoDeUso() {
        val ev = listOf(
            EventoUso("a", "1", false, 100),   // abierta desde antes: 0..100
            EventoUso("b", "1", true, 100),
            EventoUso("b", "1", false, 300),   // pausa: 200
            EventoUso("b", "1", false, 310),   // el «stop» posterior no suma
            EventoUso("a", "1", true, 400),    // sigue abierta: 400..1000
        )
        assertEquals(mapOf("a" to 700L, "b" to 200L), tiempoEnUso(ev, 0, 1000))
    }

    @Test fun tiempoConPantallasRepetidasYApagado() {
        val ev = listOf(
            EventoUso("s", "P", true, 0),
            EventoUso("s", "P", false, 100),
            EventoUso("s", "P", true, 100),    // otra pantalla igual de la misma app
            EventoUso("", "", false, 300),     // se apaga la pantalla
            EventoUso("s", "P", false, 350),
            EventoUso("t", "Q", true, 400),    // sin pausa: la cierra la siguiente
            EventoUso("s", "P", true, 450),
        )
        assertEquals(mapOf("s" to 350L, "t" to 50L), tiempoEnUso(ev, 0, 500))
    }

    @Test fun velocidadesQueCabenEnLaBarra() {
        assertEquals("0 B/s", velocidadCorta(0.0))
        assertEquals("158 KB/s", velocidadCorta(158.2 * 1024))
        assertEquals("1.0 KB/s", velocidadCorta(1000.0))
        assertEquals("1.0 MB/s", velocidadCorta(1023.0 * 1024))
        assertEquals("12.3 MB/s", velocidadCorta(12.3 * 1024 * 1024))
    }

    @Test fun reglasDeAmenazas() {
        val tienda = DatosApp("com.banco", "Banco", true, "com.android.vending")
        assertTrue(evaluarApp(tienda).isEmpty())
        val falsa = DatosApp("com.x.y", "Play Protect", false, null, accesibilidad = true)
        assertEquals(2, evaluarApp(falsa).count { it.nivel == ALTO })
        // Google Play instalado como app normal (GrapheneOS): la firma manda
        val gms = DatosApp("com.google.android.gms", "Servicios de Google Play", false, "otra", sinIcono = true, firmaGoogle = true)
        assertTrue(evaluarApp(gms).isEmpty())
        val imitada = DatosApp("com.google.android.gms", "Servicios de Google Play", false, "otra")
        assertTrue(evaluarApp(imitada).any { it.nivel == ALTO })
        val normal = DatosApp("com.termux", "Termux", false, null)
        assertEquals(listOf(BAJO), evaluarApp(normal).map { it.nivel })
    }
}
