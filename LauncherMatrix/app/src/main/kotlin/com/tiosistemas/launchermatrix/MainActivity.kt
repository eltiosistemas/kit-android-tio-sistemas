// =====================================================================
//  Launcher Matrix - pantalla de inicio con lluvia interactiva y terminal
//  Kotlin puro, sin librerías externas. Sin permiso de Internet.
//  Created by @tio.sistemas (TikTok)
// =====================================================================
package com.tiosistemas.launchermatrix

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.SearchManager
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.UserHandle
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.random.Random

private const val LLENO = ViewGroup.LayoutParams.MATCH_PARENT
private const val JUSTO = ViewGroup.LayoutParams.WRAP_CONTENT
private const val MAX_DOCK = 5
private const val MAX_HISTORIAL = 50

class MainActivity : Activity() {
    private val ui = Handler(Looper.getMainLooper())
    private val trabajo = Executors.newSingleThreadExecutor()
    private val prefs by lazy { getSharedPreferences("ajustes", MODE_PRIVATE) }
    private val la by lazy { getSystemService(LauncherApps::class.java) }

    private var tema = Tema.MATRIX
    private var color = false              // iconos con sus colores
    private var apps: List<App> = emptyList()
    private var visible = false
    private var luz = false
    private var segundos = 0
    private var usos: Map<String, Double> = emptyMap()
    private var alias: Map<String, String> = emptyMap()
    private var historial: List<String> = emptyList()
    private var posicion = 0
    private var vistos: Map<String, Int> = emptyMap()
    private var fueAAvisos = false
    private val salida = ArrayDeque<String>()
    private val cola = ArrayDeque<String>()

