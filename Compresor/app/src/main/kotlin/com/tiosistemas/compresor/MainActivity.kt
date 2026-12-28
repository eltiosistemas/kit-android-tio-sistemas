// Las pantallas: tus vídeos y fotos de mayor a menor, cuánto ahorrarías con cada modo y los trabajos hechos.
package com.tiosistemas.compresor

import android.Manifest
import android.content.ClipData
import android.content.ContentUris
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Size
import android.widget.LinearLayout
import java.io.IOException
import kotlin.concurrent.thread

private class Abierto(val c: Cosa) { var v: Video? = null; var error = ""; var fotos: Map<Modo, Pair<Long, String>>? = null; var sonido = true }
private class Lote(val l: List<Cosa>)

class MainActivity : Pantalla() {
    override val nombre = "Compresor"; override val version = "1.0"; override val nombres = listOf("Vídeos", "Fotos", "Trabajos")
    private var cosas = listOf<Cosa>(); private var cargada = false; private var alTirar = listOf<Tarea>(); private lateinit var bAbrir: LinearLayout

    override fun onCreate(s: Bundle?) { super.onCreate(s); if (s == null) recibe(intent) }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); recibe(i) }
    override fun onResume() { super.onResume(); Trabajo.cambia = { if (hoja == 2 && sel.isEmpty() && pila.isEmpty()) pinta() else ponCabeza(); if (Trabajo.actual == null) carga() }; carga() }
    override fun onPause() { super.onPause(); Trabajo.cambia = null }

    // ------------------------------------------------------------------ permisos y galería
    private fun tiene(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    private fun ve() = if (Build.VERSION.SDK_INT >= 33) tiene(Manifest.permission.READ_MEDIA_IMAGES) || tiene(Manifest.permission.READ_MEDIA_VIDEO) || Build.VERSION.SDK_INT >= 34 && tiene(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) else tiene(Manifest.permission.READ_EXTERNAL_STORAGE)
    private fun pide() { val l = ArrayList<String>(); if (Build.VERSION.SDK_INT >= 33) { l += Manifest.permission.READ_MEDIA_IMAGES; l += Manifest.permission.READ_MEDIA_VIDEO; if (Build.VERSION.SDK_INT >= 34) l += Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED } else l += Manifest.permission.READ_EXTERNAL_STORAGE; if (Build.VERSION.SDK_INT < 29) l += Manifest.permission.WRITE_EXTERNAL_STORAGE; requestPermissions(l.toTypedArray(), 1) }
    override fun onRequestPermissionsResult(n: Int, p: Array<String>, r: IntArray) { super.onRequestPermissionsResult(n, p, r); if (n == 1 && p.isNotEmpty() && !ve() && p.none { shouldShowRequestPermissionRationale(it) }) lanza(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))); carga() }
    private fun carga() { if (!ve()) { cosas = emptyList(); cargada = true; pinta(); return }
        thread { val l = ArrayList<Cosa>(); for (v in listOf(true, false)) { val base = if (v) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI; val col = arrayListOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.WIDTH, MediaStore.MediaColumns.HEIGHT, "datetaken", if (Build.VERSION.SDK_INT >= 29) MediaStore.MediaColumns.BUCKET_DISPLAY_NAME else "bucket_display_name"); if (v) col += "duration"
            try { contentResolver.query(base, col.toTypedArray(), null, null, "${MediaStore.MediaColumns.SIZE} DESC")?.use { c -> while (c.moveToNext()) { val u = ContentUris.withAppendedId(base, c.getLong(0)); l += Cosa(u, c.getString(1).orEmpty(), c.getLong(2), c.getLong(6).takeIf { it > 0 } ?: (c.getLong(3) * 1000), v, u, c.getInt(4), c.getInt(5), if (v) c.getLong(8) * 1000 else 0, c.getString(7).orEmpty()) } } } catch (_: SecurityException) {} }
            h.post { cosas = l; cargada = true; pinta() } } }
    @Suppress("DEPRECATION") private fun recibe(i: Intent?) = muestra(when (i?.action) { Intent.ACTION_SEND -> listOfNotNull(i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)); Intent.ACTION_SEND_MULTIPLE -> i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty().filterNotNull(); else -> emptyList() })
    private fun muestra(l: List<Uri>) { if (l.isEmpty()) return; thread { val c = l.filter { it.scheme == "content" }.mapNotNull { cosa(it) }; h.post { if (c.isEmpty()) dice("Eso no es una foto ni un vídeo") else if (c.size == 1) mira(c[0]) else entra(Lote(c)) } } }
    private fun cosa(u: Uri): Cosa? { val m = contentResolver.getType(u).orEmpty(); if (!m.startsWith("video/") && !m.startsWith("image/")) return null; var n = "archivo"; var t = 0L; try { contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { if (it.moveToFirst()) { n = it.getString(0) ?: n; t = it.getLong(1) } } } catch (_: RuntimeException) {}
        if (t <= 0) t = try { contentResolver.openFileDescriptor(u, "r")?.use { it.statSize } ?: 0 } catch (_: IOException) { 0 }
        val g = if (Build.VERSION.SDK_INT >= 29) try { if (u.authority == "media" && "picker" !in u.path.orEmpty()) u else MediaStore.getMediaUri(this, u) } catch (_: RuntimeException) { null } else null; var d = 0L
        if (g != null) try { contentResolver.query(g, arrayOf("datetaken", MediaStore.MediaColumns.DATE_MODIFIED), null, null, null)?.use { if (it.moveToFirst()) d = it.getLong(0).takeIf { x -> x > 0 } ?: (it.getLong(1) * 1000) } } catch (_: RuntimeException) {}
        return Cosa(u, n, t, d, m.startsWith("video/"), g) }

    // ------------------------------------------------------------------ pintar
    override fun ponControles(l: LinearLayout) { bAbrir = LinearLayout(this).apply { addView(boton("Abrir una foto o un vídeo") { try { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("video/*", "image/*")).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), 2) } catch (_: android.content.ActivityNotFoundException) { dice("No hay gestor de archivos") } }, LinearLayout.LayoutParams(0, JUSTO, 1f)) }; l.addView(bAbrir) }
    override fun cuidaControles() { bAbrir.ve(pila.isEmpty() && sel.isEmpty() && hoja < 2) }
    private fun lasMias() = cosas.filter { it.video == (hoja == 0) }
    override fun cabeza(): Pair<String, String> { val p = pila.lastOrNull(); val a = Trabajo.actual; val van = if (a != null) "Comprimiendo… ${(a.parte * 100).toInt()} %" + (if (Trabajo.cola.isNotEmpty()) " · faltan ${Trabajo.cola.size}" else "") else ""
        return when { sel.isNotEmpty() -> "" to peso(sel.filterIsInstance<Cosa>().sumOf { it.tam }); p is Abierto -> p.c.nombre to van.ifEmpty { peso(p.c.tam) }; p is Lote -> "Recibidos" to van.ifEmpty { cuantos(p.l.size, "archivo") }; hoja == 2 -> nombre to van.ifEmpty { Trabajo.hechas.filter { it.copia != null }.let { if (it.isEmpty()) "Nada en marcha" else "${cuantos(it.size, "copia hecha", "copias hechas")} · ahorras ${peso(it.distinctBy { t -> t.c.uri }.sumOf { t -> t.ahorra })}" } }; else -> nombre to van.ifEmpty { if (!ve()) "Haz que tus vídeos y fotos pesen menos" else lasMias().let { "${cuantos(it.size, if (hoja == 0) "vídeo" else "foto")} · ${peso(it.sumOf { c -> c.tam })}" } } } }
    override fun nada() = if (hoja == 2) "Aquí saldrá lo que vayas comprimiendo" else if (!cargada) "Buscando…" else "No hay nada"
    private fun medidasDe(c: Cosa) = if (c.ancho > 0) " · ${c.ancho} × ${c.alto}" else ""
    private fun fila(c: Cosa) = Fila(nuevo().mas(c.nombre, Piel.hoy.tinta, true).mas("  ${peso(c.tam)}", color("naranja"), true).mas("\n${if (c.us > 0) rato(c.us) + medidasDe(c) else medidasDe(c).removePrefix(" · ")}${if (c.carpeta.isNotEmpty()) " · ${c.carpeta}" else ""}${if (c.fecha > 0) " · " + cuando(c.fecha, "dd/MM/yyyy") else ""}", Piel.hoy.gris), icono = c.uri, id = c) { mira(c) }
    override fun filas(): List<Fila> { val p = pila.lastOrNull(); val q = Piel.hoy; return when { p is Abierto -> detalle(p); p is Lote -> listOf(bot("Comprimir los ${p.l.size}") { varios(p.l) }) + p.l.map { fila(it) }; hoja == 2 -> trabajos()
        !ve() -> if (cargada) listOf(Fila(nuevo().mas("Primero déjame ver tus fotos y vídeos\n", q.tinta, true).mas("Android te preguntará ahora: elige «Permitir todo». La app no tiene internet, nada sale del móvil.\n\nSi prefieres no darlo, usa el botón de arriba o comparte un vídeo desde tu galería.", q.gris)), bot("Dar permiso") { pide() }) else emptyList()
        else -> lasMias().let { l -> if (l.isEmpty()) emptyList() else listOf(Fila(nuevo().mas("Los que más pesan van primero. Deja pulsado uno para elegir varios.", q.gris))) + l.map { fila(it) } } } }

    private fun mira(c: Cosa) { val a = Abierto(c); entra(a); thread { try { if (c.video) a.v = mideVideo(this, c.uri, c.tam) else { val r = LinkedHashMap<Modo, Pair<Long, String>>(); for (m in Modo.entries) if (m != Modo.TOPE) { val b = leeFoto(this, c.uri, m.foto); val n = Cuenta(); b.compress(formatoFoto(b).first, m.calidad, n); r[m] = n.n to "${b.width} × ${b.height}"; b.recycle() }; a.fotos = r } } catch (e: Exception) { a.error = (e as? IOException)?.message ?: "No se pudo leer" } catch (_: OutOfMemoryError) { a.error = "Es demasiado grande para este móvil" }; h.post { pinta() } } }
    private fun detalle(a: Abierto): List<Fila> = ArrayList<Fila>().apply { val q = Piel.hoy; val c = a.c; val v = a.v
        add(Fila(nuevo().mas(c.nombre, q.tinta, true).mas("\n${peso(c.tam)}${if (v != null) " · ${rato(v.us)} · ${v.ancho} × ${v.alto} · ${Math.round(v.fps)} fps · ${v.codec}${if (v.hdr) " · HDR" else ""}" else medidasDe(c)}\nToca para verlo", q.gris), icono = c.uri) { ver(c.uri) }); if (a.error.isNotEmpty()) { add(Fila(nuevo().mas(a.error, color("rojo")))); return@apply }
        if (v == null && a.fotos == null) { add(Fila("Calculo cuánto ahorrarías…")); return@apply }
        fun opcion(m: Modo, pesa: Long?, extra: String, al: () -> Unit) = add(Fila(nuevo().mas(m.titulo, q.tinta, true).mas(if (pesa != null) "  ${if (v != null) "unos " else ""}${peso(pesa)}" else "", color("verde"), true).mas(if (pesa != null) "  −${ahorro(c.tam, pesa)} %" else "", color("amarillo"), true).mas("\n${if (v != null) m.explica else m.deFoto}\n$extra", q.gris), barra = if (pesa != null) pesa.toFloat() / c.tam else 0f, tono = color("verde"), al = if (pesa != null) al else null))
        add(cab("Elige cómo lo quieres"))
        if (v != null) { for (m in Modo.entries) if (m != Modo.TOPE) { val p = plan(v, m, 0, a.sonido); opcion(m, p?.pesa(v.us), if (p == null) "No merece la pena: ya va muy comprimido." else "${p.ancho} × ${p.alto} · ${Math.round(p.fps)} fps${if (v.hdr) " · de HDR a normal" else ""}") { empieza(listOf(c), m, 0, a.sonido) } }
            add(Fila(nuevo().mas(Modo.TOPE.titulo, q.tinta, true).mas("\n${Modo.TOPE.explica}", q.gris)) { topes(v, a.sonido) { mb -> empieza(listOf(c), Modo.TOPE, mb, a.sonido) } }); if (v.bitsAudio > 0) add(Fila(nuevo().mas("Sonido: ", q.gris).mas(if (a.sonido) "sí, igual que el original" else "no, sin sonido", q.tinta, true).mas("\nToca para cambiarlo", q.gris)) { a.sonido = !a.sonido; pinta() }) }
        else for ((m, x) in a.fotos!!) { val ok = x.first < c.tam * .9; opcion(m, if (ok) x.first else null, if (ok) x.second else "No merece la pena: ya va muy comprimida.") { empieza(listOf(c), m, 0, true) } }
        add(Fila(nuevo().mas("Se hace una copia y el original no se toca. La copia conserva la fecha, pero no la ubicación.", q.gris))) }
    private fun topes(v: Video?, sonido: Boolean, al: (Int) -> Unit) { val l = listOf(10, 16, 25, 50, 100, 200, 500).filter { v == null || plan(v, Modo.TOPE, it, sonido) != null }; if (l.isEmpty()) dice("Este vídeo ya pesa poco o es demasiado largo para eso") else elige("Como mucho", l.map { mb -> "$mb MB" + (if (v != null) plan(v, Modo.TOPE, mb, sonido)!!.let { "   (${it.ancho} × ${it.alto})" } else "") to { al(mb) } }) }

    private fun trabajos(): List<Fila> = ArrayList<Fila>().apply { val q = Piel.hoy; val a = Trabajo.actual; val cola = synchronized(Trabajo) { Trabajo.cola.toList() }; val hechas = synchronized(Trabajo) { Trabajo.hechas.toList() }
        if (a != null) { add(cab("Ahora")); add(Fila(nuevo().mas(a.c.nombre, q.tinta, true).mas("  ${(a.parte * 100).toInt()} %", color("verde"), true).mas("\n${a.modo.titulo} · ${peso(a.c.tam)}\nPuedes salir de la app: sigue por detrás.", q.gris), icono = a.c.uri, barra = maxOf(a.parte, .01f), tono = color("verde"))); add(bot(if (cola.isEmpty()) "Parar" else "Parar todo") { Trabajo.paraTodo() }) }
        if (cola.isNotEmpty()) { add(cab("Esperando (${cola.size})")); for (t in cola) add(Fila(nuevo().mas(t.c.nombre, q.tinta).mas("\n${t.modo.titulo} · ${peso(t.c.tam)} · toca para quitarlo", q.gris)) { Trabajo.quita(t) }) }
        val bien = hechas.filter { it.copia != null }; val tirables = bien.filter { it.c.propio != null && !it.tirado }.distinctBy { it.c.propio }; if (hechas.isNotEmpty()) add(cab("Hechos")); if (Build.VERSION.SDK_INT >= 30 && tirables.size > 1 && a == null) add(bot("Tirar los ${tirables.size} originales (${peso(tirables.sumOf { it.c.tam })})") { tira(tirables) })
        for (t in hechas) add(if (t.copia == null) Fila(nuevo().mas(t.c.nombre, q.tinta, true).mas("\n${t.error}", if (t.error == "Parado") q.gris else color("rojo"))) { mira(t.c) } else Fila(nuevo().mas(t.c.nombre, q.tinta, true).mas("\n${peso(t.c.tam)} → ", q.gris).mas(peso(t.pesa), color("verde"), true).mas("  −${ahorro(t.c.tam, t.pesa)} %", color("amarillo"), true).mas(if (t.tirado) "\nOriginal en la papelera" else "", q.gris), icono = t.copia, barra = t.pesa.toFloat() / t.c.tam, tono = color("verde")) { opciones(t) }) }
    private fun opciones(t: Tarea) = elige(t.c.nombre, listOf<Pair<String, () -> Unit>>("Ver la copia" to { ver(t.copia!!) }, "Compartir la copia" to { comparte(listOf(t.copia!!)) }) + if (t.tirado) emptyList() else listOf<Pair<String, () -> Unit>>("Ver el original" to { ver(t.c.uri) }) + if (Build.VERSION.SDK_INT >= 30 && t.c.propio != null) listOf<Pair<String, () -> Unit>>("Tirar el original (${peso(t.c.tam)})" to { tira(listOf(t)) }) else emptyList())

    // ------------------------------------------------------------------ acciones
    private fun empieza(l: List<Cosa>, m: Modo, mb: Int, sonido: Boolean) { if (Build.VERSION.SDK_INT >= 33 && !tiene(Manifest.permission.POST_NOTIFICATIONS) && !prefs().getBoolean("avisos", false)) { prefs().edit().putBoolean("avisos", true).apply(); requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 4) }; Trabajo.mete(this, l.map { Tarea(it, m, mb, sonido) }); sel.clear(); abre(2) }
    private fun varios(l: List<Cosa>) { val modos = Modo.entries.filter { it != Modo.TOPE || l.all { c -> c.video } }; elige("Comprimir ${l.size} (${peso(l.sumOf { it.tam })})", modos.map { m -> "${m.titulo}\n${if (l.any { it.video }) m.explica else m.deFoto}" to { if (m == Modo.TOPE) topes(null, true) { mb -> empieza(l, m, mb, true) } else empieza(l, m, 0, true) } }) }
    override fun deSeleccion(): List<Pair<String, () -> Unit>> = listOf("Comprimir" to { varios(sel.filterIsInstance<Cosa>()) }, "Nada" to { sel.clear(); pinta() })
    private fun ver(u: Uri) { lanza(Intent(Intent.ACTION_VIEW).setDataAndType(u, contentResolver.getType(u)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
    private fun comparte(l: List<Uri>) { lanza(Intent.createChooser(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, l[0]).setType(contentResolver.getType(l[0]) ?: "*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = ClipData.newRawUri(null, l[0]) }, null)) }
    /** A la papelera de Android: 30 días para arrepentirse. El propio sistema te pregunta. */
    private fun tira(l: List<Tarea>) { if (Build.VERSION.SDK_INT < 30) return; alTirar = l.take(2000); try { @Suppress("DEPRECATION") startIntentSenderForResult(MediaStore.createTrashRequest(contentResolver, alTirar.map { it.c.propio!! }, true).intentSender, 3, null, 0, 0, 0) } catch (_: IntentSender.SendIntentException) { dice("Android no me dejó") } catch (_: IllegalArgumentException) { dice("Ese archivo no se puede mandar a la papelera desde aquí") } }
    @Deprecated("La forma nueva exige una librería que aquí no se usa") override fun onActivityResult(q: Int, r: Int, d: Intent?) { @Suppress("DEPRECATION") super.onActivityResult(q, r, d); if (r != RESULT_OK) return
        if (q == 2) muestra(d?.clipData?.let { c -> (0 until c.itemCount).mapNotNull { c.getItemAt(it).uri } } ?: listOfNotNull(d?.data)); if (q == 3) { val u = alTirar.map { it.c.propio }.toSet(); Trabajo.hechas.forEach { if (it.c.propio in u) it.tirado = true }; dice("En la papelera. El sitio se libera en 30 días o al vaciarla en tu galería"); carga() } }
    override fun icono(de: Any, px: Int): Bitmap? = (de as? Uri)?.let { if (Build.VERSION.SDK_INT >= 29) try { contentResolver.loadThumbnail(it, Size(px, px), null) } catch (_: IOException) { null } else contentResolver.openInputStream(it)?.use { s -> BitmapFactory.decodeStream(s, null, BitmapFactory.Options().apply { inSampleSize = 16 }) } }

    override val limites = """PUEDE:
• Reducir vídeos y fotos, y decirte antes cuánto vas a ahorrar
• Hacer que un vídeo pese como mucho los MB que elijas
• Seguir trabajando aunque salgas de la app

NO puede:
• Comprimir sin perder nada: siempre se pierde algo de calidad, aunque cueste verlo
• Mejorar un vídeo que ya va muy comprimido, como los de WhatsApp o TikTok: te avisa
• Conservar el HDR, el sonido en más de una pista ni la ubicación

Siempre hace una copia, la comprueba y deja el original como está. Tú decides si lo tiras después.

Un vídeo largo gasta batería y calienta el móvil: mejor con el cargador.

No tiene permiso de internet."""
}
