// Copiar, mover y papelera. Nunca sobrescribe: si el nombre existe, añade (2), (3)...
package com.tiosistemas.explorador

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

const val PAPELERA = "::papelera"
private const val CARPETA_PAPELERA = ".Papelera_Explorador"

class Cancelada : IOException("Cancelado")

class Tarea(private val avisa: (hecho: Long, total: Long, nombre: String) -> Unit = { _, _, _ -> }) {
    val parar = AtomicBoolean()
    private var total = 0L; private var hecho = 0L; private var ultimo = 0L

    private fun sigue() { if (parar.get()) throw Cancelada() }
    private fun suma(n: Long, nombre: String) {
        hecho += n
        val t = System.nanoTime()
        if (t - ultimo > 80_000_000) { ultimo = t; avisa(hecho, total, nombre) }
    }

    /** Avance de un trabajo de fuera; aquí es donde se nota el botón Cancelar. */
    fun paso(h: Long, t: Long, nombre: String) {
        sigue()
        val n = System.nanoTime()
        if (n - ultimo > 80_000_000) { ultimo = n; avisa(h, t, nombre) }
    }

    private fun pasar(e: InputStream, s: OutputStream, nombre: String, tope: Long = Long.MAX_VALUE) {
        val b = ByteArray(256 * 1024); var n = 0L
        while (true) {
            sigue()
            val k = e.read(b)
            if (k < 0) break
            n += k
            if (n > tope) throw IOException("$nombre ocupa más de lo que dice")
            s.write(b, 0, k); suma(k.toLong(), nombre)
        }
    }

    fun copiar(l: List<File>, destino: File): List<File> {
        preparar(l, destino)
        return l.map { copiaEn(it, libre(destino, it.name)) }
    }

    fun mover(l: List<File>, destino: File): List<File> {
        for (f in l) dentroDeSi(f, destino)
        val fuera = ArrayList<File>(); val r = ArrayList<File>()
        for (f in l) {
            sigue()
            if (f.parentFile?.canonicalPath == destino.canonicalPath) continue
            val d = libre(destino, f.name)
            if (f.renameTo(d)) r.add(d) else fuera.add(f)
        }
        if (fuera.isNotEmpty()) {       // otro disco: copiar, comprobar y borrar
            preparar(fuera, destino)
            for (f in fuera) {
                val d = copiaEn(f, libre(destino, f.name))
                if (tamano(f) != tamano(d)) throw IOException("La copia de ${f.name} no coincide; el original sigue en su sitio")
                borrar(f); r.add(d)
            }
        }
        return r
    }

    private fun preparar(l: List<File>, destino: File) {
        for (f in l) dentroDeSi(f, destino)
        total = l.sumOf { tamano(it) }; hecho = 0
        val libres = destino.usableSpace
        if (total > libres) throw IOException("No hay espacio: hacen falta ${bytes(total)} y quedan ${bytes(libres)}")
    }

    private fun dentroDeSi(f: File, destino: File) {
        val a = f.canonicalPath; val b = destino.canonicalPath
        if (b == a || b.startsWith("$a/") || b.startsWith(a + File.separator)) throw IOException("No se puede poner ${f.name} dentro de sí misma")
    }

    private fun copiaEn(f: File, d: File): File {
        try { copiaRec(f, d) } catch (e: IOException) { borrar(d); throw e }
        return d
    }

    private fun copiaRec(f: File, d: File) {
        sigue()
        if (f.isDirectory) {
            if (!d.mkdir()) throw IOException("No se pudo crear ${d.name}")
            for (h in f.listFiles() ?: throw IOException("No se puede leer ${f.name}")) copiaRec(h, File(d, h.name))
        } else f.inputStream().use { e -> d.outputStream().use { s -> pasar(e, s, f.name) } }
        d.setLastModified(f.lastModified())
    }

}

/** Primer nombre que no existe: foto.jpg, foto (2).jpg... */
fun libre(dir: File, nombre: String): File {
    var f = File(dir, nombre); var i = 2
    val e = if (nombre.lastIndexOf('.') > 0 && !File(dir, nombre).isDirectory) "." + nombre.substringAfterLast('.') else ""
    val base = nombre.removeSuffix(e)
    while (f.exists()) f = File(dir, "$base (${i++})$e")
    return f
}

fun nombreMalo(n: String): String? = when {
    n.isBlank() || n == "." || n == ".." -> "Escribe un nombre"
    n.any { it in "/\\:*?\"<>|" || it < ' ' } -> "El nombre no puede llevar / \\ : * ? \" < > |"
    n.toByteArray().size > 240 -> "Nombre demasiado largo"
    else -> null
}

fun tamano(f: File): Long = if (Files.isSymbolicLink(f.toPath())) 0 else if (f.isDirectory) f.listFiles()?.sumOf { tamano(it) } ?: 0 else f.length()

/** Borrado definitivo. No sigue enlaces. */
fun borrar(f: File): Boolean {
    if (f.isDirectory && !Files.isSymbolicLink(f.toPath())) f.listFiles()?.forEach { borrar(it) }
    return f.delete()
}

fun sha256(f: File, parar: AtomicBoolean = AtomicBoolean()): String {
    val m = MessageDigest.getInstance("SHA-256")
    f.inputStream().use { s -> val b = ByteArray(1 shl 18); while (!parar.get()) { val k = s.read(b); if (k < 0) break; m.update(b, 0, k) } }
    return m.digest().joinToString("") { fmt("%02x", it) }
}

// --------------------------------------------------------------------- papelera
// Cada borrado va a su carpeta: .Papelera_Explorador/<momento>/{contenido, origen.txt}
class Papelera(private val raices: List<File>) {
    private fun raizDe(f: File) = raices.filter { f.path.startsWith(it.path + File.separator) }.maxByOrNull { it.path.length }

    fun tirar(l: List<File>) {
        for ((i, f) in l.withIndex()) {
            val r = raizDe(f) ?: throw IOException("Ahí no hay papelera")
            val d = File(r, "$CARPETA_PAPELERA/${System.currentTimeMillis()}_$i")
            if (!File(d, "c").mkdirs()) throw IOException("No se pudo crear la papelera")
            File(d, "origen.txt").writeText(f.path)
            if (!f.renameTo(File(d, "c/${f.name}"))) { borrar(d); throw IOException("No se pudo borrar ${f.name}") }
        }
    }

    fun ver(): List<Elem> = raices.flatMap { r ->
        File(r, CARPETA_PAPELERA).listFiles().orEmpty().mapNotNull { d ->
            val f = File(d, "c").listFiles()?.firstOrNull() ?: return@mapNotNull null
            val o = try { File(d, "origen.txt").readText() } catch (_: IOException) { return@mapNotNull null }
            elemDe(f)?.let { Elem(f, it.dir, it.tam, d.name.substringBefore('_').toLongOrNull() ?: it.fecha, extra = o) }
        }
    }

    fun restaurar(e: Elem): File {
        val o = File(e.extra)
        o.parentFile?.mkdirs()
        val d = libre(o.parentFile!!, o.name)
        if (!e.archivo.renameTo(d)) throw IOException("No se pudo restaurar ${e.nombre}")
        borrar(e.archivo.parentFile!!.parentFile!!)
        return d
    }

    fun eliminar(l: List<Elem>) { for (e in l) borrar(e.archivo.parentFile!!.parentFile!!) }
}
