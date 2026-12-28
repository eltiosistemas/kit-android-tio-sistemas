// Compartir archivos con otras apps, miniaturas y Termux
package com.tiosistemas.explorador

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.media.ThumbnailUtils
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.LruCache
import android.util.Size
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

// --------------------------------------------------------------------- prestar archivos
/** Solo lectura y solo lo que el usuario abre o comparte (permiso por archivo). */
class Proveedor : ContentProvider() {
    companion object {
        fun uri(f: File): Uri = Uri.Builder().scheme("content").authority("com.tiosistemas.explorador.archivos").path(f.path).build()
    }

    private fun archivo(u: Uri): File {
        val f = File(u.path ?: throw FileNotFoundException()).canonicalFile
        // Nunca los datos internos de esta app
        val mios = listOfNotNull(context!!.dataDir, context!!.cacheDir.parentFile).map { it.canonicalPath }
        if (mios.any { f.path == it || f.path.startsWith("$it/") } || !f.isFile) throw FileNotFoundException(f.name)
        return f
    }

    override fun onCreate() = true
    override fun openFile(u: Uri, modo: String): ParcelFileDescriptor {
        if (modo != "r") throw FileNotFoundException("Solo lectura")
        return ParcelFileDescriptor.open(archivo(u), ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun getType(u: Uri) = mime(File(u.path.orEmpty()))
    override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor {
        val f = archivo(u)
        val cols = (p ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).filter { it == OpenableColumns.DISPLAY_NAME || it == OpenableColumns.SIZE }
        return MatrixCursor(cols.toTypedArray()).apply { addRow(cols.map { if (it == OpenableColumns.SIZE) f.length() else f.name }) }
    }
    override fun insert(u: Uri, v: ContentValues?): Uri? = null
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
    override fun delete(u: Uri, s: String?, a: Array<out String>?) = 0
}

fun mime(f: File): String {
    val e = extDe(f.name)
    return MimeTypeMap.getSingleton().getMimeTypeFromExtension(e) ?: when (Tipo.de(e)) {
        Tipo.CODIGO -> "text/plain"
        Tipo.IMAGEN -> "image/*"
        Tipo.VIDEO -> "video/*"
        Tipo.AUDIO -> "audio/*"
        else -> if (e in setOf("log", "md", "csv")) "text/plain" else "application/octet-stream"
    }
}

// --------------------------------------------------------------------- icono dibujado de cada tipo
class IconoTipo(private val e: Elem) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val c = e.tipo.color

    override fun draw(g: Canvas) {
        val w = bounds.width().toFloat(); val h = bounds.height().toFloat(); val l = minOf(w, h)
        g.save(); g.translate(bounds.left + (w - l) / 2, bounds.top + (h - l) / 2); g.scale(l / 48f, l / 48f)
        p.style = Paint.Style.FILL
        if (e.dir) {
            p.color = mezcla(c, Color.BLACK, 0.35f)
            g.drawRoundRect(4f, 9f, 24f, 24f, 4f, 4f, p); g.drawRoundRect(4f, 13f, 44f, 34f, 4f, 4f, p)
            p.color = c; g.drawRoundRect(4f, 18f, 44f, 40f, 4f, 4f, p)
            p.color = 0x40FFFFFF; g.drawRoundRect(4f, 18f, 44f, 20f, 2f, 2f, p)
        } else {
            val hoja = Path().apply { moveTo(13f, 3f); lineTo(29f, 3f); lineTo(40f, 14f); lineTo(40f, 41f); quadTo(40f, 45f, 36f, 45f); lineTo(13f, 45f); quadTo(9f, 45f, 9f, 41f); lineTo(9f, 7f); quadTo(9f, 3f, 13f, 3f); close() }
            p.color = mezcla(c, 0xFF15181F.toInt(), 0.78f); g.drawPath(hoja, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = 1.6f; p.color = c; g.drawPath(hoja, p)
            p.style = Paint.Style.FILL; g.drawPath(Path().apply { moveTo(29f, 3f); lineTo(40f, 14f); lineTo(32f, 14f); quadTo(29f, 14f, 29f, 11f); close() }, p)
            val t = e.ext.take(4).uppercase().ifEmpty { "?" }
            p.typeface = Typeface.DEFAULT_BOLD; p.textAlign = Paint.Align.CENTER; p.textSize = if (t.length > 3) 9.5f else 11.5f
            g.drawText(t, 24.5f, 33f, p)
        }
        g.restore()
    }
    private fun mezcla(a: Int, b: Int, k: Float) = Color.rgb((Color.red(a) * (1 - k) + Color.red(b) * k).toInt(), (Color.green(a) * (1 - k) + Color.green(b) * k).toInt(), (Color.blue(a) * (1 - k) + Color.blue(b) * k).toInt())
    override fun setAlpha(a: Int) { p.alpha = a }
    override fun setColorFilter(f: ColorFilter?) { p.colorFilter = f }
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

// --------------------------------------------------------------------- miniaturas
fun imagen(f: File, lado: Int): Bitmap? = try {
    if (Build.VERSION.SDK_INT >= 28) ImageDecoder.decodeBitmap(ImageDecoder.createSource(f)) { d, i, _ ->
        val k = maxOf(i.size.width, i.size.height).toFloat() / lado
        if (k > 1) d.setTargetSize(maxOf(1, (i.size.width / k).toInt()), maxOf(1, (i.size.height / k).toInt()))
        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    } else {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        var s = 1
        while (maxOf(o.outWidth, o.outHeight) / (s * 2) >= lado) s *= 2
        BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s })?.let { b ->
            val g = when (ExifInterface(f.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) { 6 -> 90f; 3 -> 180f; 8 -> 270f; else -> 0f }
            if (g == 0f) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(g) }, true)
        }
    }
} catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }

