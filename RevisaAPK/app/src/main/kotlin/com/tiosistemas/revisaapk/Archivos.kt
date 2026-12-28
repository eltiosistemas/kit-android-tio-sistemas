// Recorre la memoria del móvil, y abre, comparte o tira archivos. Igual en Buscador y QueOcupa.
package com.tiosistemas.revisaapk

import android.Manifest
import android.content.ClipData
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ThumbnailUtils
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.provider.Settings
import android.util.Size
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.DirectoryIteratorException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.util.Collections
import java.util.concurrent.ForkJoinPool
import java.util.concurrent.RecursiveAction

const val CARPETA_PAPELERA = ".Papelera_Explorador"

enum class Tipo(val titulo: String, vararg val ext: String) {
    FOTO("Fotos", "jpg", "jpeg", "png", "gif", "bmp", "webp", "heic", "heif", "tif", "tiff", "svg", "dng", "raw", "cr2", "nef", "psd", "avif", "ico"),
    VIDEO("Vídeos", "mp4", "mkv", "avi", "mov", "wmv", "flv", "webm", "m4v", "mpg", "mpeg", "3gp", "ts"),
    AUDIO("Audio", "mp3", "wav", "flac", "aac", "ogg", "m4a", "wma", "opus", "mid", "midi", "amr"),
    DOC("Documentos", "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "rtf", "odt", "ods", "odp", "csv", "md", "epub", "xps", "json", "xml", "html", "log"),
    APK("Instaladores APK", "apk", "apks", "xapk", "apkm"),
    ZIP("Comprimidos", "zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "zst", "iso", "img", "cab", "jar"),
    OTRO("Otros");
    companion object { private val DE = entries.flatMap { t -> t.ext.map { it to t } }.toMap(); fun de(nombre: String) = DE[extDe(nombre)] ?: OTRO }
}
fun extDe(n: String): String { val i = n.lastIndexOf('.'); return if (i > 0) n.substring(i + 1).lowercase() else "" }

/** Un archivo o carpeta. El tamaño de una carpeta es la suma de todo lo de dentro. */
class Nodo(val padre: Nodo?, val nombre: String, val dir: Boolean, @Volatile var tam: Long, val fecha: Long) {
    val hijos: MutableList<Nodo> = if (dir) ArrayList() else Collections.emptyList()
    var cuantos = 0
    /** Empieza por punto, o está dentro de una carpeta que empieza por punto (miniaturas, papelera de Android...). */
    val oculto: Boolean = padre != null && (nombre.startsWith(".") || padre.oculto)
    val ruta: String by lazy(LazyThreadSafetyMode.PUBLICATION) { if (padre == null) nombre else padre.ruta + "/" + nombre }
    val tipo get() = if (dir) Tipo.OTRO else Tipo.de(nombre)
    override fun equals(other: Any?) = other is Nodo && other.dir == dir && other.ruta == ruta
    override fun hashCode() = ruta.hashCode()
}
/** Lee todo lo que cuelga de [raiz], repartido entre varios hilos. No sigue enlaces ni entra en la papelera. */
fun recorre(raiz: File, sigue: () -> Boolean = { true }, van: (Int) -> Unit = {}): Nodo {
    val r = Nodo(null, raiz.path, true, 0, raiz.lastModified()); val n = java.util.concurrent.atomic.AtomicInteger()
    class Tarea(val c: Nodo, val p: Path) : RecursiveAction() { override fun compute() { if (!sigue()) return; val sub = ArrayList<Tarea>()
        try { Files.newDirectoryStream(p).use { d -> for (x in d) { val a = try { Files.readAttributes(x, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS) } catch (_: IOException) { continue } catch (_: SecurityException) { continue }
            val nom = x.fileName.toString(); if (a.isSymbolicLink || c.padre == null && nom == CARPETA_PAPELERA) continue; val h = Nodo(c, nom, a.isDirectory, if (a.isDirectory) 0 else a.size(), a.lastModifiedTime().toMillis()); c.hijos += h; if (h.dir) sub += Tarea(h, x); n.incrementAndGet().let { if (it % 1000 == 0) van(it) } } } } catch (_: IOException) {} catch (_: DirectoryIteratorException) {} catch (_: SecurityException) {}
        invokeAll(sub); c.tam = c.hijos.sumOf { it.tam }; c.cuantos = c.hijos.sumOf { if (it.dir) it.cuantos else 1 } } }
    val f = ForkJoinPool(6); try { f.invoke(Tarea(r, raiz.toPath())) } finally { f.shutdown() }; return r
}
fun Nodo.todo(): List<Nodo> { val l = ArrayList<Nodo>(); val p = ArrayDeque<Nodo>(); p += this; while (p.isNotEmpty()) for (h in p.removeLast().hijos) { l += h; if (h.dir) p += h }; return l }
/** Quita un archivo del árbol y descuenta su peso de las carpetas de arriba. */
fun Nodo.quita() { val p = padre ?: return; if (!p.hijos.remove(this)) return; var c: Nodo? = p; val n = if (dir) cuantos else 1; while (c != null) { c.tam -= tam; c.cuantos -= n; c = c.padre } }

fun peso(b: Long): String { fun d(v: Double, u: String) = String.format(java.util.Locale.ROOT, if (v < 10) "%.1f" else "%.0f", v).removeSuffix(".0").replace('.', ',') + " " + u
    return when { b >= 1_000_000_000 -> d(b / 1e9, "GB"); b >= 1_000_000 -> d(b / 1e6, "MB"); b >= 1000 -> d(b / 1e3, "kB"); else -> "$b bytes" } }
fun cuantos(n: Int, uno: String, varios: String = uno + "s") = "$n ${if (n == 1) uno else varios}"

// ---------------------------------------------------------------------- papelera: la misma que usa Explorador
class Tirado(val f: File, val origen: String, val cuando: Long, val tam: Long)
class Papelera(private val raices: List<File>) {
    private fun raizDe(f: File) = raices.filter { f.path.startsWith(it.path + File.separator) }.maxByOrNull { it.path.length }
    fun tira(f: File) { val r = raizDe(f) ?: throw IOException("Ahí no hay papelera"); var i = 0; var d: File; do d = File(r, "$CARPETA_PAPELERA/${System.currentTimeMillis()}_${i++}") while (d.exists())
        if (!File(d, "c").mkdirs()) throw IOException("No se pudo crear la papelera")
        try { File(d, "origen.txt").writeText(f.path); if (!f.renameTo(File(d, "c/${f.name}"))) throw IOException("No se pudo mover ${f.name}") } catch (e: IOException) { File(d, "origen.txt").delete(); File(d, "c").delete(); d.delete(); throw e } }
    fun ver(): List<Tirado> = raices.flatMap { r -> File(r, CARPETA_PAPELERA).listFiles().orEmpty().mapNotNull { d -> val f = File(d, "c").listFiles()?.firstOrNull() ?: return@mapNotNull null; val o = try { File(d, "origen.txt").readText() } catch (_: IOException) { return@mapNotNull null }; Tirado(f, o, d.name.substringBefore('_').toLongOrNull() ?: 0, if (f.isDirectory) recorre(f).tam else f.length()) } }.sortedByDescending { it.cuando }
    /** Vuelve a su sitio; si ya hay otro con ese nombre, le pone (2). */
    fun restaura(t: Tirado): File { val o = File(t.origen); val dir = o.parentFile ?: throw IOException("No sé dónde estaba"); if (raizDe(o) == null) throw IOException("Ese sitio ya no existe"); dir.mkdirs(); var d = o; var i = 2; while (d.exists()) d = File(dir, "${o.nameWithoutExtension} (${i++})${if (o.extension.isEmpty()) "" else "." + o.extension}"); if (!t.f.renameTo(d)) throw IOException("No se pudo restaurar ${o.name}"); cierra(t); return d }
    /** Borra para siempre, y solo cosas que estén dentro de la papelera. */
    fun borra(t: Tirado) { val e = t.f.parentFile?.parentFile ?: return; if (e.parentFile?.name != CARPETA_PAPELERA) throw IOException("Eso no está en la papelera"); if (!t.f.deleteRecursively()) throw IOException("No se pudo borrar ${t.f.name}"); cierra(t) }
    private fun cierra(t: Tirado) { val e = t.f.parentFile?.parentFile ?: return; File(e, "origen.txt").delete(); File(e, "c").delete(); e.delete() }
}

// ---------------------------------------------------------------------- Android
fun Context.raices(): List<File> = getExternalFilesDirs(null).filterNotNull().mapNotNull { d -> d.path.indexOf("/Android/").takeIf { it > 0 }?.let { File(d.path.substring(0, it)) } }.distinct()
fun Context.veArchivos() = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager() else checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
fun Pantalla.pideArchivos() { if (Build.VERSION.SDK_INT >= 30) try { startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))) } catch (_: android.content.ActivityNotFoundException) { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) } else requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE), 1) }
fun mime(n: String) = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extDe(n)) ?: when (Tipo.de(n)) { Tipo.FOTO -> "image/*"; Tipo.VIDEO -> "video/*"; Tipo.AUDIO -> "audio/*"; Tipo.DOC -> "text/plain"; else -> "application/octet-stream" }
fun Context.abreCon(ruta: String) = Intent(Intent.ACTION_VIEW).setDataAndType(Proveedor.uri(this, ruta), mime(ruta)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
fun Context.manda(l: List<String>): Intent { val u = ArrayList(l.map { Proveedor.uri(this, it) }); val i = if (u.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, u[0]) else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, u); i.type = l.map { mime(it) }.distinct().singleOrNull() ?: "*/*"; i.clipData = ClipData.newRawUri(null, u[0]).apply { u.drop(1).forEach { addItem(ClipData.Item(it)) } }; return Intent.createChooser(i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null) }
fun miniatura(ruta: String, px: Int): Bitmap? { val f = File(ruta); return when (Tipo.de(f.name)) { Tipo.FOTO -> if (Build.VERSION.SDK_INT >= 29) ThumbnailUtils.createImageThumbnail(f, Size(px, px), null) else BitmapFactory.decodeFile(ruta, BitmapFactory.Options().apply { inSampleSize = 16 }); Tipo.VIDEO -> if (Build.VERSION.SDK_INT >= 29) ThumbnailUtils.createVideoThumbnail(f, Size(px, px), null) else null; else -> null } }

