// Editor de imágenes (equivale a EditorImagen): recortar, girar, filtros, pincel, texto, formas, censurar, quitar fondo...
// Nunca toca el original: guarda una copia.
package com.tiosistemas.explorador

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private enum class Modo { VER, RECORTAR, AJUSTAR, PINCEL, BORRADOR, FLOTANTE, FORMA, CENSURAR, FONDO }
private enum class Forma(val t: String) { RECT("▭ Rectángulo"), ELIPSE("◯ Elipse"), LINEA("╱ Línea"), FLECHA("➔ Flecha") }

/** Texto o imagen suelta que se mueve, gira y agranda con los dedos hasta fijarla. */
private class Suelto(val w: Float, val h: Float, var cx: Float, var cy: Float, val pinta: (Canvas) -> Unit) {
    var esc = 1f; var giro = 0f
    fun dibuja(c: Canvas) { c.save(); c.translate(cx, cy); c.rotate(giro); c.scale(esc, esc); c.translate(-w / 2, -h / 2); pinta(c); c.restore() }
}

@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class Editor(private val a: Activity, private val f: File, private val casa: Casa) : FrameLayout(a) {
    interface Casa { fun avisar(t: String); fun confirmar(t: String, si: () -> Unit); fun elegir(mime: String, f: (Uri) -> Unit); fun cerrarEditor(guardado: File?) }

    private val ui = Handler(Looper.getMainLooper()); private val hilo = Executors.newSingleThreadExecutor()
    private var im: Bitmap? = null
    private val atras = ArrayList<Bitmap>(); private val delante = ArrayList<Bitmap>()
    private var modo = Modo.VER; private var cambios = false; private var ocupado = false; private var cerrado = false
    private var color = 0xFFFF5F5F.toInt(); private var grosor = 12; private var tol = 30
    private var forma = Forma.RECT; private var relleno = false; private var tapa = 0
    private var suelto: Suelto? = null
    private var proporcion = 0f; private val corte = RectF(); private val marco = RectF(); private var haciendoMarco = false
    private var muestra: Bitmap? = null; private var ajuste = Ajuste(); private var turno = 0
    private val lienzo = Lienzo()
    private val opciones = LinearLayout(a); private val herr = LinearLayout(a); private val titulo = a.texto("Editor", 15f, K_MAGENTA, true)
    private val espera = ProgressBar(a)

    init {
        setBackgroundColor(0xFF08090C.toInt()); isClickable = true
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        col.addView(LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(K_PANEL)
            addView(a.icono(R.drawable.i_atras, "Volver") { salir() }); addView(titulo.apply { setSingleLine() }, LinearLayout.LayoutParams(0, JUSTO, 1f))
            addView(a.texto("↶", 24f).apply { gravity = Gravity.CENTER; contentDescription = "Deshacer"; setOnClickListener { deshacer(atras, delante) } }, LinearLayout.LayoutParams(a.dp(46), a.dp(48)))
            addView(a.texto("↷", 24f).apply { gravity = Gravity.CENTER; contentDescription = "Rehacer"; setOnClickListener { deshacer(delante, atras) } }, LinearLayout.LayoutParams(a.dp(46), a.dp(48)))
            addView(a.texto("GUARDAR", 14f, K_GREEN, true).apply { gravity = Gravity.CENTER; setPadding(a.dp(12), 0, a.dp(14), 0); setOnClickListener { guardar() } }, LinearLayout.LayoutParams(JUSTO, a.dp(48)))
        })
        col.addView(FrameLayout(a).apply { addView(lienzo, LayoutParams(LLENO, LLENO)); addView(espera, LayoutParams(a.dp(48), a.dp(48), Gravity.CENTER)) }, LinearLayout.LayoutParams(LLENO, 0, 1f))
        opciones.apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(K_INPUT) }
        col.addView(opciones)
        col.addView(HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; setBackgroundColor(K_PANEL); addView(herr) })
        addView(col, LayoutParams(LLENO, LLENO))
        for ((t, x) in listOf<Pair<String, () -> Unit>>("Recortar" to { recortar() }, "Girar" to { girar() }, "Filtros" to { ajustes() }, "Pincel" to { pincel(Modo.PINCEL) }, "Texto" to { texto() }, "Formas" to { formas() },
            "Censurar" to { censurar() }, "Quitar fondo" to { fondo() }, "Borrador" to { pincel(Modo.BORRADOR) }, "Pegar imagen" to { pegar() }, "Tamaño" to { tamano() }))
            herr.addView(a.texto(t, 14f).apply { gravity = Gravity.CENTER; setPadding(a.dp(14), 0, a.dp(14), 0); setOnClickListener { if (im != null && !ocupado) { soltar(); x(); marcar(t) } } }, LinearLayout.LayoutParams(JUSTO, a.dp(50)))
        titulo.text = f.name
        hacer({ imagen(f, 4096)?.copy(Bitmap.Config.ARGB_8888, true) }) { b -> if (b == null) { casa.avisar("No se puede abrir esta imagen"); casa.cerrarEditor(null) } else { im = b; b.setHasAlpha(true); lienzo.encajar(); info() } }
    }

    // ------------------------------------------------------------- general
    private fun info() { im?.let { titulo.text = "${it.width}×${it.height}  ·  ${f.name}" } }
    private fun marcar(t: String?) { for (i in 0 until herr.childCount) (herr.getChildAt(i) as TextView).let { it.setTextColor(if (it.text == t && modo != Modo.VER) K_ACCENT else K_TEXT) } }
    private fun <T> hacer(trabajo: () -> T, listo: (T) -> Unit) {
        ocupado = true; espera.visibility = VISIBLE
        hilo.execute {
            val r = try { Result.success(trabajo()) } catch (e: Exception) { Result.failure(e) } catch (e: OutOfMemoryError) { Result.failure(e) }
            ui.post { if (!cerrado) { ocupado = false; espera.visibility = GONE; r.fold(listo) { casa.avisar(if (it is OutOfMemoryError) "No hay memoria para una imagen tan grande" else "No se pudo: ${it.message}") } } }
        }
    }
    private fun recordar() { val b = im ?: return; atras.add(b.copy(Bitmap.Config.ARGB_8888, true)); delante.clear(); cambios = true; while (atras.size > 1 && (atras.size > 15 || atras.sumOf { it.allocationByteCount.toLong() } > 260_000_000)) atras.removeAt(0) }
    private fun deshacer(de: ArrayList<Bitmap>, a2: ArrayList<Bitmap>) {
        if (ocupado) return
        if (modo != Modo.VER && modo != Modo.PINCEL && modo != Modo.BORRADOR && modo != Modo.FORMA && modo != Modo.CENSURAR && modo != Modo.FONDO) { nada(); return }
        val b = im ?: return
        if (de.isEmpty()) { casa.avisar("Nada más"); return }
        a2.add(b); im = de.removeAt(de.lastIndex); lienzo.encajar(); info()
    }
    private fun nada() { modo = Modo.VER; suelto = null; muestra = null; turno++; opciones.removeAllViews(); marcar(null); lienzo.invalidate() }
    /** Al cambiar de herramienta: lo que estaba suelto se fija. */
    private fun soltar() { if (modo == Modo.FLOTANTE) fijar(); if (modo == Modo.AJUSTAR && muestra != null) casa.avisar("Filtro sin aplicar: descartado"); nada() }
    fun salir() { if (modo != Modo.VER) { nada(); return }; if (cambios) casa.confirmar("¿Salir sin guardar los cambios?") { cerrar(); casa.cerrarEditor(null) } else { cerrar(); casa.cerrarEditor(null) } }
    fun cerrar() { cerrado = true; hilo.shutdown(); ui.removeCallbacksAndMessages(null) }
    /** Cambia la imagen entera por el resultado de [t], en segundo plano. */
    private fun cambiar(luego: () -> Unit = {}, t: (Bitmap) -> Bitmap) { val b = im ?: return; hacer({ t(b).let { if (it.isMutable && it.config == Bitmap.Config.ARGB_8888) it else it.copy(Bitmap.Config.ARGB_8888, true) } }) { recordar(); im = it; it.setHasAlpha(true); nada(); lienzo.encajar(); info(); luego() } }
    private fun puntos(b: Bitmap) = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
    private fun bitmap(p: IntArray, w: Int, h: Int) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setHasAlpha(true); setPixels(p, 0, w, 0, 0, w, h) }

    // ------------------------------------------------------------- opciones
    private fun fila(vararg v: View) = opciones.addView(HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(a.dp(8), 0, a.dp(8), 0); v.forEach { addView(it) } }) })
    private fun chip(t: String, c: Int = K_TEXT, x: () -> Unit) = a.texto(t, 13f, c, c != K_TEXT).apply { gravity = Gravity.CENTER; setPadding(a.dp(12), 0, a.dp(12), 0); layoutParams = LinearLayout.LayoutParams(JUSTO, a.dp(44)); setOnClickListener { if (!ocupado) x() } }
    private fun barra(t: String, min: Int, max: Int, v: Int, x: (Int) -> Unit) = LinearLayout(a).apply {
        gravity = Gravity.CENTER_VERTICAL; setPadding(a.dp(14), 0, a.dp(10), 0)
        val n = a.texto("$v", 12f, K_DIM); addView(a.texto(t, 12f), LinearLayout.LayoutParams(a.dp(84), JUSTO))
        addView(SeekBar(a).apply { this.max = max - min; progress = v - min; contentDescription = t
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener { override fun onProgressChanged(s: SeekBar, p: Int, mio: Boolean) { n.text = "${p + min}"; x(p + min) }; override fun onStartTrackingTouch(s: SeekBar) {}; override fun onStopTrackingTouch(s: SeekBar) {} }) }, LinearLayout.LayoutParams(0, a.dp(36), 1f))
        addView(n, LinearLayout.LayoutParams(a.dp(36), JUSTO))
    }
    private val paleta = intArrayOf(Color.WHITE, Color.BLACK, 0xFFFF5F5F.toInt(), 0xFFFF9646.toInt(), 0xFFFFCD5A.toInt(), 0xFF50E68C.toInt(), 0xFF5AD7FF.toInt(), 0xFF3C6EFF.toInt(), 0xFFBE6EFF.toInt(), 0xFFFF6EC7.toInt(), 0xFF8B5A2B.toInt(), 0xFF808080.toInt())
    private fun colores(cambio: () -> Unit = {}) {
        val l = ArrayList<View>()
        for (c in paleta) l.add(View(a).apply { background = a.caja(c, if (c == color) K_ACCENT else K_BORDER, 16); contentDescription = "Color"; layoutParams = LinearLayout.LayoutParams(a.dp(32), a.dp(32)).apply { setMargins(a.dp(5), a.dp(7), a.dp(5), a.dp(7)) }
            setOnClickListener { color = c; l.forEachIndexed { i, v -> v.background = a.caja(paleta[i], if (paleta[i] == c) K_ACCENT else K_BORDER, 16) }; cambio(); lienzo.invalidate() } })
        fila(*l.toTypedArray())
    }

    // ------------------------------------------------------------- herramientas
    private fun recortar() {
        val b = im!!; modo = Modo.RECORTAR; proporcion = 0f; corte.set(b.width * 0.05f, b.height * 0.05f, b.width * 0.95f, b.height * 0.95f)
        val l = listOf("Libre" to 0f, "Cuadrado" to 1f, "4:3" to 4 / 3f, "3:4" to 3 / 4f, "16:9" to 16 / 9f, "9:16" to 9 / 16f)
        fila(chip("✔ RECORTAR", K_GREEN) { val r = RectF(corte); cambiar { Bitmap.createBitmap(it, r.left.toInt(), r.top.toInt(), r.width().toInt().coerceIn(1, it.width - r.left.toInt()), r.height().toInt().coerceIn(1, it.height - r.top.toInt())) } },
            *l.map { (t, p) -> chip(t) { proporcion = p; if (p > 0) { val w = minOf(b.width * 0.95f, b.height * 0.95f * p); val h = w / p; corte.set((b.width - w) / 2, (b.height - h) / 2, (b.width + w) / 2, (b.height + h) / 2) }; lienzo.invalidate() } }.toTypedArray())
        lienzo.invalidate()
    }
    private fun girar() { fun g(m: Matrix.() -> Unit) = cambiar({ girar() }) { Bitmap.createBitmap(it, 0, 0, it.width, it.height, Matrix().apply(m), true) }
        opciones.removeAllViews(); modo = Modo.VER; fila(chip("⟲ Izquierda") { g { postRotate(-90f) } }, chip("⟳ Derecha") { g { postRotate(90f) } }, chip("⇆ Espejo") { g { postScale(-1f, 1f) } }, chip("⇅ Voltear") { g { postScale(1f, -1f) } }) }

    private fun ajustes() {
        modo = Modo.AJUSTAR; ajuste = Ajuste(); val b = im!!
        val k = minOf(1f, 900f / maxOf(b.width, b.height)); val pw = maxOf(1, (b.width * k).toInt()); val ph = maxOf(1, (b.height * k).toInt())
        val mini = puntos(Bitmap.createScaledBitmap(b, pw, ph, true)); val v = IntArray(7)
        fun ver() { val n = ++turno; val j = ajuste; hilo.execute { if (n == turno) { val m = bitmap(ajustar(mini, pw, ph, j), pw, ph); ui.post { if (n == turno && modo == Modo.AJUSTAR) { muestra = m; lienzo.invalidate() } } } } }
        fun pon() {
            opciones.removeAllViews()
            fila(chip("✔ APLICAR", K_GREEN) { val j = ajuste; turno++; cambiar { x -> bitmap(ajustar(puntos(x), x.width, x.height, j), x.width, x.height) } },
                *FILTROS.map { (t, j) -> chip(t) { ajuste = j; intArrayOf(j.brillo, j.contraste, j.sat, j.calor, j.nitidez, j.borroso, j.vineta).copyInto(v); pon(); ver() } }.toTypedArray())
            val s = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
            listOf("Brillo" to -100, "Contraste" to -100, "Color" to -100, "Calidez" to -100, "Nitidez" to 0, "Desenfoque" to 0, "Viñeta" to 0).forEachIndexed { i, (t, min) ->
                s.addView(barra(t, min, 100, v[i]) { x -> v[i] = x; ajuste = Ajuste(v[0], v[1], v[2], v[3], v[4], v[5], v[6], ajuste.sepia, ajuste.invertir); ver() }) }
            opciones.addView(android.widget.ScrollView(a).apply { addView(s) }, LinearLayout.LayoutParams(LLENO, a.dp(150)))
        }
        pon()
    }

    private fun pincel(m: Modo) { modo = m; if (m == Modo.PINCEL) colores(); opciones.addView(barra("Grosor", 1, 100, grosor) { grosor = it }) }

    private fun texto() {
        val e = EditText(a).apply { hint = "Escribe el texto"; setTextColor(K_TEXT); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE; maxLines = 4 }
        AlertDialog.Builder(a).setTitle("Texto").setView(FrameLayout(a).apply { setPadding(a.dp(20), a.dp(8), a.dp(20), 0); addView(e) }).setNegativeButton("Cancelar", null)
            .setPositiveButton("Poner") { _, _ -> val t = e.text.toString().trimEnd(); if (t.isNotEmpty()) ponTexto(t) }.create().apply { window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE) }.show()
        e.requestFocus()
    }
    private fun ponTexto(t: String) {
        val b = im ?: return; val tam = b.width / 9f; var borde = true; var letra = Typeface.DEFAULT_BOLD; val l = t.split('\n')
        fun p() = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = tam; typeface = letra; textAlign = Paint.Align.CENTER }
        fun crea() {
            val v = suelto; val w = l.maxOf { p().measureText(it) } + tam * 0.4f; val h = l.size * tam * 1.2f
            suelto = Suelto(w, h, v?.cx ?: (b.width / 2f), v?.cy ?: (b.height / 2f)) { c ->
                val q = p(); val y0 = -q.ascent() + tam * 0.05f
                if (borde) { q.style = Paint.Style.STROKE; q.strokeWidth = tam * 0.14f; q.strokeJoin = Paint.Join.ROUND; q.color = if (Color.luminance(color) < 0.2f) Color.WHITE else Color.BLACK; l.forEachIndexed { i, s -> c.drawText(s, w / 2, y0 + i * tam * 1.2f, q) } }
                q.style = Paint.Style.FILL; q.color = color; l.forEachIndexed { i, s -> c.drawText(s, w / 2, y0 + i * tam * 1.2f, q) }
            }.apply { if (v != null) { esc = v.esc; giro = v.giro } else esc = minOf(1f, b.width * 0.9f / w) }
            lienzo.invalidate()
        }
        nada(); modo = Modo.FLOTANTE; marcar("Texto"); crea()
        fila(chip("✔ FIJAR", K_GREEN) { fijar() }, chip("Borde") { borde = !borde; crea() }, *listOf("Normal" to Typeface.DEFAULT_BOLD, "Serif" to Typeface.create(Typeface.SERIF, Typeface.BOLD), "Máquina" to Typeface.create(Typeface.MONOSPACE, Typeface.BOLD), "A mano" to Typeface.create("cursive", Typeface.BOLD)).map { (n, f) -> chip(n) { letra = f; crea() } }.toTypedArray())
        colores { crea() }; ayuda()
    }
    private fun ayuda() = opciones.addView(a.texto("Un dedo: mover · Dos dedos: tamaño y giro", 11f, K_DIM).apply { setPadding(a.dp(14), 0, 0, a.dp(6)) })
    private fun pegar() = casa.elegir("image/*") { u ->
        hacer({ a.contentResolver.openInputStream(u)!!.use { it.readBytes() }.let { d ->
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeByteArray(d, 0, d.size, o)
            var s = 1; while (maxOf(o.outWidth, o.outHeight) / (s * 2) >= 2048) s *= 2
            BitmapFactory.decodeByteArray(d, 0, d.size, BitmapFactory.Options().apply { inSampleSize = s }) } }) { x ->
            val b = im
            if (x == null || b == null) casa.avisar("No es una imagen") else {
                nada(); modo = Modo.FLOTANTE; marcar("Pegar imagen"); val q = Paint(Paint.FILTER_BITMAP_FLAG)
                suelto = Suelto(x.width.toFloat(), x.height.toFloat(), b.width / 2f, b.height / 2f) { it.drawBitmap(x, 0f, 0f, q) }.apply { esc = minOf(b.width * 0.5f / x.width, b.height * 0.5f / x.height) }
                fila(chip("✔ FIJAR", K_GREEN) { fijar() }, chip("Opacidad 50 %") { q.alpha = if (q.alpha == 255) 128 else 255; lienzo.invalidate() }, chip("Descartar", K_RED) { nada() }); ayuda()
            }
        }
    }
    private fun fijar() { val s = suelto; val b = im; if (s != null && b != null) { recordar(); s.dibuja(Canvas(b)) }; nada() }

    private fun formas() { modo = Modo.FORMA; val r = chip(if (relleno) "■ Relleno" else "□ Solo borde") {}; r.setOnClickListener { relleno = !relleno; r.text = if (relleno) "■ Relleno" else "□ Solo borde" }
        val l = ArrayList<TextView>(); for (x in Forma.entries) l.add(chip(x.t) { forma = x; l.forEachIndexed { i, v -> v.setTextColor(if (i == x.ordinal) K_ACCENT else K_TEXT) } }.apply { if (x == forma) setTextColor(K_ACCENT) })
        fila(*l.toTypedArray(), r); colores(); opciones.addView(barra("Grosor", 1, 100, grosor) { grosor = it }) }
    private fun censurar() { modo = Modo.CENSURAR; val l = ArrayList<TextView>(); listOf("Pixelar", "Desenfocar", "Tapar").forEachIndexed { i, t -> l.add(chip(t) { tapa = i; l.forEachIndexed { j, v -> v.setTextColor(if (j == i) K_ACCENT else K_TEXT) } }.apply { if (i == tapa) setTextColor(K_ACCENT) }) }
        fila(*l.toTypedArray()); opciones.addView(a.texto("Arrastra sobre lo que quieras ocultar. Para datos delicados usa «Tapar»: lo pixelado a veces se puede adivinar.", 11f, K_DIM).apply { setPadding(a.dp(14), 0, a.dp(14), a.dp(6)) }) }
    private fun fondo() { modo = Modo.FONDO; fila(chip("✨ Automático (por los bordes)", K_GREEN) { quitar(-1, -1) }); opciones.addView(barra("Parecido", 1, 120, tol) { tol = it })
        opciones.addView(a.texto("O toca el color que quieras quitar. Guarda en PNG para conservar la transparencia.", 11f, K_DIM).apply { setPadding(a.dp(14), 0, a.dp(14), a.dp(6)) }) }
    private fun quitar(x: Int, y: Int) { val b = im!!; val t = tol; hacer({ val p = puntos(b); val n = quitarFondo(p, b.width, b.height, x, y, t); n to bitmap(p, b.width, b.height) }) { (n, r) -> if (n == 0) casa.avisar("Ahí ya no hay nada") else { recordar(); im = r; lienzo.invalidate() } } }

    private fun tamano() {
        val b = im!!; modo = Modo.VER
        val e = EditText(a).apply { setText("${b.width}"); setTextColor(K_TEXT); inputType = InputType.TYPE_CLASS_NUMBER; selectAll() }
        AlertDialog.Builder(a).setTitle("Ancho en píxeles (ahora ${b.width}×${b.height})").setView(FrameLayout(a).apply { setPadding(a.dp(20), a.dp(8), a.dp(20), 0); addView(e) }).setNegativeButton("Cancelar", null)
            .setPositiveButton("Cambiar") { _, _ -> val w = e.text.toString().toIntOrNull() ?: 0; val h = (w.toLong() * b.height / b.width).toInt(); if (w < 1 || h < 1 || w > 8192 || h > 8192) casa.avisar("Entre 1 y 8192 píxeles") else cambiar { Bitmap.createScaledBitmap(it, w, h, true) } }.show()
    }

    @Suppress("DEPRECATION")
    private fun guardar() {
        if (ocupado) return
        if (modo == Modo.AJUSTAR && muestra != null) { casa.avisar("Pulsa antes «Aplicar» o cambia de herramienta"); return }
        soltar(); val b = im ?: return
        val l = listOf("PNG (sin pérdida, con transparencia)", "JPG calidad alta", "JPG ligero", "WebP (ocupa menos)")
        AlertDialog.Builder(a).setTitle("Guardar una copia como").setItems(l.toTypedArray()) { _, i ->
            hacer({
                val o = libre(f.parentFile!!, f.nameWithoutExtension + "_editada." + arrayOf("png", "jpg", "jpg", "webp")[i])
                val x = if (i == 1 || i == 2) Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888).also { Canvas(it).apply { drawColor(Color.WHITE); drawBitmap(b, 0f, 0f, null) } } else b
                seguro(o) { t -> t.outputStream().use { s -> if (!x.compress(when (i) { 0 -> Bitmap.CompressFormat.PNG; 1, 2 -> Bitmap.CompressFormat.JPEG; else -> if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP }, intArrayOf(100, 95, 75, 90)[i], s)) throw Fallo("no se pudo codificar") } }
                o
            }) { o -> cambios = false; cerrar(); casa.avisar("Guardada: ${o.name}"); casa.cerrarEditor(o) }
        }.show()
    }

    // ------------------------------------------------------------- lienzo
    private inner class Lienzo : View(a) {
        private var base = 1f; private var esc = 1f; private var x0 = 0f; private var y0 = 0f
        private var ux = 0f; private var uy = 0f; private var ix = 0f; private var iy = 0f; private var activo = false; private var dos = false; private var asa = 0
        private var dist = 0f; private var ang = 0f; private var mx = 0f; private var my = 0f; private var trazo = Path(); private var antes: Bitmap? = null
        private val pinta = Paint(Paint.FILTER_BITMAP_FLAG); private val linea = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val damero = Paint().apply { val n = a.dp(8); val b = Bitmap.createBitmap(n * 2, n * 2, Bitmap.Config.ARGB_8888); Canvas(b).apply { drawColor(0xFF2A2E38.toInt()); val q = Paint().apply { color = 0xFF3A404C.toInt() }; drawRect(0f, 0f, n.toFloat(), n.toFloat(), q); drawRect(n.toFloat(), n.toFloat(), n * 2f, n * 2f, q) }; shader = BitmapShader(b, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT) }
        private val k get() = base * esc
        init { contentDescription = "Imagen que se edita" }

        fun encajar() { val b = im ?: return; if (width == 0) return; val m = a.dp(14); base = minOf((width - m * 2f) / b.width, (height - m * 2f) / b.height); esc = 1f; x0 = (width - b.width * base) / 2; y0 = (height - b.height * base) / 2; invalidate() }
        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = encajar()
        private fun grueso(b: Bitmap) = maxOf(1f, grosor * maxOf(b.width, b.height) / 1000f)
        private fun brocha(b: Bitmap) = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; strokeWidth = grueso(b); color = this@Editor.color; if (modo == Modo.BORRADOR) xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }

        override fun onDraw(c: Canvas) {
            val b = im ?: return
            c.save(); c.translate(x0, y0); c.scale(k, k); c.clipRect(0f, 0f, b.width.toFloat(), b.height.toFloat())
            c.save(); c.scale(1 / k, 1 / k); c.drawRect(0f, 0f, b.width * k, b.height * k, damero); c.restore()
            val m = muestra
            if (m != null && modo == Modo.AJUSTAR) c.drawBitmap(m, null, RectF(0f, 0f, b.width.toFloat(), b.height.toFloat()), pinta) else c.drawBitmap(b, 0f, 0f, pinta)
            suelto?.dibuja(c)
            if (haciendoMarco && modo == Modo.FORMA) dibujaForma(c, b)
            c.restore()
            c.save(); c.translate(x0, y0)
            linea.strokeWidth = a.dp(2).toFloat(); linea.color = K_ACCENT
            suelto?.let { s -> c.save(); c.translate(s.cx * k, s.cy * k); c.rotate(s.giro); val w = s.w * s.esc * k / 2; val h = s.h * s.esc * k / 2; c.drawRect(-w, -h, w, h, linea); c.restore() }
            if (haciendoMarco && modo == Modo.CENSURAR) c.drawRect(marco.left * k, marco.top * k, marco.right * k, marco.bottom * k, linea)
            if (modo == Modo.RECORTAR) {
                val r = RectF(corte.left * k, corte.top * k, corte.right * k, corte.bottom * k); val s = Paint().apply { color = 0xA0000000.toInt() }; val w = b.width * k; val h = b.height * k
                c.drawRect(0f, 0f, w, r.top, s); c.drawRect(0f, r.bottom, w, h, s); c.drawRect(0f, r.top, r.left, r.bottom, s); c.drawRect(r.right, r.top, w, r.bottom, s)
                c.drawRect(r, linea); linea.strokeWidth = 1f; linea.color = 0x80FFFFFF.toInt()
                for (i in 1..2) { c.drawLine(r.left + r.width() * i / 3, r.top, r.left + r.width() * i / 3, r.bottom, linea); c.drawLine(r.left, r.top + r.height() * i / 3, r.right, r.top + r.height() * i / 3, linea) }
                val q = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = K_ACCENT }; for (x in listOf(r.left, r.right)) for (y in listOf(r.top, r.bottom)) c.drawCircle(x, y, a.dp(8).toFloat(), q)
            }
            c.restore()
        }

        private fun dibujaForma(c: Canvas, b: Bitmap) {
            val p = brocha(b); val g = grueso(b); val r = RectF(minOf(ix, ux), minOf(iy, uy), maxOf(ix, ux), maxOf(iy, uy))
            if (relleno && (forma == Forma.RECT || forma == Forma.ELIPSE)) p.style = Paint.Style.FILL_AND_STROKE
            when (forma) {
                Forma.RECT -> c.drawRect(r, p); Forma.ELIPSE -> c.drawOval(r, p); Forma.LINEA -> c.drawLine(ix, iy, ux, uy, p)
                Forma.FLECHA -> { val t = atan2(uy - iy, ux - ix); val l = maxOf(g * 4, hypot(ux - ix, uy - iy) * 0.12f); c.drawLine(ix, iy, ux, uy, p); for (s in listOf(2.6f, -2.6f)) c.drawLine(ux, uy, ux + l * cos(t + s), uy + l * sin(t + s), p) }
            }
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            val b = im ?: return true; if (ocupado) return true
            val x = (e.x - x0) / k; val y = (e.y - y0) / k
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { dos = false; activo = true; ix = x; iy = y; ux = x; uy = y; baja(b, x, y) }
                MotionEvent.ACTION_POINTER_DOWN -> if (e.pointerCount == 2) {
                    // Era un pellizco, no un trazo: se deshace lo que hubiera empezado
                    if (activo && !dos) antes?.let { im = it; if (atras.isNotEmpty()) atras.removeAt(atras.lastIndex) }
                    antes = null; haciendoMarco = false; dos = true; activo = false; mide(e)
                }
                MotionEvent.ACTION_MOVE -> if (dos && e.pointerCount >= 2) {
                    val d0 = dist; val g0 = ang; val x1 = mx; val y1 = my; mide(e); val s = suelto; val f = if (d0 > 0) dist / d0 else 1f
                    if (s != null) { s.esc = (s.esc * f).coerceIn(0.02f, 50f); s.giro += ang - g0; s.cx += (mx - x1) / k; s.cy += (my - y1) / k }
                    else { val n = (esc * f).coerceIn(0.5f, 30f); val r = n / esc; x0 = mx - (x1 - x0) * r; y0 = my - (y1 - y0) * r; esc = n }
                } else if (activo) { mueve(b, x, y); if (modo != Modo.VER && modo != Modo.AJUSTAR) { ux = x; uy = y } }
                MotionEvent.ACTION_UP -> { if (activo) sube(b); activo = false; haciendoMarco = false; antes = null }
                MotionEvent.ACTION_CANCEL -> { activo = false; haciendoMarco = false; antes = null }
            }
            invalidate(); return true
        }
        private fun mide(e: MotionEvent) { val dx = e.getX(1) - e.getX(0); val dy = e.getY(1) - e.getY(0); dist = hypot(dx, dy); ang = Math.toDegrees(atan2(dy, dx).toDouble()).toFloat(); mx = (e.getX(0) + e.getX(1)) / 2; my = (e.getY(0) + e.getY(1)) / 2 }

        private fun baja(b: Bitmap, x: Float, y: Float) { when (modo) {
            Modo.PINCEL, Modo.BORRADOR -> { recordar(); antes = atras.last(); trazo = Path().apply { moveTo(x, y); lineTo(x + 0.1f, y) }; Canvas(b).drawPath(trazo, brocha(b)) }
            Modo.FORMA, Modo.CENSURAR -> { haciendoMarco = true; marco.set(x, y, x, y) }
            Modo.RECORTAR -> { val t = a.dp(30) / k; asa = 0; if (abs(x - corte.left) < t) asa = 1 else if (abs(x - corte.right) < t) asa = 2; if (abs(y - corte.top) < t) asa += 4 else if (abs(y - corte.bottom) < t) asa += 8 }
            else -> {}
        } }
        private fun mueve(b: Bitmap, x: Float, y: Float) { when (modo) {
            Modo.PINCEL, Modo.BORRADOR -> { val s = Path().apply { moveTo(ux, uy); lineTo(x, y) }; Canvas(b).drawPath(s, brocha(b)) }
            Modo.FLOTANTE -> suelto?.let { it.cx += x - ux; it.cy += y - uy }
            Modo.CENSURAR -> marco.set(minOf(ix, x), minOf(iy, y), maxOf(ix, x), maxOf(iy, y))
            Modo.RECORTAR -> {
                val w = b.width.toFloat(); val h = b.height.toFloat(); val min = 16f.coerceAtMost(minOf(w, h))
                if (asa == 0) { val dx = (x - ux).coerceIn(-corte.left, w - corte.right); val dy = (y - uy).coerceIn(-corte.top, h - corte.bottom); corte.offset(dx, dy) }
                else {
                    if (asa and 1 != 0) corte.left = x.coerceIn(0f, corte.right - min); if (asa and 2 != 0) corte.right = x.coerceIn(corte.left + min, w)
                    if (asa and 4 != 0) corte.top = y.coerceIn(0f, corte.bottom - min); if (asa and 8 != 0) corte.bottom = y.coerceIn(corte.top + min, h)
                    if (proporcion > 0) {
                        val arriba = asa and 4 != 0; var cw = if (asa and 3 != 0) corte.width() else corte.height() * proporcion
                        cw = minOf(cw, (if (arriba) corte.bottom else h - corte.top) * proporcion, if (asa and 1 != 0) corte.right else w - corte.left)
                        if (asa and 1 != 0) corte.left = corte.right - cw else corte.right = corte.left + cw
                        if (arriba) corte.top = corte.bottom - cw / proporcion else corte.bottom = corte.top + cw / proporcion
                    }
                }
            }
            else -> if (modo == Modo.VER || modo == Modo.AJUSTAR) { x0 += (x - ux) * k; y0 += (y - uy) * k; }
        } }
        private fun sube(b: Bitmap) { when (modo) {
            Modo.FORMA -> if (hypot(ux - ix, uy - iy) * k > a.dp(6)) { recordar(); dibujaForma(Canvas(b), b) }
            Modo.CENSURAR -> {
                val l = marco.left.toInt().coerceIn(0, b.width); val t = marco.top.toInt().coerceIn(0, b.height); val w = marco.right.toInt().coerceIn(0, b.width) - l; val h = marco.bottom.toInt().coerceIn(0, b.height) - t
                if (w > 3 && h > 3) {
                    recordar(); val lado = maxOf(8, maxOf(b.width, b.height) / 45, minOf(w, h) / 6)
                    if (tapa == 2) Canvas(b).drawRect(l.toFloat(), t.toFloat(), (l + w).toFloat(), (t + h).toFloat(), Paint().apply { this.color = Color.BLACK })
                    else { val p = IntArray(w * h); b.getPixels(p, 0, w, l, t, w, h); val r = if (tapa == 0) p.also { pixelar(it, w, h, lado) } else desenfocar(p, w, h, lado); b.setPixels(r, 0, w, l, t, w, h) }
                }
            }
            Modo.FONDO -> { val x = ux.toInt(); val y = uy.toInt(); if (hypot(ux - ix, uy - iy) * k < a.dp(10) && x in 0 until b.width && y in 0 until b.height) quitar(x, y) }
            else -> {}
        } }
    }
}
