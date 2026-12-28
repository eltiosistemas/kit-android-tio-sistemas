package com.tiosistemas.explorador

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicBoolean

class Pruebas {
    @get:Rule val tmp = TemporaryFolder()
    private val zona = ZoneId.of("UTC")
    private val hoy = LocalDate.of(2026, 12, 25)
    private fun ms(a: Int, m: Int, d: Int) = LocalDate.of(a, m, d).atTime(12, 0).atZone(zona).toInstant().toEpochMilli()
    private fun e(n: String, tam: Long = 10, fecha: Long = ms(2026, 12, 25), dir: Boolean = false) = Elem(File("/x/$n"), dir, tam, fecha)
    private fun pasa(q: String, x: Elem) = Consulta(q, hoy, zona).pasa(x)
    private fun falla(f: () -> Unit) { try { f() } catch (_: IOException) { return }; fail("tenía que fallar") }

    @Test fun ordenNatural() {
        assertEquals(listOf("Foto1", "foto2", "foto10", "foto010b"), listOf("foto10", "foto010b", "foto2", "Foto1").sortedWith(::natural))
        val l = listOf(e("b.txt", 5), e("a.txt", 9), e("z", dir = true))
        assertEquals(listOf("z", "a.txt", "b.txt"), ordenar(l, Orden.NOMBRE, true).map { it.nombre })
        assertEquals(listOf("z", "a.txt", "b.txt"), ordenar(l, Orden.TAMANO, false).map { it.nombre })
    }

    @Test fun consultas() {
        assertTrue(pasa("camion FACTURA", e("Factura del Camión.pdf"))); assertFalse(pasa("factura luz", e("factura.pdf")))
        assertTrue(pasa("foto_??.jpg", e("foto_01.jpg"))); assertFalse(pasa("*.pdf", e("a.pdf.txt")))
        assertTrue(pasa("ext:pdf,.docx", e("a.DOCX"))); assertTrue(pasa("tipo:imagen", e("a.webp"))); assertTrue(pasa("tipo:carpeta", e("a", dir = true)))
        assertTrue(pasa("tam:>1kb", e("a", 2000))); assertFalse(pasa("tam:<1kb", e("a", 2000))); assertTrue(pasa("tam:>1,5mb", e("a", 1_600_000)))
        assertTrue(pasa("fecha:hoy", e("a"))); assertFalse(pasa("fecha:ayer", e("a"))); assertTrue(pasa("fecha:año", e("a", fecha = ms(2026, 2, 1))))
        assertTrue(pasa("fecha:2025", e("a", fecha = ms(2025, 6, 1)))); assertFalse(pasa("fecha:2025", e("a")))
        assertEquals("hola mundo", Consulta("contiene:\"hola mundo\" ext:txt").contiene)
        assertNotNull(Consulta("tam:grande").error); assertNotNull(Consulta("tipo:queso").error); assertNull(Consulta("a tipo:audio").error)
    }

    @Test fun buscarPorDentro() {
        val r = tmp.newFolder("r"); File(r, "s/.o").mkdirs()
        File(r, "s/a.txt").writeText("uno\n" + "x".repeat(65530) + "Mi Texto Clave\nfin"); File(r, "s/.o/b.txt").writeText("texto clave")
        File(r, "bin.dat2").writeBytes(byteArrayOf(0, 1) + "texto clave".toByteArray())
        val l = ArrayList<Elem>()
        assertEquals(1, buscarEn(r, Consulta("contiene:\"texto clave\""), false, AtomicBoolean()) { l.add(it) })
        assertTrue("Mi Texto Clave" in l[0].extra)
        assertEquals(2, buscarEn(r, Consulta("contiene:\"texto clave\""), true, AtomicBoolean()) { })
        assertEquals(0, buscarEn(r, Consulta("*"), true, AtomicBoolean(true)) { })
    }

    @Test fun copiarYMover() {
        val a = tmp.newFolder("a"); val b = tmp.newFolder("b")
        File(a, "d/e").mkdirs(); File(a, "d/e/f.txt").writeText("hola"); File(b, "d").mkdir()
        val r = Tarea().copiar(listOf(File(a, "d")), b)
        assertEquals("d (2)", r[0].name); assertEquals("hola", File(r[0], "e/f.txt").readText())
        falla { Tarea().copiar(listOf(File(a, "d")), File(a, "d/e")) }; falla { Tarea().mover(listOf(File(a, "d")), File(a, "d")) }
        File(b, "f.txt").writeText("viejo")
        Tarea().mover(listOf(File(a, "d/e/f.txt")), b)
        assertEquals("viejo", File(b, "f.txt").readText()); assertEquals("hola", File(b, "f (2).txt").readText()); assertFalse(File(a, "d/e/f.txt").exists())
        falla { Tarea().apply { parar.set(true) }.copiar(listOf(File(b, "f.txt")), a) }
        assertFalse(File(a, "f.txt").exists())
        assertNotNull(nombreMalo("a/b")); assertNotNull(nombreMalo("..")); assertNull(nombreMalo("mi archivo.txt"))
    }

    @Test fun papelera() {
        val r = tmp.newFolder("vol"); val f = File(r, "x/n.txt").apply { parentFile!!.mkdirs(); writeText("1") }
        val p = Papelera(listOf(r)); p.tirar(listOf(f)); assertFalse(f.exists())
        val e = p.ver().single(); assertEquals("n.txt", e.nombre); assertEquals(f.path, e.extra)
        f.writeText("otro"); assertEquals("n (2).txt", p.restaurar(e).name); assertEquals("otro", f.readText()); assertTrue(p.ver().isEmpty())
        p.tirar(listOf(f)); p.eliminar(p.ver()); assertTrue(p.ver().isEmpty())
        falla { p.tirar(listOf(tmp.newFile("fuera"))) }
    }

    @Test fun textos() {
        val f = tmp.newFile("t.txt"); f.writeText("ñ".repeat(100))
        assertTrue(leerTexto(f).editable); assertEquals("ñ".repeat(25), leerTexto(f, 51).texto); assertFalse(leerTexto(f, 51).editable)
        f.writeBytes(byteArrayOf(0x41, 0xF1.toByte())); assertEquals("Añ", leerTexto(f).texto); assertFalse(leerTexto(f).editable)
        f.writeBytes(byteArrayOf(0, 65, 66)); assertTrue(leerTexto(f).binario); assertTrue(leerTexto(f).texto.startsWith("0000  00 41 42"))
        val c = "val x = \"a // b\" // fin 3"; val t = colorear(c, "kt")
        assertEquals(listOf("val", "\"a // b\"", "// fin 3"), t.map { c.substring(it.ini, it.fin) })
        assertEquals(listOf("# hola"), "echo_1 # hola".let { s -> colorear(s, "sh").map { s.substring(it.ini, it.fin) } })
        for (x in Tipo.CODIGO.exts) colorear("a \"b\" 1 # x // y", x)
        assertEquals("1.5 KB", bytes(1536)); assertEquals("1:02:03", duracion(3723000))
    }
}
