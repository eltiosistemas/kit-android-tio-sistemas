// La base de la pantalla: cabecera, lista, pestañas, selección múltiple, temas y volver. Igual en Metadatos, Buscador y QueOcupa.
package com.tiosistemas.compresor

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.SpannableStringBuilder
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

const val CREDITO = "Hecho por @tio.sistemas"
const val LLENO = ViewGroup.LayoutParams.MATCH_PARENT
const val JUSTO = ViewGroup.LayoutParams.WRAP_CONTENT
fun Context.dp(v: Number) = (v.toFloat() * resources.displayMetrics.density + .5f).toInt()
fun Context.texto(t: CharSequence, sp: Float, c: Int = Piel.hoy.tinta, fuerte: Boolean = false) = TextView(this).apply { text = t; textSize = sp; setTextColor(c); typeface = if (fuerte) Piel.hoy.fuerte else Piel.hoy.letra }
fun Context.forma(c: Int, borde: Int = 0) = GradientDrawable().apply { setColor(c); cornerRadius = dp(if (Piel.hoy.oscura) 3 else 12).toFloat(); if (borde != 0) setStroke(dp(1), borde) }
fun Context.boton(t: String, fondo: Int = Piel.hoy.claro, tinta: Int = Piel.hoy.tinta, al: () -> Unit) = texto(t, 14f, tinta, true).apply {
    gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(10), dp(6), dp(10), dp(6)); background = RippleDrawable(ColorStateList.valueOf(0x33808080), forma(fondo, Piel.hoy.linea), forma(-1))
    accessibilityDelegate = object : View.AccessibilityDelegate() { override fun onInitializeAccessibilityNodeInfo(v: View, i: android.view.accessibility.AccessibilityNodeInfo) { super.onInitializeAccessibilityNodeInfo(v, i); i.className = "android.widget.Button" } }
    setOnClickListener { al() }
}
fun View.ve(si: Boolean) { val v = if (si) View.VISIBLE else View.GONE; if (visibility != v) visibility = v }
fun nuevo() = SpannableStringBuilder()
fun SpannableStringBuilder.mas(t: String, c: Int = Piel.hoy.tinta, fuerte: Boolean = false): SpannableStringBuilder { val i = length; append(t); setSpan(ForegroundColorSpan(c), i, length, 0); if (fuerte) setSpan(StyleSpan(android.graphics.Typeface.BOLD), i, length, 0); return this }
fun cuando(t: Long, f: String = "dd/MM/yyyy HH:mm"): String = SimpleDateFormat(f, Locale.ROOT).format(Date(t))

enum class Clase { CARTA, CABEZA, BOTON }
/** Una fila de la lista. [icono]: de qué sale la miniatura. [id]: si lo tiene, se puede elegir dejándola pulsada. [barra]: 0..1 de relleno. */
class Fila(val texto: CharSequence, val clase: Clase = Clase.CARTA, val icono: Any? = null, val id: Any? = null, val barra: Float = 0f, val tono: Int = 0, val al: (() -> Unit)? = null)

abstract class Pantalla : Activity() {
    protected abstract val nombre: String; protected abstract val version: String; protected abstract val nombres: List<String>; protected abstract val limites: String
    protected val h = Handler(Looper.getMainLooper()); protected val pila = ArrayList<Any>(); protected var hoja = 0; protected val sel = LinkedHashSet<Any>()
    protected lateinit var lista: ListView; protected lateinit var controles: LinearLayout; private lateinit var titulo: TextView; private lateinit var sub: TextView; private lateinit var bAtras: TextView; private lateinit var vacio: TextView; private lateinit var pie: LinearLayout; private lateinit var acciones: LinearLayout
    private val pestanas = ArrayList<TextView>(); private val filas = Filas(); private var lugares = HashMap<Any, Int>(); private val hilos = Executors.newFixedThreadPool(3); private var alVolver: Any? = null
    private val minis = object : LruCache<Any, Bitmap>(24 * 1024) { override fun sizeOf(k: Any, v: Bitmap) = v.byteCount / 1024 }

