// Las pantallas: tu galería, lo que delata algo de ti, y la ficha con todos los datos de un archivo.
package com.tiosistemas.metadatos

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ContentUris
import android.content.ContentValues
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Size
import android.webkit.MimeTypeMap
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** Un archivo que se puede mirar. [propio]: su dirección en la galería, si la tiene; hace falta para mandarlo a la papelera. */
data class Cosa(val uri: Uri, val nombre: String, val tam: Long, val fecha: Long, val video: Boolean, val propio: Uri?)
private class Abierto(val c: Cosa) { var ficha: Ficha? = null; var error = "" }
private class Lote(val l: List<Cosa>)

class MainActivity : Pantalla() {
    override val nombre = "Metadatos"; override val version = "1.0"; override val nombres = listOf("Galería", "Me delatan")
    private var cosas = listOf<Cosa>(); private var cargada = false; private var que = 0; private var avance = ""; private lateinit var bQue: TextView; private lateinit var fArriba: LinearLayout
    private val vistas = java.util.concurrent.ConcurrentHashMap<Uri, Set<Delata>>(); @Volatile private var revisa = false; @Volatile private var limpiando = false; private var guardar = ""; private var alTirar: List<Uri> = emptyList()

    override fun onCreate(s: Bundle?) { super.onCreate(s); if (s == null) recibe(intent) }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); recibe(i) }
    override fun onResume() { super.onResume(); if (!limpiando) carga() }
    override fun onDestroy() { super.onDestroy(); revisa = false }

    // ------------------------------------------------------------------ permisos y galería
    private fun tiene(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    private fun veLugar() = Build.VERSION.SDK_INT < 29 || tiene(Manifest.permission.ACCESS_MEDIA_LOCATION)
    private fun veFotos() = if (Build.VERSION.SDK_INT >= 33) tiene(Manifest.permission.READ_MEDIA_IMAGES) || tiene(Manifest.permission.READ_MEDIA_VIDEO) || Build.VERSION.SDK_INT >= 34 && tiene(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) else tiene(Manifest.permission.READ_EXTERNAL_STORAGE)
    private fun pide() { val l = ArrayList<String>(); if (Build.VERSION.SDK_INT >= 33) { l += Manifest.permission.READ_MEDIA_IMAGES; l += Manifest.permission.READ_MEDIA_VIDEO; if (Build.VERSION.SDK_INT >= 34) l += Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED } else l += Manifest.permission.READ_EXTERNAL_STORAGE; if (Build.VERSION.SDK_INT < 29) l += Manifest.permission.WRITE_EXTERNAL_STORAGE else l += Manifest.permission.ACCESS_MEDIA_LOCATION; requestPermissions(l.toTypedArray(), 1) }
    override fun onRequestPermissionsResult(n: Int, p: Array<String>, r: IntArray) { super.onRequestPermissionsResult(n, p, r); if (p.isNotEmpty() && !veFotos() && p.none { shouldShowRequestPermissionRationale(it) }) lanza(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))); vistas.clear(); carga() }

    private fun carga() { if (!veFotos()) { cosas = emptyList(); cargada = true; pinta(); return }
        thread { val l = ArrayList<Cosa>(); val base = MediaStore.Files.getContentUri("external"); val t = MediaStore.Files.FileColumns.MEDIA_TYPE
            try { contentResolver.query(base, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED, t), "$t IN (1,3)", null, "${MediaStore.MediaColumns.DATE_MODIFIED} DESC")?.use { c -> while (c.moveToNext()) { val v = c.getInt(4) == 3; val u = ContentUris.withAppendedId(if (v) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(0)); l += Cosa(u, c.getString(1).orEmpty(), c.getLong(2), c.getLong(3) * 1000, v, u) } } } catch (_: SecurityException) {}
            h.post { cosas = l; cargada = true; if (!limpiando) pinta() } } }

    /** Lo que llega de fuera: compartido desde la galería o elegido con «Abrir». */
    private fun recibe(i: Intent?) { @Suppress("DEPRECATION") val l = when (i?.action) { Intent.ACTION_SEND -> listOfNotNull(i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)); Intent.ACTION_SEND_MULTIPLE -> i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty().filterNotNull(); else -> emptyList() }; muestra(l) }
    private fun muestra(l: List<Uri>) { if (l.isEmpty()) return
        thread { val c = l.filter { it.scheme == "content" }.map { cosa(it) }; h.post { if (c.isEmpty()) dice("Ese archivo no se puede abrir") else if (c.size == 1) mira(c[0]) else entra(Lote(c)) } } }
    private fun cosa(u: Uri): Cosa { var n = "archivo"; var t = 0L
        try { contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { if (it.moveToFirst()) { n = it.getString(0) ?: n; t = it.getLong(1) } } } catch (_: RuntimeException) {}
        val m = if (Build.VERSION.SDK_INT >= 29) try { if (u.authority == "media" && "picker" !in u.path.orEmpty()) u else MediaStore.getMediaUri(this, u) } catch (_: RuntimeException) { null } else null
        return Cosa(u, n, t, 0, contentResolver.getType(u).orEmpty().startsWith("video"), m) }

    /** Abre el original de verdad. Sin pedirlo así, Android entrega las fotos con la ubicación borrada. */
    private fun <T> abre(c: Cosa, usa: (Fuente) -> T): T { val d = (if (Build.VERSION.SDK_INT >= 29 && c.propio != null && veLugar()) try { contentResolver.openFileDescriptor(MediaStore.setRequireOriginal(c.propio), "r") } catch (_: RuntimeException) { null } catch (_: IOException) { null } else null) ?: contentResolver.openFileDescriptor(c.uri, "r") ?: throw IOException("No se pudo abrir")
        d.use { p -> FileInputStream(p.fileDescriptor).use { s -> val z = try { s.channel.size().also { s.channel.position(0) } } catch (_: IOException) { -1L }
            if (z > 0) return usa(Canal(s.channel)); val b = s.readBytes(); return usa(Memoria(b)) } } }

    // ------------------------------------------------------------------ pintar
    override fun ponControles(l: LinearLayout) { bQue = boton("") { que = (que + 1) % 3; pinta(); lista.setSelection(0) }; fArriba = LinearLayout(this).apply { addView(boton("Abrir un archivo") { try { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), 2) } catch (_: android.content.ActivityNotFoundException) { dice("No hay gestor de archivos") } }, LinearLayout.LayoutParams(0, JUSTO, 1f)); addView(bQue, LinearLayout.LayoutParams(0, JUSTO, 1f).apply { leftMargin = dp(6) }) }; l.addView(fArriba) }
    override fun cuidaControles() { fArriba.ve(pila.isEmpty() && sel.isEmpty()); bQue.text = QUE[que] }
    private fun lasMias() = cosas.filter { que == 0 || it.video == (que == 2) }
    override fun cabeza(): Pair<String, String> { val p = pila.lastOrNull(); return when (p) { is Abierto -> p.c.nombre to avance.ifEmpty { p.ficha?.let { "${it.tipo} · ${peso(p.c.tam)}" } ?: "Leyendo…" }; is Lote -> "Archivos recibidos" to avance.ifEmpty { "${p.l.size} archivos" }; else -> nombre to avance.ifEmpty { if (!veFotos()) "Mira qué cuentan de ti tus archivos" else "${cosas.count { !it.video }} fotos · ${cosas.count { it.video }} vídeos" } } }
    override fun nada() = if (!cargada) "Buscando tus fotos…" else "No hay fotos ni vídeos"
    private fun fila(c: Cosa): Fila { val v = vistas[c.uri]; return Fila(nuevo().mas(c.nombre, Piel.hoy.tinta, true).mas("\n${if (c.fecha > 0) cuando(c.fecha) + " · " else ""}${peso(c.tam)}", Piel.hoy.gris).also { s -> if (!v.isNullOrEmpty()) s.mas("\n" + v.sorted().joinToString(" · ") { it.titulo }, if (Delata.LUGAR in v) color("rojo") else color("amarillo")) }, icono = c.uri, id = c) { mira(c) } }
    private fun faltaPermiso(): List<Fila> = listOf(Fila(nuevo().mas("Primero déjame ver tus fotos y vídeos\n", Piel.hoy.tinta, true).mas("Android te preguntará ahora. Pide también la ubicación guardada en las fotos: sin eso Android la esconde y no podría avisarte. La app no tiene internet, nada sale del móvil.\n\nSi prefieres no darlo, usa «Abrir un archivo» o comparte una foto desde tu galería.", Piel.hoy.gris)), bot("Dar permiso") { pide() })
    private fun avisoLugar() = Fila(nuevo().mas("Ojo: ", color("rojo"), true).mas("sin el permiso de ubicación de las fotos, Android la esconde y aquí parecerá que no la llevan. Toca para darlo.", Piel.hoy.tinta)) { pide() }

    override fun filas(): List<Fila> { val p = pila.lastOrNull(); return when { p is Abierto -> ficha(p); p is Lote -> listOf(cab("Déjalos pulsados para elegir varios"), bot("Limpiar todos (${p.l.size})") { pregunta(p.l) }) + p.l.map { fila(it) }; !veFotos() -> if (cargada) faltaPermiso() else emptyList()
        hoja == 0 -> (if (veLugar()) emptyList() else listOf(avisoLugar())) + lasMias().map { fila(it) }; else -> delatan() } }

    private fun delatan(): List<Fila> = ArrayList<Fila>().apply { val q = Piel.hoy; if (!veLugar()) add(avisoLugar()); val l = lasMias(); val faltan = l.count { !vistas.containsKey(it.uri) }
        if (revisa) add(bot("Parar") { revisa = false }) else if (faltan > 0) { add(Fila(nuevo().mas("¿Qué fotos cuentan dónde vives?\n", q.tinta, true).mas("Repaso tus $faltan archivos y te digo cuáles llevan la ubicación, el aparato, tu nombre o algo escondido.", q.gris))); add(bot("Revisar ahora") { revisar(l.filter { !vistas.containsKey(it.uri) }) }) }
        val v = l.filter { !vistas[it.uri].isNullOrEmpty() }; val lugar = v.filter { Delata.LUGAR in vistas[it.uri]!! }; val otras = v.filter { it !in lugar.toSet() && vistas[it.uri]!!.any { d -> d in setOf(Delata.APARATO, Delata.PERSONA, Delata.OCULTO, Delata.IA) } }
        if (faltan < l.size) { add(cab("Con tu ubicación (${lugar.size})")); if (lugar.isEmpty()) add(Fila("Ninguna de las revisadas.")); if (lugar.size > 1) add(bot("Limpiar estas ${lugar.size}") { pregunta(lugar) }); for (c in lugar) add(fila(c)); if (otras.isNotEmpty()) { add(cab("Sin ubicación, pero cuentan algo (${otras.size})")); for (c in otras) add(fila(c)) }; add(Fila(nuevo().mas("Las que solo llevan la fecha o el programa no salen aquí.", q.gris))) } }

    private fun revisar(l: List<Cosa>) { revisa = true; val n = AtomicInteger(); val x = Executors.newFixedThreadPool(4)
        for (c in l) x.execute { if (revisa) { vistas[c.uri] = try { abre(c) { lee(it, true) }.delatan.mapTo(HashSet()) { it.delata!! } } catch (_: Exception) { emptySet() } catch (_: OutOfMemoryError) { emptySet() }; val k = n.incrementAndGet(); if (k % 40 == 0) h.post { if (revisa) { avance = "Revisando… $k de ${l.size}"; pinta() } } } }
        x.shutdown(); thread { x.awaitTermination(1, TimeUnit.HOURS); h.post { revisa = false; avance = ""; pinta() } }; avance = "Revisando…"; pinta() }

    private fun mira(c: Cosa) { val a = Abierto(c); entra(a); thread { try { a.ficha = abre(c) { lee(it) } } catch (e: Exception) { a.error = e.message ?: "No se pudo leer" } catch (_: OutOfMemoryError) { a.error = "Es demasiado grande para este móvil" }; h.post { a.ficha?.let { f -> vistas[c.uri] = f.delatan.mapTo(HashSet()) { it.delata!! } }; pinta() } } }
    private fun ficha(a: Abierto): List<Fila> = ArrayList<Fila>().apply { val q = Piel.hoy; val f = a.ficha; add(Fila(nuevo().mas(a.c.nombre, q.tinta, true).mas("\n${if (a.c.fecha > 0) cuando(a.c.fecha) + " · " else ""}${peso(a.c.tam)}\nToca para verlo", q.gris), icono = a.c.uri) { lanza(Intent(Intent.ACTION_VIEW).setDataAndType(a.c.uri, contentResolver.getType(a.c.uri)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) })
        if (a.error.isNotEmpty()) { add(Fila(nuevo().mas(a.error, color("rojo")))); return@apply }; if (f == null) return@apply
        if (!veLugar()) add(avisoLugar())
        val d = f.delatan.groupBy { it.delata!! }.toSortedMap(); add(cab(if (d.isEmpty()) "No cuenta nada de ti" else "Lo que cuenta de ti"))
        if (d.isEmpty()) add(Fila("No lleva ubicación, aparato, fecha ni nombres.${if (a.c.uri.path.orEmpty().contains("picker")) " Ojo: el selector de fotos de Android borra la ubicación antes de dármela." else ""}"))
        for ((k, l) in d) add(Fila(nuevo().mas("● ${k.titulo}\n", color(if (k == Delata.LUGAR) "rojo" else if (k == Delata.FECHA || k == Delata.PROGRAMA) "cian" else "amarillo"), true).mas(l.map { it.valor.replace('\n', ' ').take(90) }.distinct().take(5).joinToString("\n") + if (l.size > 5) "\n…" else "", q.tinta).mas("\n${k.porque}", q.gris)))
        if (f.hayLugar) add(bot("Ver el sitio en el mapa") { val x = coord(f.lat, f.lon).replace(" ", ""); lanza(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$x?q=$x"))) })
        val t = Formato.entries.firstOrNull { it.titulo == f.tipo } ?: if (f.tipo.contains("AVIF")) Formato.HEIF else Formato.MP4
        if (sePuede(t)) add(bot("Hacer una copia limpia") { pregunta(listOf(a.c)) }) else add(Fila(nuevo().mas(if (t == Formato.OTRO) "No conozco este tipo de archivo, así que no puedo limpiarlo." else "Este tipo de archivo solo se puede ver, no limpiar.", q.gris)))
        for ((g, l) in f.datos.groupBy { it.grupo }) { add(cab("$g (${l.size})")); add(Fila(nuevo().also { s -> l.forEachIndexed { i, x -> s.mas((if (i > 0) "\n" else "") + x.nombre, if (x.delata != null) color("amarillo") else q.gris).mas("  " + x.valor.take(400), q.tinta) } }) { copia(l.joinToString("\n") { "${it.nombre}: ${it.valor}" }) }) }
        if (f.datos.isNotEmpty()) { add(bot("Compartir los datos como texto") { lanza(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, f.texto(a.c.nombre).take(100_000)), null)) }) } }

    override fun deSeleccion(): List<Pair<String, () -> Unit>> = listOf("Limpiar" to { pregunta(sel.filterIsInstance<Cosa>()) }, "Todas" to { sel.addAll(filas().mapNotNull { it.id }); pinta() }, "Nada" to { sel.clear(); pinta() })

    // ------------------------------------------------------------------ limpiar
    private fun pregunta(l: List<Cosa>) { if (limpiando) { dice("Espera a que acabe la limpieza"); return }; if (l.isEmpty()) return
        dialogo().setTitle(if (l.size == 1) "Hacer una copia limpia" else "Hacer ${l.size} copias limpias").setMessage("La copia sale sin ubicación, fechas, aparato, nombres ni cosas escondidas, y con la misma calidad. El original no se toca.\n\nSi es foto en movimiento o HDR, la copia queda como foto normal.\n\nOcupará unos ${peso(l.sumOf { it.tam })}.").setPositiveButton("Limpiar") { _, _ -> limpiar(l) }.setNegativeButton("Cancelar", null).show() }

    private fun limpiar(l: List<Cosa>) { limpiando = true; sel.clear(); window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); avance = "Limpiando…"; pinta()
        thread { val hechas = ArrayList<Pair<Cosa, Uri>>(); val mal = ArrayList<String>(); var ultimo = 0L
            for ((i, c) in l.withIndex()) try { hechas += c to una(c) { van -> val t = System.currentTimeMillis(); if (t - ultimo > 300) { ultimo = t; h.post { avance = "Limpiando ${i + 1} de ${l.size}${if (c.tam > 20_000_000) " · ${van * 100 / c.tam} %" else ""}"; ponCabeza() } } } } catch (e: Exception) { mal += "${c.nombre}: ${e.message ?: "falló"}" } catch (_: OutOfMemoryError) { mal += "${c.nombre}: es demasiado grande" }
            h.post { limpiando = false; avance = ""; window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); if (isDestroyed) return@post; carga(); fin(hechas, mal) } } }

    /** Limpia una y comprueba la copia antes de darla por buena; si algo no cuadra, la borra. */
    private fun una(c: Cosa, avance: (Long) -> Unit): Uri = abre(c) { f -> val t = formato(f); if (!sePuede(t)) limpia(f, java.io.ByteArrayOutputStream()); val extO = c.nombre.substringAfterLast('.', "").lowercase(); val ext = if (t in setOf(Formato.HEIF, Formato.MP4, Formato.OFFICE) && extO.length in 2..5) extO else t.ext; val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: t.mime
        val u = crea("limpia-" + (1..6).map { ('a'..'z').random() }.joinToString("") + ".$ext", mime)
        try { contentResolver.openFileDescriptor(u, "w")!!.use { p -> FileOutputStream(p.fileDescriptor).use { o -> val b = o.buffered(1 shl 18); limpia(f, b, avance); b.flush() } }
            contentResolver.openFileDescriptor(u, "r")!!.use { p -> FileInputStream(p.fileDescriptor).use { s -> val r = lee(Canal(s.channel)); r.delatan.firstOrNull()?.let { throw NoSePuede("quedaba «${it.nombre}» sin borrar") } } }
            if (mime.startsWith("image/")) contentResolver.openInputStream(u)!!.use { s -> val o = BitmapFactory.Options().apply { inSampleSize = 8 }; if (BitmapFactory.decodeStream(s, null, o) == null && seVe(c.uri)) throw NoSePuede("la copia no se abría bien") }
            if (mime.startsWith("video/")) { val m = MediaMetadataRetriever(); try { m.setDataSource(this, u); if (m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == null) throw NoSePuede("la copia no se abría bien") } catch (_: RuntimeException) { throw NoSePuede("la copia no se abría bien") } finally { m.release() } }
            if (Build.VERSION.SDK_INT >= 29) contentResolver.update(u, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null); u
        } catch (e: Throwable) { contentResolver.delete(u, null, null); throw e } }
    private fun seVe(u: Uri) = contentResolver.openInputStream(u)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = 8 }) != null } == true
    @SuppressLint("InlinedApi") private fun crea(n: String, mime: String): Uri { val (base, dir) = when { mime.startsWith("image/") -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_PICTURES; mime.startsWith("video/") -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_MOVIES; mime.startsWith("audio/") -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_MUSIC; Build.VERSION.SDK_INT >= 29 -> MediaStore.Downloads.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_DOWNLOADS; else -> MediaStore.Files.getContentUri("external") to Environment.DIRECTORY_DOWNLOADS }
        val v = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, n); put(MediaStore.MediaColumns.MIME_TYPE, mime); if (Build.VERSION.SDK_INT >= 29) { put(MediaStore.MediaColumns.RELATIVE_PATH, "$dir/Metadatos"); put(MediaStore.MediaColumns.IS_PENDING, 1) } else @Suppress("DEPRECATION") put(MediaStore.MediaColumns.DATA, File(Environment.getExternalStoragePublicDirectory(dir), "Metadatos").apply { mkdirs() }.path + "/$n") }
        return contentResolver.insert(base, v) ?: throw IOException("no hay sitio o permiso para guardar") }

    private fun fin(l: List<Pair<Cosa, Uri>>, mal: List<String>) { val t = StringBuilder(); if (l.isNotEmpty()) t.append(if (l.size == 1) "Copia limpia guardada en la carpeta «Metadatos». La he vuelto a leer y ya no cuenta nada de ti." else "${l.size} copias limpias guardadas en la carpeta «Metadatos». Las he vuelto a leer y ya no cuentan nada de ti."); if (mal.isNotEmpty()) t.append("${if (l.isEmpty()) "" else "\n\n"}No pude con ${mal.size}:\n" + mal.take(8).joinToString("\n") + if (mal.size > 8) "\n…" else "")
        val d = dialogo().setTitle(if (l.isEmpty()) "No se pudo" else "Listo").setMessage(t).setNegativeButton("Cerrar", null)
        if (l.isNotEmpty()) { d.setPositiveButton("Compartir") { _, _ -> comparte(l.map { it.second }) }; val o = l.mapNotNull { it.first.propio }; if (Build.VERSION.SDK_INT >= 30 && o.size == l.size) d.setNeutralButton(if (l.size == 1) "Tirar el original" else "Tirar los originales") { _, _ -> tira(o) } }; d.show() }
    private fun comparte(l: List<Uri>) { val i = if (l.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, l[0]) else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(l)); i.type = l.map { contentResolver.getType(it).orEmpty() }.distinct().singleOrNull() ?: "*/*"; i.clipData = ClipData.newRawUri(null, l[0]).apply { l.drop(1).forEach { addItem(ClipData.Item(it)) } }; i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION); lanza(Intent.createChooser(i, null)) }
    /** A la papelera de Android: 30 días para arrepentirse. El propio sistema te pregunta. */
    private fun tira(l: List<Uri>) { if (Build.VERSION.SDK_INT < 30) return; alTirar = l; try { @Suppress("DEPRECATION") startIntentSenderForResult(MediaStore.createTrashRequest(contentResolver, l.take(2000), true).intentSender, 3, null, 0, 0, 0) } catch (_: IntentSender.SendIntentException) { dice("Android no me dejó") } catch (_: IllegalArgumentException) { dice("Ese archivo no se puede mandar a la papelera desde aquí") } }

    @Deprecated("La forma nueva exige una librería que aquí no se usa")
    override fun onActivityResult(q: Int, r: Int, d: Intent?) { @Suppress("DEPRECATION") super.onActivityResult(q, r, d); if (r != RESULT_OK) return
        if (q == 2) muestra(d?.clipData?.let { c -> (0 until c.itemCount).mapNotNull { c.getItemAt(it).uri } } ?: listOfNotNull(d?.data)); if (q == 3) { dice("En la papelera. Se borra del todo en 30 días"); pila.clear(); carga() } }
    override fun icono(de: Any, px: Int): Bitmap? = (de as? Uri)?.let { if (Build.VERSION.SDK_INT >= 29) try { contentResolver.loadThumbnail(it, Size(px, px), null) } catch (_: IOException) { null } else contentResolver.openInputStream(it)?.use { s -> BitmapFactory.decodeStream(s, null, BitmapFactory.Options().apply { inSampleSize = 16 }) } }

    private companion object { val QUE = arrayOf("Todo", "Solo fotos", "Solo vídeos") }
    override val limites = """VE los datos de: fotos JPEG, PNG, WebP, GIF, HEIC, AVIF, TIFF y RAW; vídeos MP4 y MOV; audios MP3 y M4A; documentos Word, Excel, PowerPoint, OpenDocument y PDF.

LIMPIA todos menos RAW, TIFF y PDF. No vuelve a comprimir: la imagen y el vídeo quedan igual.

NO puede:
• Borrar lo que se ve en la propia foto: caras, matrículas, carteles o marcas de agua
• Quitar los autores de los comentarios y cambios de un Word
• Traducir los datos privados de cada marca (MakerNote): dice que están y los borra
• Leer MKV y otros vídeos raros

La copia limpia es un archivo nuevo. Lo que ya compartiste antes sigue por ahí con sus datos.

No tiene permiso de internet: nada sale del móvil."""
}
