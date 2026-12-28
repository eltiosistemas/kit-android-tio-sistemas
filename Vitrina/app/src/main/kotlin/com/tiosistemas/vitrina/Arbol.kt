// Lo que se comparte, visto como un árbol de rutas: /Fotos/2024/playa.jpg. Lo usan igual la web y el FTP.
// Sin dependencias de Android.
package com.tiosistemas.vitrina

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID

enum class Nivel(val titulo: String) { VER("Solo ver y bajar"), SUBIR("También subir"), TODO("Control total") }

class Compartido(val nombre: String, val archivo: File, val nivel: Nivel = Nivel.VER)

/** Un archivo o carpeta ya comprobado: está dentro de lo compartido. */
class Nodo(val c: Compartido, val f: File, val ruta: String) {
    val raiz get() = ruta.count { it == '/' } == 1
    val nombre get() = ruta.substringAfterLast('/')
}

class NoSePuede(val codigo: Int, m: String) : IOException(m)

class Arbol {
    @Volatile var lista: List<Compartido> = emptyList()

    /** null si no existe, está oculto o se sale de lo compartido (con .. o con un enlace). */
    fun busca(ruta: String, debeExistir: Boolean = true): Nodo? {
        val p = partes(ruta) ?: return null
        val c = lista.firstOrNull { it.nombre == (p.firstOrNull() ?: return null) } ?: return null
        val f = if (p.size == 1) c.archivo else File(c.archivo, p.drop(1).joinToString("/"))
        if (!dentro(f, c.archivo) || debeExistir && !f.exists()) return null
        return Nodo(c, f, "/" + p.joinToString("/"))
    }

    fun hijos(n: Nodo): List<File> =
        (n.f.listFiles() ?: throw NoSePuede(403, "Android no deja leer esta carpeta")).filter { visible(it.name) && dentro(it, n.c.archivo) }

    /** Sitio para un archivo o carpeta nuevos dentro de [n]. */
    fun nuevo(n: Nodo, nombre: String): File {
        exige(n, Nivel.SUBIR)
        if (!n.f.isDirectory) throw NoSePuede(400, "Eso no es una carpeta")
        if (!nombreValido(nombre)) throw NoSePuede(400, "Ese nombre no vale")
        return File(n.f, nombre)
    }

    /** Guarda en un archivo temporal y solo al terminar le pone su nombre: nunca queda uno a medias. */
    fun guarda(n: Nodo, nombre: String, e: InputStream, largo: Long, pisar: Boolean, cuenta: (Int) -> Unit = {}): File {
        val pedido = nuevo(n, nombre)
        if (pedido.isDirectory) throw NoSePuede(409, "Ya hay una carpeta con ese nombre")
        if (largo > n.f.usableSpace) throw NoSePuede(507, "No cabe: quedan ${bytes(n.f.usableSpace)} libres")
        val tmp = File(n.f, ".vitrina-${UUID.randomUUID()}.parte")
        try {
            tmp.outputStream().use { s ->
                val b = ByteArray(BLOQUE); var falta = if (largo < 0) Long.MAX_VALUE else largo
                while (falta > 0) {
                    val k = e.read(b, 0, minOf(falta, b.size.toLong()).toInt())
                    if (k < 0) { if (largo < 0) break; throw IOException("Se cortó la subida") }
                    s.write(b, 0, k); falta -= k; cuenta(k)
                }
            }
            synchronized(this) {
                val fin = if (pisar) pedido else libre(pedido)
                if (!tmp.renameTo(fin)) {
                    if (!pisar || !fin.delete() || !tmp.renameTo(fin)) throw NoSePuede(500, "Android no dejó guardar el archivo")
                }
                return fin
            }
        } finally { tmp.delete() }
    }

    fun carpeta(n: Nodo, nombre: String) {
        val d = nuevo(n, nombre)
        if (d.exists()) throw NoSePuede(409, "Ya existe")
        if (!d.mkdir()) throw NoSePuede(500, "Android no dejó crear la carpeta")
    }

    fun borra(n: Nodo) {
        exigeCambio(n)
        // Un enlace se quita, no se sigue
        fun quita(f: File): Boolean {
            if (f.isDirectory && !java.nio.file.Files.isSymbolicLink(f.toPath())) f.listFiles()?.forEach { if (!quita(it)) return false }
            return f.delete()
        }
        if (!quita(n.f)) throw NoSePuede(500, "Android no dejó borrarlo entero")
    }

    fun renombra(n: Nodo, destino: File) {
        exigeCambio(n)
        if (!dentro(destino, n.c.archivo) || !nombreValido(destino.name)) throw NoSePuede(400, "Ese nombre no vale")
        if (destino.exists()) throw NoSePuede(409, "Ya existe")
        if (!n.f.renameTo(destino)) throw NoSePuede(500, "Android no dejó cambiarlo")
    }

    /** Unas pocas fotos o vídeos para adornar la vitrina, sin leer las fechas (en carpetas enormes tarda). */
    fun muestras(c: Compartido, cuantas: Int = 3): List<String> {
        val cola = ArrayDeque(listOf(c.archivo to "/" + c.nombre)); var vistas = 0
        while (cola.isNotEmpty() && vistas++ < 30) {
            val (d, r) = cola.removeFirst()
            val nombres = d.list()?.filter { visible(it) } ?: continue
            val fotos = nombres.filter { Tipo.de(it) == Tipo.IMAGEN || Tipo.de(it) == Tipo.VIDEO }
            if (fotos.isNotEmpty()) return fotos.sortedDescending().take(cuantas).map { "$r/$it" }.filter { busca(it) != null }
            nombres.filter { !it.contains('.') }.sorted().forEach { cola += File(d, it) to "$r/$it" }
        }
        return emptyList()
    }

