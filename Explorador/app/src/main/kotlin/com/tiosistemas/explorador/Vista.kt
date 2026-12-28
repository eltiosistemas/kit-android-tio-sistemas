// Vista previa a pantalla completa (equivale a vista.h): imagen, vídeo, audio, PDF, texto, código, ZIP, APK y hexadecimal
package com.tiosistemas.explorador

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.text.InputType
import android.text.SpannableString
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import kotlin.math.abs

const val LLENO = ViewGroup.LayoutParams.MATCH_PARENT
const val JUSTO = ViewGroup.LayoutParams.WRAP_CONTENT

fun Context.dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()
fun Context.texto(t: String, tam: Float, color: Int = K_TEXT, negrita: Boolean = false) = TextView(this).apply {
    text = t; textSize = tam; setTextColor(color); if (negrita) typeface = Typeface.DEFAULT_BOLD
}
fun Context.caja(fondo: Int, borde: Int = 0, radio: Int = 10) = GradientDrawable().apply { setColor(fondo); if (borde != 0) setStroke(dp(1), borde); cornerRadius = dp(radio).toFloat() }
fun Context.icono(res: Int, desc: String, color: Int = K_TEXT, lado: Int = 48, accion: () -> Unit) = ImageView(this).apply {
    setImageResource(res); setColorFilter(color); contentDescription = desc; scaleType = ImageView.ScaleType.CENTER
    val v = android.util.TypedValue(); theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, v, true); setBackgroundResource(v.resourceId)
    layoutParams = LinearLayout.LayoutParams(dp(lado), dp(48)); setOnClickListener { accion() }
}

