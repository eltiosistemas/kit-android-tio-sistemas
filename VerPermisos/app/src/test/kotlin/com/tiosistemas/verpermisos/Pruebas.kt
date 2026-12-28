package com.tiosistemas.verpermisos

import org.junit.Assert.*
import org.junit.Test

class Pruebas {
    private fun e(vararg p: Pair<String, Boolean>, movil: Int = 36, sdk: Int = 36, frena: Set<String> = emptySet()) = estados(p.associate { "android.permission.${it.first}" to it.second }, movil, sdk, frena.map { "android.permission.$it" }.toSet())
    private fun app(vararg c: Pair<Cosa, Estado>, nombre: String = "X", juego: Boolean = false, fabrica: Boolean = false, tienda: String? = "com.android.vending", sdk: Int = 36, instalada: Long = 0, icono: Boolean = true) = App("p.$nombre", nombre, fabrica, mapOf(*c), tienda, instalada, sdk, icono, juego)
    private val on = Estado.ENCENDIDO

    @Test fun ubicacion() {
        assertEquals(Estado.AL_USAR, e("ACCESS_FINE_LOCATION" to true, "ACCESS_COARSE_LOCATION" to true, "ACCESS_BACKGROUND_LOCATION" to false)[Cosa.UBICACION])
        assertEquals(Estado.SIEMPRE, e("ACCESS_FINE_LOCATION" to true, "ACCESS_BACKGROUND_LOCATION" to true)[Cosa.UBICACION])
        assertEquals(Estado.APROX, e("ACCESS_FINE_LOCATION" to false, "ACCESS_COARSE_LOCATION" to true)[Cosa.UBICACION])
        assertEquals(Estado.NO, e("ACCESS_FINE_LOCATION" to false)[Cosa.UBICACION])
        assertEquals(Estado.NO, e("ACCESS_FINE_LOCATION" to false, "ACCESS_BACKGROUND_LOCATION" to true)[Cosa.UBICACION])
        assertEquals(Estado.SIEMPRE, e("ACCESS_FINE_LOCATION" to true, movil = 28)[Cosa.UBICACION])
    }
    @Test fun camaraYMicro() {
        assertEquals(Estado.AL_USAR, e("CAMERA" to true)[Cosa.CAMARA]); assertEquals(Estado.SIEMPRE, e("CAMERA" to true, "BACKGROUND_CAMERA" to true)[Cosa.CAMARA])
        assertEquals(Estado.SIEMPRE, e("RECORD_AUDIO" to true, movil = 28)[Cosa.MICROFONO]); assertEquals(Estado.NO, e("RECORD_AUDIO" to false)[Cosa.MICROFONO])
    }
    @Test fun fotos() {
        assertEquals(Estado.PARTE, e("READ_MEDIA_IMAGES" to false, "READ_MEDIA_VISUAL_USER_SELECTED" to true)[Cosa.FOTOS])
        assertEquals(on, e("READ_MEDIA_IMAGES" to true, "READ_MEDIA_VISUAL_USER_SELECTED" to true)[Cosa.FOTOS])
        assertNull("no vale para apps modernas", e("READ_EXTERNAL_STORAGE" to true)[Cosa.FOTOS]); assertEquals(on, e("READ_EXTERNAL_STORAGE" to true, sdk = 28)[Cosa.FOTOS]); assertEquals(on, e("READ_EXTERNAL_STORAGE" to true, movil = 30)[Cosa.FOTOS])
    }
    @Test fun saludYSinPermisos() { assertEquals(on, e("health.READ_HEART_RATE" to true)[Cosa.SALUD]); assertEquals(Estado.NO, e("health.READ_SLEEP" to false)[Cosa.SALUD]); assertTrue(e("VIBRATE" to true).isEmpty()) }
    @Test fun frenadoCuentaComoApagado() = assertEquals(Estado.NO, e("READ_CONTACTS" to true, sdk = 22, frena = setOf("READ_CONTACTS"))[Cosa.CONTACTOS])

    @Test fun grados() {
        assertEquals(3, app(Cosa.UBICACION to Estado.SIEMPRE).grado); assertEquals(2, app(Cosa.UBICACION to Estado.AL_USAR).grado); assertEquals(1, app(Cosa.UBICACION to Estado.APROX).grado)
        assertEquals(0, app(Cosa.SMS to Estado.NO, Cosa.INTERNET to on).grado); assertEquals(0, app().grado); assertEquals(3, app(Cosa.ACCESIBILIDAD to on).grado)
    }
    @Test fun ordenPorPeligro() = assertEquals(listOf("Roja", "Dos", "Una", "Alfa", "Beta"), orden(listOf(app(nombre = "Beta"), app(Cosa.CAMARA to Estado.AL_USAR, nombre = "Una"), app(nombre = "Alfa"), app(Cosa.SMS to on, nombre = "Roja"), app(Cosa.CAMARA to on, Cosa.CONTACTOS to on, nombre = "Dos"))).map { it.nombre })

