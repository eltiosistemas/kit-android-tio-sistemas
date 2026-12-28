package com.tiosistemas.explorador

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Random
import java.util.concurrent.TimeUnit

class PruebasCripto {
    @get:Rule val tmp = TemporaryFolder()
    private val t = Tarea()
    private val nada: (File) -> Imagen? = { null }
    private fun falla(que: String, f: () -> Unit) { try { f() } catch (e: Fallo) { assertTrue(e.message, que in e.message!!); return }; fail("tenía que fallar: $que") }
    private fun dir(n: String) = File(tmp.root, n).apply { mkdirs() }
    private fun datos(n: Int) = ByteArray(n).also { Random(7).nextBytes(it) }
    private fun foto(alfa: Boolean = false) = Random(3).let { r -> Imagen(IntArray(200 * 150) { (if (alfa) r.nextInt(256) shl 24 else 255 shl 24) or r.nextInt(1 shl 24) }, 200, 150) }
    private fun png(f: File, m: Imagen) = f.apply { outputStream().use { escribirPng(m, it) } }
    private fun wav(f: File) = f.apply {
        val n = 40_000; val b = java.nio.ByteBuffer.allocate(44 + n * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + n * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(8000).putInt(16000).putShort(2).putShort(16).put("data".toByteArray()).putInt(n * 2)
        repeat(n) { b.putShort((3000 * Math.sin(it / 9.0)).toInt().toShort()) }; writeBytes(b.array())
    }

    @Test fun archivos() {
        val a = dir("a"); val b = dir("b")
        for (n in listOf(0, 1, (1 shl 20) - 1, 1 shl 20, (1 shl 20) * 2 + 5)) {
            val f = File(a, "año $n.bin").apply { writeBytes(datos(n)); setLastModified(1_600_000_000_000) }; val c = File(a, "$n.tio")
            cifrarArchivo(f, c, Prot.Clave("ñandú 1"), t); assertTrue(esTio(c) && tioConClave(c))
            val d = descifrarArchivo(c, b, "ñandú 1", emptyList(), t)
            assertEquals(f.name, d.name); assertArrayEquals(f.readBytes(), d.readBytes()); assertEquals(1_600_000_000_000, d.lastModified())
        }
        val c = File(a, "2097157.tio"); val x = c.readBytes()
        falla("Contraseña incorrecta") { descifrarArchivo(c, dir("c"), "otra", emptyList(), t) }
        c.writeBytes(x.copyOf(x.size - 21)); falla("cortado") { descifrarArchivo(c, dir("c"), "ñandú 1", emptyList(), t) }
        c.writeBytes(x.copyOf().also { it[x.size - 30] = (it[x.size - 30] + 1).toByte() }); falla("modificado") { descifrarArchivo(c, dir("c"), "ñandú 1", emptyList(), t) }
        assertEquals("no quedan restos", 0, dir("c").list()!!.size)
        assertEquals("año 1 (descifrado).bin", descifrarArchivo(File(a, "1.tio"), b, "ñandú 1", emptyList(), t).name)
    }

    @Test fun llavesYFirmas() {
        val ll = Llavero(dir("ll")); val yo = Llave.crear("Yo", 2048, "p1"); ll.guardar(yo)
        falla("ya está") { ll.guardar(yo) }
        val amigo = Llave.crear("Amigo", 2048, ""); ll.guardar(Llave.deTexto(amigo.texto(false)))
        assertEquals(listOf("Yo" to true, "Amigo" to false), ll.lista().map { it.nombre to it.mia })
        val f = File(dir("k"), "x.txt").apply { writeText("hola") }; val c = File(f.parentFile, "x.tio")
        cifrarArchivo(f, c, Prot.Para(ll.lista()[0]), t); assertFalse(tioConClave(c))
        assertEquals("hola", descifrarArchivo(c, dir("k2"), "p1", ll.lista(), t).readText())
        falla("contraseña de tu llave") { descifrarArchivo(c, dir("k2"), "", ll.lista(), t) }; falla("incorrecta") { descifrarArchivo(c, dir("k2"), "no", ll.lista(), t) }
        falla("no la tienes") { descifrarArchivo(c, dir("k2"), "p1", emptyList(), t) }
        val s = firmar(f, yo, "p1", t); assertTrue(verificar(f, s, ll.lista(), t).second.contains("«Yo»")); assertTrue(verificar(f, s, emptyList(), t).second.contains("no conoces"))
        f.writeText("hole"); assertFalse(verificar(f, s, ll.lista(), t).first)
        falla("solo tienes") { firmar(f, ll.lista()[1], "", t) }
        f.writeText("abc"); assertEquals(listOf("352441c2", "900150983cd24fb0d6963f7d28e17f72"), huellas(f, t).take(2).map { it.second })
    }

    @Test fun imagenesExactas() {
        for (a in listOf(false, true)) { val m = foto(a); assertArrayEquals(m.px, leerPng(png(File(tmp.root, "$a.png"), m))!!.px) }
    }

    @Test fun esconderYEncontrar() {
        val yo = Llave.crear("Yo", 2048, ""); val d = dir("e")
        val portadores = listOf(png(File(d, "f.png"), foto()), png(File(d, "g.png"), foto(true)), wav(File(d, "s.wav")), File(d, "v.mp4").apply { writeBytes(byteArrayOf(0, 0, 0, 16) + "ftypisom0000".toByteArray()) }, File(d, "z").apply { writeText("algo") })
        for (f in portadores) for (p in listOf(Prot.Nada, Prot.Clave("clave ñ"), Prot.Para(yo))) for (m in listOf(Metodo.AUTO, Metodo.DOSBITS, Metodo.ADJUNTO)) {
            if (m == Metodo.DOSBITS && f.extension !in setOf("png", "wav")) { falla("adjuntar") { esconder(f, Carga(null, datos(9)), p, m, t, nada) }; continue }
            val o = esconder(f, Carga("se creto.bin", datos(1500)), p, m, t, nada)
            val (c, _) = encontrar(o, if (p is Prot.Clave) p.pw else "", listOf(yo), nada)!!
            assertEquals("se creto.bin", c.nombre); assertArrayEquals(datos(1500), c.datos)
            if (p is Prot.Clave) assertNull(encontrar(o, "mala", listOf(yo), nada))
            assertNull(encontrar(f, "clave ñ", listOf(yo), nada)); o.delete()
        }
        falla("No cabe") { esconder(portadores[0], Carga(null, datos(20_000)), Prot.Nada, Metodo.UNBIT, t, nada) }
        assertEquals(portadores.size, d.list()!!.size)
    }

    @Test fun analisis() {
        val d = dir("an"); val f = png(File(d, "f.png"), Imagen(IntArray(40_000) { val v = it % 200 / 4 * 4; (255 shl 24) or (v shl 16) or (v shl 8) or v }, 200, 200))
        assertTrue(analizar(f, "", emptyList(), t, nada).contains("sin señales"))
        assertTrue(analizar(esconder(f, Carga(null, "hola".toByteArray()), Prot.Nada, Metodo.AUTO, t, nada), "", emptyList(), t, nada).contains("un mensaje"))
        val p = File(d, "p.png").apply { writeBytes(f.readBytes() + "PK\u0003\u0004zzzzzzzzz".toByteArray()) }
        val r = analizar(p, "", emptyList(), t, nada); assertTrue(r, r.contains("parece ZIP") && r.contains("firma de ZIP"))
        assertTrue(chi(EnImagen(foto()), 30_000) > 0.01)
    }

    @Test fun pixeles() {
        val m = foto(); assertArrayEquals(m.px, ajustar(m.px, 200, 150, Ajuste()))
        val inv = Ajuste(invertir = true); assertArrayEquals(m.px, ajustar(ajustar(m.px, 200, 150, inv), 200, 150, inv))
        for ((_, a) in FILTROS) assertEquals(m.px.size, ajustar(m.px, 200, 150, a).size)
        val liso = IntArray(100) { 0xFF336699.toInt() }; assertArrayEquals(liso, desenfocar(liso, 10, 10, 3))
        val c = IntArray(100) { if (it / 10 in 3..6 && it % 10 in 3..6) 0xFFFF0000.toInt() else -1 }
        assertEquals(84, quitarFondo(c, 10, 10, -1, -1, 20)); assertEquals(16, c.count { it ushr 24 == 255 }); assertEquals(16, quitarFondo(c, 10, 10, 4, 4, 20))
        val q = m.px.copyOf(); pixelar(q, 200, 150, 16); assertEquals(q[0], q[15 * 200 + 15])
    }

    /** Contra el código C++ de Windows. Solo corre si se le pasa el puente compilado. */
    @Test fun cruceConWindows() {
        val exe = System.getenv("CRUCE") ?: ""; assumeTrue("sin puente de Windows", exe.isNotEmpty())
        val d = dir("cruce"); val kd = File(d, "llaves").path
        fun pc(vararg a: String): String {
            val s = File(d, "salida.txt"); val p = ProcessBuilder(listOf(exe, kd) + a).redirectErrorStream(true).redirectOutput(s).start()
            assertTrue("tarda demasiado", p.waitFor(60, TimeUnit.SECONDS)); val o = s.readText().trim(); assertEquals("${a[0]}: $o", 0, p.exitValue()); return o
        }
        val f = File(d, "doc.bin").apply { writeBytes(datos(2_500_000)) }; val pw = "Clave123"
        // .tio en los dos sentidos
        cifrarArchivo(f, File(d, "tel.tio"), Prot.Clave(pw), t); File(d, "pc1").mkdir(); pc("dec", File(d, "tel.tio").path, File(d, "pc1").path, pw); assertArrayEquals(f.readBytes(), File(d, "pc1/doc.bin").readBytes())
        pc("enc", f.path, File(d, "pc.tio").path, pw); assertArrayEquals(f.readBytes(), descifrarArchivo(File(d, "pc.tio"), dir("c1"), pw, emptyList(), t).readBytes())
        // llaves: una hecha en el PC y otra en el teléfono, usadas en el otro lado
        pc("key", "DelPC", "kp"); val delPc = Llavero(File(kd)).lista().single(); assertTrue(delPc.mia)
        pc("encrsa", f.path, File(d, "pcrsa.tio").path, "DelPC"); assertArrayEquals(f.readBytes(), descifrarArchivo(File(d, "pcrsa.tio"), dir("c2"), "kp", listOf(delPc), t).readBytes())
        val tel = Llave.crear("DelTel", 3072, "kt"); Llavero(File(kd)).guardar(tel); File(d, "pc2").mkdir()
        cifrarArchivo(f, File(d, "telrsa.tio"), Prot.Para(tel), t); pc("dec", File(d, "telrsa.tio").path, File(d, "pc2").path, "kt"); assertArrayEquals(f.readBytes(), File(d, "pc2/doc.bin").readBytes())
        // firmas
        assertTrue(pc("ver", f.path, firmar(f, tel, "kt", t).path).startsWith("OK")); pc("sign", f.path, "DelPC", "kp")
        val sig = File(d, "doc.bin.sig"); assertTrue(sig.path, verificar(f, sig, listOf(delPc, tel), t).first)
        // esteganografía
        val ps = listOf(png(File(d, "f.png"), foto()), png(File(d, "g.png"), foto(true)), wav(File(d, "s.wav")), File(d, "v.mp4").apply { writeBytes(byteArrayOf(0, 0, 0, 16) + "ftypisom0000".toByteArray()) })
        for (x in ps) for (m in 0..3) for (c in listOf("-", pw)) {
            if (m == 2 && x.extension == "mp4" || m == 1 && x.extension == "mp4") continue
            val o = esconder(x, Carga(null, "mensaje secreto 42".toByteArray()), if (c == "-") Prot.Nada else Prot.Clave(c), Metodo.entries[m], t, nada)
            assertEquals("tel→pc ${x.name} $m $c", "mensaje secreto 42", pc("ext", o.path, c)); o.delete()
            val q = File(d, "pc_${x.name}"); pc("hide", x.path, q.path, c, "$m", "mensaje del pc 43")
            assertEquals("pc→tel ${x.name} $m $c", "mensaje del pc 43", String(encontrar(q, if (c == "-") "" else c, emptyList(), nada)!!.first.datos)); q.delete()
        }
        val b = File(d, "pc.bmp"); pc("hide", ps[0].path, b.path, pw, "1", "en bmp"); assertEquals("en bmp", String(encontrar(b, pw, emptyList(), nada)!!.first.datos))
    }
}
