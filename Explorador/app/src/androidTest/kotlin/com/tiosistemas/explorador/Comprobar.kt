// Pruebas dentro del teléfono: libarchive y la criptografía de Android. Solo toca la carpeta que se le pasa.
package com.tiosistemas.explorador

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import java.io.File
import java.util.Random
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class Comprobar : Instrumentation() {
    private var dir = ""
    override fun onCreate(b: Bundle?) { super.onCreate(b); dir = b?.getString("dir").orEmpty(); start() }
    private val t = Tarea()
    private fun ok(c: Boolean, q: String) { if (!c) throw AssertionError(q) }
    private inline fun <reified E : Throwable> falla(q: String, f: () -> Unit) { try { f() } catch (e: Throwable) { ok(e is E, "$q: salió $e"); return }; throw AssertionError("$q: tenía que fallar") }
    private fun igual(a: File, b: File): Boolean = a.isDirectory == b.isDirectory && if (a.isDirectory) a.list()!!.toSet() == b.list()!!.toSet() && a.listFiles()!!.all { igual(it, File(b, it.name)) } else a.readBytes().contentEquals(b.readBytes())

    override fun onStart() {
        val r = StringBuffer(); val mal = AtomicInteger()
        val d = File(dir)
        val zona = File(d, "zona")
        fun prueba(n: String, f: (File) -> Unit) {
            val x = File(zona, n).apply { borrar(this); mkdirs() }; val t0 = System.nanoTime()
            try { f(x); r.append("OK   $n (${(System.nanoTime() - t0) / 1_000_000} ms)\n") } catch (e: Throwable) { mal.incrementAndGet(); r.append("MAL  $n: $e\n${e.stackTrace.take(4).joinToString("\n")}\n") }
        }
        val src = File(zona, "año ñu").apply { File(this, "vacía").mkdirs(); File(this, "sub").mkdirs() }
        File(src, "texto.txt").writeText("hola ".repeat(50_000)); File(src, "sub/日本 azar.bin").writeBytes(ByteArray(3_000_000).also { Random(1).nextBytes(it) }); File(src, "cero").createNewFile()
        val hilos = ArrayList<Thread>(); fun aparte(f: () -> Unit) { hilos.add(Thread(f).apply { start() }) }
        aparte {
        for (f in Formato.entries) for (pw in if (f == Formato.ZIP) listOf("", "clavé 1") else listOf("")) prueba("${f.name}${if (pw.isEmpty()) "" else "-aes"}") { x ->
            val z = File(x, "p.${f.ext}"); Archivador.crear(listOf(src, File(src, "texto.txt")), z, f, 6, pw, t)
            ok(z.length() in 3_000_000..3_100_000, "tamaño ${z.length()}"); ok(x.list()!!.size == 1, "restos: ${x.list()!!.toList()}")
            val l = Archivador.lista(z); ok(l.any { it.nombre == "año ñu/sub/日本 azar.bin" && it.tam == 3_000_000L && it.cifrada == pw.isNotEmpty() }, l.joinToString { it.nombre + it.tam + it.cifrada })
            if (pw.isNotEmpty()) { falla<FaltaClave>("sin clave") { Archivador.extraer(z, x, "", t) }; falla<FaltaClave>("mala") { Archivador.extraer(z, x, "no", t) }; ok(x.list()!!.size == 1, "restos tras fallo") }
            val e = Archivador.extraer(z, x, pw, t); ok(e.name == "p" && igual(src, File(e, "año ñu")) && File(e, "texto.txt").exists(), "distinto")
            ok(File(e, "texto.txt").lastModified() / 2000 == File(src, "texto.txt").lastModified() / 2000, "fecha"); ok(Archivador.probar(z, pw, t) == 4, "probar")
            ok(Archivador.extraer(z, x, pw, t, "año ñu/sub/日本 azar.bin").length() == 3_000_000L, "una pieza")
            if (f == Formato.ZIP && pw.isEmpty()) ok(ZipFile(z).use { it.size() == 7 && it.getEntry("año ñu/sub/日本 azar.bin") != null }, "ZipFile de Java")
            val b = z.readBytes(); b[b.size / 2] = (b[b.size / 2] + 1).toByte(); val m = File(x, "malo.${f.ext}").apply { writeBytes(b) }; val n = x.list()!!.size
            falla<java.io.IOException>("dañado") { Archivador.extraer(m, x, pw, t) }; ok(x.list()!!.size == n, "restos tras dañado")
        }
        prueba("rutas peligrosas") { x ->
            val z = File(x, "m.zip"); ZipOutputStream(z.outputStream()).use { it.putNextEntry(ZipEntry("../../fuera.txt")); it.write(1); it.closeEntry() }
            falla<Fallo>("../") { Archivador.extraer(z, x, "", t) }; ok(x.list()!!.size == 1 && !File(zona, "fuera.txt").exists() && !File(d, "fuera.txt").exists(), "se escapó")
            falla<Fallo>("no es zip") { Archivador.extraer(File(x, "n.zip").apply { writeText("nada de nada") }, x, "", t) }
        }
        prueba("gz suelto") { x -> val g = File(x, "nota.txt.gz"); GZIPOutputStream(g.outputStream()).use { it.write("hola".toByteArray()) }; ok(File(Archivador.extraer(g, x, "", t), "nota.txt").readText() == "hola", "gz") }
        prueba("cancelar") { x -> falla<Cancelada>("cancelar") { Archivador.crear(listOf(src), File(x, "c.zip"), Formato.ZIP, 6, "", Tarea().apply { parar.set(true) }) }; ok(x.list()!!.isEmpty(), "restos") }
        }
        val pc = File(d, "pc")
        aparte { prueba("del PC") { x ->
            val doc = File(pc, "doc.bin"); val ll = Llavero(File(pc, "llaves")).lista(); ok(ll.size == 1 && ll[0].mia, "llavero")
            ok(igual(doc, descifrarArchivo(File(pc, "pc.tio"), x, "Clave123", ll, t)), "tio"); ok(igual(doc, descifrarArchivo(File(pc, "pcrsa.tio"), x, "kp", ll, t)), "rsa")
            ok(verificar(doc, File(pc, "doc.bin.sig"), ll, t).first, "firma")
            for (n in listOf("o1.png", "o2.png", "o3.wav", "o4.mp4", "o5.bmp")) ok(encontrar(File(pc, n), "Clave123", ll, ::pixeles)?.first?.datos?.let { String(it) } == "mensaje del pc", n)
            for (n in pc.list()!!.filter { it.startsWith("c.") }) ok(File(Archivador.extraer(File(pc, n), x, if (n == "c.zip") "Clave123" else "", t), "doc.bin").readBytes().contentEquals(doc.readBytes()), n)
        } }
        aparte { prueba("para el PC") { x ->
            val doc = File(pc, "doc.bin"); val yo = Llave.crear("DelTel", 3072, "kt"); Llavero(File(x, "llaves")).guardar(yo); val c = Prot.Clave("Clave123")
            cifrarArchivo(doc, File(x, "t.tio"), c, t); cifrarArchivo(doc, File(x, "trsa.tio"), Prot.Para(yo), t); val dd = File(x, "doc.bin").apply { writeBytes(doc.readBytes()) }; firmar(dd, yo, "kt", t)
            for ((i, n) in listOf("f.png", "f.jpg", "s.wav", "v.mp4").withIndex()) esconder(File(pc, n), Carga(null, "mensaje del tel".toByteArray()), c, Metodo.AUTO, t, ::pixeles).renameTo(File(x, "h$i.${listOf("png", "png", "wav", "mp4")[i]}"))
            Archivador.crear(listOf(dd), File(x, "z.zip"), Formato.ZIP, 6, "Clave123", t); for (f in Formato.entries.drop(1)) Archivador.crear(listOf(dd), File(x, "z.${f.ext}"), f, 6, "", t)
        } }
        hilos.forEach { it.join() }
        finish(if (mal.get() == 0) Activity.RESULT_OK else 1, Bundle().apply { putString(REPORT_KEY_STREAMRESULT, "\n$r\nfallos: ${mal.get()}\n") })
    }
}