/** Imagen con zoom (dos dedos o doble toque); sin zoom, deslizar pasa a la siguiente. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class Zoom(c: Context, private val b: Bitmap, private val pasa: (Int) -> Unit, private val toca: () -> Unit) : ImageView(c) {
    private val m = Matrix(); private var base = 1f; private var esc = 1f; private var x = 0f; private var y = 0f
    private val pellizco = ScaleGestureDetector(c, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean { a(esc * d.scaleFactor, d.focusX, d.focusY); return true }
    })
    private val gestos = GestureDetector(c, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean { toca(); return true }
        override fun onDoubleTap(e: MotionEvent): Boolean { a(if (esc > 1.05f) 1f else 3f, e.x, e.y); return true }
        override fun onScroll(p: MotionEvent?, e: MotionEvent, dx: Float, dy: Float): Boolean { if (esc > 1.01f) { x -= dx; y -= dy; pinta() }; return true }
        override fun onFling(p: MotionEvent?, e: MotionEvent, vx: Float, vy: Float): Boolean {
            if (esc <= 1.01f && !pellizco.isInProgress && abs(vx) > abs(vy) * 1.3f) pasa(if (vx < 0) 1 else -1)
            return true
        }
    })
    init { scaleType = ScaleType.MATRIX; setImageBitmap(b); contentDescription = "Imagen" }

    private fun a(e: Float, fx: Float, fy: Float) { val n = e.coerceIn(1f, 12f); val k = n / esc; x = fx - (fx - x) * k; y = fy - (fy - y) * k; esc = n; pinta() }
    private fun pinta() {
        val w = b.width * base * esc; val h = b.height * base * esc
        x = if (w <= width) (width - w) / 2 else x.coerceIn(width - w, 0f)
        y = if (h <= height) (height - h) / 2 else y.coerceIn(height - h, 0f)
        m.setScale(base * esc, base * esc); m.postTranslate(x, y); imageMatrix = m
    }
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { base = minOf(w.toFloat() / b.width, h.toFloat() / b.height).coerceAtMost(6f); esc = 1f; pinta() }
    override fun onTouchEvent(e: MotionEvent): Boolean { pellizco.onTouchEvent(e); gestos.onTouchEvent(e); return true }
}

@SuppressLint("ViewConstructor")
class Vista(private val a: Activity, elems: List<Elem>, private var i: Int, private val acciones: Acciones) : FrameLayout(a) {
    interface Acciones {
        fun abrirCon(e: Elem); fun compartir(e: Elem); fun termux(e: Elem); fun menu(e: Elem); fun extraer(e: Elem, solo: String?); fun descifrar(e: Elem); fun editar(e: Elem); fun cerrarVista(); fun cambio(); fun avisar(t: String)
        fun confirmar(t: String, si: () -> Unit)
    }

    private val lista = elems.toMutableList()
    private val ui = Handler(Looper.getMainLooper())
    private val hilo = Executors.newSingleThreadExecutor()
    private val cuerpo = FrameLayout(a)
    private val cab = LinearLayout(a); private val pie = LinearLayout(a)
    private val nombre = a.texto("", 15f, negrita = true); private val datos = a.texto("", 12f, K_DIM)
    private val botones = LinearLayout(a)
    private var serie = 0
    private var limpiar: () -> Unit = {}
    private var editor: EditText? = null; private var original = ""
    val actual get() = lista[i]

    init {
        setBackgroundColor(0xFF08090C.toInt()); isClickable = true
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        cab.apply { gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(K_PANEL); setPadding(a.dp(4), 0, a.dp(4), 0) }
        nombre.apply { setSingleLine(); ellipsize = TextUtils.TruncateAt.MIDDLE }
        datos.apply { setSingleLine(); ellipsize = TextUtils.TruncateAt.END }
        cab.addView(a.icono(R.drawable.i_atras, "Volver") { salir() })
        cab.addView(LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(a.dp(4), a.dp(6), 0, a.dp(6)); addView(nombre); addView(datos) }, LinearLayout.LayoutParams(0, JUSTO, 1f))
        cab.addView(a.icono(R.drawable.i_mas, "Más opciones") { acciones.menu(actual) })
        pie.apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(K_PANEL); addView(botones) }
        botones.gravity = Gravity.CENTER
        col.addView(cab); col.addView(cuerpo, LinearLayout.LayoutParams(LLENO, 0, 1f)); col.addView(pie)
        addView(col, LayoutParams(LLENO, LLENO))
        cargar()
    }

    /** Pregunta si hay cambios sin guardar. */
    fun salir() = siGuardado { acciones.cerrarVista() }
    fun cerrar() { serie++; limpiar(); limpiar = {}; hilo.shutdown() }

    private fun siGuardado(f: () -> Unit) {
        val e = editor
        if (e != null && e.text.toString() != original) acciones.confirmar("Hay cambios sin guardar. ¿Salir y perderlos?") { quitaTeclado(); editor = null; f() }
        else { quitaTeclado(); editor = null; f() }
    }
    private fun quitaTeclado() { a.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0) }

    private fun pasar(d: Int) { if (i + d in lista.indices) siGuardado { i += d; cargar() } }

    private fun boton(res: Int, t: String, color: Int = K_TEXT, f: () -> Unit) {
        botones.addView(LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(0, a.dp(8), 0, a.dp(8)); contentDescription = t
            addView(ImageView(a).apply { setImageResource(res); setColorFilter(color) }); addView(a.texto(t, 11f, K_DIM).apply { gravity = Gravity.CENTER; setSingleLine() })
            setOnClickListener { f() }
        }, LinearLayout.LayoutParams(0, JUSTO, 1f))
    }

    private fun info(extra: String = "") {
        val e = actual
        datos.text = listOf("${i + 1} de ${lista.size}", bytes(e.tam), extra, fechaTexto(e.fecha)).filter { it.isNotEmpty() }.joinToString("  ·  ")
    }

    private fun cargar() {
        serie++; val n = serie
        limpiar(); limpiar = {}
        cuerpo.removeAllViews(); cab.visibility = View.VISIBLE; pie.visibility = View.VISIBLE
        val e = actual
        nombre.text = e.nombre; nombre.setTextColor(e.tipo.color); info()
        botones.removeAllViews()
        if (lista.size > 1) boton(R.drawable.i_atras, "Anterior", if (i > 0) K_TEXT else K_BORDER) { pasar(-1) }
        boton(R.drawable.i_abrir, "Abrir con") { acciones.abrirCon(e) }
        boton(R.drawable.i_compartir, "Compartir") { acciones.compartir(e) }
        if (e.ext in Archivador.EXTS) boton(R.drawable.i_pegar, "Extraer", K_RED) { acciones.extraer(e, null) }
        if (e.tipo == Tipo.IMAGEN && e.ext != "svg") boton(R.drawable.i_editar, "Editar", K_MAGENTA) { acciones.editar(e) }
        if (Termux.orden(e.archivo) != null) boton(R.drawable.i_play, "Ejecutar", K_GREEN) { acciones.termux(e) }
        if (lista.size > 1) boton(R.drawable.i_mover, "Siguiente", if (i < lista.lastIndex) K_TEXT else K_BORDER) { pasar(1) }
        cuerpo.addView(ProgressBar(a), LayoutParams(a.dp(48), a.dp(48), Gravity.CENTER))
        val pantalla = maxOf(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)
        when {
            e.tipo == Tipo.IMAGEN && e.ext != "svg" -> fondo(n, {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(e.ruta, o)
                imagen(e.archivo, minOf(pantalla * 2, 4096)) to (if (o.outWidth > 0) "${o.outWidth}×${o.outHeight}" else "")
            }) { (b, t) -> if (b == null) texto(n) else { info(t); pon(Zoom(a, b, ::pasar) { val v = if (cab.visibility == View.VISIBLE) View.GONE else View.VISIBLE; cab.visibility = v; pie.visibility = v }) } }
            e.tipo == Tipo.VIDEO -> video(n)
            e.tipo == Tipo.AUDIO -> audio(n)
            e.ext == "pdf" -> pdf(n)
            e.ext == "apk" -> apk(n)
            e.ext in Archivador.EXTS -> zip(n)
            e.ext == "tio" && esTio(e.archivo) -> tio()
            else -> texto(n)
        }
    }

    private fun <T> fondo(n: Int, trabajo: () -> T, listo: (T) -> Unit) {
        hilo.execute {
            if (n != serie) return@execute
            val r = try { Result.success(trabajo()) } catch (x: Exception) { Result.failure(x) } catch (x: OutOfMemoryError) { Result.failure(x) }
            ui.post { if (n == serie) r.fold(listo) { aviso("No se puede mostrar\n${it.message.orEmpty()}") } }
        }
    }

    private fun pon(v: View, p: LayoutParams = LayoutParams(LLENO, LLENO)) { cuerpo.removeAllViews(); v.alpha = 0f; cuerpo.addView(v, p); v.animate().alpha(1f).setDuration(150).start() }
    private fun aviso(t: String) {
        pon(LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            addView(ImageView(a).apply { setImageDrawable(IconoTipo(actual)) }, LinearLayout.LayoutParams(a.dp(120), a.dp(120)))
            addView(a.texto(t, 14f, K_DIM).apply { gravity = Gravity.CENTER; setPadding(a.dp(24), a.dp(16), a.dp(24), 0) })
        })
    }

    private fun meta(f: File): Triple<Long, String, String> {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(f.path)
            fun k(x: Int) = r.extractMetadata(x).orEmpty()
            val w = k(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH); val h = k(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            return Triple(k(MediaMetadataRetriever.METADATA_KEY_DURATION).toLongOrNull() ?: 0, if (w.isEmpty()) "" else "$w×$h",
                listOf(k(MediaMetadataRetriever.METADATA_KEY_TITLE), k(MediaMetadataRetriever.METADATA_KEY_ARTIST), k(MediaMetadataRetriever.METADATA_KEY_ALBUM)).filter { it.isNotEmpty() }.joinToString("\n"))
        } catch (_: Exception) { return Triple(0, "", "") } finally { r.release() }
    }

    private var vlc: Reproductor? = null
    fun pausar() { vlc?.pausar() }

    private fun reproductor(video: Boolean, foto: Bitmap?, titulo: String) {
        val e = actual
        val r = try { Reproductor(a, e, video, foto, titulo, { si -> val v = if (si) View.VISIBLE else View.GONE; cab.visibility = v; pie.visibility = v },
            { if (!video && lista.getOrNull(i + 1)?.tipo == Tipo.AUDIO) pasar(1) }, { acciones.avisar(it) }) } catch (x: Throwable) { android.util.Log.e("Explorador", "VLC", x); aviso("No se pudo iniciar VLC\n${x.message.orEmpty()}"); return }
        vlc = r; limpiar = { vlc = null; r.cerrar() }
        cuerpo.removeAllViews(); cuerpo.addView(r, LayoutParams(LLENO, LLENO))
    }
    private fun video(n: Int) { val e = actual; reproductor(true, null, ""); fondo(n, { meta(e.archivo) }) { info(listOf(if (it.first > 0) duracion(it.first) else "", it.second).filter { x -> x.isNotEmpty() }.joinToString("  ·  ")) } }
    private fun audio(n: Int) { val e = actual; fondo(n, { meta(e.archivo) to caratula(e.archivo, 800) }) { (m, foto) -> if (m.first > 0) info(duracion(m.first)); reproductor(false, foto, m.third.ifEmpty { e.nombre }) } }

    private fun tio() {
        aviso(if (tioConClave(actual.archivo)) "Archivo cifrado con contraseña" else "Archivo cifrado para una llave")
        boton(R.drawable.i_listo, "Descifrar", K_GREEN) { acciones.descifrar(actual) }
    }

    private fun pdf(n: Int) {
        val e = actual
        fondo(n, {
            val d = ParcelFileDescriptor.open(e.archivo, ParcelFileDescriptor.MODE_READ_ONLY)
            try { PdfRenderer(d) to d } catch (x: Exception) { d.close(); throw if (x is SecurityException) IOException("El PDF tiene contraseña") else x }
        }) { (r, d) ->
            // Todo lo del PDF pasa por el mismo hilo: PdfRenderer no admite dos a la vez
            limpiar = { hilo.execute { r.close(); d.close() } }
            info("${r.pageCount} pág.")
            val ancho = cuerpo.width.coerceIn(400, 1600); val total = r.pageCount
            val hojas = object : android.util.LruCache<Int, Bitmap>(6) {}
            pon(ListView(a).apply {
                dividerHeight = a.dp(8); divider = null; setPadding(0, a.dp(8), 0, a.dp(8)); clipToPadding = false
                adapter = object : BaseAdapter() {
                    override fun getCount() = total
                    override fun getItem(p: Int) = p
                    override fun getItemId(p: Int) = p.toLong()
                    override fun getView(p: Int, v: View?, g: ViewGroup): View {
                        val im = v as? ImageView ?: ImageView(a).apply { adjustViewBounds = true; minimumHeight = ancho }
                        im.tag = p; im.contentDescription = "Página ${p + 1}"
                        val b = hojas.get(p)
                        im.setImageBitmap(b)
                        if (b == null) fondo(n, { if (im.tag == p) paginaPdf(r, p, ancho) else null }) { x -> if (x != null) { hojas.put(p, x); if (im.tag == p) im.setImageBitmap(x) } }
                        return im
                    }
                }
            })
        }
    }

    private fun ficha(l: List<Pair<String, String>>, cabeza: View? = null, extra: View? = null) = ScrollView(a).apply {
        addView(LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL; setPadding(a.dp(18), a.dp(18), a.dp(18), a.dp(18))
            if (cabeza != null) addView(cabeza)
            for ((k, v) in l) { addView(a.texto(k, 12f, K_ACCENT, true).apply { setPadding(0, a.dp(12), 0, a.dp(2)) }); addView(a.texto(v, 14f).apply { setTextIsSelectable(true) }) }
            if (extra != null) addView(extra)
        })
    }

    @Suppress("DEPRECATION")
    private fun apk(n: Int) {
        val e = actual; val pm = a.packageManager
        fondo(n, {
            val p = pm.getPackageArchiveInfo(e.ruta, android.content.pm.PackageManager.GET_PERMISSIONS) ?: throw IOException("APK dañado o incompleto")
            val ap = p.applicationInfo!!.apply { sourceDir = e.ruta; publicSourceDir = e.ruta }
            val ya = try { pm.getPackageInfo(p.packageName, 0).versionName } catch (_: Exception) { null }
            Triple(p, ap.loadLabel(pm).toString() to ap.loadIcon(pm), ya)
        }) { (p, x, ya) ->
            val cod = if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else p.versionCode.toLong()
            pon(ficha(listOf("PAQUETE" to p.packageName, "VERSIÓN" to "${p.versionName} ($cod)" + if (ya != null) "  ·  instalada: $ya" else "",
                "ANDROID MÍNIMO" to "API ${p.applicationInfo!!.minSdkVersion}  ·  hecha para API ${p.applicationInfo!!.targetSdkVersion}",
                "PERMISOS" to (p.requestedPermissions?.joinToString("\n") { it.removePrefix("android.permission.") } ?: "ninguno")),
                LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; addView(ImageView(a).apply { setImageDrawable(x.second) }, LinearLayout.LayoutParams(a.dp(72), a.dp(72)))
                    addView(a.texto(x.first, 20f, K_GREEN, true).apply { setPadding(a.dp(16), 0, 0, 0) }) }))
        }
    }

    private fun zip(n: Int) {
        val e = actual
        fondo(n, { try { val l = Archivador.lista(e.archivo); Triple(l.count { !it.dir }, l.sumOf { it.tam.coerceAtLeast(0) }, l) } catch (_: FaltaClave) { null } }) { r ->
            if (r == null) { aviso("Tiene contraseña y esconde hasta los nombres.\nPulsa «Extraer» para abrirlo."); return@fondo }
            val (c, t, l) = r
            info("${cuantos(c, "archivo")}, ${bytes(t)} al extraer" + if (l.any { it.cifrada }) " · 🔒" else "")
            pon(ListView(a).apply {
                divider = null; setOnItemClickListener { _, _, p, _ -> acciones.confirmar("¿Extraer solo «${l[p].nombre.substringAfterLast('/')}»?") { acciones.extraer(e, l[p].nombre) } }
                adapter = object : BaseAdapter() {
                    override fun getCount() = l.size
                    override fun isEnabled(p: Int) = !l[p].dir
                    override fun getItem(p: Int) = l[p]
                    override fun getItemId(p: Int) = p.toLong()
                    override fun getView(p: Int, v: View?, g: ViewGroup): View {
                        val x = v as? LinearLayout ?: LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(a.dp(16), a.dp(9), a.dp(16), a.dp(9))
                            addView(a.texto("", 14f), LinearLayout.LayoutParams(0, JUSTO, 1f)); addView(a.texto("", 12f, K_DIM)) }
                        val dir = l[p].dir
                        (x.getChildAt(0) as TextView).apply { text = l[p].nombre; setTextColor(if (dir) K_YELLOW else Tipo.de(extDe(l[p].nombre)).color) }
                        (x.getChildAt(1) as TextView).text = if (dir) "" else bytes(l[p].tam.coerceAtLeast(0))
                        return x
                    }
                }
            })
        }
    }

    private fun texto(n: Int) {
        val e = actual
        fondo(n, { val t = leerTexto(e.archivo); t to if (t.binario) emptyList() else colorear(t.texto, e.ext) }) { (t, col) ->
            info(if (t.binario) "hexadecimal" else "${t.texto.removeSuffix("\n").count { it == '\n' } + 1} líneas" + if (t.completo) "" else " (inicio)")
            val s = SpannableString(t.texto.ifEmpty { "(vacío)" })
            for (c in col) s.setSpan(ForegroundColorSpan(c.color), c.ini, c.fin, 0)
            pon(ScrollView(a).apply { addView(a.texto("", if (t.binario) 11f else 13f).apply { typeface = Typeface.MONOSPACE; setPadding(a.dp(14), a.dp(12), a.dp(14), a.dp(12)); setTextIsSelectable(true); text = s }) })
            if (t.editable && e.archivo.canWrite()) boton(R.drawable.i_editar, "Editar", K_ACCENT) { editar(t.texto) }
        }
    }

    private fun editar(t: String) {
        val e = actual
        val ed = EditText(a).apply {
            typeface = Typeface.MONOSPACE; textSize = 13f; setTextColor(K_TEXT); gravity = Gravity.TOP; background = null; setPadding(a.dp(14), a.dp(12), a.dp(14), a.dp(12))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS; setText(t)
        }
        editor = ed; original = ed.text.toString()
        cuerpo.removeAllViews(); cuerpo.addView(ed, LayoutParams(LLENO, LLENO))
        botones.removeAllViews()
        boton(R.drawable.i_cerrar, "Descartar") { siGuardado { cargar() } }
        boton(R.drawable.i_listo, "Guardar", K_GREEN) {
            val x = ed.text.toString()
            // Primero a un temporal: si algo falla, el original queda entero
            val tmp = libre(e.archivo.parentFile!!, ".${e.nombre}.tmp")
            try {
                tmp.writeText(x)
                if (!tmp.renameTo(e.archivo)) throw IOException("no se pudo reemplazar")
                elemDe(e.archivo)?.let { lista[i] = it }
                original = x; acciones.avisar("Guardado"); acciones.cambio(); siGuardado { cargar() }
            } catch (y: IOException) { tmp.delete(); acciones.avisar("No se guardó: ${y.message}") }
        }
        ed.requestFocus()
    }
}
