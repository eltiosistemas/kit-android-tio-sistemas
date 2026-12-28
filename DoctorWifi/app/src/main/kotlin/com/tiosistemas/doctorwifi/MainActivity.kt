// Cuatro pantallas: caminar (frío o caliente), redes cercanas, revisar y cuartos. El color de fondo es la señal.
package com.tiosistemas.doctorwifi

import android.Manifest
import android.annotation.SuppressLint
import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.BaseAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import kotlin.concurrent.thread
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

val TINTA get() = Piel.hoy.tinta
val GRIS get() = Piel.hoy.gris
val CARTA get() = Piel.hoy.carta or 0xFF000000.toInt()
val CLARO get() = Piel.hoy.claro
val SOBRE get() = Piel.hoy.sobre
const val BLANCO = -1
const val LLENO = ViewGroup.LayoutParams.MATCH_PARENT
const val JUSTO = ViewGroup.LayoutParams.WRAP_CONTENT
private val NIVEL get() = Piel.hoy.nivel

fun Context.dp(v: Number) = (v.toFloat() * resources.displayMetrics.density + .5f).toInt()
fun Context.texto(t: String, sp: Float, color: Int = TINTA, fuerte: Boolean = false) = TextView(this).apply { text = t; textSize = sp; setTextColor(color); typeface = if (fuerte) Piel.hoy.fuerte else Piel.hoy.letra }
fun TextView.pon(t: String) { if (text.toString() != t) text = t }
fun View.ve(si: Boolean) { val v = if (si) View.VISIBLE else View.GONE; if (visibility != v) visibility = v }
fun Context.forma(color: Int, radio: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(if (Piel.hoy.oscura) minOf(radio, 3) else radio).toFloat() }
fun Context.boton(t: String, fondo: Int, tinta: Int, al: () -> Unit) = texto(t, 16f, tinta, true).apply {
    gravity = Gravity.CENTER; minHeight = dp(52); setPadding(dp(14), dp(8), dp(14), dp(8)); background = RippleDrawable(ColorStateList.valueOf(0x33808080), context.forma(fondo, 14), context.forma(BLANCO, 14))
    accessibilityDelegate = object : View.AccessibilityDelegate() { override fun onInitializeAccessibilityNodeInfo(v: View, i: android.view.accessibility.AccessibilityNodeInfo) { super.onInitializeAccessibilityNodeInfo(v, i); i.className = "android.widget.Button" } }
    setOnClickListener { al() }
}

class MainActivity : Activity(), SensorEventListener {
    private val h = Handler(Looper.getMainLooper())
    private lateinit var wifi: Wifi
    private lateinit var sm: SensorManager
    private lateinit var raiz: LinearLayout; private lateinit var fondo: FrameLayout; private var lluvia: Lluvia? = null
    private val hojas = ArrayList<View>(); private val pestanas = ArrayList<TextView>(); private var hoja = 0

    // Caminar
    private val pasos = Pasos(); private val pulso = Pulso(); private val camino = Camino()
    private lateinit var mapa: Mapa
    private lateinit var red: TextView; private lateinit var palabra: TextView; private lateinit var metros: TextView; private lateinit var va: TextView; private lateinit var donde: TextView; private lateinit var pito: TextView
    private var antena = ""; private var mhz = 0; private var dbm = 0; private var tMarca = 0L; private var fuera = 0L
    private var suena = false; private var tono: ToneGenerator? = null
    private var color = Tono.SIN; private var anima: ValueAnimator? = null

    // Redes
    private val radar = Radar(); private val filas = Filas(); private var vista = listOf<Red>(); private var banda = 0; private var orden = Orden.SENAL; private var alReves = false; private var auto = true; private var idas = true; private var tEscaneo = 0L; private var detalle = true; private var mia: String? = null
    private lateinit var bEscanea: TextView; private lateinit var busca: EditText; private lateinit var bBanda: TextView; private lateinit var bOrden: TextView; private lateinit var bMas: TextView; private lateinit var resumen: TextView; private lateinit var tablaRedes: ListView; private lateinit var sinPermiso: LinearLayout; private lateinit var porQue: TextView; private lateinit var arregla: TextView; private lateinit var filtros: View; private lateinit var vacia: TextView
    private val llega = object : BroadcastReceiver() { override fun onReceive(c: Context?, i: Intent?) { muestrea() } }

