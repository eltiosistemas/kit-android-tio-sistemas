// La pantalla: cuatro pestañas (Resumen, Apps, Permisos y Sin usar) y la ficha de cada app. Todo sale en una sola lista.
package com.tiosistemas.verpermisos

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.concurrent.thread

const val LLENO = ViewGroup.LayoutParams.MATCH_PARENT
const val JUSTO = ViewGroup.LayoutParams.WRAP_CONTENT
fun Context.dp(v: Number) = (v.toFloat() * resources.displayMetrics.density + .5f).toInt()
fun Context.texto(t: CharSequence, sp: Float, c: Int = Piel.hoy.tinta, fuerte: Boolean = false) = TextView(this).apply { text = t; textSize = sp; setTextColor(c); typeface = if (fuerte) Piel.hoy.fuerte else Piel.hoy.letra }
fun Context.forma(c: Int, borde: Int = 0) = GradientDrawable().apply { setColor(c); cornerRadius = dp(if (Piel.hoy.oscura) 3 else 12).toFloat(); if (borde != 0) setStroke(dp(1), borde) }
fun Context.boton(t: String, fondo: Int, tinta: Int, al: () -> Unit) = texto(t, 14f, tinta, true).apply {
    gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(10), dp(6), dp(10), dp(6)); background = RippleDrawable(ColorStateList.valueOf(0x33808080), forma(fondo, Piel.hoy.linea), forma(-1))
    accessibilityDelegate = object : View.AccessibilityDelegate() { override fun onInitializeAccessibilityNodeInfo(v: View, i: android.view.accessibility.AccessibilityNodeInfo) { super.onInitializeAccessibilityNodeInfo(v, i); i.className = "android.widget.Button" } }
    setOnClickListener { al() }
}
fun View.ve(si: Boolean) { val v = if (si) View.VISIBLE else View.GONE; if (visibility != v) visibility = v }
fun SpannableStringBuilder.mas(t: String, c: Int, fuerte: Boolean = false): SpannableStringBuilder { val i = length; append(t); setSpan(ForegroundColorSpan(c), i, length, 0); if (fuerte) setSpan(StyleSpan(android.graphics.Typeface.BOLD), i, length, 0); return this }

/** Lo leído vive fuera de la pantalla para no repetirlo al girar el móvil. */
object Datos { @Volatile var apps: List<App> = emptyList(); @Volatile var hayUso = false }

class MainActivity : Activity() {
    private class Pagina(val app: String? = null, val cosa: Cosa? = null, var lugar: Int = 0)
    private class Fila(val texto: CharSequence, val clase: Int = CARTA, val icono: String? = null, val al: (() -> Unit)? = null)

