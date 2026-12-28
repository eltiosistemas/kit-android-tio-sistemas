package com.tiosistemas.compresor

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.StandardOpenOption

class Pruebas {
    private val min = 60_000_000L
    /** 4K a 30, 60 segundos, unos 48 Mb/s, como los de un Pixel. */
    private val pixel = Video(3840, 2160, 90, 30.0, min, 360_000_000, 192_000)

    @Test fun lasMedidas() { assertEquals(1920 to 1080, medidas(3840, 2160, 1080)); assertEquals(720 to 1280, medidas(1080, 1920, 720)); assertEquals("nunca agranda", 640 to 360, medidas(640, 360, 1080)); val (w, h) = medidas(1081, 1921, 720); assertTrue(w % 2 == 0 && h % 2 == 0) }
    @Test fun cadaModoPesaMenos() { val l = listOf(Modo.CALIDAD, Modo.EQUILIBRIO, Modo.ENVIAR, Modo.MINIMO).map { plan(pixel, it)!!.pesa(pixel.us) }; assertEquals(l.sortedDescending(), l); assertTrue("$l", l.all { it < pixel.tam * .5 }); assertEquals(3840, plan(pixel, Modo.CALIDAD)!!.ancho); assertTrue(plan(pixel, Modo.CALIDAD)!!.hevc); assertFalse("para enviar, H.264, que lo abre cualquiera", plan(pixel, Modo.ENVIAR)!!.hevc) }
    @Test fun ordenados() { for (v in listOf(pixel, Video(1920, 1080, 0, 30.0, min, 150_000_000, 128_000), Video(1080, 1920, 0, 60.0, min, 250_000_000, 128_000))) { val l = Modo.entries.filter { it != Modo.TOPE }.map { plan(v, it)!!.pesa(v.us) }; assertEquals("de más a menos peso", l.sortedDescending(), l) } }
    @Test fun yaComprimido() { val wa = Video(848, 478, 0, 30.0, min, 9_000_000, 64_000); assertNull(plan(wa, Modo.CALIDAD)); assertNull(plan(wa, Modo.EQUILIBRIO)); assertNull(plan(Video(0, 0, 0, 30.0, 0, 5, 0), Modo.ENVIAR)) }
    @Test fun elTope() { for (mb in listOf(10, 16, 25, 50, 100)) { val p = plan(pixel, Modo.TOPE, mb)!!; assertTrue("$mb", p.pesa(pixel.us) <= mb * 1_000_000L) }; assertTrue(plan(pixel, Modo.TOPE, 10)!!.alto < plan(pixel, Modo.TOPE, 100)!!.alto); assertNull("ya pesa menos", plan(pixel, Modo.TOPE, 500)); assertNull("una hora en 10 MB no cabe", plan(Video(1920, 1080, 0, 30.0, 60 * min, 3_000_000_000, 128_000), Modo.TOPE, 10)); assertTrue(plan(pixel, Modo.TOPE, 10, false)!!.bits > plan(pixel, Modo.TOPE, 10)!!.bits) }
    @Test fun deSesentaATreinta() { val v = Video(1920, 1080, 0, 60.0, min, 200_000_000, 0); assertEquals(30.0, plan(v, Modo.ENVIAR)!!.fps, 0.0); assertEquals(60.0, plan(v, Modo.EQUILIBRIO)!!.fps, 0.0); val r = Ritmo(30.0, 60.0); assertEquals(300, (0 until 600).count { r.entra(it * 1_000_000L / 60) }); val s = Ritmo(30.0, 30.0); assertEquals(300, (0 until 300).count { s.entra(it * 1_000_000L / 30) }); val j = Ritmo(30.0, 120.0); assertEquals(150, (0 until 600).count { j.entra(it * 1_000_000L / 120) }); val casi = Ritmo(29.97, 30.0); assertTrue((0 until 90).all { casi.entra(it * 33_333L) }) }
    @Test fun laFecha() { val f = File.createTempFile("video", ".mp4"); f.writeBytes(File(javaClass.classLoader!!.getResource("video.mp4")!!.toURI()).readBytes()); val antes = f.length(); val ms = 1_790_000_000_000L
        Files.newByteChannel(f.toPath(), StandardOpenOption.READ, StandardOpenOption.WRITE).use { assertTrue(ponFecha(it, ms) >= 1) }; assertEquals(antes, f.length()); val b = f.readBytes(); val i = (0 until b.size - 4).first { String(b, it, 4, Charsets.ISO_8859_1) == "mvhd" }; val v1 = b[i + 4].toInt() == 1; val bb = ByteBuffer.wrap(b); assertEquals(ms / 1000 + 2_082_844_800, if (v1) bb.getLong(i + 8) else bb.getInt(i + 8).toLong() and 0xFFFFFFFFL)
        val r = File.createTempFile("raro", ".mp4"); r.writeBytes(ByteArray(300) { 7 }); Files.newByteChannel(r.toPath(), StandardOpenOption.READ, StandardOpenOption.WRITE).use { assertEquals(0, ponFecha(it, ms)) }; assertTrue(r.readBytes().all { it.toInt() == 7 }) }
    @Test fun textos() { assertEquals("PXL_1.TS-comprimido.mp4", nombreNuevo("PXL_1.TS.mp4", "mp4")); assertEquals("foto-comprimido.jpg", nombreNuevo("foto", "jpg")); assertEquals("1:05", rato(65_000_000)); assertEquals("1:01:05", rato(3_665_000_000)); assertEquals(75, ahorro(400, 100)); assertEquals(0, ahorro(100, 200)); assertEquals("1,2 GB", peso(1_200_000_000)) }
}
