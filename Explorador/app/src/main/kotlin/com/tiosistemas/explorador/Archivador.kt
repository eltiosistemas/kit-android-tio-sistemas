// Compresor (equivale a Compresor de Windows) sobre libarchive.
//   Crea ZIP (con AES-256, el que abren WinRAR y 7-Zip), 7z, TAR.GZ y TAR.XZ. Abre además RAR, RAR5, ISO, CAB...
package com.tiosistemas.explorador

import android.system.Os
import me.zhanghai.android.libarchive.Archive
import me.zhanghai.android.libarchive.ArchiveEntry
import me.zhanghai.android.libarchive.ArchiveException
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.util.zip.GZIPInputStream
import java.util.zip.ZipException

enum class Formato(val texto: String, val ext: String) { ZIP("ZIP (lo abre todo)", "zip"), SIETE("7z (ocupa menos)", "7z"), TGZ("TAR.GZ (Linux)", "tar.gz"), TXZ("TAR.XZ (Linux, máximo)", "tar.xz") }

class Pieza(val nombre: String, val tam: Long, val dir: Boolean, val cifrada: Boolean)
class FaltaClave(val mala: Boolean) : java.io.IOException(if (mala) "Contraseña incorrecta" else "Está protegido con contraseña")

object Archivador {
    val EXTS = Tipo.COMPRIMIDO.exts + setOf("apks", "xapk", "cbz", "cbr")
    private val SUELTOS = setOf("gz", "bz2", "xz", "zst", "lz4")
    private fun b(s: String) = s.toByteArray()

    private fun <T> abrir(f: File, clave: String, usa: (Long) -> T): T {
        val a = Archive.readNew()
        try {
            Archive.setCharset(a, b("UTF-8"))
            Archive.readSupportFilterAll(a); Archive.readSupportFormatAll(a)
            if (extDe(f.name) in SUELTOS) Archive.readSupportFormatRaw(a)
            if (clave.isNotEmpty()) Archive.readAddPassphrase(a, b(clave))
            Archive.readOpenFileName(a, b(f.path), 1L shl 18)
            return usa(a)
        } catch (e: ArchiveException) {
            val m = e.message.orEmpty()
            throw when {
                m.contains("passphrase", true) -> FaltaClave(clave.isNotEmpty())
                m.contains("encrypt", true) || m.contains("crypto", true) -> Fallo("Este ${extDe(f.name).uppercase()} usa un cifrado que no puedo abrir. Prueba con «Abrir con».")
                m.contains("Unrecognized", true) -> Fallo("No es un archivo comprimido, o está dañado")
                else -> Fallo("Archivo dañado o incompleto (${m.ifEmpty { "sin detalles" }})")
            }
        } finally { Archive.free(a) }
    }