    fun buscaNombres(n: Nodo, texto: String, tope: Int = 300): List<Nodo> {
        val palabras = texto.lowercase().split(' ').filter { it.isNotEmpty() }
        val r = ArrayList<Nodo>(); val cola = ArrayDeque(listOf(n)); var vistos = 0
        while (cola.isNotEmpty() && r.size < tope && vistos < 60_000) {
            val d = cola.removeFirst()
            val fs = try { hijos(d) } catch (_: IOException) { continue }
            for (f in fs) {
                vistos++
                val x = Nodo(n.c, f, d.ruta + "/" + f.name)
                val m = f.name.lowercase()
                if (palabras.all { m.contains(it) } && r.size < tope) r += x
                if (f.isDirectory) cola += x
            }
        }
        return r
    }

    companion object {
        const val BLOQUE = 256 * 1024

        fun exige(n: Nodo, minimo: Nivel) { if (n.c.nivel < minimo) throw NoSePuede(403, if (minimo == Nivel.TODO) "Aquí no se puede borrar ni cambiar" else "Aquí no se puede subir") }
        private fun exigeCambio(n: Nodo) {
            exige(n, Nivel.TODO)
            if (n.raiz) throw NoSePuede(403, "Lo compartido solo se quita desde el teléfono")
        }
        fun visible(nombre: String) = !nombre.startsWith(".")
        fun nombreValido(n: String) = n.isNotBlank() && visible(n) && '/' !in n && '\\' !in n && n.none { it.code < 32 } && n.toByteArray().size <= 240

        fun partes(ruta: String): List<String>? {
            val p = ruta.split('/').filter { it.isNotEmpty() }
            return if (p.any { !visible(it) || '\u0000' in it }) null else p
        }
        fun dentro(f: File, base: File): Boolean = try {
            val a = f.canonicalPath; val b = base.canonicalPath
            a == b || a.startsWith(b.trimEnd(File.separatorChar) + File.separator)
        } catch (_: IOException) { false }

        fun libre(f: File): File {
            if (!f.exists()) return f
            val b = f.nameWithoutExtension; val e = f.extension.let { if (it.isEmpty()) "" else ".$it" }
            return generateSequence(1) { it + 1 }.map { File(f.parentFile, "$b ($it)$e") }.first { !it.exists() }
        }
        /** Nombre con el que se verá: sin barras, sin punto delante y sin repetir. */
        fun nombreLibre(quiero: String, usados: Collection<String>): String {
            val b = quiero.replace(Regex("[/\\\\\\p{Cntrl}]"), " ").trim().trimStart('.').ifBlank { "Compartido" }
            if (b !in usados) return b
            val p = b.lastIndexOf('.').takeIf { it > 0 && b.length - it <= 6 } ?: b.length
            return generateSequence(2) { it + 1 }.map { b.substring(0, p) + " $it" + b.substring(p) }.first { it !in usados }
        }
    }
}

enum class Tipo {
    IMAGEN, VIDEO, AUDIO, PDF, TEXTO, COMPRIMIDO, APP, DOCUMENTO, OTRO;
    companion object {
        private val EXT = mapOf(
            IMAGEN to "jpg jpeg png gif webp bmp svg avif heic heif dng tif tiff ico",
            VIDEO to "mp4 m4v mkv webm mov avi 3gp ts mpg mpeg wmv flv",
            AUDIO to "mp3 m4a aac ogg oga opus flac wav amr mid wma",
            PDF to "pdf",
            TEXTO to "txt md log csv json xml html htm css js ts kt java py sh bat ps1 c h cpp hpp cs rs go php rb sql yml yaml toml ini conf cfg properties srt vtt gradle kts tex",
            COMPRIMIDO to "zip 7z rar tar gz bz2 xz tgz jar iso",
            APP to "apk apks xapk exe msi deb",
            DOCUMENTO to "doc docx xls xlsx ppt pptx odt ods odp rtf epub",
        ).flatMap { (t, s) -> s.split(' ').map { it to t } }.toMap()
        fun de(nombre: String) = EXT[ext(nombre)] ?: OTRO
        fun ext(nombre: String) = nombre.substringAfterLast('.', "").lowercase()

        private val MIME = mapOf(
            "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "svg" to "image/svg+xml", "ico" to "image/x-icon", "tif" to "image/tiff",
            "mp4" to "video/mp4", "m4v" to "video/mp4", "mov" to "video/mp4", "mkv" to "video/x-matroska", "avi" to "video/x-msvideo", "3gp" to "video/3gpp", "ts" to "video/mp2t",
            "mp3" to "audio/mpeg", "m4a" to "audio/mp4", "oga" to "audio/ogg", "opus" to "audio/ogg", "mid" to "audio/midi",
            "pdf" to "application/pdf", "zip" to "application/zip", "apk" to "application/vnd.android.package-archive", "epub" to "application/epub+zip",
        )
        /** El HTML ajeno sale como texto: así una página compartida no puede actuar como si fuera Vitrina. */
        fun mime(nombre: String): String {
            val e = ext(nombre)
            return MIME[e] ?: when (de(nombre)) {
                IMAGEN -> "image/$e"; VIDEO -> "video/$e"; AUDIO -> "audio/$e"; TEXTO -> "text/plain; charset=utf-8"
                else -> "application/octet-stream"
            }
        }
    }
}

fun bytes(b: Long): String {
    val u = arrayOf("B", "KB", "MB", "GB", "TB"); var v = b.toDouble(); var i = 0
    while (v >= 1024 && i < u.size - 1) { v /= 1024; i++ }
    return if (i == 0) "$b B" else String.format(java.util.Locale.US, "%.1f %s", v, u[i])
}
