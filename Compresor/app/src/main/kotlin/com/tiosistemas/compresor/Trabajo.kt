// La cola: hace los trabajos uno a uno y sigue aunque salgas de la app, con un aviso arriba.
package com.tiosistemas.compresor

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.MediaStore
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/** Una foto o un vídeo. [propio]: su dirección en la galería, si la tiene. */
data class Cosa(val uri: Uri, val nombre: String, val tam: Long, val fecha: Long, val video: Boolean, val propio: Uri?, val ancho: Int = 0, val alto: Int = 0, val us: Long = 0, val carpeta: String = "")
class Tarea(val c: Cosa, val modo: Modo, val mb: Int, val sonido: Boolean) { @Volatile var parte = 0f; var copia: Uri? = null; var pesa = 0L; var error = ""; var tirado = false; val ahorra get() = c.tam - pesa }

object Trabajo { val cola = ArrayList<Tarea>(); val hechas = ArrayList<Tarea>(); @Volatile var actual: Tarea? = null; @Volatile private var para = false; private var andando = false; var cambia: (() -> Unit)? = null; private val h = Handler(Looper.getMainLooper())
    private fun avisa() { h.post { cambia?.invoke() } }
    fun mete(c: Context, l: List<Tarea>) { synchronized(this) { cola += l }; c.startForegroundService(Intent(c, Servicio::class.java)); avisa() }
    fun paraTodo() { synchronized(this) { cola.clear() }; para = true; avisa() }
    fun quita(t: Tarea) { synchronized(this) { cola.remove(t) }; avisa() }
    fun arranca(s: Servicio) { synchronized(this) { if (andando) return; andando = true }; para = false
        thread { var ultimo = 0L; while (true) { val t = synchronized(this) { (if (cola.isEmpty()) null else cola.removeAt(0)).also { actual = it; if (it == null) andando = false } } ?: break; para = false; avisa(); s.dice(t)
            try { una(s, t, { !para }) { p -> t.parte = p; val a = System.currentTimeMillis(); if (a - ultimo > 700) { ultimo = a; avisa(); s.dice(t) } } } catch (e: IOException) { t.error = e.message ?: "Falló" } catch (_: OutOfMemoryError) { t.error = "Es demasiado grande para este móvil" } catch (e: RuntimeException) { t.error = "No se pudo: ${e.message ?: "formato raro"}" }
            synchronized(this) { hechas.add(0, t) }; actual = null; avisa() }
            h.post { synchronized(this) { if (!andando) s.acaba() }; avisa() } } }