fun iconoApk(c: Context, f: File): Drawable? = try {
    c.packageManager.getPackageArchiveInfo(f.path, 0)?.applicationInfo?.let { it.sourceDir = f.path; it.publicSourceDir = f.path; it.loadIcon(c.packageManager) }
} catch (_: Exception) { null }

fun aBitmap(d: Drawable, lado: Int): Bitmap = Bitmap.createBitmap(lado, lado, Bitmap.Config.ARGB_8888).also { d.setBounds(0, 0, lado, lado); d.draw(Canvas(it)) }

fun paginaPdf(r: PdfRenderer, i: Int, ancho: Int): Bitmap = r.openPage(i).use { p ->
    val b = Bitmap.createBitmap(ancho, (ancho.toFloat() * p.height / p.width).toInt().coerceIn(1, ancho * 4), Bitmap.Config.ARGB_8888)
    b.eraseColor(Color.WHITE)
    p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
    b
}

class Miniaturas(private val c: Context, private val lado: Int) {
    private val ui = Handler(Looper.getMainLooper())
    // Lo último pedido es lo que se está viendo: va primero
    private val hilos = ThreadPoolExecutor(3, 3, 1, TimeUnit.SECONDS, object : LinkedBlockingDeque<Runnable>() { override fun poll() = pollLast(); override fun take(): Runnable = takeLast() })
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 6).toInt()) { override fun sizeOf(k: String, b: Bitmap) = b.allocationByteCount }
    private val malas = HashSet<String>()

    fun tiene(e: Elem) = !e.dir && (e.tipo == Tipo.IMAGEN && e.ext != "svg" || e.tipo == Tipo.VIDEO || e.tipo == Tipo.AUDIO || e.ext == "apk" || e.ext == "pdf")
    private fun clave(e: Elem) = "${e.ruta}|${e.fecha}|${e.tam}"
    fun ya(e: Elem): Bitmap? = cache.get(clave(e))

    /** [sigue] se mira en el hilo principal: false si la fila ya enseña otra cosa. */
    fun pedir(e: Elem, sigue: () -> Boolean, listo: (Bitmap) -> Unit) {
        val k = clave(e)
        if (k in malas) return
        ui.postDelayed({
            if (sigue()) hilos.execute {
                val b = cache.get(k) ?: crear(e)
                if (b != null) cache.put(k, b)
                ui.post { if (b == null) malas.add(k) else if (sigue()) listo(b) }
            }
        }, 40)      // al deslizar rápido no se pide nada
    }

    private fun crear(e: Elem): Bitmap? = try {
        when {
            e.tipo == Tipo.IMAGEN -> imagen(e.archivo, lado)
            e.tipo == Tipo.VIDEO -> if (Build.VERSION.SDK_INT >= 29) ThumbnailUtils.createVideoThumbnail(e.archivo, Size(lado, lado), null)
                else @Suppress("DEPRECATION") ThumbnailUtils.createVideoThumbnail(e.ruta, MediaStore.Video.Thumbnails.MINI_KIND)
            e.tipo == Tipo.AUDIO -> caratula(e.archivo, lado)
            e.ext == "apk" -> iconoApk(c, e.archivo)?.let { aBitmap(it, lado) }
            else -> ParcelFileDescriptor.open(e.archivo, ParcelFileDescriptor.MODE_READ_ONLY).use { d -> PdfRenderer(d).use { paginaPdf(it, 0, lado) } }
        }
    } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }

    fun cerrar() { ui.removeCallbacksAndMessages(null); hilos.shutdownNow() }
}

