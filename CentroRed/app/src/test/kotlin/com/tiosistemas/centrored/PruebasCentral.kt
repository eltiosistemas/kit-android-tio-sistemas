package com.tiosistemas.centrored

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class PruebasCentral {
    private fun carpeta(): File = Files.createTempDirectory("centro").toFile().also { it.deleteOnExit() }
    private fun Central.titulos() = alertas().map { "${it.nivel} ${it.titulo}" }

    @Test fun equiposNuevos() {
        val d = carpeta(); val c = Central(d)
        c.redActual("r/24", "192.168.1.1", listOf("1.1.1.1"))
        c.barrido("r/24", listOf(Hallado("192.168.1.9", "Este teléfono")), "192.168.1.1", "192.168.1.9")
        assertTrue(c.alertas().isEmpty())
        val base = listOf(Hallado("192.168.1.1"), Hallado("192.168.1.5", "tele"), Hallado("192.168.1.9", "Este teléfono"))
        c.barrido("r/24", base, "192.168.1.1", "192.168.1.9")
        assertEquals(1, c.alertas().size); assertEquals(INFO, c.alertas()[0].nivel)
        // La tele cambia de IP: no es nueva. Uno sin nombre en una IP libre: sí
        c.barrido("r/24", listOf(base[0], Hallado("192.168.1.6", "tele"), Hallado("192.168.1.77"), base[2]), "192.168.1.1", "192.168.1.9")
        assertEquals(listOf("192.168.1.77"), c.equipos.values.filter { it.nuevo }.map { it.ip })
        // Un día la tele no da su nombre: tampoco es nueva, ni al reabrir la app
        val c2 = Central(d); c2.redActual("r/24", "192.168.1.1", listOf("1.1.1.1"))
        c2.barrido("r/24", listOf(Hallado("192.168.1.6"), Hallado("192.168.1.77", "ahora-si")), "192.168.1.1", "192.168.1.9")
        assertTrue(c2.equipos.values.none { it.nuevo })
        // Un intruso con nombre propio en una IP ya vista sí es nuevo
        val c3 = Central(d); c3.redActual("r/24", "192.168.1.1", listOf("1.1.1.1"))
        c3.barrido("r/24", listOf(Hallado("192.168.1.6", "intruso")), "192.168.1.1", "192.168.1.9")
        assertTrue(c3.equipos["192.168.1.6"]!!.nuevo)
        // DNS cambiados y desaparecidos
        c3.redActual("r/24", "192.168.1.1", listOf("6.6.6.6"))
        assertTrue(c3.titulos().any { it == "2 Cambiaron los DNS de tu red" })
        repeat(2) { c3.barrido("r/24", emptyList(), "192.168.1.1", "192.168.1.9") }
        assertFalse(c3.equipos["192.168.1.6"]!!.enLinea)
    }

    @Test fun alertasSeAgrupanSeIgnoranYSeGuardan() {
        val d = carpeta(); val c = Central(d); var avisos = 0
        c.alAvisar = { avisos++ }
        repeat(3) { c.avisar(BAJA, "Prueba", "hola", "uno\ndos\tx", "k:1", "9.9.9.9") }
        assertEquals(1, avisos); assertEquals(3, c.alertas()[0].veces)
        c.ignorar("ip:9.9.9.9"); c.avisar(ALTA, "Prueba", "no", "", "k:2", "9.9.9.9")
        c.ignorar("tipo:z"); c.avisar(ALTA, "Prueba", "no", "", "z:2")
        assertEquals(1, avisos)
        val e = Central(d)
        assertEquals("uno\ndos x", e.alertas().single().detalle); assertEquals(2, e.ignorados().size)
    }

    @Test fun escaneoYPuertos() {
        val c = Central(carpeta()); val t = 1_000_000L
        for ((i, p) in listOf(1433, 2323).withIndex()) c.toque("192.168.1.50", p, true, t + i)
        assertEquals(1, c.alertas().size); assertEquals(BAJA, c.alertas()[0].nivel)
        c.toque("192.168.1.50", 3389, true, t + 10)
        assertTrue(c.titulos().any { it.startsWith("3 ¡Te están escaneando") })
        // Tocar cuatro puertos repartidos en horas no es un escaneo
        for (i in 0..5) c.toque("192.168.1.60", 1000 + i, true, t + i * 1_800_000L)
        assertEquals(1, c.alertas().count { it.nivel == ALTA })
        // Un escaneo lento (un puerto cada 40 s) sí; y repetirlo al cabo de un minuto vuelve a avisar
        var avisos = 0; c.alAvisar = { if (it.nivel == ALTA) avisos++ }
        for (i in 0..2) c.toque("192.168.1.70", 2000 + i, true, t + i * 40_000L)
        assertEquals(1, avisos)
        for (i in 0..9) c.toque("192.168.1.70", 2000 + i, true, t + 180_000 + i)
        assertEquals(2, avisos)

        c.puertosVistos(mapOf(8022 to true), emptyMap(), emptySet())
        val n = c.alertas().size
        c.puertosVistos(mapOf(8022 to true, 4444 to true, 40000 to false, 8080 to true), mapOf(4444 to "Mala"), setOf(8080))
        assertEquals(n + 2, c.alertas().size)
        assertTrue(c.titulos().contains("3 Mala abrió el puerto TCP 4444  ¡PUERTO DE TROYANO!"))
        assertEquals("CentroRed (puerto trampa)", c.puertos!!.first { it.num == 8080 }.app)
        c.puertosVistos(emptyMap(), emptyMap(), emptySet())
        assertTrue(c.titulos().contains("0 Se cerró el puerto TCP 8022"))
    }

    @Test fun traficoAltoYSalidaSospechosa() {
        val c = Central(carpeta())
        val f = Flujo(4, TCP, byteArrayOf(10, 0, 0, 1), 5000, byteArrayOf(8, 8, 8, 8), 4444).also { it.app = "Rara" }
        c.flujoNuevo(f, "com.rara")
        assertTrue(c.titulos().single().startsWith("3 Rara se conecta a 8.8.8.8 puerto 4444"))
        repeat(4) { c.trafico(f, false, 9 * 1024 * 1024); c.segundo() }
        assertTrue(c.titulos().any { it.startsWith("2 Tráfico muy alto") })
        assertEquals(36L * 1024 * 1024, c.pares["8.8.8.8"]!!.sale); assertEquals(1, c.pares["8.8.8.8"]!!.activas)
        f.cerrado = true; c.flujoCerrado(f); c.segundo(ya = System.currentTimeMillis() + 61_000)
        assertTrue(c.flujos.isEmpty())
    }

    @Test fun apps() {
        assertTrue(evaluarApp(DatosApp("com.x", "X", true)).isEmpty())
        assertEquals(ALTA, evaluarApp(DatosApp("com.x", "Ajustes", false))[0].first)
        assertEquals(ALTA, evaluarApp(DatosApp("com.x", "X", false, accesibilidad = true))[0].first)
        assertEquals(BAJA, evaluarApp(DatosApp("com.x", "X", false)).single().first)
    }

    @Test fun nombresDeLaRed() {
        // NetBIOS: un nombre de grupo, el del equipo y la MAC al final
        val r = ByteArray(57 + 36 + 6); r[56] = 2
        "GRUPO          ".toByteArray().copyInto(r, 57); p16(r, 57 + 16, 0x8400)
        "MIPC           ".toByteArray().copyInto(r, 75); p16(r, 75 + 16, 0x0400)
        byteArrayOf(0xB8.toByte(), 0x27, 0xEB.toByte(), 1, 2, 3).copyInto(r, 93)
        val h = Hallado("192.168.1.3"); leerNetbios(r, h)
        assertEquals("MIPC", h.nombre); assertEquals("B8:27:EB:01:02:03", h.mac); assertEquals("Raspberry Pi", h.marca)
        for (n in 0..r.size) leerNetbios(r.copyOf(n), Hallado("x"))
        assertTrue(esLan(byteArrayOf(172.toByte(), 20, 0, 1))); assertFalse(esLan(byteArrayOf(172.toByte(), 32, 0, 1)))
        assertEquals("192.168.1.1", ip4(nIp4("192.168.1.1")!!))
    }
}