    // Revisar y cuartos
    private lateinit var zona: LinearLayout; private lateinit var bRevisa: TextView; private lateinit var veloz: CheckBox; private lateinit var haciendo: TextView; 
    private lateinit var listaCuartos: LinearLayout; private lateinit var consejo: TextView
    @Volatile private var turno = 0; private var midiendo = false
    private val cuartos = ArrayList<Cuarto>()

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        wifi = Wifi(this); sm = getSystemService(SensorManager::class.java)
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false) else @Suppress("DEPRECATION") run { window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION }
        try { val a = JSONArray(prefs().getString("cuartos", "[]")); for (i in 0 until a.length()) a.getJSONObject(i).let { cuartos += Cuarto(it.getString("n"), it.getInt("d"), it.getInt("e"), it.getInt("f")) } } catch (_: org.json.JSONException) {}
        Piel.hoy = Piel.entries.firstOrNull { it.name == prefs().getString("tema", "") } ?: Piel.MATRIX; detalle = prefs().getBoolean("detalle", true); color = Tono.SIN
        viste()
    }
    private fun viste() { anima?.cancel(); anima = null; hojas.clear(); pestanas.clear(); setContentView(construir()); abre(hoja); pintaCuartos() }
    private fun menuTema() {
        if (midiendo) return dice("Espera a que termine la revisión")
        AlertDialog.Builder(this, Piel.hoy.dialogo).setTitle("Tema").setSingleChoiceItems(Piel.entries.map { it.titulo }.toTypedArray(), Piel.hoy.ordinal) { d, i -> d.dismiss(); Piel.hoy = Piel.entries[i]; prefs().edit().putString("tema", Piel.hoy.name).apply(); color = Tono.SIN; viste(); mira() }.setNegativeButton("Cerrar", null).show()
    }
    private fun prefs() = getSharedPreferences("doctor", MODE_PRIVATE)
    @SuppressLint("UnspecifiedRegisterReceiverFlag") // solo existe desde Android 13, y el aviso solo lo manda el sistema
    override fun onStart() { super.onStart(); wifi.empieza(); val f = IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION); if (Build.VERSION.SDK_INT >= 33) registerReceiver(llega, f, RECEIVER_NOT_EXPORTED) else registerReceiver(llega, f) }
    override fun onStop() { super.onStop(); unregisterReceiver(llega); wifi.para(); turno++ }
    override fun onResume() {
        super.onResume()
        // Con la app fuera no se cuentan pasos: seguir el recorrido viejo lo dibujaría mal
        if (camino.pasos > 0 && SystemClock.elapsedRealtime() - fuera > 5000) deNuevo()
        sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        // Sin brújula a propósito: dentro de casa los metales la engañan
        (sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR) ?: sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR))?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        h.post(tic); h.post(pitido); h.postDelayed(redes, 600)
    }
    override fun onPause() { super.onPause(); fuera = SystemClock.elapsedRealtime(); sm.unregisterListener(this); h.removeCallbacks(tic); h.removeCallbacks(pitido); h.removeCallbacks(redes); tono?.release(); tono = null }

    // ------------------------------------------------------------------ sensores
    private val rot = FloatArray(9)
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    override fun onSensorChanged(e: SensorEvent) {
        if (e.sensor.type == Sensor.TYPE_ACCELEROMETER) {
            val n = pasos.mide(e.values[0], e.values[1], e.values[2], e.timestamp / 1_000_000)
            if (n > 0 && hoja == 0) { camino.anda(n); mapa.invalidate() }
        } else {
            SensorManager.getRotationMatrixFromVector(rot, e.values)
            // Hacia delante: el borde de arriba si va tumbado y la espalda si va de pie; la suma vale para lo de en medio
            val x = rot[1] - rot[2]; val y = rot[4] - rot[5]
            if (hypot(x, y) > .3f) { val r = atan2(x, y); if (kotlin.math.abs(r - camino.rumbo) > .02f) { camino.rumbo = r; if (hoja == 0) mapa.invalidate() } }
        }
    }

    // ------------------------------------------------------------------ señal
    private val tic = object : Runnable { override fun run() { mira(); h.removeCallbacks(this); h.postDelayed(this, 500) } }
    private fun mira() {
        val l = wifi.lee(); val t = SystemClock.elapsedRealtime()
        if (l == null) {
            pulso.borra(); antena = ""; tine(Tono.SIN); red.pon("Sin Wi‑Fi"); palabra.pon("Conéctate"); metros.pon("Conecta el móvil a la Wi‑Fi que quieres encontrar."); va.pon(""); donde.pon("Aquí se dibujará tu recorrido."); return
        }
        val a = (l.antena ?: "") + l.mhz
        if (a != antena) { if (antena.isNotEmpty()) { camino.marcas.clear(); mapa.baliza = null; dice("Tu móvil cambió de antena: vuelvo a medir") }; antena = a; mhz = l.mhz; pulso.borra(); tMarca = 0 }
        // Android renueva la señal cada pocos segundos: solo cuenta cuando cambia o pasa un rato
        if (l.dbm != dbm || t - tMarca >= 3000 || tMarca == 0L) {
            dbm = l.dbm; tMarca = t; pulso.entra(dbm)
            if (hoja == 0) { camino.marca(dbm.toFloat()); mapa.baliza = Camino.busca(camino.marcas, mhz)?.takeIf { it.duda < Camino.DUDA }; mapa.invalidate() }
        }
        val v = pulso.valor
        tine(Tono.de(Senal.calor(v))); lluvia?.let { it.calor = Senal.calor(v); it.tinta = if (hoja == 0) Tono.de(it.calor) else TINTA }
        red.pon((l.nombre ?: "Tu Wi‑Fi") + " · " + Senal.banda(l.mhz) + " · canal ${Senal.canal(l.mhz)}" + (radar.redes[l.antena?.uppercase()]?.p?.a?.x?.wpa ?: l.wpa).let { if (it.isEmpty()) "" else " · $it" } + if (l.enlace > 0) " · ${l.enlace} Mb/s" else ""); palabra.pon(Senal.palabra(v)); metros.pon("Router " + Senal.metrosTexto(v, l.mhz) + " · ${v.roundToInt()} dBm")
        va.pon(when { pulso.rumbo() > 0 -> "▲ Te acercas"; pulso.rumbo() < 0 -> "▼ Te alejas"; else -> "● Sin cambios" })
        val b = mapa.baliza
        donde.pon(when {
            v > -48 -> "Lo tienes al lado. Mira a tu alrededor."
            b != null -> { val x = b.x - camino.x; val y = b.y - camino.y; val m = hypot(x, y).roundToInt(); if (m < 2) "El router parece estar justo por aquí." else "El router parece estar ${Camino.haciaDonde(x, y, camino.rumbo)}, a unos $m m." }
            camino.pasos < 8 -> "Camina despacio (la señal se renueva cada 3 segundos), con el móvil hacia delante."
            camino.pasos < 25 -> "Sigue, y gira en alguna esquina: así sabré de qué lado está."
            else -> "Aún no lo tengo claro. Pasa por otro cuarto."
        })
    }
    private fun tine(c: Int) {
        if (c == color && anima != null) return
        anima?.cancel(); val de = color; color = c
        anima = ValueAnimator.ofObject(ArgbEvaluator(), de, c).apply { duration = if (ValueAnimator.areAnimatorsEnabled()) 500 else 0; addUpdateListener { val x = it.animatedValue as Int; fondo.setBackgroundColor(Tono.fondo(x)); if (Piel.hoy.oscura) palabra.setTextColor(x) }; start() }
    }
    private val pitido = object : Runnable {
        override fun run() {
            h.removeCallbacks(this); val v = pulso.valor
            if (suena && hoja == 0 && !v.isNaN()) { if (tono == null) tono = try { ToneGenerator(AudioManager.STREAM_MUSIC, 70) } catch (_: RuntimeException) { null }; tono?.startTone(ToneGenerator.TONE_PROP_BEEP, 45) }
            h.postDelayed(this, if (v.isNaN()) 1500 else (1500 - 1350 * Senal.calor(v)).toLong())
        }
    }
    private fun deNuevo() { camino.borra(); mapa.baliza = null; pulso.borra(); tMarca = 0; mapa.invalidate(); mira() }

    // ------------------------------------------------------------------ revisar
    private fun revisa() {
        if (midiendo) { turno++; return }
        val yo = ++turno; val v = veloz.isChecked
        midiendo = true; bRevisa.pon("Parar"); zona.removeAllViews(); haciendo.ve(true); haciendo.pon("Empezando…"); window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); escanea(false)
        thread {
            val m = try { wifi.revisa(v, { radar.libre() }, { t -> h.post { if (yo == turno) haciendo.pon(t) } }, { yo == turno }) } catch (_: RuntimeException) { null } catch (_: java.io.IOException) { null }
            h.post {
                midiendo = false; bRevisa.pon("Revisar otra vez"); haciendo.ve(false)
                if (yo != turno) return@post bRevisa.pon("Revisar mi Wi‑Fi")
                if (m == null) return@post zona.mete(texto("No pude revisar. Comprueba que estás conectado a una Wi‑Fi.", 16f), 12)
                val mia = radar.redes[wifi.lee()?.antena?.uppercase()]
                val l = (Dictamen.saca(m) + listOfNotNull(mia?.let { x -> val n = x.p.a.nivel; Hallazgo(if (n <= 1) 2 else if (n == 2 || radar.avisos(x).any { "PMF" !in it }) 1 else 0, "Seguridad: " + x.p.a.seguridad, radar.avisos(x).joinToString(" ").ifEmpty { "Bien protegida." }) })).sortedByDescending { it.nivel }
                zona.mete(texto(Dictamen.resumen(l), 24f, NIVEL[l.maxOf { it.nivel }], true), 18)
                for (x in l) { zona.mete(texto(arrayOf("✓  ", "!  ", "✕  ")[x.nivel] + x.titulo, 17f, NIVEL[x.nivel], true), 14); zona.mete(texto(x.consejo, 15f, GRIS), 2) }
                zona.mete(boton("Compartir resultado", CLARO, TINTA) { startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Doctor Wi‑Fi: ${Dictamen.resumen(l)}\n\n" + l.joinToString("\n") { "• ${it.titulo}: ${it.consejo}" }), null)) }, 18)
            }
        }
    }
    // ------------------------------------------------------------------ redes
    private val redes: Runnable = object : Runnable { override fun run() {
        h.removeCallbacks(this)
        if (hoja == 1 && auto && SystemClock.elapsedRealtime() - tEscaneo > 30_500) escanea(false)
        muestrea(); h.postDelayed(this, 2000)
    } }
    private fun escanea(aMano: Boolean) {
        if (!wifi.encendida()) { if (aMano) dice("Enciende la Wi‑Fi"); return }
        val f = wifi.busca(); if (f == 0) tEscaneo = SystemClock.elapsedRealtime()
        if (aMano) dice(if (f == 0) "Escaneando…" else "Android solo deja 4 escaneos cada 2 minutos. El próximo, en $f s")
    }
    private fun muestrea() {
        val l = wifi.puntos(); val t = SystemClock.elapsedRealtime()
        if (l != null) radar.entra(l, t)
        if (hoja != 1) return
        sinPermiso.ve(l == null); filtros.ve(l != null); tablaRedes.ve(l != null)
        if (l == null) { val p = wifi.conPermiso(); porQue.pon(if (p) "Enciende la ubicación del móvil para ver las redes. Android lo exige; la app no guarda ni envía dónde estás." else "Android exige el permiso de ubicación para enseñar las redes cercanas. La app no guarda ni envía dónde estás, y sin él siguen funcionando las demás pestañas."); arregla.pon(if (p) "Encender ubicación" else "Dar permiso"); return }
        mia = wifi.lee()?.antena?.uppercase()
        resumen.pon(if (wifi.encendida()) radar.resumen() else "La Wi‑Fi está apagada.")
        vista = radar.lista(busca.text.toString(), banda, idas, orden, alReves, t, mia)
        vacia.ve(vista.isEmpty() && radar.redes.isNotEmpty()); filas.notifyDataSetChanged()
    }
    private inner class Filas : BaseAdapter() {
        override fun getCount() = vista.size
        override fun getItem(i: Int) = vista[i]
        override fun getItemId(i: Int) = vista[i].p.mac.hashCode().toLong()
        override fun getView(i: Int, v: View?, g: ViewGroup?): View {
            val f = v as? Fila ?: Fila(); val r = vista[i]; val t = SystemClock.elapsedRealtime(); val e = radar.estado(r, t, mia)
            f.nombre.pon(r.nombre); f.nombre.setTextColor(if (r.presente) TINTA else GRIS)
            f.estado.pon(e); f.estado.setTextColor(if (r.presente) NIVEL[0] else NIVEL[2])
            f.senal.pon("${r.calidad} %"); f.barra.pon(r.calidad / 100f, if (r.presente) Tono.de(Senal.calor(r.p.dbm.toFloat())) else 0xFF8B979F.toInt())
            f.datos.pon("Canal ${Senal.canal(r.p.mhz)}, ${r.banda}, ${r.p.ancho} MHz, ${Anuncio.nombre(r.p.a.estandar, r.p.mhz)}")
            val x = r.p.a.x; f.clave.pon(if (x.wpa.isEmpty() || r.p.a.nivel <= 1) r.p.a.seguridad else "[${x.wpa}] ${r.p.a.seguridad}"); f.clave.setTextColor(if (!r.presente) GRIS else NIVEL[when { r.p.a.nivel <= 1 -> 2; r.p.a.nivel == 2 -> 1; else -> 0 }])
            f.mas.ve(detalle); if (detalle) f.mas.pon(listOfNotNull("${r.p.mac}  ${r.p.dbm} dBm", listOfNotNull(x.claves.joinToString("+").ifEmpty { null }, x.pmf?.let { "PMF $it" }, x.wps?.let { "WPS $it" + if (x.wpsCerrado) " bloqueado" else "" }).joinToString(", ").ifEmpty { null },
                listOfNotNull(x.clientes?.let { if (it == 1) "1 aparato" else "$it aparatos" }, x.carga?.let { if (it > 0) "canal al $it %" else null }, Anuncio.tope(r.p.a, r.p.ancho).let { if (it > 0) "hasta $it Mb/s" else null }, x.antenas.let { if (it > 0) "${it}x$it" else null }, x.pais.ifEmpty { null }).joinToString(", ").ifEmpty { null }).joinToString("\n"))
            val av = radar.avisos(r).size; f.aviso.ve(detalle && av > 0 && r.presente); f.aviso.pon("! " + if (av == 1) "1 aviso" else "$av avisos")
            f.router.ve(r.p.a.router.isNotEmpty()); f.router.pon("Router: " + r.p.a.router)
            return f
        }
    }
    private class Barra(c: Context) : View(c) {
        private var v = 0f; private var color = 0; private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        fun pon(x: Float, c: Int) { if (x != v || c != color) { v = x; color = c; invalidate() } }
        override fun onDraw(k: Canvas) { if (Piel.hoy.oscura) { val n = 24; val a = width / n.toFloat(); val hasta = maxOf(1, (n * v + .5f).toInt()); for (i in 0 until n) { p.color = if (i < hasta) color else CLARO; k.drawRect(i * a, 0f, (i + .72f) * a, height.toFloat(), p) }; return }
            val r = height / 2f; p.color = CLARO; k.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, p); p.color = color; k.drawRoundRect(0f, 0f, maxOf(height.toFloat(), width * v), height.toFloat(), r, r, p) }
    }
    private inner class Fila : LinearLayout(this) {
        val nombre = texto("", 17f, TINTA, true); val estado = texto("", 14f, TINTA, true); val senal = texto("", 14f, TINTA, true); val barra = Barra(context); val datos = texto("", 14f, GRIS); val clave = texto("", 14f, TINTA); val router = texto("", 14f, GRIS); val mas = texto("", 13f, GRIS); val aviso = texto("", 14f, NIVEL[1], true)
        init {
            orientation = VERTICAL; setPadding(dp(20), dp(12), dp(20), dp(12))
            addView(LinearLayout(context).apply { addView(nombre, LayoutParams(0, JUSTO, 1f)); addView(estado, LayoutParams(JUSTO, JUSTO).apply { marginStart = dp(10) }) })
            addView(LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; addView(barra, LayoutParams(0, dp(8), 1f)); addView(senal.apply { gravity = Gravity.END }, LayoutParams(dp(56), JUSTO)) }, LayoutParams(LLENO, JUSTO).apply { topMargin = dp(4) })
            for (x in listOf(datos, clave, mas, router, aviso)) addView(x, LayoutParams(LLENO, JUSTO).apply { topMargin = dp(2) })
        }
    }
    private fun ficha(r: Red) {
        val i = radar.informe(r, SystemClock.elapsedRealtime(), wifi.lee()?.antena?.uppercase()); val t = SpannableStringBuilder()
        fun pinta(x: String, vararg e: Any) { val a = t.length; t.append(x); for (s in e) t.setSpan(s, a, t.length, 0) }
        for ((nombre, l) in i) { if (t.isNotEmpty()) t.append("\n"); pinta(if (Piel.hoy.oscura) "== $nombre ==\n" else "$nombre\n", StyleSpan(Typeface.BOLD), ForegroundColorSpan(TINTA))
            for ((a, b) in l) if (a.isEmpty()) pinta("! $b\n", ForegroundColorSpan(NIVEL[if (radar.avisos(r).isEmpty()) 0 else 1])) else { pinta("$a: ", ForegroundColorSpan(GRIS)); pinta("$b\n", ForegroundColorSpan(TINTA)) } }
        AlertDialog.Builder(this, Piel.hoy.dialogo).setTitle(r.nombre).setView(ScrollView(this).apply { addView(texto("", 14f).apply { text = t; setTextIsSelectable(true); setPadding(dp(22), dp(10), dp(22), dp(10)) }) })
            .setPositiveButton("Copiar todo") { _, _ -> copia("${r.nombre}\n\n$t") }.setNeutralButton("Copiar MAC") { _, _ -> copia(r.p.mac) }.setNegativeButton("Cerrar", null).show()
    }
    private fun registro() {
        val t = radar.registro.joinToString("\n").ifEmpty { "Todavía no ha pasado nada." }
        AlertDialog.Builder(this, Piel.hoy.dialogo).setTitle("Registro").setView(ScrollView(this).apply { addView(texto(t, 13f).apply { setTextIsSelectable(true); setPadding(dp(22), dp(10), dp(22), dp(10)) }) }).setPositiveButton("Copiar") { _, _ -> copia(t) }.setNegativeButton("Cerrar", null).show()
    }
    private fun copia(t: String) { getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Wi‑Fi", t)); if (Build.VERSION.SDK_INT < 33) dice("Copiado") }
    private var paraGuardar: String? = null // se hace al pedirla: al volver del selector aún no se sabe a qué red estás
    private fun tabla() = radar.tabla(vista, SystemClock.elapsedRealtime(), wifi.lee()?.antena?.uppercase())
    private fun nombreBanda() = when (banda) { 0 -> "Bandas"; 2 -> "2,4 GHz"; else -> "$banda GHz" }
    private fun menuBanda() = PopupMenu(ContextThemeWrapper(this, Piel.hoy.menu), bBanda).apply { for ((v, t) in listOf(0 to "Todas", 2 to "2,4 GHz", 5 to "5 GHz", 6 to "6 GHz")) menu.add(t).setOnMenuItemClickListener { banda = v; bBanda.pon(nombreBanda()); muestrea(); true } }.show()
    private fun menuOrden() = PopupMenu(ContextThemeWrapper(this, Piel.hoy.menu), bOrden).apply { for (o in Orden.entries) menu.add(o.texto + if (o == orden) (if (alReves) "  ▲" else "  ▼") else "").setOnMenuItemClickListener { alReves = o == orden && !alReves; orden = o; bOrden.pon(o.texto); muestrea(); tablaRedes.setSelection(0); true } }.show()
    private fun menuMas() = PopupMenu(ContextThemeWrapper(this, Piel.hoy.menu), bMas).apply {
        menu.add("Escanear cada 30 s").setCheckable(true).setChecked(auto).setOnMenuItemClickListener { auto = !auto; true }
        menu.add("Mostrar las que se fueron").setCheckable(true).setChecked(idas).setOnMenuItemClickListener { idas = !idas; muestrea(); true }
        menu.add("Más detalle en la lista").setCheckable(true).setChecked(detalle).setOnMenuItemClickListener { detalle = !detalle; prefs().edit().putBoolean("detalle", detalle).apply(); muestrea(); true }
        menu.add("Registro…").setOnMenuItemClickListener { registro(); true }
        menu.add("Tema…").setOnMenuItemClickListener { menuTema(); true }
        menu.add("Guardar lista…").setOnMenuItemClickListener { paraGuardar = tabla(); try { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain").putExtra(Intent.EXTRA_TITLE, "Wifis_" + java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date()) + ".txt"), 2) } catch (_: android.content.ActivityNotFoundException) { dice("Este móvil no tiene selector de archivos") }; true }
        menu.add("Compartir lista").setOnMenuItemClickListener { startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, tabla()), null)); true }
        menu.add("Empezar lista nueva").setOnMenuItemClickListener { radar.borra(); muestrea(); true }
    }.show()
    @Deprecated("Deprecated in Java")
    override fun onActivityResult(c: Int, r: Int, d: Intent?) {
        val u = d?.data; if (c != 2 || r != RESULT_OK || u == null) return
        val t = paraGuardar ?: tabla(); thread { val ok = try { contentResolver.openOutputStream(u, "wt")?.use { it.write(t.toByteArray()) } != null } catch (_: java.io.IOException) { false } catch (_: SecurityException) { false }; h.post { dice(if (ok) "Lista guardada" else "No se pudo guardar") } }
    }
    private fun pide() {
        if (prefs().getBoolean("pedido", false) && !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)) { dice("Permisos, Ubicación, y activa la precisa"); return ajustes(Settings.ACTION_APPLICATION_DETAILS_SETTINGS) }
        prefs().edit().putBoolean("pedido", true).apply(); requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 1)
    }
    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) { if (wifi.conPermiso()) escanea(false) else if (r.any { it == PackageManager.PERMISSION_GRANTED }) dice("Hace falta la ubicación precisa"); h.postDelayed(redes, 300) }
    private fun ajustes(a: String) = try { startActivity(Intent(a).apply { if (a == Settings.ACTION_APPLICATION_DETAILS_SETTINGS) data = Uri.fromParts("package", packageName, null) }) } catch (_: android.content.ActivityNotFoundException) { dice("Ábrelo desde los Ajustes del móvil") }

    // ------------------------------------------------------------------ cuartos
    private fun nuevoCuarto() {
        if (wifi.lee() == null) return dice("Conéctate antes a la Wi‑Fi")
        val e = EditText(ContextThemeWrapper(this, Piel.hoy.dialogo)).apply { hint = "Sala, cocina, patio…"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES; setSingleLine(); filters = arrayOf(android.text.InputFilter.LengthFilter(24)) }
        val d = AlertDialog.Builder(this, Piel.hoy.dialogo).setTitle("¿En qué cuarto estás?").setMessage("Ponte en el centro y quédate quieto 9 segundos.").setView(FrameLayout(this).apply { setPadding(dp(22), 0, dp(22), 0); addView(e) }).setPositiveButton("Medir") { _, _ -> mideCuarto(e.text.toString().trim().ifEmpty { "Cuarto ${cuartos.size + 1}" }) }.setNegativeButton("Cancelar", null).create()
        d.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE); d.show(); e.requestFocus()
    }
    private fun mideCuarto(n: String) {
        var falta = 9; val l = ArrayList<Lectura>()
        val d = AlertDialog.Builder(this, Piel.hoy.dialogo).setTitle(n).setMessage("Midiendo… $falta").setCancelable(false).setNegativeButton("Cancelar") { _, _ -> falta = -1 }.show()
        val paso = object : Runnable { override fun run() {
            if (falta < 0 || isDestroyed) return
            wifi.lee()?.let { l += it }
            if (--falta > 0) { d.setMessage("Midiendo… $falta"); h.postDelayed(this, 1000); return }
            falta = -1; d.dismiss()
            if (l.isEmpty()) return dice("Se perdió la Wi‑Fi al medir")
            cuartos.removeAll { it.nombre.equals(n, true) }; cuartos += Cuarto(n, l.map { it.dbm }.average().roundToInt(), l.map { it.enlace }.average().roundToInt(), l.last().mhz); guarda()
        } }
        h.postDelayed(paso, 1000)
    }
    private fun guarda() { prefs().edit().putString("cuartos", JSONArray(cuartos.map { JSONObject().put("n", it.nombre).put("d", it.dbm).put("e", it.enlace).put("f", it.mhz) }).toString()).apply(); pintaCuartos() }
    private fun pintaCuartos() {
        consejo.pon(Dictamen.cuartos(cuartos)); listaCuartos.removeAllViews(); listaCuartos.ve(cuartos.isNotEmpty())
        for ((i, c) in cuartos.sortedByDescending { it.dbm }.withIndex()) {
            val q = Senal.calor(c.dbm.toFloat())
            listaCuartos.mete(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; minimumHeight = dp(48)
                addView(LinearLayout(context).apply { addView(texto(c.nombre, 17f, TINTA, true), LinearLayout.LayoutParams(0, JUSTO, 1f)); addView(texto(Senal.palabra(c.dbm.toFloat()), 16f, Tono.de(q), true)) })
                addView(LinearLayout(context).apply { background = forma(CLARO, 5); addView(View(context).apply { background = forma(Tono.de(q), 5) }, LinearLayout.LayoutParams(0, dp(10), maxOf(q, .04f))); addView(View(context), LinearLayout.LayoutParams(0, dp(10), 1 - q)) }, LinearLayout.LayoutParams(LLENO, JUSTO).apply { topMargin = dp(6) })
                addView(texto("${c.dbm} dBm, enlace de ${c.enlace} Mb/s en ${Senal.banda(c.mhz)}", 14f, GRIS).apply { setPadding(0, dp(4), 0, 0) })
                setOnClickListener { AlertDialog.Builder(context, Piel.hoy.dialogo).setTitle("¿Borrar «${c.nombre}»?").setPositiveButton("Borrar") { _, _ -> cuartos.remove(c); guarda() }.setNegativeButton("Cancelar", null).show() }
            }, if (i == 0) 0 else 18)
        }
    }

    // ------------------------------------------------------------------ pantalla
    private fun dice(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()
    private fun LinearLayout.mete(v: View, arriba: Int = 0) = addView(v, LinearLayout.LayoutParams(LLENO, JUSTO).apply { topMargin = dp(arriba) })
    private val hueco = android.graphics.Rect(); private val sitio = IntArray(2); private lateinit var grandes: Array<View?>
    /** La tarjeta grande de la pestaña abierta, en coordenadas del fondo. */
    private fun tapada(): android.graphics.Rect? { val v = grandes.getOrNull(hoja) ?: return null; v.getLocationInWindow(sitio); hueco.set(sitio[0], sitio[1], sitio[0] + v.width, sitio[1] + v.height); fondo.getLocationInWindow(sitio); hueco.offset(-sitio[0], -sitio[1]); return hueco }
    private fun hoja() = forma(Piel.hoy.carta, 22).apply { if (Piel.hoy.oscura) setStroke(dp(1), Piel.hoy.linea) }
    private fun titulo(t: String) = texto(if (Piel.hoy.oscura) "> ${t.lowercase()}_" else t, 34f, SOBRE, true).apply { contentDescription = t; maxLines = 1 }
    private fun tarjeta() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(18), dp(20), dp(20)); background = hoja() }
    private fun rueda(vararg v: View) = ScrollView(this).apply { isVerticalScrollBarEnabled = false; isFillViewport = true; addView(LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; for (x in v) mete(x, 12); addView(View(context), LinearLayout.LayoutParams(1, dp(12))) }) }

    private fun construir(): View {
        // Caminar
        red = texto("", 15f, SOBRE); metros = texto("", 17f, SOBRE); va = texto("", 20f, SOBRE, true)
        palabra = texto("", 58f, SOBRE, true).apply { maxLines = 1; includeFontPadding = false; letterSpacing = -.03f; setAutoSizeTextTypeUniformWithConfiguration(30, 58, 2, android.util.TypedValue.COMPLEX_UNIT_SP); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        donde = texto("", 17f, TINTA, true).apply { minLines = 2; gravity = Gravity.CENTER_VERTICAL }
        mapa = Mapa(this, camino).apply { contentDescription = "Mapa de tu recorrido" }
        pito = boton(if (suena) "Pitido: sí" else "Pitido: no", CLARO, TINTA) { suena = !suena; pito.pon(if (suena) "Pitido: sí" else "Pitido: no"); h.post(pitido) }
        val andar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; mete(LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; addView(red.apply { maxLines = 2 }, LinearLayout.LayoutParams(0, JUSTO, 1f)); addView(boton("Tema", if (Piel.hoy.oscura) CLARO else 0x33000000, SOBRE) { menuTema() }.apply { minHeight = dp(48); textSize = 15f }) }, 10); addView(palabra, LinearLayout.LayoutParams(LLENO, dp(68))); mete(metros, 2); mete(va, 6)
            addView(tarjeta().apply { setPadding(dp(16), dp(8), dp(16), dp(16)); addView(mapa, LinearLayout.LayoutParams(LLENO, 0, 1f)); mete(donde, 6)
                mete(LinearLayout(context).apply { addView(boton("Empezar de nuevo", CLARO, TINTA) { deNuevo() }, LinearLayout.LayoutParams(0, JUSTO, 1.4f)); addView(pito, LinearLayout.LayoutParams(0, JUSTO, 1f).apply { marginStart = dp(8) }) }, 10) }, LinearLayout.LayoutParams(LLENO, 0, 1f).apply { topMargin = dp(14); bottomMargin = dp(12) })
        }
        // Redes
        val claro = CLARO
        bEscanea = boton("Escanear", if (Piel.hoy.oscura) CLARO else 0x33000000, SOBRE) { escanea(true) }
        val habia = if (::busca.isInitialized) busca.text.toString() else ""
        busca = EditText(this).apply { setText(habia); typeface = Piel.hoy.letra; hint = "Buscar: wpa3, canal, -texto"; textSize = 15f; setTextColor(TINTA); setHintTextColor(GRIS); setSingleLine(); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS; minHeight = dp(48); background = forma(claro, 14); setPadding(dp(14), 0, dp(14), 0); imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            addTextChangedListener(object : android.text.TextWatcher { override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun afterTextChanged(e: android.text.Editable?) { muestrea() } }) }
        bBanda = boton(nombreBanda(), claro, TINTA) { menuBanda() }; bOrden = boton(orden.texto, claro, TINTA) { menuOrden() }; bMas = boton("Más", claro, TINTA) { menuMas() }
        resumen = texto("Buscando redes…", 15f, GRIS); vacia = texto("Ninguna red coincide.", 16f, TINTA, true).apply { setPadding(0, dp(12), 0, 0); ve(false) }
        filtros = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(14), dp(16), 0); mete(busca); mete(LinearLayout(context).apply { listOf(bBanda, bOrden, bMas).forEachIndexed { i, b -> addView(b.apply { textSize = 15f; setPadding(dp(6), dp(6), dp(6), dp(6)) }, LinearLayout.LayoutParams(0, LLENO, if (i == 1) 1.3f else 1f).apply { if (i > 0) marginStart = dp(8) }) } }, 8) }
        tablaRedes = ListView(this).apply { divider = android.graphics.drawable.ColorDrawable(claro); dividerHeight = dp(1); isVerticalScrollBarEnabled = false; setHeaderDividersEnabled(false)
            addHeaderView(LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(12), dp(20), dp(8)); mete(resumen); mete(vacia) }, null, false); adapter = filas; setOnItemClickListener { _, _, i, _ -> vista.getOrNull(i - 1)?.let { ficha(it) } } }
        porQue = texto("", 16f, GRIS); arregla = boton("Dar permiso", TINTA, CARTA) { if (wifi.conPermiso()) ajustes(Settings.ACTION_LOCATION_SOURCE_SETTINGS) else pide() }
        sinPermiso = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(18), dp(20), dp(20)); mete(porQue); mete(arregla, 14); ve(false) }
        val cerca = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL
            mete(LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; addView(titulo("Redes"), LinearLayout.LayoutParams(0, JUSTO, 1f)); addView(bEscanea) }, 12)
            addView(LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; background = hoja(); clipToOutline = true; mete(filtros); mete(sinPermiso); addView(tablaRedes, LinearLayout.LayoutParams(LLENO, 0, 1f)) }, LinearLayout.LayoutParams(LLENO, 0, 1f).apply { topMargin = dp(12); bottomMargin = dp(12) }) }
        // Revisar
        bRevisa = boton("Revisar mi Wi‑Fi", TINTA, CARTA) { revisa() }; haciendo = texto("", 17f, TINTA, true).apply { ve(false); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        veloz = CheckBox(this).apply { text = "Medir también la velocidad (gasta hasta 120 MB)"; textSize = 15f; setTextColor(TINTA); typeface = Piel.hoy.letra; isChecked = true; minHeight = dp(48); buttonTintList = ColorStateList.valueOf(TINTA) }
        zona = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val revisar = rueda(titulo("Revisar"), tarjeta().apply { mete(texto("Averigua si el fallo está en la señal, en el router o en tu compañía. La velocidad se mide con servidores de Cloudflare.", 15f, GRIS)); mete(veloz, 6); mete(bRevisa, 8); mete(haciendo, 14); mete(zona) })
        // Cuartos
        consejo = texto("", 17f, TINTA, true); listaCuartos = tarjeta()
        val casa = rueda(titulo("Cuartos"), tarjeta().apply { mete(consejo); mete(boton("Medir este cuarto", TINTA, CARTA) { nuevoCuarto() }, 14) }, listaCuartos, texto("Toca un cuarto para borrarlo. Si lo mides otra vez con el mismo nombre, se actualiza.\n\nCreated by @tio.sistemas (TikTok)", 14f, SOBRE))

        grandes = arrayOf(andar.getChildAt(andar.childCount - 1), cerca.getChildAt(1), null, null)
        val marco = FrameLayout(this); for (v in listOf(andar, cerca, revisar, casa)) { hojas += v; marco.addView(v) }
        val barra = LinearLayout(this).apply { background = if (Piel.hoy.oscura) hoja() else forma(0x33000000, 18); setPadding(dp(4), dp(4), dp(4), dp(4)) }
        for ((i, t) in listOf("Caminar", "Redes", "Revisar", "Cuartos").withIndex()) { val b = boton(t, 0, SOBRE) { abre(i) }.apply { setPadding(dp(2), dp(8), dp(2), dp(8)); textSize = 15f; maxLines = 1 }; pestanas += b; barra.addView(b, LinearLayout.LayoutParams(0, JUSTO, 1f)) }
        raiz = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; addView(marco, LinearLayout.LayoutParams(LLENO, 0, 1f)); addView(barra, LinearLayout.LayoutParams(LLENO, JUSTO).apply { bottomMargin = dp(10) })
            setOnApplyWindowInsetsListener { v, i ->
                val m = maxOf(dp(16), (resources.displayMetrics.widthPixels - dp(600)) / 2)
                if (Build.VERSION.SDK_INT >= 30) i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()).let { v.setPadding(it.left + m, it.top, it.right + m, it.bottom) }
                else @Suppress("DEPRECATION") v.setPadding(i.systemWindowInsetLeft + m, i.systemWindowInsetTop, i.systemWindowInsetRight + m, i.systemWindowInsetBottom)
                i
            }
        }
        fondo = FrameLayout(this).apply { setBackgroundColor(Tono.fondo(color)); lluvia = if (Piel.hoy.oscura) Lluvia(context).also { it.tapa = { tapada() }; addView(it, FrameLayout.LayoutParams(LLENO, LLENO)) } else null; addView(raiz, FrameLayout.LayoutParams(LLENO, LLENO)) }
        return fondo
    }
    private fun abre(i: Int) {
        if (hoja == 0 && i != 0 && camino.pasos > 0) fuera = SystemClock.elapsedRealtime()
        if (hoja != 0 && i == 0 && camino.pasos > 0 && SystemClock.elapsedRealtime() - fuera > 5000) deNuevo()
        hoja = i; lluvia?.tinta = if (i == 0) color else TINTA; hojas.forEachIndexed { k, v -> v.ve(k == i) }
        pestanas.forEachIndexed { k, v -> v.background = RippleDrawable(ColorStateList.valueOf(0x33808080), forma(if (k != i) 0 else if (Piel.hoy.oscura) TINTA else BLANCO, 14), forma(BLANCO, 14)); v.setTextColor(if (k != i) SOBRE else if (Piel.hoy.oscura) CARTA else TINTA); v.isSelected = k == i }
        if (i == 0) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else if (!midiendo) window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (i == 1) h.post(redes) else getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(raiz.windowToken, 0)
    }
}