    private lateinit var lluvia: Lluvia
    private lateinit var reloj: Reloj
    private lateinit var fecha: TextView
    private lateinit var medidores: TextView
    private lateinit var consola: TextView
    private lateinit var rollo: ScrollView
    private lateinit var tira: HorizontalScrollView
    private lateinit var sugeridas: LinearLayout
    private lateinit var linea: LinearLayout
    private lateinit var simbolo: TextView
    private lateinit var entrada: EditText
    private lateinit var previo: TextView
    private lateinit var dock: LinearLayout
    private lateinit var cajon: LinearLayout
    private lateinit var tituloCajon: TextView
    private lateinit var filtro: EditText
    private lateinit var rejilla: GridView
    private val adaptador = Rejilla()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        tema = Tema.de(prefs.getString("tema", null)) ?: Tema.MATRIX
        color = prefs.getBoolean("color", false)
        usos = aMapa(prefs.getString("usos", null)).mapValues { it.value.toDoubleOrNull() ?: 0.0 }
        alias = aMapa(prefs.getString("alias", null))
        historial = prefs.getString("historial", "").orEmpty().split('\n').filter { it.isNotEmpty() }
        posicion = historial.size
        setContentView(construir())
        lluvia.velocidad = prefs.getFloat("lluvia", 1f)
        pintarTema()
        la.registerCallback(cambios, ui)
        cargarApps()
        if (b == null) saludo()
        if (!Avisos.permitido(this) && !prefs.getBoolean("avisosPedido", false)) {
            prefs.edit().putBoolean("avisosPedido", true).apply()
            pedirAvisos(false)
        }
    }

    override fun onResume() {
        super.onResume()
        visible = true
        lluvia.ahorro = getSystemService(PowerManager::class.java).isPowerSaveMode
        lluvia.activa = cajon.visibility != View.VISIBLE
        segundos = 0
        ui.removeCallbacks(tic); ui.post(tic)
        Avisos.alCambiar = ::hayAvisos
        hayAvisos()
        if (fueAAvisos) {
            fueAAvisos = false
            if (Avisos.permitido(this)) escribir("avisos activados") else pedirAvisos(true)
        }
    }

    override fun onPause() {
        visible = false
        lluvia.activa = false
        Avisos.alCambiar = null
        ui.removeCallbacks(tic)
        super.onPause()
    }

    override fun onDestroy() {
        la.unregisterCallback(cambios)
        ui.removeCallbacksAndMessages(null)
        trabajo.shutdownNow()
        super.onDestroy()
    }

    /** Botón de inicio estando ya en el launcher: todo vuelve a su sitio. */
    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        cerrarCajon()
        entrada.setText("")
        teclado(false)
    }

    @Deprecated("Deprecated in Java")
    @SuppressLint("MissingSuperCall", "GestureBackNavigation")
    override fun onBackPressed() {
        if (cajon.visibility == View.VISIBLE) cerrarCajon() else entrada.setText("")
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (cajon.visibility != View.VISIBLE) lluvia.tocar(e)
        return super.dispatchTouchEvent(e)
    }

    private val tic = object : Runnable {
        override fun run() {
            if (!visible) return
            val ahora = Date()
            reloj.hora = SimpleDateFormat("HH:mm", Locale.US).format(ahora)
            fecha.text = SimpleDateFormat("EEEE dd/MM/yyyy", Locale.forLanguageTag("es")).format(ahora).uppercase()
            if (Random.nextInt(9) == 0) reloj.interferir()
            if (segundos++ % 5 == 0) trabajo.execute {
                val s = leerEstado(applicationContext)
                ui.post { pintarEstado(s) }
            }
            ui.postDelayed(this, 1000)
        }
    }

    private fun pintarEstado(s: Estado) {
        medidores.text = fmt("RAM %s %3.0f %%\nBAT %s %3d %%%s\nDSK %s %3.0f %%", medidor(s.ram), s.ram,
            medidor(s.bateria.toDouble()), s.bateria, if (s.cargando) " +" else "", medidor(s.disco), s.disco)
    }

    // ------------------------------------------------------------- interfaz
    private fun dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun texto(t: String, tam: Float) = TextView(this).apply {
        text = t; textSize = tam; typeface = Typeface.MONOSPACE
    }

    private fun campo(pista: String) = EditText(this).apply {
        hint = pista; textSize = 15f; typeface = Typeface.MONOSPACE; background = null
        setSingleLine(); minHeight = dp(48); setPadding(dp(6), 0, dp(6), 0)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
    }

    private fun alCambiar(f: () -> Unit) = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun afterTextChanged(s: Editable?) = f()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun construir(): View {
        val raiz = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        lluvia = Lluvia(this)
        raiz.addView(lluvia, FrameLayout.LayoutParams(LLENO, LLENO))

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        reloj = Reloj(this)
        fecha = texto("", 13f).apply { gravity = Gravity.CENTER }
        medidores = texto("", 12f).apply { setPadding(dp(12), dp(8), dp(12), dp(8)) }
        col.addView(reloj, LinearLayout.LayoutParams(LLENO, JUSTO).apply { topMargin = dp(12) })
        col.addView(fecha)
        col.addView(medidores, LinearLayout.LayoutParams(JUSTO, JUSTO).apply { gravity = Gravity.CENTER; topMargin = dp(10) })
        col.addView(View(this), LinearLayout.LayoutParams(LLENO, 0, 1f))     // hueco libre: gestos

        consola = texto("", 12.5f).apply { setPadding(dp(10), dp(8), dp(10), dp(8)); setLineSpacing(0f, 1.1f) }
        rollo = object : ScrollView(this) {
            override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(
                minOf(dp(210), View.MeasureSpec.getSize(h)), View.MeasureSpec.AT_MOST))
        }.apply { addView(consola); isVerticalScrollBarEnabled = false; isFocusable = false }
        col.addView(rollo, LinearLayout.LayoutParams(LLENO, JUSTO).apply { setMargins(dp(10), 0, dp(10), dp(6)) })

        sugeridas = LinearLayout(this)
        tira = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(sugeridas); visibility = View.GONE; setPadding(dp(10), 0, dp(10), dp(6)) }
        col.addView(tira)

        linea = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(10), 0, dp(4), 0) }
        simbolo = texto("root@matrix:~$", 13f)
        entrada = campo("escribe una app o ayuda").apply {
            addTextChangedListener(alCambiar { sugerir() })
            setOnEditorActionListener { _, _, _ -> val t = text.toString(); setText(""); ejecutar(t); true }
            setOnKeyListener { _, k, e ->
                val paso = when (k) { KeyEvent.KEYCODE_DPAD_UP -> -1; KeyEvent.KEYCODE_DPAD_DOWN -> 1; else -> 0 }
                if (paso != 0 && e.action == KeyEvent.ACTION_DOWN) recordar(paso)
                paso != 0
            }
        }
        previo = texto("↑", 20f).apply {
            gravity = Gravity.CENTER; contentDescription = "Comando anterior"
            setOnClickListener { recordar(-1) }
            setOnLongClickListener { verHistorial(); true }
        }
        linea.addView(simbolo); linea.addView(entrada, LinearLayout.LayoutParams(0, JUSTO, 1f))
        linea.addView(previo, LinearLayout.LayoutParams(dp(48), dp(48)))
        col.addView(linea, LinearLayout.LayoutParams(LLENO, JUSTO).apply { setMargins(dp(10), 0, dp(10), dp(10)) })

        dock = LinearLayout(this).apply { gravity = Gravity.CENTER }
        col.addView(dock, LinearLayout.LayoutParams(LLENO, dp(68)).apply { setMargins(dp(10), 0, dp(10), dp(6)) })
        raiz.addView(col, FrameLayout.LayoutParams(LLENO, LLENO))

        cajon = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE; setBackgroundColor(0xEB000000.toInt()); isClickable = true }
        tituloCajon = texto("", 16f).apply { setPadding(dp(18), dp(12), dp(18), dp(4)) }
        filtro = campo("filtrar...").apply {
            addTextChangedListener(alCambiar { filtrar() })
            setOnEditorActionListener { _, _, _ -> adaptador.lista.firstOrNull()?.let { abrir(it, this) }; true }
        }
        rejilla = GridView(this).apply {
            numColumns = GridView.AUTO_FIT; columnWidth = dp(84); adapter = adaptador; verticalSpacing = dp(6)
            clipToPadding = false; setPadding(dp(8), dp(8), dp(8), dp(16))
            setOnItemClickListener { _, v, i, _ -> abrir(adaptador.lista[i], v) }
            setOnItemLongClickListener { _, _, i, _ -> menu(adaptador.lista[i]); true }
        }
        cajon.addView(tituloCajon)
        cajon.addView(filtro, LinearLayout.LayoutParams(LLENO, JUSTO).apply { setMargins(dp(14), 0, dp(14), dp(4)) })
        cajon.addView(rejilla, LinearLayout.LayoutParams(LLENO, 0, 1f))
        raiz.addView(cajon, FrameLayout.LayoutParams(LLENO, LLENO))

        for (v in listOf(col, cajon)) v.setOnApplyWindowInsetsListener { w, i -> margenes(w, i); i }

        val gestos = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean { teclado(false); return true }
            override fun onDoubleTap(e: MotionEvent): Boolean { ponerTema(tema.siguiente()); lluvia.onda(e.x, e.y, 2f); return true }
            override fun onLongPress(e: MotionEvent) = opciones()
            override fun onFling(a: MotionEvent?, e: MotionEvent, vx: Float, vy: Float): Boolean {
                if (abs(vy) < abs(vx)) return false
                if (vy < 0) abrirCajon() else { entrada.requestFocus(); teclado(true) }
                return true
            }
        })
        raiz.setOnTouchListener { _, e -> gestos.onTouchEvent(e) }
        return raiz
    }

    @Suppress("DEPRECATION")
    private fun margenes(v: View, i: WindowInsets) {
        if (Build.VERSION.SDK_INT >= 30) {
            val m = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
            v.setPadding(m.left, m.top, m.right, m.bottom)
        } else v.setPadding(i.systemWindowInsetLeft, i.systemWindowInsetTop, i.systemWindowInsetRight, i.systemWindowInsetBottom)
    }

    private fun marco(fondo: Int, borde: Int) = GradientDrawable().apply { setColor(fondo); setStroke(dp(1), borde); cornerRadius = dp(4).toFloat() }

    private fun pintarTema() {
        val c = tema.color
        lluvia.tema = tema; reloj.tema = tema
        for (t in listOf(fecha, medidores, consola, simbolo, previo, tituloCajon)) t.setTextColor(c)
        consola.setTextColor(tema.claro)
        for (t in listOf(entrada, filtro)) { t.setTextColor(tema.claro); t.setHintTextColor(alfa(c, 150)) }
        medidores.background = marco(0xB4000000.toInt(), alfa(c, 90))
        rollo.background = marco(0xC8000000.toInt(), alfa(c, 90))
        linea.background = marco(0xDC000000.toInt(), c)
        filtro.background = marco(0xFF000000.toInt(), c)
        dock.background = marco(0xC8000000.toInt(), alfa(c, 90))
        pintarDock(); adaptador.notifyDataSetChanged(); sugerir()
    }

    private fun ponerTema(t: Tema) {
        tema = t
        prefs.edit().putString("tema", t.nombre).apply()
        pintarTema()
        reloj.interferir(500)
    }

    private fun teclado(si: Boolean) {
        val m = getSystemService(InputMethodManager::class.java)
        if (si) m.showSoftInput(entrada, 0) else { m.hideSoftInputFromWindow(entrada.windowToken, 0); entrada.clearFocus() }
    }

    // ------------------------------------------------------------- apps
    private val cambios = object : LauncherApps.Callback() {
        override fun onPackageRemoved(p: String, u: UserHandle) = cargarApps()
        override fun onPackageAdded(p: String, u: UserHandle) = cargarApps()
        override fun onPackageChanged(p: String, u: UserHandle) = cargarApps()
        override fun onPackagesAvailable(p: Array<out String>, u: UserHandle, r: Boolean) = cargarApps()
        override fun onPackagesUnavailable(p: Array<out String>, u: UserHandle, r: Boolean) = cargarApps()
    }

    private val recarga = Runnable {
        trabajo.execute {
            val l = leerApps(applicationContext)
            val serie = if (prefs.contains("dock")) null else favoritosDeSerie(this, l)
            ui.post {
                apps = l
                if (serie != null) guardarDock(serie)
                pintarDock(); filtrar(); ponerTitulo(); sugerir(); hayAvisos()
            }
        }
    }

    private fun cargarApps() { ui.removeCallbacks(recarga); ui.postDelayed(recarga, if (apps.isEmpty()) 0 else 600) }

    private fun enDock() = prefs.getString("dock", "").orEmpty().split('\n').filter { it.isNotEmpty() }
    private fun guardarDock(l: List<String>) = prefs.edit().putString("dock", l.joinToString("\n")).apply()
    private fun ocultas(): Set<String> = prefs.getStringSet("ocultas", null).orEmpty()
    private fun aLaVista() = ocultas().let { o -> apps.filter { it.clave !in o } }

    private fun ponerIcono(v: ImageView, a: App) {
        v.setImageBitmap(a.icono)
        v.colorFilter = if (color) null else tinte(tema.color)
        if (v is Icono) { v.tema = tema; v.avisos = Avisos.cuenta[a.paquete] ?: 0 }
    }

    private fun pintarDock() {
        dock.removeAllViews()
        val l = enDock().mapNotNull { k -> apps.firstOrNull { it.clave == k } }.take(MAX_DOCK)
        for (a in l) dock.addView(Icono(this).apply {
            ponerIcono(this, a); contentDescription = a.nombre; setPadding(0, dp(10), 0, dp(10))
            setOnClickListener { abrir(a, this) }
            setOnLongClickListener { menu(a); true }
        }, LinearLayout.LayoutParams(0, LLENO, 1f))
        dock.addView(texto("[::]", 20f).apply {
            gravity = Gravity.CENTER; setTextColor(tema.color); contentDescription = "Todas las apps"
            setOnClickListener { abrirCajon() }
        }, LinearLayout.LayoutParams(0, LLENO, 1f))
    }

    private fun abrir(a: App, desde: View? = null) {
        try {
            la.startMainActivity(a.comp, a.perfil, null, desde?.let { android.app.ActivityOptions.makeScaleUpAnimation(it, 0, 0, it.width, it.height).toBundle() })
            contarUso(a)
            teclado(false)
            ui.postDelayed({ cerrarCajon() }, 400)
        } catch (_: Exception) { avisar("No se pudo abrir ${a.nombre}") }
    }

    private fun abrirCajon() {
        teclado(false)
        lluvia.activa = false
        cajon.visibility = View.VISIBLE
        cajon.alpha = 0f; cajon.translationY = dp(60).toFloat()
        cajon.animate().alpha(1f).translationY(0f).setDuration(180).start()
        filtrar()
        rejilla.adapter = adaptador      // empieza arriba: setSelection no basta tras cambiar los datos
        descifrar(tituloCajon, titulo())
    }

    private fun ponerTitulo() {
        tituloCajon.tag = null      // corta el efecto si aún estaba en marcha
        tituloCajon.text = titulo()
    }

    private fun titulo() = "> ls /apps  [${aLaVista().size}]"

    private fun cerrarCajon() {
        if (cajon.visibility != View.VISIBLE) return
        cajon.visibility = View.GONE
        teclado(false)
        filtro.setText("")
        rejilla.setSelection(0)
        lluvia.activa = visible
    }

    private fun filtrar() {
        val t = filtro.text.toString()
        val l = aLaVista()
        // Sin filtro, la primera fila son las más usadas (y siguen en su sitio de la lista)
        val fila = if (t.isBlank()) l.filter { it.clave in usos }.sortedByDescending(::uso).take(rejilla.numColumns.coerceAtLeast(4)) else emptyList()
        adaptador.frecuentes = if (fila.size == rejilla.numColumns.coerceAtLeast(4)) fila.size else 0
        adaptador.lista = if (t.isBlank()) fila.take(adaptador.frecuentes) + l else buscar(l, t, ::uso) { it.nombre }.map { it.first }
        adaptador.notifyDataSetChanged()
    }

    private inner class Rejilla : BaseAdapter() {
        var lista: List<App> = emptyList()
        var frecuentes = 0
        override fun getCount() = lista.size
        override fun getItem(i: Int) = lista[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, v: View?, padre: ViewGroup): View {
            val l = v as? LinearLayout ?: LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(2), dp(8), dp(2), dp(8))
                addView(Icono(context), LinearLayout.LayoutParams(dp(48), dp(48)))
                addView(texto("", 11f).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(5), 0, 0) },
                    LinearLayout.LayoutParams(LLENO, JUSTO))
            }
            ponerIcono(l.getChildAt(0) as ImageView, lista[i])
            (l.getChildAt(1) as TextView).apply { text = lista[i].nombre; setTextColor(if (i < frecuentes) tema.color else tema.claro) }
            return l
        }
    }

    private fun dialogo() = AlertDialog.Builder(this, R.style.Dialogo)

    private fun menu(a: App) {
        val fijo = a.clave in enDock(); val oculta = a.clave in ocultas()
        val op = ArrayList<Pair<String, () -> Unit>>()
        op.add("Abrir" to { abrir(a) })
        val puede = try { la.hasShortcutHostPermission() } catch (_: Exception) { false }
        if (puede) for (s in atajos(a)) op.add("» ${s.shortLabel ?: s.id}" to { lanzarAtajo(a, s) })
        if (fijo) {
            val d = enDock()
            if (d.first() != a.clave) op.add("Mover a la izquierda" to { moverDock(a, -1) })
            if (d.last() != a.clave) op.add("Mover a la derecha" to { moverDock(a, 1) })
        }
        op += listOf<Pair<String, () -> Unit>>(
            (if (fijo) "Quitar del dock" else "Poner en el dock") to { alternarDock(a) },
            (if (oculta) "Volver a mostrar" else "Ocultar") to { ocultar(a, !oculta) },
            "Información de la app" to { info(a) },
            "Desinstalar..." to { desinstalar(a) },
        )
        if (!puede) op.add("Ver accesos directos (úsame como inicio)" to { hacerInicio() })
        dialogo().setTitle("> ${a.nombre}").setItems(op.map { it.first }.toTypedArray()) { _, i -> op[i].second() }.show()
    }

    private fun atajos(a: App): List<ShortcutInfo> = try {
        val q = LauncherApps.ShortcutQuery().setPackage(a.comp.packageName).setActivity(a.comp).setQueryFlags(
            LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST)
        la.getShortcuts(q, a.perfil).orEmpty().filter { it.isEnabled }.sortedWith(compareBy({ !it.isDeclaredInManifest }, { it.rank })).take(5)
    } catch (_: Exception) { emptyList() }

    private fun lanzarAtajo(a: App, s: ShortcutInfo) {
        try { la.startShortcut(s, null, null); contarUso(a); cerrarCajon() } catch (_: Exception) { avisar("No se pudo abrir") }
    }

    private fun contarUso(a: App) {
        usos = sumarUso(usos, a.clave)
        prefs.edit().putString("usos", aTexto(usos)).apply()
    }

    private fun uso(a: App) = usos[a.clave] ?: 0.0

    private fun moverDock(a: App, pasos: Int) {
        guardarDock(mover(enDock().filter { k -> apps.any { it.clave == k } }, a.clave, pasos))
        pintarDock()
    }

    // ------------------------------------------------------------- avisos
    private fun hayAvisos() {
        val c = Avisos.cuenta
        val nuevos = aLaVista().distinctBy { it.paquete }.filter { (c[it.paquete] ?: 0) > (vistos[it.paquete] ?: 0) }
        if (apps.isEmpty()) return      // aún cargando: se llama otra vez al terminar
        vistos = c
        for (a in nuevos.take(5)) escribir("[${a.nombre.lowercase()}] ${c[a.paquete]} " + if (c[a.paquete] == 1) "aviso" else "avisos")
        if (nuevos.size > 5) escribir("... y ${nuevos.size - 5} apps más: escribe «avisos»")
        pintarDock(); adaptador.notifyDataSetChanged()
    }

    private fun verAvisos() {
        if (!Avisos.permitido(this)) { pedirAvisos(false); return }
        val l = aLaVista().distinctBy { it.paquete }.mapNotNull { a -> Avisos.cuenta[a.paquete]?.let { a to it } }.sortedByDescending { it.second }
        if (l.isEmpty()) { escribir("sin avisos pendientes"); return }
        dialogo().setTitle("> avisos").setItems(l.map { "[${it.second}] ${it.first.nombre}" }.toTypedArray()) { _, i -> abrir(l[i].first) }.show()
    }

    private fun pedirAvisos(ayuda: Boolean) {
        val d = dialogo().setTitle("> avisos").setMessage("Con el «acceso a notificaciones» verás cuántos avisos tiene cada app. " +
            "Ese permiso permite leer las notificaciones, pero esta app solo las cuenta: no guarda su contenido ni tiene acceso a Internet." +
            if (ayuda) "\n\nSi el interruptor sale gris: pulsa «Info de la app», toca ⋮ arriba a la derecha, elige «Permitir configuración restringida» y vuelve a intentarlo." else "")
            .setPositiveButton("Activar") { _, _ ->
                val i = if (Build.VERSION.SDK_INT >= 30) Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                    .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, ComponentName(this, Avisos::class.java).flattenToString())
                else Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                fueAAvisos = ir(i)
            }
            .setNegativeButton("Ahora no", null)
        if (ayuda) d.setNeutralButton("Info de la app") { _, _ -> ir(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }
        d.show()
    }

    // ------------------------------------------------------------- historial y alias
    private fun recordar(paso: Int) {
        if (historial.isEmpty()) return
        posicion = (posicion + paso).coerceIn(0, historial.size)
        entrada.setText(historial.getOrElse(posicion) { "" })
        entrada.setSelection(entrada.text.length)
        entrada.requestFocus()
    }

    private fun verHistorial() {
        val l = historial.asReversed().distinct()
        if (l.isEmpty()) { escribir("historial vacío"); return }
        dialogo().setTitle("> historial").setItems(l.toTypedArray()) { _, i -> ejecutar(l[i]) }
            .setNeutralButton("Borrar") { _, _ -> historial = emptyList(); posicion = 0; prefs.edit().remove("historial").apply() }.show()
    }

    private fun apuntar(t: String) {
        if (historial.lastOrNull() != t) historial = (historial + t).takeLast(MAX_HISTORIAL)
        posicion = historial.size
        prefs.edit().putString("historial", historial.joinToString("\n")).apply()
    }

    private fun ponerAlias(t: String) {
        val n = normal(t.substringBefore(' ')); val v = t.substringAfter(' ', "").trim()
        if (n.isEmpty()) { escribir(if (alias.isEmpty()) "sin alias. Ejemplo: alias t telegram" else alias.entries.joinToString("\n") { "${it.key} = ${it.value}" }); return }
        if (v.isEmpty()) { escribir(alias[n]?.let { "$n = $it" } ?: "falta qué abre: alias $n telegram"); return }
        if (n == "alias" || n == "unalias") { escribir("ese nombre no se puede usar"); return }
        guardarAlias(alias + (n to v)); escribir("$n = $v")
    }

    private fun guardarAlias(m: Map<String, String>) { alias = m; prefs.edit().putString("alias", aTexto(m)).apply() }

    private fun alternarDock(a: App) {
        val l = enDock().filter { k -> apps.any { it.clave == k } }
        if (a.clave !in l && l.size >= MAX_DOCK) { avisar("El dock admite $MAX_DOCK apps: quita una antes"); return }
        guardarDock(if (a.clave in l) l - a.clave else l + a.clave)
        pintarDock()
    }

    private fun ocultar(a: App, si: Boolean) {
        prefs.edit().putStringSet("ocultas", if (si) ocultas() + a.clave else ocultas() - a.clave).apply()
        filtrar()
        ponerTitulo()
        if (si) avisar("Oculta. Para verla: comando ocultas")
    }

    private fun info(a: App) { try { la.startAppDetailsActivity(a.comp, a.perfil, null, null) } catch (_: Exception) { avisar("No se pudo abrir") } }

    private fun desinstalar(a: App) {
        ir(Intent(Intent.ACTION_DELETE, Uri.parse("package:${a.comp.packageName}")).putExtra(Intent.EXTRA_USER, a.perfil))
    }

    private fun verOcultas() {
        val l = ocultas().let { o -> apps.filter { it.clave in o } }
        if (l.isEmpty()) { escribir("no hay apps ocultas"); return }
        dialogo().setTitle("> ocultas").setItems(l.map { it.nombre }.toTypedArray()) { _, i -> menu(l[i]) }.show()
    }

    private fun opciones() {
        val op = listOf<Pair<String, () -> Unit>>(
            "Cambiar tema" to { elegirTema() },
            "Lluvia: lenta / normal / rápida / apagada" to { elegirLluvia() },
            (if (color) "Iconos en un solo color" else "Iconos con sus colores") to { iconos() },
            "Apps ocultas" to { verOcultas() },
            "Usar como pantalla de inicio" to { hacerInicio() },
            "Ajustes del teléfono" to { ir(Intent(Settings.ACTION_SETTINGS)) },
        )
        dialogo().setTitle("> config").setItems(op.map { it.first }.toTypedArray()) { _, i -> op[i].second() }.show()
    }

    private fun elegirTema() {
        dialogo().setTitle("> tema").setItems(Tema.entries.map { it.nombre }.toTypedArray()) { _, i -> ponerTema(Tema.entries[i]) }.show()
    }

    private fun elegirLluvia() {
        dialogo().setTitle("> lluvia").setItems(RITMOS.map { it.first }.toTypedArray()) { _, i -> ponerLluvia(RITMOS[i].second) }.show()
    }

    private fun ponerLluvia(v: Float) { lluvia.velocidad = v; prefs.edit().putFloat("lluvia", v).apply() }

    private fun iconos() {
        color = !color
        prefs.edit().putBoolean("color", color).apply()
        pintarTema()
    }

    private fun esInicio() = if (Build.VERSION.SDK_INT >= 29) getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_HOME)
        else packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName == packageName

    @Suppress("DEPRECATION")
    private fun hacerInicio() {
        if (esInicio()) { escribir("ya soy tu pantalla de inicio"); return }
        if (Build.VERSION.SDK_INT >= 29) {
            val r = getSystemService(RoleManager::class.java)
            if (r.isRoleAvailable(RoleManager.ROLE_HOME)) {
                try { startActivityForResult(r.createRequestRoleIntent(RoleManager.ROLE_HOME), 1); return } catch (_: ActivityNotFoundException) { }
            }
        }
        ir(Intent(Settings.ACTION_HOME_SETTINGS))
    }

    // ------------------------------------------------------------- terminal
    private fun avisar(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

    private fun ir(i: Intent): Boolean = try { startActivity(i); true } catch (_: ActivityNotFoundException) { avisar("No hay app para eso"); false } catch (_: SecurityException) { avisar("Android no lo permite"); false }

    private val imprime = object : Runnable {
        override fun run() {
            salida.addLast(cola.removeFirstOrNull() ?: return)
            while (salida.size > 80) salida.removeFirst()
            consola.text = salida.joinToString("\n")
            rollo.post { rollo.scrollTo(0, consola.height) }
            if (cola.isNotEmpty()) ui.postDelayed(this, 45)
        }
    }

    private fun escribir(vararg l: String) {
        l.forEach { cola.addAll(it.split('\n')) }
        ui.removeCallbacks(imprime); ui.post(imprime)
    }

    private fun limpiar() { cola.clear(); salida.clear(); consola.text = "" }

    private fun descifrar(v: TextView, final: String) {
        val ini = SystemClock.uptimeMillis()
        v.tag = ini
        val paso = object : Runnable {
            override fun run() {
                if (v.tag != ini) return
                val a = (SystemClock.uptimeMillis() - ini) / 450.0
                v.text = if (a >= 1) final else descifrando(final, a) { Random.nextInt(it) }
                if (a < 1) ui.postDelayed(this, 40)
            }
        }
        paso.run()
    }

    private fun saludo() {
        escribir("> conexión establecida", "> despierta... el sistema te observa", "> toca la lluvia | desliza arriba: apps", "> escribe «ayuda» para ver los comandos")
        if (!esInicio()) escribir("> escribe «inicio» para usarme siempre")
    }

    private fun sugerir() {
        val t = entrada.text.toString()
        sugeridas.removeAllViews()
        val l = if (t.isBlank()) emptyList() else buscar(aLaVista(), expandir(t, alias), ::uso) { it.nombre }.take(8)
        for ((a, _) in l) sugeridas.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), 0, dp(12), 0); background = marco(0xE6000000.toInt(), tema.color)
            addView(ImageView(context).apply { ponerIcono(this, a) }, LinearLayout.LayoutParams(dp(28), dp(28)))
            addView(texto(a.nombre, 13f).apply { setTextColor(tema.claro); setPadding(dp(8), 0, 0, 0) })
            setOnClickListener { entrada.setText(""); abrir(a, this) }
            setOnLongClickListener { menu(a); true }
        }, LinearLayout.LayoutParams(JUSTO, dp(44)).apply { marginEnd = dp(8) })
        tira.visibility = if (l.isEmpty()) View.GONE else View.VISIBLE
        dock.visibility = if (l.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun ejecutar(crudo: String) {
        if (crudo.isBlank()) return
        apuntar(crudo.trim())
        val t = expandir(crudo, alias)
        escribir("$ " + crudo.trim() + if (t != crudo.trim()) "  ->  $t" else "")
        lluvia.onda(lluvia.width / 2f, lluvia.height * 0.8f)
        val cmd = normal(t.substringBefore(' ')); val resto = t.substringAfter(' ', "").trim()
        fun con(f: (App) -> Unit) {
            val a = if (resto.isEmpty()) null else buscar(apps, resto, ::uso) { it.nombre }.firstOrNull { it.second <= 3 }?.first
            if (a == null) escribir(if (resto.isEmpty()) "falta el nombre: $cmd telegram" else "no encuentro la app «$resto»") else f(a)
        }
        when (cmd) {
            "ayuda", "help", "?" -> escribir(AYUDA)
            "apps", "ls" -> abrirCajon()
            "abrir", "open" -> con { abrir(it) }
            "info" -> con { info(it) }
            "borrar", "rm", "desinstalar" -> con { desinstalar(it) }
            "dock" -> con { alternarDock(it) }
            "ocultar" -> con { ocultar(it, true) }
            "ocultas" -> verOcultas()
            "avisos" -> verAvisos()
            "historial", "history" -> verHistorial()
            "alias" -> ponerAlias(resto)
            "unalias" -> if (normal(resto) in alias) { guardarAlias(alias - normal(resto)); escribir("alias borrado") } else escribir("no hay alias «$resto»")
            "tema" -> if (resto.isEmpty()) ponerTema(tema.siguiente()) else Tema.de(resto)?.let { ponerTema(it) }
                ?: escribir("temas: " + Tema.entries.joinToString(" ") { it.nombre })
            "lluvia" -> RITMOS.firstOrNull { it.first == normal(resto) }?.let { ponerLluvia(it.second) } ?: escribir("lluvia " + RITMOS.joinToString(" | ") { it.first })
            "iconos" -> iconos()
            "buscar", "web", "google" -> if (resto.isEmpty()) escribir("falta el texto: buscar gatos") else buscarWeb(resto)
            "linterna", "luz" -> linterna()
            "sistema", "sys" -> trabajo.execute { val s = leerEstado(applicationContext); ui.post { verSistema(s) } }
            "calc", "=" -> escribir(calcular(resto)?.let { "= " + numero(it) } ?: "esa cuenta no es válida")
            "ajustes" -> ir(Intent(Settings.ACTION_SETTINGS))
            "wifi" -> ir(Intent(Settings.ACTION_WIFI_SETTINGS))
            "bluetooth" -> ir(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            "inicio" -> hacerInicio()
            "hack" -> hackear()
            "roja" -> { ponerTema(Tema.ROJO); escribir("bienvenido al desierto de lo real") }
            "azul" -> { ponerTema(Tema.CIAN); escribir("despiertas en tu cama y crees lo que quieras creer") }
            "conejo" -> escribir("  (\\_/)", "  (='.'=)   sígueme...", "  (\")_(\")")
            "limpiar", "clear", "cls" -> limpiar()
            "creditos" -> escribir(CREDITO)
            else -> {
                val cuenta = if (t.any { it in "+-*/^%x" } && t.none { it.isLetter() && it != 'x' }) calcular(t.removePrefix("=")) else null
                val l = buscar(aLaVista(), t, ::uso) { it.nombre }
                val a = l.firstOrNull { it.second <= 2 } ?: l.singleOrNull { it.second == 3 }
                if (cuenta != null) escribir("= " + numero(cuenta))
                else if (a != null) { escribir("abriendo ${a.first.nombre}..."); abrir(a.first) }
                else if (l.isNotEmpty()) escribir("¿querías decir: ${l.take(3).joinToString(", ") { it.first.nombre }}?")
                else escribir("$cmd: no existe. Escribe «ayuda»")
            }
        }
    }

    private fun buscarWeb(t: String) {
        try { startActivity(Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, t)) }
        catch (_: ActivityNotFoundException) { ir(Intent(Intent.ACTION_VIEW, Uri.parse("https://duckduckgo.com/?q=" + Uri.encode(t)))) }
    }

    private fun linterna() {
        val m = getSystemService(CameraManager::class.java)
        try {
            val id = m.cameraIdList.firstOrNull { m.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
            if (id == null) { escribir("este teléfono no tiene linterna"); return }
            m.setTorchMode(id, !luz)
            luz = !luz
            escribir(if (luz) "linterna encendida" else "linterna apagada")
        } catch (_: Exception) { escribir("la linterna está ocupada") }
    }

    private fun verSistema(s: Estado) {
        val h = SystemClock.elapsedRealtime() / 60000
        escribir("equipo    ${Build.MANUFACTURER} ${Build.MODEL}", "android   ${Build.VERSION.RELEASE}", fmt("ram       %.0f %% en uso", s.ram),
            fmt("batería   %d %% · %.0f °C%s", s.bateria, s.temp, if (s.cargando) " · cargando" else ""), fmt("disco     %.1f GB libres", s.libreGB),
            "apps      ${apps.size}", "encendido ${h / 1440} d ${h / 60 % 24} h ${h % 60} min")
    }

    /** Puro teatro: no toca la red ni ningún equipo. */
    private fun hackear() {
        val pasos = listOf("[simulación] iniciando intrusión...", "nodo 0x${hex(4)} localizado", "saltando cortafuegos...") +
            (1..5).map { "[" + medidor(it * 20.0, 14) + "] ${it * 20} %" } + listOf("clave: ${hex(8)}-${hex(8)}", ">>> ACCESO CONCEDIDO <<<", "(tranqui, no se ha hackeado nada)")
        pasos.forEachIndexed { i, p ->
            ui.postDelayed({
                escribir(p)
                lluvia.onda(Random.nextFloat() * lluvia.width, Random.nextFloat() * lluvia.height, if (i == pasos.size - 2) 2.5f else 0.7f)
                if (i == pasos.size - 2) reloj.interferir(1200)
            }, i * 330L)
        }
    }

    private fun hex(n: Int) = (1..n).joinToString("") { "0123456789ABCDEF".random().toString() }

    private companion object {
        val RITMOS = listOf("lenta" to 0.5f, "normal" to 1f, "rapida" to 2f, "apagada" to 0f)
        val AYUDA = """
            <app>          abre la app: telegram
            apps           todas las apps
            info <app>     información de la app
            dock <app>     pone o quita del dock
            ocultar <app>  ·  ocultas
            borrar <app>   desinstalar
            buscar <texto> busca en la web
            2+2*3          calculadora
            tema <nombre>  matrix cian neon rojo ambar
            lluvia <modo>  lenta normal rapida apagada
            iconos         un color / originales
            avisos         apps con notificaciones
            alias t telegram  ·  unalias t
            historial      o el botón ↑
            sistema  linterna  wifi  bluetooth
            ajustes  inicio  limpiar
            hack  roja  azul  conejo   ;)
        """.trimIndent()
    }
}
