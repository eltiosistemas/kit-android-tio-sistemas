// La pantalla: barra de estado estilo bettercap, panel de escaneo estilo nmap y cinco pestañas.
package com.tiosistemas.escanearred

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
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
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.nio.ByteBuffer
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

class MainActivity : Activity() {
    private val h = Handler(Looper.getMainLooper())
    private lateinit var barra: TextView; private lateinit var estado: TextView; private lateinit var avance: View; private lateinit var aviso: LinearLayout; private lateinit var avisoTxt: TextView
    private lateinit var objetivo: EditText; private lateinit var puertosE: EditText; private lateinit var bVa: TextView; private lateinit var bTipo: TextView; private lateinit var bVel: TextView; private lateinit var bPn: CheckBox; private lateinit var bRecon: TextView; private lateinit var orden: TextView
    private lateinit var lista: ListView; private lateinit var mapa: Mapa; private lateinit var hoja5: ScrollView; private lateinit var informeT: TextView; private lateinit var vacio: TextView; private lateinit var bVista: TextView
    private val pestanas = ArrayList<TextView>(); private val filas = Filas()
    private var hoja = 0; private var enMapa = false; private var soloDe: Host? = null; private var tipo = Tipo.DESCUBRE; private var vel = Velocidad.T4; private var pintada = -1; private var redAntes = ""; private var puesto = ""; private var tRed = 0L; private var mirando = false; private var guardar = ""

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false) else @Suppress("DEPRECATION") run { window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION }
        val p = prefs(); Piel.hoy = Piel.entries.firstOrNull { it.name == p.getString("tema", "") } ?: Piel.MATRIX
        tipo = Tipo.entries.firstOrNull { it.name == p.getString("tipo", "") } ?: Tipo.DESCUBRE; vel = Velocidad.entries.firstOrNull { it.name == p.getString("vel", "") } ?: Velocidad.T4
        Central.carga(this); viste()
    }
    private fun prefs() = getSharedPreferences("escanear", MODE_PRIVATE)
    override fun onStart() { super.onStart(); h.removeCallbacks(corta); tRed = 0; h.post(tic) }
    override fun onStop() { super.onStop(); h.removeCallbacks(tic); Central.recon(false, null); Central.guarda(this); h.postDelayed(corta, 5000) }
    // Con la app fuera Android corta la red y todo parecería «filtrado»: mejor parar que dar datos falsos
    private val corta = Runnable { if (Central.escaneando) { Central.di("scan.stop", "Saliste de la app: paro para no dar resultados falsos"); Central.detiene() } }
    private val tic = object : Runnable { override fun run() { mira(); h.postDelayed(this, 250) } }

    // ------------------------------------------------------------------ construir
    private fun viste() {
        val ob = if (::objetivo.isInitialized) objetivo.text.toString() else ""; val pu = if (::puertosE.isInitialized) puertosE.text.toString() else ""; val pn = ::bPn.isInitialized && bPn.isChecked
        pestanas.clear(); setContentView(construir()); objetivo.setText(ob); puertosE.setText(pu); bPn.isChecked = pn; pintada = -1; abre(hoja); ponOrden(); mira()
    }
    private fun campo(pista: String, tam: Float) = EditText(this).apply { hint = pista; textSize = tam; typeface = Piel.hoy.letra; setTextColor(Piel.hoy.tinta); setHintTextColor(Piel.hoy.gris); setSingleLine(); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_VARIATION_URI
        minHeight = dp(48); setPadding(dp(10), 0, dp(10), 0); background = forma(Piel.hoy.claro, Piel.hoy.linea); imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        addTextChangedListener(object : TextWatcher { override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun afterTextChanged(s: Editable?) { ponOrden() } }) }
    private fun fila(vararg v: Pair<View, Float>) = LinearLayout(this).apply { v.forEachIndexed { i, (x, peso) -> addView(x, LinearLayout.LayoutParams(if (peso > 0) 0 else JUSTO, LLENO, peso).apply { if (i > 0) leftMargin = dp(6) }) } }

    private fun construir(): View {
        val q = Piel.hoy; val raiz = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun LinearLayout.mete(v: View, arriba: Int = 6, alto: Int = JUSTO, peso: Float = 0f) = addView(v, LinearLayout.LayoutParams(LLENO, alto, peso).apply { topMargin = dp(arriba) })
        barra = texto("", 13f).apply { setPadding(dp(2), 0, dp(6), 0) }; estado = texto("", 12f, q.gris).apply { setSingleLine(); ellipsize = TextUtils.TruncateAt.END; setPadding(dp(2), 0, 0, 0) }
        val bMenu = boton("Más", q.claro, q.tinta) { menu() }
        raiz.mete(LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; addView(barra, LinearLayout.LayoutParams(0, JUSTO, 1f)); addView(bMenu) }, 2); raiz.mete(estado, 2)
        avance = object : View(this) { private val p = android.graphics.Paint(); override fun onDraw(k: Canvas) { k.drawColor(q.claro); val t = Central.total; if (Central.escaneando && t > 0) { p.color = color("verde"); k.drawRect(0f, 0f, width * minOf(1f, Central.hecho.toFloat() / t), height.toFloat(), p) } } }
        raiz.mete(avance, 4, dp(3))
        avisoTxt = texto("", 13f, color("amarillo")); aviso = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = forma(q.claro, color("amarillo")); setPadding(dp(10), dp(8), dp(10), dp(8)); addView(avisoTxt); addView(boton("Abrir ajustes de VPN", q.claro, q.tinta) { try { startActivity(Intent(Settings.ACTION_VPN_SETTINGS)) } catch (_: ActivityNotFoundException) { dice("Abre Ajustes > Red e internet > VPN") } }, LinearLayout.LayoutParams(LLENO, JUSTO).apply { topMargin = dp(6) }); visibility = View.GONE }
        raiz.mete(aviso)
        objetivo = campo("Objetivo: tu red", 14f).apply { contentDescription = "Objetivo: IP, rango, red o nombre" }; bVa = boton("Escanear", q.tinta, if (q.oscura) 0xFF000000.toInt() else -1) { if (Central.escaneando) Central.detiene() else lanza(objetivo.text.toString(), tipo, puertosE.text.toString()) }
        raiz.mete(fila(objetivo to 1f, bVa to 0f))
        bTipo = boton("", q.claro, q.tinta) { eligeTipo() }.apply { setSingleLine(); ellipsize = TextUtils.TruncateAt.END }; bVel = boton("", q.claro, q.tinta) { eligeVel() }; bRecon = boton("Recon", q.claro, q.tinta) { alternaRecon() }
        raiz.mete(fila(bTipo to 1f, bVel to 0f, bRecon to 0f))
        puertosE = campo("Puertos: auto (22,80 · 1-1024 · top · all)", 13f).apply { contentDescription = "Puertos" }; bPn = CheckBox(this).apply { text = "Sin ping"; textSize = 13f; typeface = q.letra; setTextColor(q.tinta); buttonTintList = ColorStateList.valueOf(q.tinta); minHeight = dp(48); setOnCheckedChangeListener { _, _ -> ponOrden() } }
        raiz.mete(fila(puertosE to 1f, bPn to 0f))
        orden = texto("", 12f, q.gris).apply { setSingleLine(); ellipsize = TextUtils.TruncateAt.END }; bVista = texto("", 13f, q.tinta, true).apply { gravity = Gravity.CENTER; minHeight = dp(40); minWidth = dp(64); setPadding(dp(8), 0, dp(8), 0); setOnClickListener { vistaTocada() } }
        raiz.mete(LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; addView(orden, LinearLayout.LayoutParams(0, JUSTO, 1f)); addView(bVista) }, 2)
        lista = ListView(this).apply { adapter = filas; divider = null; dividerHeight = dp(5); selector = RippleDrawable(ColorStateList.valueOf(0x33808080), null, forma(-1)); setOnItemClickListener { _, _, i, _ -> filas.l.getOrNull(i)?.let { tocada(it) } } }
        mapa = Mapa(this) { ficha(it) }; informeT = texto("", 12f).apply { setTextIsSelectable(true); setHorizontallyScrolling(true); setPadding(dp(8), dp(8), dp(8), dp(8)) }
        hoja5 = ScrollView(this).apply { background = forma(q.carta and 0xFFFFFF or 0xCC000000.toInt(), q.linea); addView(android.widget.HorizontalScrollView(this@MainActivity).apply { addView(informeT) }) }
        vacio = texto("", 15f, q.gris).apply { gravity = Gravity.CENTER; setPadding(dp(24), 0, dp(24), 0) }
        raiz.mete(FrameLayout(this).apply { for (v in listOf(vacio, lista, mapa, hoja5)) addView(v, FrameLayout.LayoutParams(LLENO, LLENO)) }, 2, 0, 1f)
        raiz.mete(LinearLayout(this).apply { listOf("Hosts", "Puertos", "Ticker", "nmap", "Vistos").forEachIndexed { i, t -> val b = texto(t, 12.5f, q.gris, true).apply { gravity = Gravity.CENTER; setSingleLine(); minHeight = dp(48); setOnClickListener { if (i == 1) soloDe = null; abre(i) } }; pestanas += b; addView(b, LinearLayout.LayoutParams(0, JUSTO, 1f)) } }, 4)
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

    // ------------------------------------------------------------------ refresco
    private fun mira() {
        val t = android.os.SystemClock.elapsedRealtime()
        if (t - tRed > 2000 && !mirando) { tRed = t; mirando = true; thread { val r = Red.actual(applicationContext); val tapada = r?.tapada() ?: false; h.post { mirando = false; hayRed(r, tapada) } } }
        val r = Central.red; val l = Central.hosts.values; val q = Piel.hoy
        barra.text = SpannableStringBuilder().mas(r?.cidr ?: "sin red", q.tinta, true).mas(" > ", q.gris).mas(r?.let { ip4(it.ip) } ?: "—", color("cian")).mas(" »\n", color("verde"), true).mas("${l.count { it.vivo && !it.perdido }} hosts", color("verde")).mas("  ${l.sumOf { it.abiertos.size }} puertos", color("amarillo"))
            .mas("  ${Central.sondas.get().let { if (it >= 10000) fmt("%.1fk", it / 1000.0) else "$it" }} sondas", color("cian")).mas("  ${fmt("%02d:%02d", Central.tiempo / 60000, Central.tiempo / 1000 % 60)}", q.gris).also { if (Central.recon) it.mas("  +${Central.nuevos} -${Central.idos}", color("morado")) }
        estado.text = if (Central.escaneando && Central.total > 0) "${Central.fase}  ${minOf(100, Central.hecho * 100 / Central.total)} %" else if (!Central.escaneando && Central.recon) "Recon: vigilando la red" else Central.fase
        avance.invalidate(); if (Central.escaneando) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else if (!Central.recon) window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        (if (Central.escaneando) "Parar" else "Escanear").let { if (bVa.text.toString() != it) bVa.text = it }
        (if (Central.recon) "Recon ON" else "Recon").let { if (bRecon.text.toString() != it) { bRecon.text = it; bRecon.setTextColor(if (Central.recon) color("morado") else q.tinta) } }
        if (pintada != Central.version || hoja == 4 && t % 5000 < 250) { pintada = Central.version; pinta() }
    }
    private fun hayRed(r: Red?, tapada: Boolean) {
        if (isDestroyed) return
        Central.red = r
        avisoTxt.text = "Hay una VPN encendida (CentroRed u otra) y Android no deja escanear por debajo. Apágala y vuelve."; aviso.ve(tapada)
        val c = r?.cidr.orEmpty()
        if (c != redAntes) { if (r != null) { if (objetivo.text.isBlank() || objetivo.text.toString() == puesto) objetivo.setText(r.barrible); puesto = r.barrible; Central.recon(false, null); Central.di("net", "${r.medio}: $c, este móvil ${ip4(r.ip)}${if (r.router != 0) ", router ${ip4(r.router)}" else ""}") }; redAntes = c }
    }
    private fun ponOrden() { if (!::orden.isInitialized) return; bTipo.text = tipo.titulo; bVel.text = vel.name; orden.text = comando(tipo, vel, puertosE.text.toString(), bPn.isChecked, objetivo.text.toString()) }
    private fun abre(i: Int) { hoja = i; pestanas.forEachIndexed { j, b -> b.setTextColor(if (i == j) Piel.hoy.tinta else Piel.hoy.gris); b.background = if (i == j) forma(Piel.hoy.claro, Piel.hoy.linea) else null; b.isSelected = i == j }; pinta(); if (i == 2) lista.setSelection(0) }

    private class Fila(val texto: CharSequence, val dato: Any?, val chica: Boolean = false)
    private fun pinta() {
        val q = Piel.hoy; val hs = Central.hosts.values.filter { it.vivo || it.visto == 0L && it.nombre.isNotEmpty() }
        val l: List<Fila> = when (hoja) {
            0 -> if (enMapa) emptyList() else hs.map { x -> Fila(SpannableStringBuilder().mas(if (x.perdido) "○ " else "● ", tono(x)).mas(x.texto, tono(x), true).mas("  ${x.nombre}\n", q.tinta).mas(listOf(sistema(x), x.modelo, if (x.mac.isNotEmpty()) "${x.mac} ${x.marca}".trim() else "", if (x.ms >= 0) "${x.ms} ms" else "", x.metodos.joinToString("+")).filter { it.isNotEmpty() }.joinToString(" · "), q.gris)
                .also { s -> if (x.abiertos.isNotEmpty()) s.mas("\n" + x.abiertos.joinToString("  ") { "${it.num}${if (it.udp) "u" else ""}/${it.servicio.ifEmpty { "?" }}" }, color("amarillo")) }, x) }
            1 -> hs.filter { soloDe == null || it.ip == soloDe!!.ip }.flatMap { x -> x.puertos.values.map { p -> Fila(SpannableStringBuilder().mas("${p.num}/${if (p.udp) "udp" else "tcp"}", color("amarillo"), true).mas("  ${p.servicio}", q.tinta, true).mas("   ${x.texto} ${x.nombre}", q.gris).also { s -> if (p.version.isNotEmpty()) s.mas("\n${p.version}", color("cian")); riesgo(p).let { if (it.isNotEmpty()) s.mas("\n! $it", color("rojo")) } }, x to p) } }
            2 -> Central.ticker().asReversed().map { Fila(SpannableStringBuilder().mas("${it.hora} ", q.gris).mas("[${it.tag}] ", tonoTag(it.tag), true).mas(it.texto, q.tinta), it, true) }
            4 -> synchronized(Central.vistos) { Central.vistos.values.sortedByDescending { it.ultima }.map { v -> val en = System.currentTimeMillis() - v.ultima < 120_000; Fila(SpannableStringBuilder().mas(if (en) "● " else "○ ", if (en) color("verde") else q.gris).mas(v.ip, q.tinta, true).mas("  ${v.nombre}\n", q.tinta).mas(listOf(if (en) "en línea" else hace(v.ultima), "1ª vez ${cuando(v.primera, "dd/MM HH:mm")}", "visto ${v.veces} ${if (v.veces == 1) "vez" else "veces"}", "${v.mac} ${v.marca}".trim()).filter { it.isNotEmpty() }.joinToString(" · "), q.gris), v) } }
            else -> emptyList()
        }
        val verMapa = hoja == 0 && enMapa; lista.ve(hoja != 3 && !verMapa); mapa.ve(verMapa); hoja5.ve(hoja == 3)
        if (verMapa) mapa.hosts = hs
        if (hoja == 3) informe(Central.ultimo, Central.hosts.values, Central.tiempo).let { if (informeT.text.toString() != it) informeT.text = it }
        filas.l = l; filas.notifyDataSetChanged()
        val nada = if (hoja == 3 || (if (verMapa) hs.isNotEmpty() else l.isNotEmpty())) "" else when (hoja) { 0 -> if (Central.escaneando) "Buscando…" else "Pulsa Escanear para ver quién hay en tu red"; 1 -> "Aquí salen los puertos abiertos. Elige «Rápido», «TCP Connect» o «Intenso» y pulsa Escanear"; 2 -> "Aquí sale en vivo todo lo que pasa"; else -> "Aquí queda el historial de equipos que se han visto en tus redes" }
        vacio.ve(nada.isNotEmpty()); vacio.text = nada
        bVista.text = when (hoja) { 0 -> if (enMapa) "Lista" else "Mapa"; 1 -> if (soloDe != null) "Ver todos" else ""; 3 -> "Exportar"; else -> "" }; bVista.ve(bVista.text.isNotEmpty())
    }
    private fun vistaTocada() { when (hoja) { 0 -> enMapa = !enMapa; 1 -> soloDe = null; 3 -> exporta() }; pinta() }
    private inner class Filas : BaseAdapter() {
        var l = listOf<Fila>()
        override fun getCount() = l.size
        override fun getItem(i: Int) = l[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getViewTypeCount() = 2
        override fun getItemViewType(i: Int) = if (l[i].chica) 1 else 0
        override fun getView(i: Int, v: View?, g: ViewGroup): View = ((v as? TextView) ?: texto("", if (l[i].chica) 12f else 13.5f).apply { val c = l[i].chica; setPadding(dp(10), dp(if (c) 3 else 9), dp(10), dp(if (c) 3 else 9)); if (!c) minHeight = dp(48); background = forma(Piel.hoy.carta and 0xFFFFFF or (if (Piel.hoy.oscura) 0xC4000000 else 0xFF000000).toInt(), if (c) 0 else Piel.hoy.linea) }).also { it.text = l[i].texto }
    }

    // ------------------------------------------------------------------ acciones
    private fun dice(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()
    private fun dialogo() = AlertDialog.Builder(this, Piel.hoy.dialogo)
    private fun copia(t: String) { getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("EscanearRed", t)); if (Build.VERSION.SDK_INT < 33) dice("Copiado") }
    private fun eligeTipo() { dialogo().setTitle("Tipo de escaneo").setItems(Tipo.entries.map { SpannableStringBuilder().mas("${it.titulo}  ${it.flag}\n", Piel.hoy.tinta, true).mas(it.explica, Piel.hoy.gris) }.toTypedArray<CharSequence>()) { _, i -> tipo = Tipo.entries[i]; prefs().edit().putString("tipo", tipo.name).apply(); ponOrden() }.setNegativeButton("Cerrar", null).show() }
    private fun eligeVel() { dialogo().setTitle("Velocidad").setSingleChoiceItems(Velocidad.entries.map { it.titulo }.toTypedArray(), vel.ordinal) { d, i -> vel = Velocidad.entries[i]; prefs().edit().putString("vel", vel.name).apply(); ponOrden(); d.dismiss() }.setNegativeButton("Cerrar", null).show() }
    private fun alternaRecon() { val r = Central.red; if (Central.recon) Central.recon(false, null) else if (r == null) dice("Conéctate a una Wi‑Fi") else if (aviso.visibility == View.VISIBLE) dice("Apaga antes la VPN") else { Central.recon(true, r); window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); if (hoja != 2) abre(2) } }

    private fun lanza(t: String, tp: Tipo, pu: String) {
        val r = Central.red ?: return dice("Conéctate a una Wi‑Fi")
        if (aviso.visibility == View.VISIBLE) return dice("Apaga antes la VPN")
        if (Central.escaneando) return dice("Ya hay un escaneo en marcha")
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(objetivo.windowToken, 0); objetivo.clearFocus(); puertosE.clearFocus()
        val v = vel; val pn = bPn.isChecked
        thread {
            val p = try { val ips = objetivos(t.ifBlank { r.barrible }) { n -> try { (r.net?.getAllByName(n) ?: InetAddress.getAllByName(n)).firstOrNull { it is Inet4Address }?.address?.let { ByteBuffer.wrap(it).int } } catch (_: IOException) { null } }
                val ps = puertosDe(tp, if (tp.soloHosts) "" else pu)
                require(ips.size.toLong() * ps.size <= 3_000_000) { "Son demasiadas pruebas (${ips.size} equipos × ${ps.size} puertos). Elige menos equipos o menos puertos" }
                Pedido(t.ifBlank { r.barrible }, ips, tp, v, if (tp.soloHosts) "" else pu, ps, pn) } catch (e: IllegalArgumentException) { h.post { dice(e.message ?: "No entiendo el objetivo") }; return@thread }
            h.post {
                if (isDestroyed) return@post
                val va = { Central.escanea(this, r, p); if (hoja > 1 && hoja != 2) abre(0) }
                val fuera = p.ips.filter { !privada(it) }
                if (fuera.isEmpty()) va() else dialogo().setTitle("Eso está fuera de tu red").setMessage("${ip4(fuera[0])}${if (fuera.size > 1) " y ${fuera.size - 1} más" else ""} es una dirección de internet. Escanea solo equipos tuyos o con permiso de su dueño.").setPositiveButton("Tengo permiso") { _, _ -> va() }.setNegativeButton("Cancelar", null).show()
            }
        }
    }
    private fun tocada(f: Fila) { when (val d = f.dato) {
        is Host -> ficha(d)
        is Pair<*, *> -> { val x = d.first as Host; val p = d.second as Puerto; dialogo().setTitle("${x.texto}:${p.num}").setMessage(listOf("${p.servicio} (${p.estado.texto})", p.version, riesgo(p)).filter { it.isNotEmpty() }.joinToString("\n\n")).setNegativeButton("Cerrar", null).setNeutralButton("Copiar") { _, _ -> copia("${x.texto}:${p.num} ${p.servicio} ${p.version}") }.also { if (web(p)) it.setPositiveButton("Abrir en el navegador") { _, _ -> navega(x, p) } }.show() }
        is Linea -> copia("${d.hora} [${d.tag}] ${d.texto}")
        is Visto -> dialogo().setTitle("${d.ip} ${d.nombre}").setItems(arrayOf("Escaneo intenso", "Copiar IP", "Olvidar este equipo")) { _, i -> when (i) { 0 -> lanza(d.ip, Tipo.INTENSO, ""); 1 -> copia(d.ip); else -> { synchronized(Central.vistos) { Central.vistos.remove(d.clave) }; Central.guarda(this); pinta() } } }.setNegativeButton("Cerrar", null).show()
    } }
    private fun web(p: Puerto) = !p.udp && (p.servicio.startsWith("http") || p.num in CON_HTTP || p.num == 443)
    private fun navega(x: Host, p: Puerto) { try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("${if (p.servicio == "https" || p.num in CON_TLS) "https" else "http"}://${x.texto}:${p.num}/"))) } catch (_: ActivityNotFoundException) { dice("No hay navegador") } }
    private fun ficha(x: Host) {
        val a = ArrayList<Pair<String, () -> Unit>>()
        a += "Escaneo intenso (-A)" to { lanza(x.texto, Tipo.INTENSO, "") }; a += "Todos los puertos (-p-)" to { lanza(x.texto, Tipo.TODOS, "") }; a += "Puertos UDP (-sU)" to { lanza(x.texto, Tipo.UDP, "") }
        if (x.puertos.isNotEmpty()) a += "Ver sus ${x.abiertos.size} puertos" to { soloDe = x; abre(1) }
        x.abiertos.firstOrNull { web(it) }?.let { p -> a += "Abrir en el navegador (${p.num})" to { navega(x, p) } }
        a += "Ping" to { Central.ping(x.texto); abre(2) }; a += "Ruta (traceroute)" to { Central.ruta(x.texto); abre(2) }
        a += "Copiar informe" to { copia(informe(null, listOf(x), 0).substringAfter("\n\n").trim()) }
        val info = listOf(sistema(x).let { if (it.isEmpty()) "" else it + if (x.ttl > 0) " (TTL ${x.ttl})" else "" }, x.modelo, if (x.mac.isNotEmpty()) "${x.mac} ${x.marca}" else "", x.servicios.joinToString(", "), if (x.ms >= 0) "Responde en ${x.ms} ms" else "", "Detectado por ${x.metodos.joinToString(", ")}").filter { it.isNotEmpty() }.joinToString("\n")
        val v = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0); addView(texto(info, 13f, Piel.hoy.gris).apply { setTextIsSelectable(true) }) }
        val d = dialogo().setTitle("${x.texto}  ${x.nombre}").setView(ScrollView(this).apply { addView(v) }).setNegativeButton("Cerrar", null).create()
        for ((t, al) in a) v.addView(boton(t, Piel.hoy.claro, Piel.hoy.tinta) { d.dismiss(); al() }, LinearLayout.LayoutParams(LLENO, JUSTO).apply { topMargin = dp(6) })
        d.show()
    }
    private fun menu() {
        dialogo().setTitle("EscanearRed $VERSION").setItems(arrayOf("Tema", "Exportar informe", "Limpiar pantalla", "Borrar historial de vistos", "Qué puede y qué no en Android")) { _, i -> when (i) {
            0 -> dialogo().setTitle("Tema").setSingleChoiceItems(Piel.entries.map { it.titulo }.toTypedArray(), Piel.hoy.ordinal) { d, j -> d.dismiss(); Piel.hoy = Piel.entries[j]; prefs().edit().putString("tema", Piel.hoy.name).apply(); viste() }.setNegativeButton("Cerrar", null).show()
            1 -> exporta()
            2 -> if (Central.escaneando) dice("Para antes el escaneo") else { soloDe = null; Central.limpia() }
            3 -> dialogo().setMessage("¿Borrar el historial de equipos vistos?").setPositiveButton("Borrar") { _, _ -> synchronized(Central.vistos) { Central.vistos.clear() }; Central.guarda(this); pinta() }.setNegativeButton("Cancelar", null).show()
            else -> dialogo().setTitle("Hasta dónde llega").setMessage(LIMITES).setPositiveButton("Entendido", null).show()
        } }.setNegativeButton("Cerrar", null).show()
    }
    private fun exporta() {
        val t = informe(Central.ultimo, Central.hosts.values, Central.tiempo)
        dialogo().setTitle("Exportar informe").setItems(arrayOf("Compartir", "Guardar en un archivo", "Copiar")) { _, i -> when (i) {
            0 -> startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, t.take(100_000)), null))
            1 -> { guardar = t; try { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain").putExtra(Intent.EXTRA_TITLE, "escaneo-${cuando(System.currentTimeMillis(), "yyyyMMdd-HHmm")}.txt"), 1) } catch (_: ActivityNotFoundException) { dice("No hay gestor de archivos") } }
            else -> copia(t) } }.setNegativeButton("Cerrar", null).show()
    }
    @Deprecated("La forma nueva exige una librería que aquí no se usa")
    override fun onActivityResult(q: Int, r: Int, d: Intent?) { @Suppress("DEPRECATION") super.onActivityResult(q, r, d); val u = d?.data; if (q == 1 && r == RESULT_OK && u != null) try { contentResolver.openOutputStream(u, "wt")?.use { it.write(guardar.toByteArray()) }; dice("Guardado") } catch (_: IOException) { dice("No se pudo guardar") } }

    private companion object { const val LIMITES = """SÍ puede, sin root:
• Ping a toda la red y tiempo de respuesta
• ARP indirecto: hace que Android pregunte por cada IP y deduce quién existe
• Puertos TCP (conexión completa) y UDP
• Versiones, certificados, nombres y sistema estimado
• Avisar en vivo de quién entra y quién se va, con la app abierta

NO puede (Android lo prohíbe a todas las apps sin root):
• Escaneo sigiloso SYN (-sS) ni paquetes a medida
• Leer la tabla ARP: por eso casi nunca sale la MAC. Solo aparece si el propio equipo la cuenta (Windows, AirPlay…)
• Ver el tráfico de los demás, como hace bettercap
• Escanear por debajo de una VPN: hay que apagarla

El sistema es una estimación. Escanea solo tu red o equipos con permiso de su dueño.

$CREDITO""" }
}