    @Test fun avisosNormales() { assertTrue(avisos(app(Cosa.CAMARA to Estado.AL_USAR, Cosa.MICROFONO to Estado.AL_USAR, Cosa.INTERNET to on)).isEmpty()); assertTrue(avisos(app(Cosa.ACCESIBILIDAD to on, fabrica = true)).isEmpty()) }
    @Test fun avisosSerios() {
        assertTrue(avisos(app(Cosa.SMS to on, Cosa.INTERNET to on)).any { "códigos del banco" in it }); assertFalse(avisos(app(Cosa.SMS to on, Cosa.INTERNET to Estado.NO)).any { "banco" in it })
        assertTrue(avisos(app(Cosa.ACCESIBILIDAD to on, Cosa.ENCIMA to on)).any { "pareja" in it }); assertTrue(avisos(app(Cosa.UBICACION to Estado.SIEMPRE)).any { "cerrada" in it })
        assertTrue(avisos(app(Cosa.SMS to on, tienda = null)).any { "tienda" in it }); assertFalse(avisos(app(Cosa.CAMARA to on, tienda = null)).any { "tienda" in it })
        assertTrue(avisos(app(Cosa.CONTACTOS to on, sdk = 22)).any { "antigua" in it })
    }
    @Test fun raros() {
        assertTrue(avisos(app(Cosa.CONTACTOS to on, juego = true)).any { "un juego: contactos" in it }); assertTrue(avisos(app(Cosa.UBICACION to Estado.AL_USAR, nombre = "Calculadora Pro")).any { "sencilla" in it })
        assertTrue("la linterna usa la cámara para el flash", avisos(app(Cosa.CAMARA to on, nombre = "Linterna LED")).isEmpty()); assertTrue(avisos(app(Cosa.CAMARA to on, nombre = "Reglamento")).isEmpty())
    }
    @Test fun olvidadas() {
        val hoy = 1000 * DIA; val a = app(nombre = "vieja", instalada = 100 * DIA).apply { usada = 900 * DIA }; val b = app(nombre = "nunca", instalada = 200 * DIA); val c = app(nombre = "nueva", instalada = 995 * DIA); val d = app(nombre = "usada").apply { usada = 999 * DIA }; val f = app(nombre = "fab", fabrica = true)
        assertEquals(listOf(b, a), sinUsar(listOf(a, b, c, d, f), hoy, 30)); assertEquals(listOf(b), sinUsar(listOf(a, b, c, d, f), hoy, 180))
    }
    @Test fun porDetras() { assertTrue(app(icono = false).porDetras); assertTrue(app(Cosa.TECLADO to on).porDetras); assertFalse(app(Cosa.TECLADO to Estado.NO).porDetras) }
    @Test fun buscar() { val l = listOf(app(nombre = "WhatsApp"), app(nombre = "TikTok")); assertEquals("WhatsApp", busca(l, " whats ").single().nombre); assertEquals(2, busca(l, "").size) }
    @Test fun textos() {
        assertEquals("1,5 GB", tamano(1_500_000_000)); assertEquals("13 MB", tamano(12_600_000)); assertEquals("hoy", hace(5, 10)); assertEquals("hace 1 día", hace(0, DIA)); assertEquals("hace 2 meses", hace(0, 65 * DIA)); assertEquals("hace 2 años", hace(0, 800 * DIA))
        assertEquals("1 app", cuantas(1, "app")); assertEquals("Google Play", tienda("com.android.vending")); assertEquals("un archivo APK o desde el PC", tienda(null)); assertEquals("otra.cosa", tienda("otra.cosa"))
    }
    @Test fun informeEntero() { val t = informe(listOf(app(Cosa.SMS to on, nombre = "Mala"), app(nombre = "Fab", fabrica = true)), "hoy"); assertTrue("!!! Mala" in t); assertTrue("SMS: encendido" in t); assertTrue("1 app tuya y 1 de fábrica" in t); assertFalse("Fab (" in t) }
    @Test fun permisosSinRepetir() { val l = Cosa.entries.flatMap { it.permisos }; assertEquals(l.size, l.toSet().size) }
}