    private val h = Handler(Looper.getMainLooper()); private val hilo = Executors.newSingleThreadExecutor(); private val iconos = HashMap<String, Drawable?>()
    private lateinit var titulo: TextView; private lateinit var sub: TextView; private lateinit var bAtras: TextView; private lateinit var caja: EditText; private lateinit var bCuales: TextView; private lateinit var fBusca: View; private lateinit var lista: ListView; private lateinit var vacio: TextView
    private val pestanas = ArrayList<TextView>(); private val filas = Filas(); private val pila = ArrayList<Pagina>(); private val lugares = IntArray(4)
    private var hoja = 0; private var cuales = 0; private var dias = 30; private var leyendo = false; private var otraVez = false; private var avance = ""; private var guardar = ""
    private var alVolver: Any? = null

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false) else @Suppress("DEPRECATION") run { window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION }
        Piel.hoy = Piel.entries.firstOrNull { it.name == prefs().getString("tema", "") } ?: Piel.MATRIX
        viste()
    }
    private fun prefs() = getSharedPreferences("permisos", MODE_PRIVATE)
    // Al volver de Ajustes puede haber cambiado algo: se lee otra vez
    override fun onResume() { super.onResume(); lee() }
    override fun onDestroy() { super.onDestroy(); hilo.shutdown() }

    private fun lee() {
        if (leyendo) { otraVez = true; return }
        leyendo = true; pinta()
        thread {
            val t = Lector(applicationContext); val r = try { t.lee { a, b -> h.post { avance = "Leyendo tus apps… ${a * 100 / b} %"; cabeza() } }.also { t.ponUso(it) } } catch (e: Exception) { android.util.Log.e("VerPermisos", "No se pudo leer", e); null }
            val uso = t.veUso()
            h.post { leyendo = false; avance = ""; if (r == null) dice("Android no dejó leer la lista de apps") else { Datos.apps = r; Datos.hayUso = uso }; if (isDestroyed) return@post
                pila.removeAll { p -> p.app != null && Datos.apps.none { it.paquete == p.app } }; pinta(); if (otraVez) { otraVez = false; lee() } }
        }
    }

    // ------------------------------------------------------------------ construir
    private fun viste() { val b = if (::caja.isInitialized) caja.text.toString() else ""; pestanas.clear(); setContentView(construir()); caja.setText(b); pinta() }

    private fun construir(): View {
        val q = Piel.hoy; val raiz = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun LinearLayout.mete(v: View, arriba: Int = 6, alto: Int = JUSTO, peso: Float = 0f) = addView(v, LinearLayout.LayoutParams(LLENO, alto, peso).apply { topMargin = dp(arriba) })
        titulo = texto("", 18f, q.tinta, true).apply { setSingleLine(); ellipsize = TextUtils.TruncateAt.END; if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true }; sub = texto("", 12.5f, q.gris)
        bAtras = boton("‹", q.claro, q.tinta) { atras() }.apply { textSize = 20f; minWidth = dp(48); contentDescription = "Volver" }
        raiz.mete(LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; addView(bAtras, LinearLayout.LayoutParams(JUSTO, JUSTO).apply { rightMargin = dp(10) }); addView(LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; addView(titulo); addView(sub) }, LinearLayout.LayoutParams(0, JUSTO, 1f)); addView(boton("Más", q.claro, q.tinta) { menu() }) }, 4)
        caja = EditText(this).apply { hint = "Buscar app"; textSize = 14f; typeface = q.letra; setTextColor(q.tinta); setHintTextColor(q.gris); setSingleLine(); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS; imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI; minHeight = dp(48); setPadding(dp(10), 0, dp(10), 0); background = forma(q.claro, q.linea)
            addTextChangedListener(object : TextWatcher { override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun afterTextChanged(s: Editable?) { if (hoja == 1 && pila.isEmpty()) pinta() } }) }
        bCuales = boton("", q.claro, q.tinta) { cuales = (cuales + 1) % CUALES.size; pinta(); lista.setSelection(0) }
        fBusca = LinearLayout(this).apply { addView(caja, LinearLayout.LayoutParams(0, JUSTO, 1f)); addView(bCuales, LinearLayout.LayoutParams(JUSTO, LLENO).apply { leftMargin = dp(6) }) }; raiz.mete(fBusca, 8)
        lista = ListView(this).apply { adapter = filas; divider = null; dividerHeight = dp(5); selector = RippleDrawable(ColorStateList.valueOf(0x33808080), null, forma(-1)); setOnItemClickListener { _, _, i, _ -> filas.l.getOrNull(i)?.al?.invoke() } }
        vacio = texto("", 15f, q.gris).apply { gravity = Gravity.CENTER; setPadding(dp(24), 0, dp(24), 0) }
        raiz.mete(FrameLayout(this).apply { addView(vacio, FrameLayout.LayoutParams(LLENO, LLENO)); addView(lista, FrameLayout.LayoutParams(LLENO, LLENO)) }, 8, 0, 1f)
        raiz.mete(LinearLayout(this).apply { listOf("Resumen", "Apps", "Permisos", "Sin usar").forEachIndexed { i, t -> val b = texto(t, 12.5f, q.gris, true).apply { gravity = Gravity.CENTER; setSingleLine(); minHeight = dp(48); setOnClickListener { abre(i) } }; pestanas += b; addView(b, LinearLayout.LayoutParams(0, JUSTO, 1f)) } }, 4)
        return FrameLayout(this).apply {
            setBackgroundColor(q.fondo)
            if (q.oscura) addView(object : View(this@MainActivity) { // el fondo de siempre, muy apagado y recortado al centro
                private val f = getDrawable(R.drawable.fondo)!!
                override fun onDraw(k: Canvas) { val e = maxOf(width / f.intrinsicWidth.toFloat(), height / f.intrinsicHeight.toFloat()); val w = (f.intrinsicWidth * e).toInt(); val a = (f.intrinsicHeight * e).toInt(); f.bounds = Rect((width - w) / 2, (height - a) / 2, (width + w) / 2, (height + a) / 2); f.alpha = 90; f.draw(k) }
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
    private fun anota() { val i = lista.firstVisiblePosition; if (pila.isEmpty()) lugares[hoja] = i else pila.last().lugar = i }
    private fun abre(i: Int) { anota(); pila.clear(); if (i == hoja) lugares[i] = 0; hoja = i; cierraTeclado(); pinta(); lista.setSelection(lugares[i]) }
    private fun entra(p: Pagina) { anota(); pila += p; cierraTeclado(); pinta(); lista.setSelection(0) }
    private fun atras() { if (pila.isEmpty()) return; pila.removeAt(pila.lastIndex); pinta(); lista.setSelection(if (pila.isEmpty()) lugares[hoja] else pila.last().lugar) }
    private fun cierraTeclado() { caja.clearFocus(); getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(caja.windowToken, 0) }
    /** El gesto de volver solo se captura dentro de una ficha; fuera sale de la app como siempre. */
    private fun ponVolver() {
        if (Build.VERSION.SDK_INT < 33) return
        val d = onBackInvokedDispatcher; val a = alVolver as OnBackInvokedCallback?
        if (pila.isNotEmpty() && a == null) alVolver = OnBackInvokedCallback { atras() }.also { d.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, it) } else if (pila.isEmpty() && a != null) { d.unregisterOnBackInvokedCallback(a); alVolver = null }
    }
    @Deprecated("Para Android 12 y anteriores") @Suppress("DEPRECATION") @SuppressLint("GestureBackNavigation") // en Android 13+ va por ponVolver
    override fun onBackPressed() { if (pila.isNotEmpty()) atras() else super.onBackPressed() }

    // ------------------------------------------------------------------ pintar
    private fun cabeza() {
        val p = pila.lastOrNull(); val a = p?.app?.let { x -> Datos.apps.firstOrNull { it.paquete == x } }; val mias = Datos.apps.count { !it.fabrica }
        titulo.text = a?.nombre ?: p?.cosa?.titulo ?: "VerPermisos"
        sub.text = avance.ifEmpty { if (leyendo) "Leyendo tus apps…" else a?.paquete ?: p?.cosa?.let { c -> "Encendido en ${cuantas(Datos.apps.count { !it.fabrica && it.tiene(c) }, "app tuya", "apps tuyas")}" } ?: "$mias apps tuyas · ${Datos.apps.size - mias} de fábrica" }
        bAtras.ve(p != null)
    }
    private fun pinta() {
        val p = pila.lastOrNull(); val app = p?.app?.let { x -> Datos.apps.firstOrNull { it.paquete == x } }
        cabeza(); ponVolver(); fBusca.ve(p == null && hoja == 1); bCuales.text = CUALES[cuales]
        pestanas.forEachIndexed { i, b -> val si = i == hoja; b.setTextColor(if (si) Piel.hoy.tinta else Piel.hoy.gris); b.background = if (si) forma(Piel.hoy.claro, Piel.hoy.linea) else null; b.isSelected = si }
        filas.l = if (Datos.apps.isEmpty()) emptyList() else if (app != null) ficha(app) else if (p?.cosa != null) quien(p.cosa) else when (hoja) { 0 -> resumen(); 1 -> apps(); 2 -> permisos(); else -> olvidadas() }
        filas.notifyDataSetChanged(); vacio.ve(filas.l.isEmpty()); vacio.text = if (Datos.apps.isEmpty()) "Leyendo tus apps…" else "No hay ninguna"
    }
    private fun cab(t: String) = Fila(t, CABEZA)
    private fun bot(t: String, al: () -> Unit) = Fila(t, BOTON, al = al)
    private fun nuevo() = SpannableStringBuilder()
    private fun fApp(a: App, debajo: String, c: Int = Piel.hoy.gris) = Fila(nuevo().mas("● ", tono(a.grado)).mas(a.nombre, Piel.hoy.tinta, true).mas(if (a.encendida) "" else "  (desactivada)", Piel.hoy.gris).mas(if (debajo.isEmpty()) "" else "\n$debajo", c), icono = a.paquete) { entra(Pagina(app = a.paquete)) }
    private fun delicadas(a: App) = a.si.entries.filter { it.key.nivel > 0 }.sortedByDescending { nivel(it.key, it.value) }.joinToString(", ") { it.key.titulo + if (it.key == Cosa.UBICACION && it.value == Estado.SIEMPRE) " siempre" else "" }.ifEmpty { "Nada delicado encendido" }

    private fun resumen(): List<Fila> = ArrayList<Fila>().apply {
        val q = Piel.hoy; val mias = Datos.apps.filter { !it.fabrica }; val hoy = System.currentTimeMillis()
        add(Fila(nuevo().mas("${mias.count { it.grado == 3 }}", color("rojo"), true).mas(" con algo muy delicado encendido\n", q.tinta).mas("${mias.count { it.grado == 2 }}", color("amarillo"), true).mas(" con algo delicado (cámara, micrófono, ubicación…)\n", q.tinta).mas("${mias.count { it.grado < 2 }}", color("verde"), true).mas(" tranquilas\n", q.tinta).mas("Toca para ver tus apps, de más a menos delicada", q.gris)) { cuales = 0; caja.setText(""); abre(1) })
        add(cab("Encendido ahora en el móvil"))
        for ((n, si, a) in interruptores()) add(Fila(nuevo().mas(if (si) "● " else "○ ", if (si) color("naranja") else q.gris).mas(n, q.tinta, true).mas(if (si) "  encendido" else "  apagado", if (si) color("naranja") else q.gris)) { ajustes(a) })
        if (Build.VERSION.SDK_INT >= 31) add(bot("Quién usó cámara, micro y ubicación") { ajustes(Intent("android.intent.action.REVIEW_PERMISSION_USAGE"), Intent("android.settings.PRIVACY_SETTINGS")) })
        val ojo = orden(mias).filter { avisos(it).isNotEmpty() }
        add(cab(if (ojo.isEmpty()) "Nada raro a la vista" else "Mira estas primero"))
        if (ojo.isEmpty()) add(Fila("Ninguna app tuya tiene encendido algo muy delicado."))
        for (a in ojo) add(fApp(a, avisos(a).first(), q.tinta))
        add(cab("Por qué tienes tantas"))
        add(Fila(nuevo().mas("${Datos.apps.size - mias.size} vienen de fábrica", q.tinta, true).mas("\nSon piezas de Android (teclado, llamadas, ajustes…). Es normal que sean muchas y casi ninguna tiene icono.", q.gris)) { cuales = 1; caja.setText(""); abre(1) })
        add(Fila(nuevo().mas("${mias.size} se instalaron después", q.tinta, true).mas("\n" + mias.groupingBy { tienda(it.tienda) }.eachCount().entries.sortedByDescending { it.value }.joinToString("\n") { "${it.value} de ${it.key}" }, q.gris)) { cuales = 0; caja.setText(""); abre(1) })
        add(Fila(if (Datos.hayUso) sinUsar(mias, hoy, 30).let { nuevo().mas("${it.size} sin abrir en 30 días", q.tinta, true).mas("\nOcupan ${tamano(it.sumOf { a -> a.tamano })}. Toca para verlas y quitar las que sobren.", q.gris) } else nuevo().mas("¿Cuáles no usas?", q.tinta, true).mas("\nToca y te digo cuáles puedes quitar.", q.gris)) { abre(3) })
    }

    private fun interruptores(): List<Triple<String, Boolean, Intent>> {
        fun g(n: String) = try { Settings.Global.getInt(contentResolver, n, 0) != 0 } catch (_: SecurityException) { false }
        val lugar = getSystemService(LocationManager::class.java).let { if (Build.VERSION.SDK_INT >= 28) it.isLocationEnabled else it.isProviderEnabled(LocationManager.GPS_PROVIDER) || it.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }
        return listOf(Triple("Ubicación", lugar, Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)), Triple("Bluetooth", g("bluetooth_on"), Intent(Settings.ACTION_BLUETOOTH_SETTINGS)),
            Triple("Depuración (control desde un PC)", g("adb_enabled") || g("adb_wifi_enabled"), Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)))
    }

    private fun apps(): List<Fila> = busca(Datos.apps.filter { cuales == 2 || it.fabrica == (cuales == 1) }, caja.text.toString()).let { orden(it) }.map { fApp(it, delicadas(it)) }

    private fun permisos(): List<Fila> = ArrayList<Fila>().apply {
        val q = Piel.hoy
        for ((n, t) in listOf(3 to "Muy delicados", 2 to "Delicados", 1 to "Poco delicados", 0 to "Normales")) {
            add(cab(t))
            for (c in Cosa.entries.filter { it.nivel == n }) { val on = Datos.apps.filter { !it.fabrica && it.tiene(c) }; add(Fila(nuevo().mas(c.titulo, if (on.isEmpty()) q.gris else tono(n), true).mas("  ${if (on.isEmpty()) "ninguna" else cuantas(on.size, "app")}\n", q.tinta).mas(if (on.isEmpty() || n == 0) c.explica else orden(on).take(6).joinToString(", ") { it.nombre } + if (on.size > 6) "…" else "", q.gris)) { entra(Pagina(cosa = c)) }) }
        }
    }

    private fun quien(c: Cosa): List<Fila> = ArrayList<Fila>().apply {
        val q = Piel.hoy; add(Fila(nuevo().mas(c.explica, q.tinta).mas("\nEs normal en: ", q.gris, true).mas(c.quien, q.gris)))
        val con = orden(Datos.apps.filter { c in it.cosas }).sortedByDescending { nivel(c, it.cosas[c]!!) }
        for ((t, l) in listOf("Tuyas, encendido" to con.filter { !it.fabrica && it.tiene(c) }, "Tuyas, lo piden pero está apagado" to con.filter { !it.fabrica && !it.tiene(c) }, "De fábrica, encendido" to con.filter { it.fabrica && it.tiene(c) })) if (l.isNotEmpty()) { add(cab("$t (${l.size})")); for (a in l) add(fApp(a, a.cosas[c]!!.titulo.replaceFirstChar { it.uppercase() })) }
    }

    private fun ficha(a: App): List<Fila> = ArrayList<Fila>().apply {
        val q = Piel.hoy; val hoy = System.currentTimeMillis()
        add(Fila(nuevo().mas(when (a.grado) { 3 -> "Muy delicada"; 2 -> "Delicada"; else -> "Tranquila" }, tono(a.grado), true).mas("  versión ${a.version}\n", q.gris).mas(listOfNotNull(if (a.fabrica) "Viene de fábrica" else "De ${tienda(a.tienda)}, ${hace(a.instalada, hoy)}", if (a.tamano > 0) "Ocupa ${tamano(a.tamano)}" else null, if (!Datos.hayUso) null else if (a.usada > 0) "Abierta ${hace(a.usada, hoy)}" else "Sin registro de que la abrieras").joinToString("\n"), q.gris), icono = a.paquete))
        if (a.propia) add(Fila("Soy yo. Leo la lista de apps para enseñártela y no tengo permiso de internet, así que nada sale del móvil."))
        avisos(a).let { v -> if (v.isNotEmpty()) { add(cab("Por qué te aviso")); for (x in v) add(Fila(nuevo().mas("! ", color("rojo"), true).mas(x, q.tinta))); add(Fila(nuevo().mas("No quiere decir que sea mala. Si la conoces y lo necesita, está bien.", q.gris))) } }
        val on = a.si.entries.sortedByDescending { nivel(it.key, it.value) }; add(cab("Encendido (${on.size})")); if (on.isEmpty()) add(Fila("Nada. Esta app no tiene ningún permiso importante."))
        for ((c, e) in on) add(Fila(nuevo().mas("● ", if (nivel(c, e) == 0) q.gris else tono(nivel(c, e))).mas(c.titulo, q.tinta, true).mas("  ${e.titulo}\n", if (nivel(c, e) >= 2) tono(nivel(c, e)) else q.gris).mas(c.explica, q.gris)) { cambia(a, c) })
        val off = a.cosas.filterValues { !it.si }.keys; if (off.isNotEmpty()) { add(cab("Lo pide, pero está apagado (${off.size})")); add(Fila(nuevo().mas(off.joinToString(", ") { it.titulo }, q.gris))) }
        add(cab("Qué puedes hacer")); add(bot("Cambiar permisos") { detalles(a.paquete) })
        packageManager.getLaunchIntentForPackage(a.paquete)?.let { i -> if (!a.propia) add(bot("Abrir la app") { ajustes(i) }) }
        if (!a.fabrica && !a.propia) add(bot("Desinstalar") { ajustes(Intent(Intent.ACTION_DELETE, Uri.parse("package:${a.paquete}"))) })
    }

    private fun olvidadas(): List<Fila> = ArrayList<Fila>().apply {
        val q = Piel.hoy; val hoy = System.currentTimeMillis()
        if (!Datos.hayUso) { add(Fila(nuevo().mas("Necesito tu permiso para esto\n", q.tinta, true).mas("Para saber cuándo abriste cada app, Android pide que lo actives tú en «Acceso a datos de uso». Es solo para esta pestaña, y como VerPermisos no tiene internet, no sale de tu móvil.\n\nSi el interruptor sale en gris: Ajustes > Apps > VerPermisos > ⋮ > Permitir ajustes restringidos.", q.gris))); add(bot("Dar permiso") { ajustes(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:$packageName")), Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }); return@apply }
        add(bot("Sin abrir en $dias días (cambiar)") { val o = intArrayOf(7, 30, 90, 180); dialogo().setTitle("Sin abrir en").setSingleChoiceItems(o.map { "$it días" }.toTypedArray(), o.indexOf(dias)) { d, i -> dias = o[i]; d.dismiss(); pinta() }.setNegativeButton("Cerrar", null).show() })
        val (detras, sobran) = sinUsar(Datos.apps, hoy, dias).partition { it.porDetras }
        fun f(a: App) = fApp(a, "${if (a.usada > 0) "Abierta ${hace(a.usada, hoy)}" else "Sin registro de uso, instalada ${hace(a.instalada, hoy)}"} · ${tamano(a.tamano)}")
        add(cab(if (sobran.isEmpty()) "Ninguna: las usas todas" else "Quizá te sobran: ${sobran.size}, ${tamano(sobran.sumOf { it.tamano })}")); if (sobran.isNotEmpty()) add(Fila(nuevo().mas("Ojo: ", color("rojo"), true).mas("al desinstalar se borra lo que la app guardaba. Saca antes lo que te importe: contraseñas, notas, partidas, grabaciones…", q.tinta))); for (a in sobran) add(f(a))
        if (detras.isNotEmpty()) { add(cab("No las abres, pero trabajan por detrás (${detras.size})")); for (a in detras) add(f(a)) }
    }

    // ------------------------------------------------------------------ acciones
    private fun detalles(p: String) = ajustes(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$p")))
    /** Lleva a la pantalla exacta donde se apaga cada cosa. */
    private fun cambia(a: App, c: Cosa) { val u = Uri.parse("package:${a.paquete}"); val f = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, u); when (c) {
        Cosa.ACCESIBILIDAD -> ajustes(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), f); Cosa.LEE_AVISOS -> ajustes(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"), f); Cosa.ADMIN -> ajustes(Intent(Settings.ACTION_SECURITY_SETTINGS), f)
        Cosa.ENCIMA -> ajustes(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, u), f); Cosa.INSTALA -> ajustes(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, u), f); Cosa.ARCHIVOS -> ajustes(Intent("android.settings.MANAGE_APP_ALL_FILES_ACCESS_PERMISSION", u), f)
        Cosa.USO -> ajustes(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, u), Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS), f); Cosa.TECLADO -> ajustes(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS), f); Cosa.VPN -> ajustes(Intent(Settings.ACTION_VPN_SETTINGS), f)
        Cosa.AJUSTES -> ajustes(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, u), f); Cosa.BATERIA -> ajustes(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), f); else -> ajustes(f) } }
    /** Abre la primera pantalla que exista en este móvil. */
    private fun ajustes(vararg i: Intent) { for (x in i) try { startActivity(x); return } catch (_: ActivityNotFoundException) {} catch (_: SecurityException) {}; dice("Tu móvil no tiene esa pantalla: búscala en Ajustes") }
    private fun dice(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()
    private fun dialogo() = AlertDialog.Builder(this, Piel.hoy.dialogo)
    private fun menu() { dialogo().setTitle("VerPermisos $VERSION").setItems(arrayOf("Tema", "Compartir informe", "Guardar informe", "Qué puede ver y qué no")) { _, i -> when (i) {
        0 -> dialogo().setTitle("Tema").setSingleChoiceItems(Piel.entries.map { it.titulo }.toTypedArray(), Piel.hoy.ordinal) { d, j -> d.dismiss(); Piel.hoy = Piel.entries[j]; prefs().edit().putString("tema", Piel.hoy.name).apply(); viste() }.setNegativeButton("Cerrar", null).show()
        1 -> ajustes(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, texto().take(100_000)), null))
        2 -> { guardar = texto(); try { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain").putExtra(Intent.EXTRA_TITLE, "permisos-${cuando("yyyyMMdd-HHmm")}.txt"), 1) } catch (_: ActivityNotFoundException) { dice("No hay gestor de archivos") } }
        else -> dialogo().setTitle("Hasta dónde llega").setMessage(LIMITES).setPositiveButton("Entendido", null).show() } }.setNegativeButton("Cerrar", null).show() }
    private fun cuando(f: String) = SimpleDateFormat(f, Locale.ROOT).format(Date())
    private fun texto() = informe(Datos.apps, cuando("dd/MM/yyyy HH:mm"))
    @Deprecated("La forma nueva exige una librería que aquí no se usa")
    override fun onActivityResult(q: Int, r: Int, d: Intent?) { @Suppress("DEPRECATION") super.onActivityResult(q, r, d); val u = d?.data; if (q == 1 && r == RESULT_OK && u != null) try { contentResolver.openOutputStream(u, "wt")?.use { it.write(guardar.toByteArray()) }; dice("Guardado") } catch (_: IOException) { dice("No se pudo guardar") } }

    // ------------------------------------------------------------------ la lista
    private fun ponIcono(v: TextView, p: String?) {
        v.tag = p; val t = dp(36)
        fun pon(d: Drawable?) { d?.setBounds(0, 0, t, t); v.setCompoundDrawablesRelative(d, null, null, null) }
        if (p == null || p in iconos) { pon(iconos[p]); return }
        pon(GradientDrawable().apply { setColor(0) })
        hilo.execute { val d = try { val i = packageManager.getApplicationIcon(p); val b = Bitmap.createBitmap(t, t, Bitmap.Config.ARGB_8888); i.setBounds(0, 0, t, t); i.draw(Canvas(b)); BitmapDrawable(resources, b) } catch (_: PackageManager.NameNotFoundException) { null }; h.post { iconos[p] = d; if (v.tag == p) pon(d) } }
    }
    private inner class Filas : BaseAdapter() {
        var l = listOf<Fila>()
        override fun getCount() = l.size
        override fun getItem(i: Int) = l[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getViewTypeCount() = 3
        override fun getItemViewType(i: Int) = l[i].clase
        override fun areAllItemsEnabled() = false
        override fun isEnabled(i: Int) = l[i].al != null
        override fun getView(i: Int, v: View?, g: ViewGroup): View { val q = Piel.hoy; val f = l[i]
            val t = v as? TextView ?: when (f.clase) {
                CABEZA -> texto("", 13f, q.gris, true).apply { setPadding(dp(4), dp(12), dp(4), dp(2)); if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true }
                BOTON -> texto("", 14f, q.tinta, true).apply { gravity = Gravity.CENTER; minHeight = dp(48); background = forma(q.claro, q.linea) }
                else -> texto("", 13.5f).apply { gravity = Gravity.CENTER_VERTICAL; minHeight = dp(48); setPadding(dp(10), dp(9), dp(10), dp(9)); compoundDrawablePadding = dp(10); background = forma(q.carta and 0xFFFFFF or (if (q.oscura) 0xC4000000 else 0xFF000000).toInt(), q.linea) } }
            t.text = f.texto; if (f.clase == CARTA) ponIcono(t, f.icono); return t }
    }

    private companion object {
        const val CARTA = 0; const val CABEZA = 1; const val BOTON = 2
        val CUALES = arrayOf("Tuyas", "De fábrica", "Todas")
        const val LIMITES = """SÍ puede:
• Ver todas tus apps y qué permiso tiene encendido cada una
• Ver los accesos especiales: accesibilidad, notificaciones, dibujar encima, administrador…
• Llevarte a la pantalla donde se apagan
• Decirte cuáles no abres, si le das el permiso de uso

NO puede (Android no lo deja a ninguna app normal):
• Quitar permisos por ti: lo haces tú en Ajustes
• Ver qué hace una app con ellos, ni si es un virus
• Decirte a qué hora usó la cámara o el micro: eso lo enseña el panel de privacidad de Android
• Ver las apps de otro usuario o del perfil de trabajo

Rojo no quiere decir «mala»: quiere decir que tiene mucho poder. Déjalo encendido solo si la conoces y lo necesita.

No tiene permiso de internet: nada sale del móvil.

$CREDITO"""
    }
}