    /** UTF-8 si lo es de verdad; si no, el juego de los ZIP antiguos de Windows en español. */
    private fun aTexto(x: ByteArray): String = try { Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(x)).toString() } catch (_: java.nio.charset.CharacterCodingException) { String(x, try { Charset.forName("IBM850") } catch (_: Exception) { Charsets.ISO_8859_1 }) }

    private fun nombre(e: Long, f: File): String {
        val n = ArchiveEntry.pathnameUtf8(e) ?: ArchiveEntry.pathname(e)?.let { aTexto(it) } ?: "sin nombre"
        return if (n == "data" && extDe(f.name) in SUELTOS) f.nameWithoutExtension else n
    }

    fun lista(f: File, clave: String = "", tope: Int = 5000): List<Pieza> = abrir(f, clave) { a ->
        val l = ArrayList<Pieza>()
        while (l.size < tope) { val e = Archive.readNextHeader(a); if (e == 0L) break; l.add(Pieza(nombre(e, f), ArchiveEntry.size(e), ArchiveEntry.filetype(e) == ArchiveEntry.AE_IFDIR, ArchiveEntry.isDataEncrypted(e))) }
        l
    }

    /** Lee todo sin guardar nada: comprueba que está sano. */
    fun probar(f: File, clave: String, t: Tarea): Int { revisarGz(f, t); return recorrer(f, clave, t) { _, _, _ -> null } }

    /** libarchive no mira la suma de control de los .gz: sin esto, uno dañado pasaría por bueno. */
    private fun revisarGz(f: File, t: Tarea) {
        if (!f.inputStream().use { it.read() == 0x1F && it.read() == 0x8B }) return
        try { GZIPInputStream(f.inputStream(), 1 shl 16).use { s -> val b = ByteArray(1 shl 18); var h = 0L; while (true) { val n = s.read(b); if (n < 0) break; h += n; t.paso(h, 0, "Comprobando") } } }
        catch (_: ZipException) { throw Fallo("Archivo dañado") } catch (_: EOFException) { throw Fallo("El archivo está cortado (incompleto)") }
    }

    /** Recorre las piezas; [destino] dice dónde escribir cada una (null = solo leerla). */
    private fun recorrer(f: File, clave: String, t: Tarea, destino: (String, Boolean, Long) -> File?): Int = abrir(f, clave) { a ->
        val buf = ByteBuffer.allocateDirect(1 shl 18); var n = 0; var hecho = 0L
        while (true) {
            val e = Archive.readNextHeader(a); if (e == 0L) break
            val tipo = ArchiveEntry.filetype(e); val nom = nombre(e, f)
            if (tipo != ArchiveEntry.AE_IFREG && tipo != ArchiveEntry.AE_IFDIR && tipo != 0) continue       // enlaces y dispositivos: fuera
            val dir = tipo == ArchiveEntry.AE_IFDIR; val fecha = ArchiveEntry.mtime(e)
            val o = destino(nom, dir, ArchiveEntry.size(e))
            if (dir) continue
            n++
            val s = o?.let { FileOutputStream(it) }
            try {
                while (true) {
                    buf.clear(); Archive.readData(a, buf); buf.flip()
                    if (!buf.hasRemaining()) break
                    hecho += buf.remaining(); t.paso(hecho, 0, nom)
                    s?.channel?.let { c -> while (buf.hasRemaining()) c.write(buf) }
                }
            } finally { s?.close() }
            if (o != null && fecha > 0) o.setLastModified(fecha * 1000)
        }
        n
    }

    /** Extrae en una carpeta nueva; si algo falla no deja nada a medias. [solo] = una única pieza. */
    fun extraer(f: File, destino: File, clave: String, t: Tarea, solo: String? = null): File {
        revisarGz(f, t)
        val base = f.name.replace(Regex("\\.(tar\\.\\w+|\\w+)$"), "").ifEmpty { "extraido" }
        val d = libre(destino, base)
        if (!d.mkdir()) throw Fallo("No se pudo crear ${d.name}")
        try {
            val raiz = d.canonicalPath + File.separator; var uno: File? = null
            recorrer(f, clave, t) { nom, dir, tam ->
                if (solo != null && nom != solo) return@recorrer null
                val limpio = nom.replace('\\', '/').trimStart('/')
                val o = File(d, limpio)
                // Un archivo malicioso puede llevar rutas ../ para escribir fuera
                if (!(o.canonicalPath + File.separator).startsWith(raiz)) throw Fallo("Lleva rutas peligrosas ($nom): no lo extraigo")
                if (tam > destino.usableSpace) throw Fallo("No hay espacio para $nom (${bytes(tam)})")
                if (dir) { o.mkdirs(); null } else { o.parentFile?.mkdirs(); uno = o; o }
            }
            if (solo == null) return d
            val x = uno ?: throw Fallo("No encontré esa pieza")
            val fin = libre(destino, x.name)
            if (!x.renameTo(fin)) throw Fallo("No se pudo guardar ${x.name}")
            borrar(d); return fin
        } catch (e: Exception) { borrar(d); throw e }
    }

    /** [nivel] 0..9. La contraseña solo vale para ZIP. */
    fun crear(l: List<File>, salida: File, fmt: Formato, nivel: Int, clave: String, t: Tarea) {
        if (clave.isNotEmpty() && fmt != Formato.ZIP) throw Fallo("La contraseña solo se puede poner en ZIP")
        val total = l.sumOf { tamano(it) }; var hecho = 0L
        seguro(salida) { tmp ->
            Os.setenv("TMPDIR", salida.parent, true)        // el 7z se prepara en un temporal grande
            val a = Archive.writeNew()
            try {
                Archive.setCharset(a, b("UTF-8"))
                when (fmt) {
                    Formato.ZIP -> Archive.writeSetFormatZip(a)
                    Formato.SIETE -> Archive.writeSetFormat7zip(a)
                    Formato.TGZ -> { Archive.writeSetFormatPaxRestricted(a); Archive.writeAddFilterGzip(a) }
                    Formato.TXZ -> { Archive.writeSetFormatPaxRestricted(a); Archive.writeAddFilterXz(a) }
                }
                Archive.writeSetOption(a, null, b("compression-level"), b("$nivel"))
                if (clave.isNotEmpty()) { Archive.writeSetFormatOption(a, b("zip"), b("encryption"), b("aes256")); Archive.writeSetPassphrase(a, b(clave)) }
                Archive.writeOpenFileName(a, b(tmp.path))
                val buf = ByteBuffer.allocateDirect(1 shl 18)
                fun mete(f: File, n: String) {
                    if (java.nio.file.Files.isSymbolicLink(f.toPath())) return
                    val dir = f.isDirectory; val tam = if (dir) 0 else f.length(); val e = ArchiveEntry.new1()
                    try {
                        ArchiveEntry.setPathname(e, b(if (dir) "$n/" else n))
                        ArchiveEntry.setFiletype(e, if (dir) ArchiveEntry.AE_IFDIR else ArchiveEntry.AE_IFREG)
                        ArchiveEntry.setPerm(e, if (dir) 493 else 420); ArchiveEntry.setSize(e, tam); ArchiveEntry.setMtime(e, f.lastModified() / 1000, 0)
                        Archive.writeHeader(a, e)
                    } finally { ArchiveEntry.free(e) }
                    if (dir) { Archive.writeFinishEntry(a); f.listFiles()?.sortedWith { x, y -> natural(x.name, y.name) }?.forEach { mete(it, "$n/${it.name}") }; return }
                    var q = tam
                    FileInputStream(f).channel.use { c ->
                        while (q > 0) {
                            buf.clear(); if (q < buf.capacity()) buf.limit(q.toInt())
                            val k = c.read(buf); if (k < 0) throw Fallo("${f.name} cambió mientras se comprimía")
                            buf.flip(); q -= k; hecho += k
                            while (buf.hasRemaining()) Archive.writeData(a, buf)
                            t.paso(hecho, total, f.name)
                        }
                    }
                    Archive.writeFinishEntry(a)
                }
                l.forEach { mete(it, it.name) }
                Archive.writeClose(a)
            } catch (e: ArchiveException) { throw Fallo("No se pudo comprimir: ${e.message}") } finally { Archive.free(a) }
        }
    }
}
