package com.tiosistemas.metadatos

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipInputStream

class Pruebas {
    private fun crudo(n: String) = javaClass.classLoader!!.getResourceAsStream(n)!!.readBytes()
    private fun ve(b: ByteArray) = lee(Memoria(b))
    private fun Ficha.d(n: String) = datos.firstOrNull { it.nombre == n }?.valor
    private fun lava(n: String): ByteArray { val b = ByteArrayOutputStream(); limpia(Memoria(crudo(n)), b); return b.toByteArray().also { File("build/limpias").apply { mkdirs() }.resolve(n).writeBytes(it) } }
    private operator fun ByteArray.contains(t: String) = String(this, Charsets.ISO_8859_1).contains(t)
    private fun nadie(n: String): ByteArray { val b = lava(n); assertEquals("$n: ${ve(b).delatan.map { it.nombre + "=" + it.valor }}", 0, ve(b).delatan.size); assertFalse(ve(b).hayLugar); for (x in listOf("Ana", "SERIE99", "Marca", "SECRETO", "ESCONDIDO", "Lima", "Editor X", "Fabrica", "ACME", "Luis", "Compresor", "NombreGestor")) assertFalse("$n aún lleva $x", x in b); return b }

    @Test fun exif() { val r = ve(crudo("foto.jpg")); assertEquals("Marca", r.d("Make")); assertEquals("Modelo 6", r.d("Model")); assertEquals("Ana Ñu", r.d("Artist")); assertEquals("1/125 s", r.d("ExposureTime")); assertEquals("f/1.8", r.d("FNumber")); assertEquals("Girada 90°", r.d("Orientation")); assertEquals("SERIE99", r.d("SerialNumber")); assertEquals("hola", r.d("UserComment")); assertEquals("154.5 m", r.d("GPSAltitude"))
        assertEquals(-12.51, r.lat, 1e-6); assertEquals(-77.03, r.lon, 1e-6); assertEquals("-12.510000, -77.030000", r.d("Coordenadas")); assertEquals("64 x 48", r.d("Tamaño")); assertEquals(6, r.giro) }
    @Test fun jpegOtros() { val r = ve(crudo("foto.jpg")); assertEquals("Editor X", r.d("xmp:CreatorTool")); assertEquals("Ana, Luis", r.d("dc:creator")); assertEquals("nota secreta", r.d("Comment")); assertEquals("Lima", r.d("City")); assertEquals("Lima", r.d("photoshop:City")); assertTrue("vídeo" in r.d("Detrás de la foto")!!); assertEquals(setOf(Delata.LUGAR, Delata.APARATO, Delata.PERSONA, Delata.FECHA, Delata.PROGRAMA, Delata.OCULTO), r.delatan.map { it.delata }.toSet()) }
    @Test fun rapidoVeLoMismoMenosLoEscondido() { val a = lee(Memoria(crudo("foto.jpg")), true); assertTrue(a.hayLugar); assertEquals("Marca", a.d("Make")); assertNull(a.d("Detrás de la foto")) }
    @Test fun jpegLimpio() { val r = ve(nadie("foto.jpg")); assertEquals("conserva el giro", 6, r.giro); assertEquals("64 x 48", r.d("Tamaño")) }
    @Test fun png() { val r = ve(crudo("imagen.png")); assertEquals("Ana", r.d("Author")); assertEquals("un gato", r.d("parameters")); assertEquals("ñandú", r.d("Comment")); assertTrue(r.hayLugar); assertTrue(r.datos.any { it.delata == Delata.IA }); assertEquals(6, ve(nadie("imagen.png")).giro) }
    @Test fun webp() { val r = ve(crudo("imagen.webp")); assertEquals("Marca", r.d("Make")); assertTrue(r.hayLugar); assertEquals("Editor X", r.d("xmp:CreatorTool")); assertEquals(6, ve(nadie("imagen.webp")).giro) }
    @Test fun avif() { val r = ve(crudo("imagen.avif")); assertEquals("Imagen AVIF", r.tipo); assertEquals("Modelo 6", r.d("Model")); assertTrue(r.hayLugar); assertEquals("Editor X", r.d("xmp:CreatorTool")); assertEquals(crudo("imagen.avif").size, nadie("imagen.avif").size) }
    @Test fun gif() { assertEquals("hecho por Ana", ve(crudo("dibujo.gif")).d("Comment")); assertTrue("NETSCAPE" in nadie("dibujo.gif")) }
    @Test fun video() { for (n in listOf("video.mp4", "video2.mp4")) { val r = ve(crudo(n)); assertEquals(-12.0464, r.lat, 1e-6); assertEquals(-77.0428, r.lon, 1e-6); assertEquals("Fabrica", r.d("com.android.manufacturer")); assertEquals("2025:12:31 04:26:40 UTC".length, r.d("CreateDate")!!.length); assertEquals("0.3 s", r.d("Duración")); assertEquals("90°", r.d("Giro")); assertEquals("10", r.d("Imágenes por segundo")); assertTrue(r.datos.any { it.delata == Delata.OCULTO })
        val b = nadie(n); assertEquals("mismo tamaño: nada se mueve", crudo(n).size, b.size); assertTrue("VIDEOBYTESVIDEOBYTESVIDEOBYTES" in b); assertEquals("90°", ve(b).d("Giro")); assertEquals("0.3 s", ve(b).d("Duración")) } }
    @Test fun mp3() { val r = ve(crudo("audio.mp3")); assertEquals("Cancion", r.d("Title")); assertEquals("Ana", r.d("Artist")); assertEquals(124, nadie("audio.mp3").size) }
    @Test fun office() { val r = ve(crudo("papel.docx")); assertEquals("Ana Pérez", r.d("dc:creator")); assertEquals("ACME", r.d("Company")); val b = nadie("papel.docx"); val m = HashMap<String, ByteArray>(); ZipInputStream(b.inputStream()).use { z -> while (true) { val e = z.nextEntry ?: break; m[e.name] = z.readBytes() } }; assertEquals("<w:t>Hola</w:t>", String(m["word/document.xml"]!!)); assertEquals(0, ve(m["word/media/image1.jpeg"]!!).delatan.size) }
    @Test fun pdf() { val r = ve(crudo("hoja.pdf")); assertEquals("Ana (jefa)", r.d("Author")); assertEquals("P", r.d("Producer")); assertEquals("1", r.d("Páginas")); try { lava("hoja.pdf"); fail() } catch (_: NoSePuede) {} }
    @Test fun limpiarDosVecesDaIgual() { for (n in listOf("foto.jpg", "imagen.png", "imagen.webp", "imagen.avif", "dibujo.gif", "video.mp4", "audio.mp3")) { val a = lava(n); val b = ByteArrayOutputStream(); limpia(Memoria(a), b); assertArrayEquals(n, a, b.toByteArray()) } }
    /** Archivos cortados o con basura: nunca debe colgarse ni reventar con un error que no sea de lectura. */
    @Test fun rotos() { val azar = java.util.Random(7); for (n in listOf("foto.jpg", "imagen.png", "imagen.webp", "imagen.avif", "dibujo.gif", "video.mp4", "audio.mp3", "hoja.pdf")) { val o = crudo(n); for (k in 0 until 400) { val b = if (k % 2 == 0) o.copyOf(azar.nextInt(o.size)) else o.copyOf().also { x -> repeat(1 + azar.nextInt(12)) { x[azar.nextInt(minOf(x.size, 1500))] = azar.nextInt().toByte() } }
        try { ve(b) } catch (e: Exception) { throw AssertionError("$n $k al leer", e) }; try { limpia(Memoria(b), ByteArrayOutputStream()) } catch (_: IOException) {} catch (e: Exception) { throw AssertionError("$n $k al limpiar", e) } } } }
    @Test fun textos() { assertEquals("1,5 MB", peso(1_500_000)); assertEquals("0.1235", num(0.12345678)); assertEquals("3", num(3.0)); assertTrue("[GPS]" in ve(crudo("foto.jpg")).texto("a.jpg")) }
}