/** Presta a otras apps solo los archivos que tú abres o compartes. */
class Proveedor : ContentProvider() {
    companion object { fun uri(c: Context, ruta: String): Uri = Uri.Builder().scheme("content").authority(c.packageName + ".archivos").path(ruta).build() }
    private fun archivo(u: Uri): File { val f = File(u.path ?: throw FileNotFoundException()).canonicalFile; val mios = listOfNotNull(context!!.dataDir, context!!.cacheDir.parentFile).map { it.canonicalPath }; if (mios.any { f.path == it || f.path.startsWith("$it/") } || !f.isFile) throw FileNotFoundException(f.name); return f }
    override fun onCreate() = true
    override fun openFile(u: Uri, modo: String): ParcelFileDescriptor { if (modo != "r") throw FileNotFoundException("Solo lectura"); return ParcelFileDescriptor.open(archivo(u), ParcelFileDescriptor.MODE_READ_ONLY) }
    override fun getType(u: Uri) = mime(u.path.orEmpty())
    override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor { val f = archivo(u); val c = (p ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).filter { it == OpenableColumns.DISPLAY_NAME || it == OpenableColumns.SIZE }; return MatrixCursor(c.toTypedArray()).apply { addRow(c.map { if (it == OpenableColumns.SIZE) f.length() else f.name }) } }
    override fun insert(u: Uri, v: ContentValues?): Uri? = null
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
    override fun delete(u: Uri, s: String?, a: Array<out String>?) = 0
}