fun caratula(f: File, lado: Int): Bitmap? {
    val r = MediaMetadataRetriever()
    try {
        r.setDataSource(f.path)
        val b = r.embeddedPicture ?: return null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(b, 0, b.size, o)
        return BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = maxOf(1, minOf(o.outWidth, o.outHeight) / lado) })
    } catch (_: Exception) { return null } finally { r.release() }
}

// --------------------------------------------------------------------- Termux
object Termux {
    const val PERMISO = "com.termux.permission.RUN_COMMAND"
    private const val USR = "/data/data/com.termux/files/usr/bin"
    /** Lo que hay que pegar una vez en Termux para que acepte órdenes de esta app. */
    const val PREPARAR = "mkdir -p ~/.termux && printf '\\nallow-external-apps = true\\n' >> ~/.termux/termux.properties && termux-reload-settings && termux-setup-storage"

    fun instalado(c: Context) = try { c.packageManager.getPackageInfo("com.termux", 0); true } catch (_: PackageManager.NameNotFoundException) { false }
    fun permitido(c: Context) = c.checkSelfPermission(PERMISO) == PackageManager.PERMISSION_GRANTED
    fun comillas(s: String) = "'" + s.replace("'", "'\\''") + "'"

    fun orden(f: File): String? = when (extDe(f.name)) {
        "sh", "bash" -> "bash"
        "py" -> "python"
        "js", "mjs" -> "node"
        "php" -> "php"
        "rb" -> "ruby"
        "lua" -> "lua"
        else -> null
    }

    /** Abre una sesión en [dir]. Con [programa], lo lanza con [f] y deja la terminal abierta al terminar. */
    fun lanzar(c: Context, dir: File, programa: String? = null, f: File? = null) {
        val i = Intent("com.termux.RUN_COMMAND").setClassName("com.termux", "com.termux.app.RunCommandService")
            .putExtra("com.termux.RUN_COMMAND_PATH", "$USR/bash")
            .putExtra("com.termux.RUN_COMMAND_WORKDIR", dir.path)
            .putExtra("com.termux.RUN_COMMAND_BACKGROUND", false)
            .putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "0")
        // El nombre del archivo va como argumento aparte: nunca se interpreta como orden
        i.putExtra("com.termux.RUN_COMMAND_ARGUMENTS", if (programa == null || f == null) arrayOf("-l")
            else arrayOf("-lc", "$programa \"\$1\"; r=\$?; echo; echo \"[fin: \$r]\"; exec bash -l", "explorador", f.path))
        c.startForegroundService(i)
        Handler(Looper.getMainLooper()).postDelayed({ abrir(c) }, 500)
    }

    fun abrir(c: Context) = c.packageManager.getLaunchIntentForPackage("com.termux")?.let { c.startActivity(it); true } ?: false
}