    private fun una(c: Context, t: Tarea, sigue: () -> Boolean, van: (Float) -> Unit) { val r = c.contentResolver; val libre = Environment.getExternalStorageDirectory().usableSpace; if (libre < t.c.tam + 150_000_000) throw IOException("No queda sitio en el móvil: hacen falta ${peso(t.c.tam + 150_000_000)} libres")
        if (t.c.video) { val v = mideVideo(c, t.c.uri, t.c.tam); val p = plan(v, t.modo, t.mb, t.sonido) ?: throw IOException(if (t.modo == Modo.TOPE && t.mb * 1_000_000L < t.c.tam) "No cabe en ${t.mb} MB sin destrozarlo" else "Ya va muy comprimido: así no ganarías casi nada")
            deja(c, t, "mp4", "video/mp4", { u -> r.openFileDescriptor(u, "rw")!!.use { d -> comprime(c, t.c.uri, d.fileDescriptor, v, p, t.sonido, sigue, van) }; r.openFileDescriptor(u, "rw")!!.use { d -> if (t.c.fecha > 0) java.io.FileOutputStream(d.fileDescriptor).channel.use { s -> FileInputStream(d.fileDescriptor).channel.use { e -> ponFecha(LeeYEscribe(e, s), t.c.fecha) } } } }) { u -> compruebaVideo(c, u, v, t.sonido) }
        } else { val b = leeFoto(c, t.c.uri, t.modo.foto); van(.5f); val (f, ext) = formatoFoto(b)
            deja(c, t, ext, if (ext == "jpg") "image/jpeg" else "image/webp", { u -> r.openOutputStream(u, "w")!!.use { if (!b.compress(f, t.modo.calidad, it)) throw IOException("No se pudo guardar") }; if (ext == "jpg" && t.c.fecha > 0) r.openFileDescriptor(u, "rw")!!.use { d -> ExifInterface(d.fileDescriptor).apply { val x = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.ROOT).format(Date(t.c.fecha)); setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, x); setAttribute(ExifInterface.TAG_DATETIME, x); setAttribute(ExifInterface.TAG_ORIENTATION, "1"); if (Build.VERSION.SDK_INT >= 30) SimpleDateFormat("XXX", Locale.ROOT).format(Date(t.c.fecha)).replace("Z", "+00:00").let { z -> setAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, z); setAttribute(ExifInterface.TAG_OFFSET_TIME, z) }; saveAttributes() } } }) { u -> val n = leeFoto(c, u, 64); if (n.width < 1) throw IOException("La copia no se veía bien") } } }

    /** Crea la copia, la comprueba y solo entonces la enseña en la galería. Si algo falla, la borra. */
    @SuppressLint("InlinedApi") private fun deja(c: Context, t: Tarea, ext: String, mime: String, haz: (Uri) -> Unit, mira: (Uri) -> Unit) { val r = c.contentResolver; val v = t.c.video; val dir = if (v) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES; val n = nombreNuevo(t.c.nombre, ext)
        val val0 = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, n); put(MediaStore.MediaColumns.MIME_TYPE, mime); if (Build.VERSION.SDK_INT >= 29) { put(MediaStore.MediaColumns.RELATIVE_PATH, "$dir/Compresor"); put(MediaStore.MediaColumns.IS_PENDING, 1) } else @Suppress("DEPRECATION") { val d = File(Environment.getExternalStoragePublicDirectory(dir), "Compresor").apply { mkdirs() }; var f = File(d, n); var i = 2; while (f.exists()) f = File(d, nombreNuevo(t.c.nombre, "").removeSuffix(".") + "-${i++}.$ext"); put(MediaStore.MediaColumns.DATA, f.path) } }
        val u = r.insert(if (v) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI, val0) ?: throw IOException("No hay sitio o permiso para guardar")
        try { haz(u); mira(u); t.pesa = r.openFileDescriptor(u, "r")!!.use { it.statSize }; if (t.pesa > t.c.tam * .9) throw IOException("Ya estaba muy comprimid${if (v) "o" else "a"}: la copia salía casi igual, así que la he descartado"); if (t.modo == Modo.TOPE && t.pesa > t.mb * 1_000_000L) throw IOException("Salía de ${peso(t.pesa)}, más de lo que pediste. Prueba con más MB")
            if (Build.VERSION.SDK_INT >= 29) r.update(u, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null); t.copia = u; t.parte = 1f } catch (e: Throwable) { r.delete(u, null, null); throw e } }
}
/** Android da un canal para leer y otro para escribir; aquí van juntos. */
private class LeeYEscribe(private val e: java.nio.channels.FileChannel, private val s: java.nio.channels.FileChannel) : java.nio.channels.SeekableByteChannel { private var p = 0L
    override fun read(b: java.nio.ByteBuffer) = e.read(b, p).also { if (it > 0) p += it }; override fun write(b: java.nio.ByteBuffer) = s.write(b, p).also { p += it }; override fun position() = p; override fun position(n: Long) = apply { p = n }; override fun size() = e.size(); override fun truncate(n: Long) = throw UnsupportedOperationException(); override fun isOpen() = true; override fun close() {} }

class Servicio : Service() { private var luz: PowerManager.WakeLock? = null
    override fun onBind(i: Intent?) = null
    override fun onCreate() { super.onCreate(); getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("trabajo", "Compresión en marcha", NotificationManager.IMPORTANCE_LOW)) }
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int { val n = aviso("Preparando…", 0f)
        when { Build.VERSION.SDK_INT >= 35 -> startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING); Build.VERSION.SDK_INT >= 29 -> startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC); else -> startForeground(1, n) }
        if (i?.action == "para") Trabajo.paraTodo(); if (luz == null) luz = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "compresor:trabajo").apply { acquire(6 * 3_600_000L) }; Trabajo.arranca(this); return START_NOT_STICKY }
    override fun onTimeout(id: Int, tipo: Int) { Trabajo.paraTodo(); acaba() }
    private fun aviso(t: String, p: Float): Notification = Notification.Builder(this, "trabajo").setSmallIcon(R.drawable.ic_barra).setContentTitle(t).setContentText("${(p * 100).toInt()} %" + Trabajo.cola.size.let { if (it > 0) " · faltan $it más" else "" }).setProgress(100, (p * 100).toInt(), p == 0f).setOngoing(true).setOnlyAlertOnce(true).setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)).addAction(Notification.Action.Builder(null, "Parar", PendingIntent.getService(this, 1, Intent(this, Servicio::class.java).setAction("para"), PendingIntent.FLAG_IMMUTABLE)).build()).build()
    fun dice(t: Tarea) { getSystemService(NotificationManager::class.java).notify(1, aviso("Comprimiendo ${t.c.nombre}", t.parte)) }
    fun acaba() { luz?.let { if (it.isHeld) it.release() }; luz = null; @Suppress("DEPRECATION") stopForeground(true); stopSelf() }
}
