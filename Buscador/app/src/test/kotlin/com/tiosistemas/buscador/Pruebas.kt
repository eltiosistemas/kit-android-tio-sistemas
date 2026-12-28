package com.tiosistemas.buscador

import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Calendar
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class Pruebas {
    @get:Rule val tmp = TemporaryFolder()
    private val hoy = Calendar.getInstance().apply { set(2026, 11, 27, 15, 0, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis; private val dia = 86_400_000L
    private lateinit var l: List<Nodo>
    @Before fun prepara() { val r = Nodo(null, "/storage/emulated/0", true, 0, 0); fun d(p: Nodo, n: String) = Nodo(p, n, true, 0, hoy).also { p.hijos += it }
        fun f(p: Nodo, n: String, t: Long, dias: Int) { p.hijos += Nodo(p, n, false, t, hoy - dias * dia) }
        val w = d(r, "WhatsApp"); f(w, "VID-1.mp4", 30_000_000, 0); f(w, "IMG_001.JPG", 2_000_000, 1); f(w, "Canción de mamá.mp3", 5_000_000, 40); val x = d(r, "Download"); f(x, "Factura 2026 copia.pdf", 90_000, 3); f(x, "factura-luz.pdf", 100_000, 400); f(x, "foto1.png", 500, 0); f(x, "app.apk", 200_000_000, 10); l = r.todo() }
    private fun b(q: String) = Consulta(q, hoy).also { assertEquals(q, "", it.error) }.let { c -> l.filter { c.va(it) }.map { it.nombre }.toSet() }

    @Test fun palabras() { assertEquals(setOf("Factura 2026 copia.pdf"), b("2026 FACTURA")); assertEquals(setOf("factura-luz.pdf"), b("factura !copia")); assertEquals(setOf("Factura 2026 copia.pdf"), b("\"2026 copia\"")); assertEquals(emptySet<String>(), b("\"copia 2026\"")); assertEquals(l.size, b("").size) }
    @Test fun tildes() { assertEquals(setOf("Canción de mamá.mp3"), b("cancion mama")); assertEquals(setOf("Canción de mamá.mp3"), b("CANCIÓN")); assertEquals("cancion", llano("Cancio\u0301n")); assertEquals("nandu", llano("Ñandú")) }
    @Test fun comodines() { assertEquals(setOf("Factura 2026 copia.pdf", "factura-luz.pdf"), b("*.pdf")); assertEquals(setOf("foto1.png"), b("foto?.png")); assertEquals(setOf("IMG_001.JPG"), b("img*")); assertTrue(Consulta.comodin("abc", "*")); assertTrue(Consulta.comodin("aXbXc", "a*b*c")); assertFalse(Consulta.comodin("abc", "ab")) }
    @Test fun filtros() { assertEquals(setOf("IMG_001.JPG", "foto1.png"), b("ext:jpg;png")); assertEquals(setOf("app.apk", "VID-1.mp4"), b("tam:>10mb")); assertEquals(setOf("IMG_001.JPG", "Canción de mamá.mp3"), b("size:1mb..5mb")); assertEquals(setOf("foto1.png"), b("tam:<1kb")); assertEquals(setOf("VID-1.mp4"), b("ruta:whatsapp tam:>20mb")); assertEquals(setOf("WhatsApp", "Download"), b("tipo:carpeta")); assertEquals(setOf("VID-1.mp4"), b("tipo:video")); assertEquals(setOf("IMG_001.JPG", "foto1.png"), b("tipo:fotos")); assertEquals(setOf("app.apk"), b("tipo:apk")); assertEquals(3, b("/whatsapp/").size) }
    @Test fun fechas() { assertEquals(setOf("VID-1.mp4", "foto1.png"), b("tipo:archivo fecha:hoy")); assertEquals(setOf("IMG_001.JPG"), b("tipo:archivo dm:ayer")); assertEquals(4, b("tipo:archivo dm:semana").size); assertEquals(setOf("factura-luz.pdf"), b("dm:2025")); assertEquals(setOf("Canción de mamá.mp3"), b("dm:2026-11")); assertEquals(setOf("app.apk"), b("dm:2026-12-17")); assertEquals(setOf("app.apk", "Factura 2026 copia.pdf"), b("dm:2026-12-01..2026-12-24")) }
    @Test fun errores() { assertTrue(Consulta("tam:>hola").error.isNotEmpty()); assertTrue(Consulta("fecha:2026-13").error.isNotEmpty()); assertTrue(Consulta("re:[").error.isNotEmpty()); assertEquals("a medio escribir no molesta", "", Consulta("tam:").error); assertEquals(setOf("IMG_001.JPG"), b("re:^IMG_\\d+")) }
    @Test fun orden() { val f = l.filter { !it.dir }; assertEquals("app.apk", ordena(f, Orden.TAMANO)[0].nombre); assertEquals("factura-luz.pdf", ordena(f, Orden.VIEJOS)[0].nombre); assertEquals(listOf("app.apk", "Canción de mamá.mp3"), ordena(f, Orden.NOMBRE).take(2).map { it.nombre }) }

    @Test fun recorreYSuma() { val r = tmp.root; File(r, "a/b").mkdirs(); File(r, "a/b/x.txt").writeText("12345"); File(r, "a/y.txt").writeText("123"); File(r, "$CARPETA_PAPELERA/1_0/c").mkdirs(); File(r, "$CARPETA_PAPELERA/1_0/c/z").writeText("no"); val n = recorre(r); assertEquals(8, n.tam); assertEquals(2, n.cuantos); assertEquals(setOf("a", "b", "x.txt", "y.txt"), n.todo().map { it.nombre }.toSet()); n.todo().first { it.nombre == "x.txt" }.quita(); assertEquals(3, n.tam); assertEquals(1, n.cuantos) }
    @Test fun ocultos() { val r = tmp.root; File(r, ".mini/a").mkdirs(); File(r, ".mini/a/x").writeText("1"); File(r, "y.txt").writeText("1"); assertEquals(setOf("y.txt"), recorre(r).todo().filter { !it.oculto }.map { it.nombre }.toSet()) }
    @Test fun papelera() { val r = tmp.root; val p = Papelera(listOf(r)); val f = File(r, "d/hola.txt").apply { parentFile!!.mkdirs(); writeText("uno") }; p.tira(f); assertFalse(f.exists()); val t = p.ver().single(); assertEquals(f.path, t.origen); assertEquals(3, t.tam); f.writeText("otro"); val v = p.restaura(t); assertEquals("hola (2).txt", v.name); assertEquals("uno", v.readText()); assertEquals("otro", f.readText()); assertTrue(p.ver().isEmpty())
        p.tira(f); p.borra(p.ver().single()); assertTrue(p.ver().isEmpty()); assertTrue(v.exists()); try { p.borra(Tirado(v, "", 0, 0)); fail("solo borra de la papelera") } catch (_: java.io.IOException) {}; assertTrue(v.exists()); try { p.tira(File("/otro/sitio")); fail() } catch (_: java.io.IOException) {} }
    @Test fun buscaDentro() { val f = tmp.newFile("a.txt").apply { writeText("hola\nEl número de Mamá es 5\n") }; assertTrue(dentro(f, "numero de mama")!!.startsWith("línea 2: El número")); assertNull(dentro(f, "adios")); val v = tmp.newFile("viejo.txt").apply { writeBytes("año\n".toByteArray(Charsets.ISO_8859_1)) }; assertNotNull(dentro(v, "año"))
        val d = tmp.newFile("c.docx"); ZipOutputStream(d.outputStream()).use { z -> z.putNextEntry(ZipEntry("word/document.xml")); z.write("<w:p><w:t>Con</w:t><w:t>trato &amp; pago</w:t></w:p>".toByteArray()); z.closeEntry() }; assertTrue("Contrato & pago" in dentro(d, "contrato & p")!!); assertNull(dentro(tmp.newFile("roto.docx").apply { writeText("x") }, "x")) }
    @Test fun textos() { assertEquals("1,5 GB", peso(1_500_000_000)); assertEquals("12 MB", peso(12_300_000)); assertEquals("2 MB", peso(2_000_000)); assertEquals(Tipo.OTRO, Tipo.de(".apk")); assertEquals(Tipo.FOTO, Tipo.de("A.JPG")) }
}