    /** Lo que se ve ahora mismo. */
    protected abstract fun filas(): List<Fila>
    protected abstract fun cabeza(): Pair<String, String>
    protected open fun nada() = "No hay nada"
    protected open fun ponControles(l: LinearLayout) {}
    protected open fun cuidaControles() {}
    protected open fun icono(de: Any, px: Int): Bitmap? = null
    protected open fun deSeleccion(): List<Pair<String, () -> Unit>> = emptyList()
    protected open fun deMenu(): List<Pair<String, () -> Unit>> = emptyList()

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false) else @Suppress("DEPRECATION") run { window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION }
        Piel.hoy = Piel.entries.firstOrNull { it.name == prefs().getString("tema", "") } ?: Piel.MATRIX
        viste()
    }
    override fun onDestroy() { super.onDestroy(); hilos.shutdownNow() }
    protected fun prefs() = getSharedPreferences("ajustes", MODE_PRIVATE)

    // ------------------------------------------------------------------ construir
    protected fun viste() { pestanas.clear(); setContentView(construir()); pinta() }
    private fun construir(): View {
        val q = Piel.hoy; val raiz = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun mete(v: View, arriba: Int = 6, alto: Int = JUSTO, peso: Float = 0f) = raiz.addView(v, LinearLayout.LayoutParams(LLENO, alto, peso).apply { topMargin = dp(arriba) })
        titulo = texto("", 18f, q.tinta, true).apply { setSingleLine(); ellipsize = TextUtils.TruncateAt.MIDDLE; if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true }; sub = texto("", 12.5f, q.gris).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        bAtras = boton("‹") { atras() }.apply { textSize = 20f; minWidth = dp(48); contentDescription = "Volver" }
        mete(LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; addView(bAtras, LinearLayout.LayoutParams(JUSTO, JUSTO).apply { rightMargin = dp(10) }); addView(LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; addView(titulo); addView(sub) }, LinearLayout.LayoutParams(0, JUSTO, 1f)); addView(boton("Más") { menu() }, LinearLayout.LayoutParams(JUSTO, JUSTO).apply { leftMargin = dp(8) }) }, 4)
        controles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; ponControles(this) }; mete(controles)
        lista = ListView(this).apply { adapter = filas; divider = null; dividerHeight = dp(5); selector = RippleDrawable(ColorStateList.valueOf(0x33808080), null, forma(-1))
            setOnItemClickListener { _, _, i, _ -> filas.l.getOrNull(i)?.let { f -> if (sel.isNotEmpty() && f.id != null) marca(f.id) else f.al?.invoke() } }
            setOnItemLongClickListener { _, _, i, _ -> val id = filas.l.getOrNull(i)?.id; if (id != null) marca(id); id != null } }
        vacio = texto("", 15f, q.gris).apply { gravity = Gravity.CENTER; setPadding(dp(24), 0, dp(24), 0) }
        mete(FrameLayout(this).apply { addView(vacio, FrameLayout.LayoutParams(LLENO, LLENO)); addView(lista, FrameLayout.LayoutParams(LLENO, LLENO)) }, 6, 0, 1f)
        acciones = LinearLayout(this); mete(acciones, 4)
        pie = LinearLayout(this).apply { nombres.forEachIndexed { i, t -> val b = texto(t, 12.5f, q.gris, true).apply { gravity = Gravity.CENTER; setSingleLine(); minHeight = dp(48); setOnClickListener { abre(i) } }; pestanas += b; addView(b, LinearLayout.LayoutParams(0, JUSTO, 1f)) } }; mete(pie, 4)
        return FrameLayout(this).apply {
            setBackgroundColor(q.fondo)
            if (q.oscura) addView(object : View(this@Pantalla) { // el fondo de siempre, muy apagado y recortado al centro
                private val f = getDrawable(R.drawable.fondo)!!; private val r = Rect()
                override fun onDraw(k: Canvas) { val e = maxOf(width / f.intrinsicWidth.toFloat(), height / f.intrinsicHeight.toFloat()); val w = (f.intrinsicWidth * e).toInt(); val a = (f.intrinsicHeight * e).toInt(); r.set((width - w) / 2, (height - a) / 2, (width + w) / 2, (height + a) / 2); f.bounds = r; f.alpha = 90; f.draw(k) }
            }.apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, FrameLayout.LayoutParams(LLENO, LLENO))
            addView(raiz, FrameLayout.LayoutParams(LLENO, LLENO))
            setOnApplyWindowInsetsListener { _, i ->
                val m = dp(10)
                if (Build.VERSION.SDK_INT >= 30) { val b = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()); raiz.setPadding(m + b.left, b.top, m + b.right, b.bottom) } else @Suppress("DEPRECATION") raiz.setPadding(m + i.systemWindowInsetLeft, i.systemWindowInsetTop, m + i.systemWindowInsetRight, i.systemWindowInsetBottom)
                i
            }
            if (Build.VERSION.SDK_INT >= 30) window.apply { decorView }.insetsController?.let { val c = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS; it.setSystemBarsAppearance(if (q.oscura) 0 else c, c) }
        }
    }

    // ------------------------------------------------------------------ moverse
    private fun donde(): Any = pila.lastOrNull() ?: hoja
    protected fun abre(i: Int) { lugares[donde()] = lista.firstVisiblePosition; pila.clear(); sel.clear(); if (i == hoja) lugares.remove(i); hoja = i; cierraTeclado(); pinta(); lista.setSelection(lugares[i] ?: 0) }
    protected fun entra(p: Any) { lugares[donde()] = lista.firstVisiblePosition; pila += p; sel.clear(); cierraTeclado(); pinta(); lista.setSelection(0) }
    protected fun atras() { if (sel.isNotEmpty()) { sel.clear(); pinta(); return }; if (pila.isEmpty()) return; pila.removeAt(pila.lastIndex); pinta(); lista.setSelection(lugares[donde()] ?: 0) }
    private fun marca(id: Any) { if (!sel.remove(id)) sel += id; pinta() }
    protected fun cierraTeclado() { currentFocus?.let { it.clearFocus(); getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(it.windowToken, 0) } }
    /** El gesto de volver solo se captura cuando hay algo que cerrar; si no, sale de la app como siempre. */
    private fun ponVolver() {
        if (Build.VERSION.SDK_INT < 33) return
        val d = onBackInvokedDispatcher; val a = alVolver as OnBackInvokedCallback?; val hay = pila.isNotEmpty() || sel.isNotEmpty()
        if (hay && a == null) alVolver = OnBackInvokedCallback { atras() }.also { d.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, it) } else if (!hay && a != null) { d.unregisterOnBackInvokedCallback(a); alVolver = null }
    }
    @Deprecated("Para Android 12 y anteriores") @Suppress("DEPRECATION") @SuppressLint("GestureBackNavigation") // en Android 13+ va por ponVolver
    override fun onBackPressed() { if (pila.isNotEmpty() || sel.isNotEmpty()) atras() else super.onBackPressed() }

    // ------------------------------------------------------------------ pintar
    protected fun ponCabeza() { val (a, b) = cabeza(); titulo.text = if (sel.isEmpty()) a else "${sel.size} elegid${if (sel.size == 1) "o" else "os"}"; sub.text = b; sub.ve(b.isNotEmpty()); bAtras.ve(pila.isNotEmpty() || sel.isNotEmpty()) }
    protected fun pinta() {
        if (isDestroyed) return
        filas.l = filas(); val hay = filas.l.mapNotNullTo(HashSet()) { it.id }; sel.retainAll(hay)
        ponCabeza(); ponVolver(); cuidaControles()
        pestanas.forEachIndexed { i, b -> val si = i == hoja; b.setTextColor(if (si) Piel.hoy.tinta else Piel.hoy.gris); b.background = if (si) forma(Piel.hoy.claro, Piel.hoy.linea) else null; b.isSelected = si }
        pie.ve(sel.isEmpty()); acciones.ve(sel.isNotEmpty()); acciones.removeAllViews()
        if (sel.isNotEmpty()) deSeleccion().forEachIndexed { i, (t, al) -> acciones.addView(boton(t) { al() }, LinearLayout.LayoutParams(0, LLENO, 1f).apply { if (i > 0) leftMargin = dp(6) }) }
        filas.notifyDataSetChanged(); vacio.ve(filas.l.isEmpty()); vacio.text = if (filas.l.isEmpty()) nada() else ""
    }
    protected fun cab(t: String) = Fila(t, Clase.CABEZA)
    protected fun bot(t: String, al: () -> Unit) = Fila(t, Clase.BOTON, al = al)

    // ------------------------------------------------------------------ acciones comunes
    protected fun dice(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()
    protected fun dialogo(): AlertDialog.Builder = AlertDialog.Builder(this, Piel.hoy.dialogo)
    protected fun elige(t: String, l: List<Pair<String, () -> Unit>>) { dialogo().setTitle(t).setItems(l.map { it.first }.toTypedArray()) { _, i -> l[i].second() }.setNegativeButton("Cerrar", null).show() }
    protected fun copia(t: String) { getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(nombre, t)); if (Build.VERSION.SDK_INT < 33) dice("Copiado") }
    /** Abre la primera pantalla que exista en este móvil. */
    protected fun lanza(vararg i: Intent): Boolean { for (x in i) try { startActivity(x); return true } catch (_: ActivityNotFoundException) {} catch (_: SecurityException) {}; dice("No hay ninguna app para eso"); return false }
    private fun menu() = elige("$nombre $version", deMenu() + listOf("Tema" to { dialogo().setTitle("Tema").setSingleChoiceItems(Piel.entries.map { it.titulo }.toTypedArray(), Piel.hoy.ordinal) { d, j -> d.dismiss(); Piel.hoy = Piel.entries[j]; prefs().edit().putString("tema", Piel.hoy.name).apply(); viste() }.setNegativeButton("Cerrar", null).show(); Unit },
        "Qué puede y qué no" to { dialogo().setTitle("Hasta dónde llega").setMessage("$limites\n\n$CREDITO").setPositiveButton("Entendido", null).show(); Unit }))

    // ------------------------------------------------------------------ la lista
    private fun ponMini(v: ImageView, de: Any?) {
        v.tag = de; v.ve(de != null); if (de == null) return
        val b = minis.get(de); v.setImageBitmap(b); if (b != null || hilos.isShutdown) return
        val px = dp(52); hilos.execute { if (v.tag == de) { val x = try { icono(de, px) } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }; if (x != null) h.post { minis.put(de, x); if (v.tag == de) v.setImageBitmap(x) } } }
    }
    private class Relleno(private val p: Float, tono: Int) : Drawable() { private val b = Paint().apply { color = tono and 0xFFFFFF or 0x38000000 }
        override fun draw(k: Canvas) { k.drawRect(bounds.left.toFloat(), bounds.top.toFloat(), bounds.left + bounds.width() * p.coerceIn(0f, 1f), bounds.bottom.toFloat(), b) }
        override fun setAlpha(a: Int) {}; override fun setColorFilter(c: ColorFilter?) {}; @Deprecated("") override fun getOpacity() = PixelFormat.TRANSLUCENT }
    private inner class Filas : BaseAdapter() {
        var l = listOf<Fila>()
        override fun getCount() = l.size
        override fun getItem(i: Int) = l[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getViewTypeCount() = 3
        override fun getItemViewType(i: Int) = l[i].clase.ordinal
        override fun areAllItemsEnabled() = false
        override fun isEnabled(i: Int) = l[i].al != null || l[i].id != null
        override fun getView(i: Int, v: View?, g: ViewGroup): View { val q = Piel.hoy; val f = l[i]
            when (f.clase) {
                Clase.CABEZA -> return (v as? TextView ?: texto("", 13f, q.gris, true).apply { setPadding(dp(4), dp(12), dp(4), dp(2)); if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true }).also { it.text = f.texto }
                Clase.BOTON -> return (v as? TextView ?: texto("", 14f, q.tinta, true).apply { gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(8), dp(4), dp(8), dp(4)); background = forma(q.claro, q.linea) }).also { it.text = f.texto }
                else -> {}
            }
            val c = v as? LinearLayout ?: LinearLayout(this@Pantalla).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(48); setPadding(dp(10), dp(8), dp(10), dp(8)); addView(ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, LinearLayout.LayoutParams(dp(52), dp(52)).apply { rightMargin = dp(10) }); addView(texto("", 13.5f), LinearLayout.LayoutParams(0, JUSTO, 1f)) }
            val si = f.id != null && f.id in sel; val base = forma(if (si) q.linea else q.carta and 0xFFFFFF or (if (q.oscura) 0xC4000000 else 0xFF000000).toInt(), if (si) q.tinta else q.linea)
            c.background = if (f.barra > 0f) LayerDrawable(arrayOf(base, Relleno(f.barra, if (f.tono != 0) f.tono else q.tinta))) else base
            ponMini(c.getChildAt(0) as ImageView, f.icono); (c.getChildAt(1) as TextView).text = f.texto; c.isSelected = si; return c }
    }
}
