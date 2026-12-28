// Pantalla principal: resumen y las siete pestañas de CentroRed
package com.tiosistemas.centrored

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.AbsListView
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

private const val RESUMEN = 0
private const val ALERTAS = 1
private const val FIREWALL = 2
private const val PARES = 3
private const val EQUIPOS = 4
private const val PUERTOS = 5
private const val APPS = 6
private const val CONEX = 7

private class Sitio(val n: String)

private const val PIDE_AVISOS = 1
private const val PIDE_VPN = 2
private const val PIDE_ARCHIVO = 3

class MainActivity : Activity() {
    private lateinit var cen: Central
    private val h = Handler(Looper.getMainLooper())
    private val fondo = Executors.newSingleThreadExecutor()
    private var tab = RESUMEN
    private lateinit var pestanas: List<TextView>
    private lateinit var tira: HorizontalScrollView
    private lateinit var panelResumen: View
    private lateinit var panelLista: View
    private lateinit var botones: LinearLayout
    private lateinit var buscar: EditText
    private lateinit var info: TextView
    private lateinit var lista: ListView
    private val adaptador by lazy { Adaptador(this) }
    private val textos = Array(8) { "" }
    private val orden = IntArray(8)
    private var filas: List<Fila> = emptyList()
    private var moviendo = false
    private var teniaCaptura = false
    private var apps: List<AppVista>? = null
    private var leyendoApps = false
    private var conSistema = false
    private var preguntando = false

    private val hBaja = DoubleArray(HIST_N); private val hSube = DoubleArray(HIST_N)
    private var antes: LongArray? = null; private var tAntes = 0L; private var conCaptura = false
    private var baja = 0.0; private var sube = 0.0
    private lateinit var tRed: TextView; private lateinit var tRed2: TextView
    private lateinit var cAlertas: Tarjeta; private lateinit var tAlertas: TextView; private lateinit var tAlertas2: TextView
    private lateinit var tEquipos: TextView; private lateinit var tEquipos2: TextView
    private lateinit var tTraf: TextView; private lateinit var tTraf2: TextView; private lateinit var graf: Grafica
    private lateinit var tPares: TextView; private lateinit var bPares: List<Pair<TextView, Barra>>
    private lateinit var bVigilar: TextView; private lateinit var bCaptura: TextView; private lateinit var bTrampas: TextView; private lateinit var bAvisos: TextView
    private lateinit var bPanico: TextView; private lateinit var bPing: TextView; private var alAceptarVpn: () -> Unit = {}

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        cen = Vigia.central(this)
        window.statusBarColor = 0; window.navigationBarColor = 0
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        setContentView(construir())
        cambiar(if (intent.getBooleanExtra("alertas", false)) ALERTAS else s?.getInt("tab") ?: RESUMEN)
        if (Ajustes.vigilar(this)) Vigia.poner(this)
    }
    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putInt("tab", tab) }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); if (i.getBooleanExtra("alertas", false)) cambiar(ALERTAS) }
    override fun onResume() { super.onResume(); Vigia.visible = true; antes = null; apps = null; h.post(tic); if (!preguntando) permisos() }
    override fun onPause() { super.onPause(); Vigia.visible = false; h.removeCallbacks(tic) }
    override fun onDestroy() { super.onDestroy(); fondo.shutdown() }

    private val tic = object : Runnable {
        override fun run() {
            medir()
            if (tab == RESUMEN) pintarResumen() else if (!moviendo) refrescar()
            if (teniaCaptura != Vigia.capturando) { teniaCaptura = Vigia.capturando; if (tab != RESUMEN) ponerBotones() }
            pintarPestanas()
            h.postDelayed(this, 1000)
        }
    }

    // ----------------------------------------------------------------- permisos, uno detrás de otro al empezar
    private fun permisos() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED && Ajustes.unaVez(this, "avisos")) {
            preguntando = true
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), PIDE_AVISOS)
        } else if (!Ajustes.captura(this) && Ajustes.unaVez(this, "captura")) preguntarCaptura()
        else if (!tieneAccesoUso(this) && Ajustes.unaVez(this, "uso")) pedirUso()
    }
    override fun onRequestPermissionsResult(codigo: Int, p: Array<out String>, r: IntArray) { preguntando = false; if (Ajustes.vigilar(this)) Vigia.poner(this); permisos() }

    private fun pregunta(titulo: String, t: String, si: String, no: String = "Ahora no", alNo: () -> Unit = {}, alSi: () -> Unit) {
        preguntando = true
        AlertDialog.Builder(this).setTitle(titulo).setMessage(t)
            .setPositiveButton(si) { _, _ -> preguntando = false; alSi() }.setNegativeButton(no) { _, _ -> preguntando = false; alNo() }
            .setOnCancelListener { preguntando = false }.show()
    }

    private fun preguntarCaptura() = pregunta("Captura de tráfico",
        "Para saber QUIÉN habla con tu teléfono, cuánto y con qué app, CentroRed necesita ver pasar las conexiones. Android solo lo permite con una «VPN»: aquí es local, no hay ningún servidor y nada sale del teléfono.\n\n" +
            "Verás el nombre del sitio y los bytes, no el contenido (va cifrado). Mientras esté puesta no puedes usar otra VPN a la vez.",
        "Activar", alNo = { permisos() }) { activarCaptura() }

    // ----------------------------------------------------------------- pánico
    private fun tocarPanico() {
        if (Ajustes.panico(this)) pregunta("Quitar el pánico", "Todas las apps vuelven a tener internet.", "Volver a conectar", "Seguir sin internet") { Vigia.panico(this, false); pintarBotones() }
        else conVpn { ponerPanico() }
    }
    private fun ponerPanico() {
        Vigia.panico(this, true); pintarBotones()
        bPanico.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        h.postDelayed({ if (Vigia.problema.isNotEmpty() && !isFinishing) otraVpn() }, 2500)
        if (Ajustes.unaVez(this, "panico")) pregunta("Internet cortado",
            "Ninguna app puede enviar ni recibir nada, por Wi-Fi ni por datos, ni siquiera lo que ya estaba conectado. Sigue así aunque cierres CentroRed.\n\n" +
                "No corta las llamadas ni los SMS, ni impide que otro equipo de tu Wi-Fi se conecte a un puerto que tengas abierto. Para apagar la radio del todo, usa el modo avión.\n\n" +
                "También puedes poner el botón «Pánico» en los ajustes rápidos: baja la cortina del todo y toca el lápiz.", "Entendido", "Modo avión", alNo = { abrir(Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS)) }) {}
    }

    private fun activarCaptura() = conVpn { ponerCaptura() }
    private fun conVpn(f: () -> Unit) {
        if (Vigia.capturando) { f(); return }
        alAceptarVpn = f
        val i = try { VpnService.prepare(this) } catch (_: Exception) { null }
        if (i == null) { f(); return }
        preguntando = true
        try { @Suppress("DEPRECATION") startActivityForResult(i, PIDE_VPN) } catch (_: ActivityNotFoundException) { preguntando = false; avisar("Este Android no permite VPN") }
    }
    private fun ponerCaptura() {
        Ajustes.poner(this, "vigilar", true); Ajustes.poner(this, "captura", true)
        Vigia.poner(this)
        h.postDelayed({ if (Vigia.problema.isNotEmpty() && !isFinishing) otraVpn() }, 2500)
    }
    private fun otraVpn() = pregunta("No se pudo iniciar la captura",
        "Android solo deja una VPN a la vez, y no cede el sitio si otra está puesta como «siempre activa».\n\nEn Ajustes de VPN, toca el engranaje de la otra VPN y apaga «VPN siempre activa». Después vuelve y activa la captura.",
        "Ajustes de VPN", "Cerrar") { abrir(Intent(Settings.ACTION_VPN_SETTINGS)) }

    private fun pedirUso() = pregunta("Datos por app", "Para ver cuántos datos gasta hoy cada app, activa CentroRed en «Acceso a datos de uso».", "Ir a Ajustes") {
        if (!abrir(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:$packageName")))) abrir(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(codigo: Int, r: Int, d: Intent?) {
        preguntando = false
        if (codigo == PIDE_VPN) { if (r == RESULT_OK) alAceptarVpn() else otraVpnOCancelada() }
        else if (codigo == PIDE_ARCHIVO && r == RESULT_OK) d?.data?.let(::guardar)
    }
    private fun otraVpnOCancelada() = avisar("La captura no se activó. Si no viste la pregunta, otra VPN está «siempre activa».")

    // ----------------------------------------------------------------- construcción
    private fun construir(): View {
        val raiz = FrameLayout(this).apply { setBackgroundColor(K_BG) }
        raiz.addView(ImageView(this).apply {
            setImageResource(R.drawable.fondo); scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0.55f
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, FrameLayout.LayoutParams(LLENO, LLENO))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        raiz.addView(col, FrameLayout.LayoutParams(LLENO, LLENO))
        col.setOnApplyWindowInsetsListener { v, i -> margenes(v, i); i }

        val cab = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(8), dp(4), dp(4)) }
        cab.addView(texto("CentroRed", 20f, K_ACCENT, true), LinearLayout.LayoutParams(0, JUSTO, 1f))
        cab.addView(boton("Informe") { pedirArchivo() })
        cab.addView(boton("Ayuda") { ayuda() })
        col.addView(cab)

        val t = LinearLayout(this).apply { setPadding(dp(8), 0, dp(8), 0) }
        pestanas = List(8) { i ->
            texto("", 14f, K_TEXT2, true).apply {
                gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(12), 0, dp(12), 0)
                setOnClickListener { cambiar(i) }
                t.addView(this)
            }
        }
        tira = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(t) }
        col.addView(tira)
        val zona = FrameLayout(this)
        panelResumen = construirResumen(); panelLista = construirLista()
        zona.addView(panelResumen); zona.addView(panelLista)
        col.addView(zona, LinearLayout.LayoutParams(LLENO, 0, 1f))
        return raiz
    }

    @Suppress("DEPRECATION")
    private fun margenes(v: View, i: WindowInsets) {
        if (Build.VERSION.SDK_INT >= 30) {
            val m = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
            v.setPadding(m.left, m.top, m.right, m.bottom)
        } else v.setPadding(i.systemWindowInsetLeft, i.systemWindowInsetTop, i.systemWindowInsetRight, i.systemWindowInsetBottom)
    }

    private fun boton(t: String, activo: Boolean = false, accion: () -> Unit) = texto(t, 13f, if (activo) K_ACCENT else K_TEXT, true).apply {
        gravity = Gravity.CENTER; minHeight = dp(44); setPadding(dp(12), 0, dp(12), 0)
        background = fondo(K_INPUT, if (activo) K_ACCENT else K_BORDER, dp(8).toFloat())
        setOnClickListener { accion() }
        layoutParams = LinearLayout.LayoutParams(JUSTO, JUSTO).apply { marginEnd = dp(8) }
    }

    private fun construirResumen(): View {
        val l = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(6), dp(10), 0) }
        bPanico = boton("") { tocarPanico() }.apply { textSize = 17f; minHeight = dp(64) }
        l.addView(bPanico, LinearLayout.LayoutParams(LLENO, JUSTO).apply { bottomMargin = dp(10) })
        fun tarjeta(t: String, c: Int, ir: Int) = Tarjeta(this, t, c).also { if (ir > 0) it.setOnClickListener { cambiar(ir) }; l.addView(it) }
        tarjeta("ESTA RED", K_ACCENT, 0).also { it.setOnClickListener { if (Vigia.bloqueadoPorVpn(this) && !Vigia.capturando) abrir(Intent(Settings.ACTION_VPN_SETTINGS)) }; tRed = it.texto(22f, K_TEXT, true); tRed2 = it.texto(13f) }
        cAlertas = tarjeta("ALERTAS (24 h)", K_GREEN, ALERTAS).also { tAlertas = it.texto(18f, K_GREEN, true); tAlertas2 = it.texto(13f) }
        tarjeta("DISPOSITIVOS EN LA RED", K_GREEN, EQUIPOS).also { tEquipos = it.texto(22f, K_GREEN, true); tEquipos2 = it.texto(13f) }
        tarjeta("TRÁFICO (TODO EL TELÉFONO)", K_BLUE, CONEX).also {
            tTraf = it.texto(18f, K_GREEN, true); tTraf2 = it.texto(13f)
            graf = it.mete(Grafica(this, hBaja, hSube, K_GREEN, K_ORANGE), 80)
        }
        tarjeta("QUIÉN ME HABLA MÁS", K_CYAN, PARES).also { c -> tPares = c.texto(13f); bPares = List(5) { c.texto(13f, K_TEXT) to c.mete(Barra(this), 5) } }
        fun ancho(b: View) = l.addView(b, LinearLayout.LayoutParams(LLENO, JUSTO).apply { bottomMargin = dp(8) })
        bCaptura = boton("") { if (enPanico()) return@boton; if (Ajustes.captura(this)) { Ajustes.poner(this, "captura", false); Vigia.poner(this) } else activarCaptura() }; ancho(bCaptura)
        bTrampas = boton("") { cambiarTrampas() }; ancho(bTrampas)
        bPing = boton("") { detectorPing() }; ancho(bPing)
        bAvisos = boton("") { menuAvisos() }; ancho(bAvisos)
        bVigilar = boton("") { if (enPanico()) return@boton; Ajustes.poner(this, "vigilar", !Ajustes.vigilar(this)); Vigia.poner(this); pintarBotones() }; ancho(bVigilar)
        l.addView(texto(CREDITO, 12f, K_ACCENT).apply { gravity = Gravity.CENTER; setPadding(0, dp(4), 0, dp(14)) }, LinearLayout.LayoutParams(LLENO, JUSTO))
        return ScrollView(this).apply { addView(l) }
    }

    private fun enPanico() = Ajustes.panico(this).also { if (it) avisar("Primero quita el pánico") }

    private fun construirLista(): View {
        val l = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(6), dp(10), 0) }
        botones = LinearLayout(this)
        l.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(botones) })
        buscar = EditText(this).apply {
            hint = "Buscar...  (-texto excluye)"; textSize = 14f; setTextColor(K_TEXT); setHintTextColor(K_DIM)
            setSingleLine(); minHeight = dp(44); setPadding(dp(12), 0, dp(12), 0)
            background = fondo(K_INPUT, K_BORDER, dp(8).toFloat())
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { textos[tab] = s.toString(); mostrar() }
            })
        }
        l.addView(buscar, LinearLayout.LayoutParams(LLENO, JUSTO).apply { topMargin = dp(8) })
        info = texto("", 13f, K_TEXT2).apply { setPadding(dp(8), dp(8), dp(8), dp(8)); setBackgroundColor(0xB80A0C12.toInt()) }
        l.addView(info, LinearLayout.LayoutParams(LLENO, JUSTO).apply { topMargin = dp(8); bottomMargin = dp(4) })
        lista = ListView(this).apply {
            adapter = adaptador; dividerHeight = dp(1)
            setOnItemClickListener { _, _, i, _ -> menuFila(adaptador.getItem(i)) }
            setOnScrollListener(object : AbsListView.OnScrollListener {
                override fun onScrollStateChanged(v: AbsListView, s: Int) { moviendo = s != AbsListView.OnScrollListener.SCROLL_STATE_IDLE }
                override fun onScroll(v: AbsListView, a: Int, b: Int, c: Int) {}
            })
        }
        l.addView(lista, LinearLayout.LayoutParams(LLENO, 0, 1f))
        return l
    }

    private fun cambiar(t: Int) {
        tab = t; moviendo = false
        panelResumen.visibility = if (t == RESUMEN) View.VISIBLE else View.GONE
        panelLista.visibility = if (t == RESUMEN) View.GONE else View.VISIBLE
        pintarPestanas()
        pestanas[t].let { p -> tira.post { tira.smoothScrollTo(p.left - dp(60), 0) } }
        if (t == RESUMEN) { pintarResumen(); return }
        ponerBotones()
        buscar.setText(textos[t])
        refrescar(); lista.setSelection(0)
    }

    private fun pintarPestanas() {
        val sin = if (tab == ALERTAS) { cen.sinVer = 0; 0 } else cen.sinVer
        val eq = cen.equipos.values
        val nuevos = eq.count { it.nuevo }
        val n = listOf("Resumen", if (sin > 0) "Alertas ($sin nuevas)" else "Alertas", if (Ajustes.panico(this)) "Firewall 🛑" else if (Ajustes.conReglas(this)) "Firewall ●" else "Firewall", "Quién me habla (${cen.pares.size})",
            "Dispositivos (${eq.count { it.enLinea }}" + (if (nuevos > 0) " · $nuevos nuevos)" else ")"),
            "Puertos" + (cen.puertos?.let { " (${it.size})" } ?: ""), "Apps", "Conexiones (${cen.flujos.count { !it.cerrado }})")
        pestanas.forEachIndexed { i, v -> v.pon(n[i], if (i == tab) K_ACCENT else if (i == ALERTAS && sin > 0) K_ORANGE else K_TEXT2) }
    }

    private fun ponerBotones() {
        botones.removeAllViews()
        fun mas(t: String, activo: Boolean = false, f: () -> Unit) { botones.addView(boton(t, activo, f)) }
        fun ordenar(vararg n: String) = n.forEachIndexed { i, s -> mas(s, orden[tab] == i) { orden[tab] = i; ponerBotones(); refrescar(); lista.setSelection(0) } }
        when (tab) {
            ALERTAS -> { ordenar("Recientes", "Más graves"); mas("Ignorados…") { verIgnorados() }; mas("Borrar lista") { pregunta("Alertas", "¿Borrar la lista de alertas?", "Borrar", "Cancelar") { cen.borrarAlertas(); refrescar() } } }
            FIREWALL -> {
                val on = Ajustes.firewall(this); val es = Ajustes.estricto(this); val ma = Ajustes.malos(this)
                mas(if (on) "● Activado" else "○ Apagado", on) { ajusteFw("firewall", !on) }
                if (!Vigia.capturando) mas("Activar captura", true) { activarCaptura() }
                mas("+ Bloquear sitio") { pedirSitio() }
                mas(if (es) "● Modo estricto" else "○ Modo estricto", es) { if (es) ajusteFw("estricto", false) else ponerEstricto() }
                mas(if (ma) "● Puertos de troyanos" else "○ Puertos de troyanos", ma) { ajusteFw("malos", !ma) }
                mas(if (conSistema) "Ocultar sistema" else "Ver sistema", conSistema) { conSistema = !conSistema; ponerBotones(); refrescar() }
            }
            PARES -> { ordenar("Más tráfico", "Ahora", "Recientes"); if (!Vigia.capturando) mas("Activar captura", true) { activarCaptura() } }
            EQUIPOS -> { mas("↻ Barrer la red", true) { barrerYa() }; ordenar("Por IP", "Nuevos primero") }
            PUERTOS -> mas("↻ Buscar puertos", true) { val v = Vigia.activo; if (v == null) sinVigia() else v.puertosYa() }
            APPS -> { ordenar("Sospechosas", "Más datos"); mas(if (conSistema) "Ocultar sistema" else "Ver sistema", conSistema) { conSistema = !conSistema; ponerBotones(); refrescar() }
                mas("↻ Actualizar") { apps = null; refrescar() }; if (!tieneAccesoUso(this)) mas("Ver datos por app") { pedirUso() } }
            CONEX -> { ordenar("Recientes", "Más tráfico", "Por app"); if (!Vigia.capturando) mas("Activar captura", true) { activarCaptura() } }
        }
    }
    private fun sinVigia() = avisar("Activa la vigilancia en Resumen")
    private fun barrerYa() {
        val v = Vigia.activo ?: return sinVigia()
        if (Vigia.redLocal(this) == null) avisar("No estás en una red Wi-Fi") else v.barrerYa()
        refrescar()
    }

    // ----------------------------------------------------------------- resumen
    @Suppress("DEPRECATION")
    private fun medir() {
        // Con la captura, el sistema contaría cada byte dos veces (por la VPN y por el Wi-Fi)
        val cap = Vigia.capturando
        val v = if (cap) longArrayOf(cen.totalEntra, cen.totalSale) else longArrayOf(android.net.TrafficStats.getTotalRxBytes(), android.net.TrafficStats.getTotalTxBytes())
        val ya = System.nanoTime()
        val a = antes
        if (a != null && cap == conCaptura) {
            val s = (ya - tAntes) / 1e9
            baja = ((v[0] - a[0]) / s).coerceAtLeast(0.0); sube = ((v[1] - a[1]) / s).coerceAtLeast(0.0)
            System.arraycopy(hBaja, 1, hBaja, 0, HIST_N - 1); hBaja[HIST_N - 1] = baja
            System.arraycopy(hSube, 1, hSube, 0, HIST_N - 1); hSube[HIST_N - 1] = sube
        }
        antes = v; tAntes = ya; conCaptura = cap
    }

    private fun pintarBotones() {
        fun b(v: TextView, t: String, si: Boolean) { v.pon(t, if (si) K_GREEN else K_TEXT) }
        val pa = Ajustes.panico(this)
        bPanico.pon(if (!pa) "🛑  PÁNICO: cortar todo internet" else if (Vigia.capturando) "🛑  INTERNET CORTADO\nTocar para volver a conectar" else "Cortando…", K_TEXT)
        if (bPanico.tag != pa) { bPanico.tag = pa; bPanico.background = fondo(if (pa) 0xFFB01818.toInt() else 0xFF4A1218.toInt(), K_RED, dp(8).toFloat()) }
        val pi = Sensor.activo(this)
        b(bPing, if (pi) "● Detector de ping en marcha" else "⚠ Pings sin vigilar — cómo activarlo", pi)
        b(bCaptura, if (Vigia.capturando) "● Capturando tráfico — tocar para detener" else "▶ Iniciar captura (ver quién me habla)", Vigia.capturando)
        b(bTrampas, if (Ajustes.trampas(this)) "● Puertos trampa puestos — tocar para quitar" else "⚠ Escaneos sin vigilar — poner puertos trampa", Ajustes.trampas(this))
        b(bAvisos, if (Ajustes.notificar(this)) "🔔 Notificaciones: ${NIVEL[Ajustes.nivel(this)]} o más" else "🔕 Notificaciones silenciadas", Ajustes.notificar(this))
        b(bVigilar, if (Ajustes.vigilar(this)) "● Vigilando — tocar para detener" else "▶ Empezar a vigilar", Ajustes.vigilar(this))
    }

    private fun pintarResumen() {
        pintarBotones()
        val r = Vigia.redLocal(this)
        val bloqueo = Vigia.bloqueadoPorVpn(this) && !Vigia.capturando
        if (r == null) { tRed.pon(if (Vigia.redDeSalida(this) != null) "Datos móviles" else "Sin red"); tRed2.pon("Conéctate a un Wi-Fi para ver sus dispositivos") }
        else {
            tRed.pon(r.ip)
            tRed2.pon("${r.tipo}  ·  Router ${r.router}  ·  /${r.prefijo}\nDNS ${r.dns.joinToString(", ")}")
        }
        if (bloqueo) { tRed2.pon("⚠ Otra VPN está «siempre activa» con bloqueo y no está conectada: las apps se quedan SIN internet y no puedo barrer la red. TOCA AQUÍ para abrir los ajustes de VPN y apaga «VPN siempre activa» en la otra app.", K_RED) } else tRed2.setTextColor(K_TEXT2)

        val dia = System.currentTimeMillis() - 86_400_000
        val al = cen.alertas().filter { it.t > dia }
        val peor = al.maxOfOrNull { it.nivel } ?: INFO
        val c = if (peor == INFO) K_GREEN else colorNivel(peor)
        cAlertas.color(c)
        tAlertas.pon(if (al.none { it.nivel > INFO }) "Todo tranquilo ✔" else (ALTA downTo BAJA).mapNotNull { n -> al.count { it.nivel == n }.takeIf { it > 0 }?.let { "$it ${NIVEL[n].lowercase()}" } }.joinToString("  ·  "), c)
        tAlertas2.pon(al.take(3).joinToString("\n") { "${cuando(it.t).take(5)}  ${it.titulo}" }.ifEmpty { "Sin alertas en las últimas 24 horas" })

        val eq = cen.equipos.values
        val nuevos = eq.filter { it.nuevo }
        tEquipos.pon("${eq.count { it.enLinea }} en línea", if (nuevos.isEmpty()) K_GREEN else K_ORANGE)
        tEquipos2.pon("${eq.size} vistos  ·  ${cen.conocidos()} identidades conocidas\n" + (if (Vigia.barriendo >= 0) "Barriendo la red… ${Vigia.barriendo} %" else if (nuevos.isEmpty()) "Ninguno nuevo" else "⚠ NUEVO: " + nuevos.joinToString { it.etiqueta() }))

        tTraf.pon("▼ ${velocidad(baja)}   ▲ ${velocidad(sube)}")
        graf.tope = topeRedondo(maxOf(hBaja.max(), hSube.max(), 1024.0)); graf.invalidate()
        tTraf2.pon("Escala ${velocidad(graf.tope)}  ·  2 minutos" + if (Vigia.capturando) "\nCapturado: ▼ ${bytes(cen.totalEntra)}  ▲ ${bytes(cen.totalSale)}" else "")

        val p = cen.pares.values.sortedByDescending { it.entra + it.sale }.take(5)
        val max = p.firstOrNull()?.let { it.entra + it.sale }?.coerceAtLeast(1) ?: 1
        tPares.pon(if (p.isEmpty()) if (Vigia.capturando) "(sin datos todavía)" else "Inicia la captura para ver con quién hablan tus apps" else "")
        tPares.visibility = if (p.isEmpty()) View.VISIBLE else View.GONE
        bPares.forEachIndexed { i, (t, b) ->
            val x = p.getOrNull(i)
            t.visibility = if (x == null) View.GONE else View.VISIBLE; b.visibility = t.visibility
            if (x != null) { t.pon("${x.nombre.ifEmpty { x.ip }}   ${bytes(x.entra + x.sale)}"); b.pon((x.entra + x.sale).toDouble() / max, if (x.lan) K_GREEN else K_CYAN) }
        }
    }

    private fun cambiarTrampas() {
        if (Ajustes.trampas(this)) { Ajustes.poner(this, "trampas", false); Vigia.poner(this); pintarBotones(); return }
        pregunta("Puertos trampa", "Android no deja ver quién toca tus puertos. A cambio, CentroRed puede abrir 10 puertos que nadie debería usar (3389, 5900, 8080…) y avisarte si alguien los toca: así se nota un escaneo.\n\nQuien se conecte no recibe nada: se corta al instante. Tus puertos aparecerán como abiertos en la red.", "Ponerlos") {
            Ajustes.poner(this, "trampas", true); Ajustes.poner(this, "vigilar", true); Vigia.poner(this); pintarBotones()
        }
    }
    private fun detectorPing() {
        val si = Sensor.activo(this)
        AlertDialog.Builder(this).setTitle("Detector de ping").setMessage((if (si) "✔ En marcha: si alguien te hace ping, te avisa en un par de segundos.\n\n" else "✖ Parado.\n\n") +
            "Android contesta los pings él solo y no se lo dice a ninguna app. Quien sí puede contarlos es ADB (la depuración), así que hace falta lanzar un pequeño ayudante desde el PC:\n\n" +
            "1. En el teléfono, activa la depuración inalámbrica.\n2. En el PC, abre «Activar detector de ping.bat» (carpeta APKs del escritorio).\n\n" +
            "Solo lee contadores de red. Se para al reiniciar el teléfono y hay que volver a lanzarlo; puede pararse también al apagar la depuración.\n\n" +
            "Android dice cuántos pings llegan, no de quién: el nombre que verás es el más probable.").setPositiveButton("Cerrar", null).show()
    }

    // ----------------------------------------------------------------- firewall
    private fun reglasCambiadas() {
        if (Ajustes.vigilar(this)) Vigia.poner(this)
        if (tab != RESUMEN) { ponerBotones(); refrescar() }
        if (Ajustes.conReglas(this) && !Vigia.capturando) avisar("Apuntado: el firewall solo corta con la captura puesta")
    }
    private fun ajusteFw(k: String, si: Boolean) { Ajustes.poner(this, k, si); reglasCambiadas() }
    private fun regla(p: String, r: Int) { Ajustes.ponerRegla(this, p, r); reglasCambiadas() }
    private fun sitio(s: String, si: Boolean) { Ajustes.ponerSitio(this, s, si); reglasCambiadas(); avisar(if (si) "Bloqueado: $s" else "Desbloqueado: $s") }
    private fun pedirSitio() {
        val e = EditText(this).apply { hint = "ejemplo.com o 1.2.3.4"; setSingleLine(); inputType = android.text.InputType.TYPE_TEXT_VARIATION_URI or android.text.InputType.TYPE_CLASS_TEXT; setTextColor(K_TEXT); setHintTextColor(K_DIM) }
        AlertDialog.Builder(this).setTitle("Bloquear un sitio").setMessage("Se corta para todas las apps, con todo lo que cuelgue de él (también x.ejemplo.com).")
            .setView(FrameLayout(this).apply { setPadding(dp(20), 0, dp(20), 0); addView(e) })
            .setPositiveButton("Bloquear") { _, _ -> limpiarSitio(e.text.toString())?.let { sitio(it, true) } ?: avisar("Eso no parece un sitio ni una IP") }.setNegativeButton("Cancelar", null).show()
    }
    private fun ponerEstricto() {
        AlertDialog.Builder(this).setTitle("Modo estricto").setMessage("Ninguna app tendrá internet si no la has permitido. Las que instales desde ahora empiezan cortadas y te avisa.\n\n¿Qué hago con las que ya tienes? (Las del sistema siguen conectadas; puedes cortarlas una a una.)")
            .setPositiveButton("Permitirlas") { _, _ ->
                Ajustes.ponerPermitidas(this, packageManager.getInstalledApplications(0).map { it.packageName }.toSet() - Ajustes.cortadas(this)); ajusteFw("estricto", true) }
            .setNegativeButton("Cortarlas todas") { _, _ -> Ajustes.ponerPermitidas(this, Ajustes.soloWifi(this)); ajusteFw("estricto", true) }
            .setNeutralButton("Cancelar", null).show()
    }
    private fun noPermitida(a: AppVista) = Ajustes.estricto(this) && !a.sistema && a.pkg !in Ajustes.permitidas(this)
    private fun cortada(a: AppVista) = Ajustes.firewall(this) && (Ajustes.regla(this, a.pkg) == BLOQUEAR || noPermitida(a))

    private fun menuAvisos() {
        val n = listOf("Avisar de todo", "Avisar Baja o más", "Avisar Media o más", "Avisar solo ALTA", if (Ajustes.notificar(this)) "Silenciar" else "Volver a avisar", "Probar notificación", "Ajustes de notificaciones")
        AlertDialog.Builder(this).setTitle("Notificaciones").setItems(n.toTypedArray()) { _, i ->
            when (i) {
                in 0..3 -> { Ajustes.ponerNivel(this, i); Ajustes.poner(this, "notificar", true) }
                4 -> Ajustes.poner(this, "notificar", !Ajustes.notificar(this))
                5 -> Vigia.activo?.probar() ?: sinVigia()
                6 -> abrir(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            }
            pintarBotones()
        }.show()
    }

    // ----------------------------------------------------------------- listas
    private fun refrescar() {
        if ((tab == APPS || tab == FIREWALL) && apps == null && !leyendoApps) {
            leyendoApps = true
            fondo.execute { val l = try { leerApps(this) } catch (_: Exception) { emptyList() }; h.post { leyendoApps = false; apps = l; if (tab == APPS || tab == FIREWALL) { filas = leer(tab); mostrar() } } }
        }
        filas = leer(tab)
        mostrar()
    }
    private fun mostrar() {
        val f = Filtro(textos[tab])
        val l = filas.filter { f.pasa(it.buscable) }
        adaptador.filas = l
        info.pon(leyenda() + if (l.size != filas.size) "\n${l.size} de ${filas.size}" else "")
    }

    private fun leyenda(): String {
        val sin = if (Vigia.capturando || tab !in listOf(PARES, CONEX)) "" else "\n⚠ La captura está apagada: sin ella Android no deja ver las conexiones de las apps."
        return when (tab) {
            ALERTAS -> (if (filas.isEmpty()) "Todo tranquilo: aquí llegarán las alertas." else "Toca una alerta para ver el detalle o ignorarla.").let { it + if (Ajustes.trampas(this)) "" else "\n⚠ Los puertos trampa están quitados: si alguien te escanea, no se nota. Se ponen en Resumen." }
            FIREWALL -> if (Ajustes.panico(this)) "🛑 PÁNICO: todo cortado, da igual lo que digan las reglas. Se quita en Resumen."
                else if (!Ajustes.firewall(this)) "El firewall está apagado: las reglas se guardan, pero no cortan."
                else if (!Vigia.capturando) "⚠ La captura está apagada: sin ella el firewall NO corta nada."
                else if (apps == null) "Leyendo las apps…" else "Toca una app para bloquearla o dejarla solo con Wi-Fi. Cortes desde que se abrió: ${cen.bloqueos.values.sum()}"
            PARES -> "Cada IP que habla con tu teléfono: cuánto te manda (▼), cuánto le mandas (▲) y qué apps la usan.$sin"
            EQUIPOS -> if (Vigia.barriendo >= 0) "Barriendo la red… ${Vigia.barriendo} %" else if (Vigia.bloqueadoPorVpn(this) && !Vigia.capturando) "⚠ Otra VPN «siempre activa» no deja salir a la red."
                else "Equipos conectados a tu Wi-Fi. Uno nunca visto sale como NUEVO y te avisa. Toca uno para mirar sus puertos."
            PUERTOS -> if (Vigia.mirandoPuertos >= 0) "Probando los 65535 puertos… ${Vigia.mirandoPuertos} %" else "Puertos TCP que escuchan en este teléfono." + if (Vigia.capturando) "" else " Con la captura puesta también se ve qué app los abrió."
            APPS -> if (leyendoApps || apps == null) "Revisando las apps…" else "${apps!!.count { !it.sistema }} apps tuyas  ·  datos de hoy" + (if (tieneAccesoUso(this)) "" else " (falta el permiso)") + "\nSe revisa de dónde vienen y qué pueden hacer. Son pistas, no una condena."
            else -> "Conexiones de tus apps ahora mismo y las cerradas hace menos de un minuto.$sin"
        }
    }

    private fun leer(t: Int): List<Fila> = when (t) {
        ALERTAS -> cen.alertas().let { l -> if (orden[t] == 1) l.sortedWith(compareByDescending<Alerta> { it.nivel }.thenByDescending { it.t }) else l }.map { a ->
            Fila(a.titulo, "${a.tipo}  ·  ${hace(a.t)}" + if (a.veces > 1) "  ·  ${a.veces} veces" else "", NIVEL[a.nivel], colorNivel(a.nivel), pkg = a.pkg.ifEmpty { null }, ip = a.ip, dato = a,
                detalle = "${cuando(a.t, true)}  ·  ${NIVEL[a.nivel]}  ·  ${a.tipo}\n${a.detalle}" + if (a.veces > 1) "\nSe repitió ${a.veces} veces (primera: ${cuando(a.primera, true)})" else "")
        }
        FIREWALL -> Ajustes.sitios(this).sorted().map { s ->
            val n = cen.bloqueos[s] ?: 0
            Fila(s, "Sitio bloqueado para todas las apps" + if (n > 0) "  ·  $n intentos cortados" else "", "⛔", K_RED, dato = Sitio(s), detalle = "Bloqueado para todas las apps, con todo lo que cuelgue de él.\nIntentos cortados: $n")
        } + apps.orEmpty().filter { (conSistema || !it.sistema || Ajustes.regla(this, it.pkg) != PERMITIR) && it.internet }
            .sortedWith(compareByDescending<AppVista> { cortada(it) }.thenByDescending { Ajustes.regla(this, it.pkg) }.thenByDescending { cen.bloqueos[it.pkg] ?: 0 }.thenBy { it.nombre.lowercase() }).map { a ->
                val n = cen.bloqueos[a.pkg] ?: 0; val r = Ajustes.regla(this, a.pkg); val c = r == BLOQUEAR || noPermitida(a)
                Fila(a.nombre, (if (noPermitida(a) && r != BLOQUEAR) "Sin permitir (modo estricto)" else if (a.sistema) "Del sistema" else "Hoy ▼ ${bytes(a.entra)}  ▲ ${bytes(a.sale)}") + if (n > 0) "  ·  $n cortes" else "",
                    if (c) "⛔ Bloqueada" else if (r == SOLO_WIFI) "Solo Wi-Fi" else "Permitida", if (c) K_RED else if (r == SOLO_WIFI) K_YELLOW else K_GREEN, pkg = a.pkg, dato = a,
                    detalle = "${a.pkg}\nHoy: ▼ ${bytes(a.entra)}  ▲ ${bytes(a.sale)}\nConexiones cortadas: $n")
            }
        PARES -> {
            val l = cen.pares.values.sortedByDescending { when (orden[t]) { 0 -> (it.entra + it.sale).toDouble(); 1 -> it.velEntra + it.velSale; else -> it.ultima.toDouble() } }
            val max = l.maxOfOrNull { it.entra + it.sale }?.coerceAtLeast(1) ?: 1
            l.take(400).map { p -> Fila(p.nombre.ifEmpty { p.ip }, (if (p.nombre.isEmpty()) "" else "${p.ip}\n") + p.apps.keys.sorted().joinToString() + "\n▼ ${velocidad(p.velEntra)}  ▲ ${velocidad(p.velSale)}  ·  ${hace(p.ultima)}",
                "▼ ${bytes(p.entra)}\n▲ ${bytes(p.sale)}", if (p.lan) K_GREEN else K_CYAN, (p.entra + p.sale).toDouble() / max, p.apps.values.firstOrNull { it.isNotEmpty() }, ip = p.ip, dato = p,
                detalle = "${p.ip}  ${if (p.lan) "[RED LOCAL]" else "[INTERNET]"}\nRecibido ${bytes(p.entra)}   Enviado ${bytes(p.sale)}   (${p.paquetes} paquetes)\nConexiones activas: ${p.activas}\nApps: ${p.apps.keys.sorted().joinToString()}\n" +
                    "Puertos: ${p.puertos.sorted().joinToString()}" + (if (p.nombres.isEmpty()) "" else "\nSitios: ${p.nombres.sorted().joinToString()}") + "\nPrimera vez ${cuando(p.primera)}  ·  última ${cuando(p.ultima)}") }
        }
        EQUIPOS -> cen.equipos.values.sortedWith(if (orden[t] == 1) compareByDescending<Equipo> { it.nuevo }.thenByDescending { it.enLinea }.thenBy { nIp4(it.ip) } else compareBy { nIp4(it.ip) }).map { e ->
            val que = if (e.router) "Router" else if (e.yo) "Tú" else e.tipo.substringBefore(',')
            Fila(e.nombre.ifEmpty { e.marca.ifEmpty { if (e.router) "Router" else "Equipo sin nombre" } }, listOf(e.ip, que, e.marca.takeIf { e.nombre.isNotEmpty() }.orEmpty(), e.mac).filter { it.isNotEmpty() }.joinToString("  ·  "),
                (if (e.enLinea) "● en línea" else "○ fuera") + if (e.nuevo) "\nNUEVO" else "", if (e.nuevo) K_ORANGE else if (e.enLinea) K_GREEN else K_DIM, colorTitulo = if (e.router) K_ACCENT else if (e.yo) K_CYAN else K_TEXT, ip = e.ip, dato = e,
                detalle = "IP ${e.ip}" + (if (e.mac.isEmpty()) "" else "\nMAC ${e.mac}") + (if (e.marca.isEmpty()) "" else "\nMarca o modelo: ${e.marca}") + (if (e.tipo.isEmpty()) "" else "\nServicios: ${e.tipo}") +
                    "\nVisto desde ${cuando(e.primera, true)}  ·  última vez ${hace(e.ultima)}" + (cen.pares[e.ip]?.let { "\nTráfico con este teléfono: ▼ ${bytes(it.entra)}  ▲ ${bytes(it.sale)}" } ?: "") +
                    (e.puertos?.let { l -> "\nPuertos abiertos: " + if (l.isEmpty()) "ninguno de los ${PUERTOS_COMUNES.size} comunes" else l.joinToString { "$it ${servicio(it)}".trim() } } ?: "") + (if (e.nuevo) "\n⚠ Es la primera vez que aparece en tu red." else ""))
        }
        PUERTOS -> cen.puertos.orEmpty().map { p ->
            val malo = p.num in PUERTOS_MALOS && !p.app.startsWith("CentroRed")
            Fila("TCP ${p.num}", listOf(p.app, servicio(p.num), hace(p.desde).takeIf { p.nuevo }?.let { "se abrió $it" }.orEmpty()).filter { it.isNotEmpty() }.joinToString("  ·  ").ifEmpty { "servicio desconocido" },
                if (p.red) "accesible\ndesde la red" else "solo este\nteléfono", if (malo) K_RED else if (p.red) K_ORANGE else K_GREEN, colorTitulo = if (p.nuevo) K_GREEN else K_YELLOW, dato = p)
        }
        APPS -> apps.orEmpty().filter { conSistema || !it.sistema }.sortedWith(if (orden[t] == 0) compareByDescending<AppVista> { it.nivel }.thenByDescending { it.entra + it.sale }.thenBy { it.nombre.lowercase() } else compareByDescending { it.entra + it.sale }).map { a ->
            Fila(a.nombre, (if (cortada(a)) "⛔ Internet cortado\n" else "") + (a.motivos.firstOrNull()?.second ?: if (a.sistema) "Del sistema" else "Nada raro") + (if (a.motivos.size > 1) "  (+${a.motivos.size - 1})" else ""),
                (if (a.entra + a.sale > 0) bytes(a.entra + a.sale) else if (!a.internet) "sin internet" else "") + if (a.nivel > BAJA) "\n${NIVEL[a.nivel]}" else "", if (a.nivel >= 0) colorNivel(a.nivel) else K_GREEN, pkg = a.pkg, dato = a,
                detalle = "${a.pkg}\nHoy: ▼ ${bytes(a.entra)}  ▲ ${bytes(a.sale)}  (móvil ${bytes(a.movil)})" + (if (a.internet) "" else "\nNo tiene permiso de internet") + a.motivos.joinToString("") { "\n· ${NIVEL[it.first]}: ${it.second}" })
        }
        else -> {
            val l = cen.flujos.toList()
            when (orden[t]) { 0 -> l.sortedByDescending { it.ultimo }; 1 -> l.sortedByDescending { it.entra + it.sale }; else -> l.sortedWith(compareBy<Flujo> { it.app.lowercase() }.thenByDescending { it.ultimo }) }.take(400).map { f ->
                val pr = if (f.proto == TCP) "TCP" else if (f.proto == UDP) "UDP" else "ping"
                Fila(f.app, "→ ${f.nombre.ifEmpty { f.ip }}\n$pr ${f.rp}  ${servicio(f.rp, f.proto == UDP)}  ·  ${f.estado}" + (if (f.estado == "Bloqueada") " (${f.motivo})" else ""), "▼ ${bytes(f.entra)}\n▲ ${bytes(f.sale)}",
                    if (f.estado == "Bloqueada" || (f.proto == TCP && f.rp in PUERTOS_MALOS)) K_RED else if (f.cerrado) K_DIM else K_GREEN, pkg = f.par?.apps?.get(f.app)?.ifEmpty { null }, ip = f.ip, dato = f,
                    detalle = "${f.nombre.ifEmpty { "(sin nombre)" }}\n$pr  puerto local ${f.lp}  →  ${f.ip} puerto ${f.rp}\nEstado: ${f.estado}${if (f.motivo.isEmpty()) "" else " (${f.motivo})"}\nRecibido ${bytes(f.entra)}   Enviado ${bytes(f.sale)}\nDesde ${cuando(f.inicio)}  ·  último dato ${hace(f.ultimo)}")
            }
        }
    }

    // ----------------------------------------------------------------- acciones
    private fun menuFila(f: Fila) {
        val a = ArrayList<Pair<String, () -> Unit>>()
        val d = f.dato
        if (d is Equipo) {
            if (!d.yo) a.add("Mirar sus puertos comunes" to { mirarPuertos(d) })
            if (d.nuevo) a.add("Es mío: ya no es nuevo" to { d.nuevo = false; refrescar() })
        }
        if (f.ip.isNotEmpty() && d !is Equipo && nIp4(f.ip)?.let { !esLan(java.net.InetAddress.getByName(f.ip).address) } != false)
            a.add("Buscar ${f.ip} en internet (quién es)" to { abrir(Intent(Intent.ACTION_VIEW, Uri.parse("https://ipinfo.io/${f.ip}"))) })
        if (d is Sitio) a.add("✔ Desbloquear" to { sitio(d.n, false) })
        val quien = when (d) { is Par -> d.nombre.ifEmpty { d.ip }; is Flujo -> d.nombre.ifEmpty { d.ip }; is Alerta -> if (d.tipo == "Salida") d.ip else ""; else -> "" }
        limpiarSitio(quien)?.let { s -> if (s in Ajustes.sitios(this)) a.add("✔ Desbloquear $s" to { sitio(s, false) }) else a.add("⛔ Bloquear $s para todas" to { sitio(s, true) }) }
        val p = f.pkg
        if (!p.isNullOrEmpty()) {
            val r = Ajustes.regla(this, p); val no = d is AppVista && noPermitida(d) || d !is AppVista && Ajustes.estricto(this) && p !in Ajustes.permitidas(this)
            if (r != PERMITIR || no) a.add("✔ Permitir internet a la app" to { regla(p, PERMITIR) })
            if (r != BLOQUEAR) a.add("⛔ Cortar internet a la app" to { regla(p, BLOQUEAR) })
            if (r != SOLO_WIFI) a.add("Internet solo con Wi-Fi" to { regla(p, SOLO_WIFI) })
            a.add("Información de la app" to { abrir(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$p"))) })
            if (d is AppVista && !d.sistema) a.add("Desinstalar…" to { abrir(Intent(Intent.ACTION_DELETE, Uri.parse("package:$p"))) })
        }
        if (d is Alerta) {
            if (d.ip.isNotEmpty()) a.add("Ignorar avisos de ${d.ip}" to { ignorar("ip:${d.ip}") })
            if (d.pkg.isNotEmpty()) a.add("Ignorar avisos de esta app" to { ignorar("app:${d.pkg}") })
            a.add("Ignorar esta alerta exacta" to { ignorar(d.clave) })
            a.add("Ignorar TODAS las parecidas" to { ignorar("tipo:" + d.clave.substringBefore(':')) })
        }
        if (f.ip.isNotEmpty()) a.add("Copiar IP" to { copiar(f.ip) })
        a.add("Copiar todo" to { copiar(f.texto()) })
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), dp(8)) }
        col.addView(texto(f.detalle.ifEmpty { "${f.sub}\n${f.valor.replace('\n', ' ')}" }, 14f, K_TEXT2).apply { setTextIsSelectable(true); setPadding(0, 0, 0, dp(8)) })
        val dlg = AlertDialog.Builder(this).setTitle(f.titulo).setView(ScrollView(this).apply { addView(col) }).setNegativeButton("Cerrar", null).create()
        for ((t, x) in a) col.addView(texto(t, 15f, K_CYAN, true).apply { minHeight = dp(46); gravity = Gravity.CENTER_VERTICAL; setOnClickListener { dlg.dismiss(); x() } })
        dlg.show()
    }

    private fun mirarPuertos(e: Equipo) {
        val r = Vigia.redLocal(this) ?: return avisar("No estás en una red Wi-Fi")
        avisar("Mirando los puertos de ${e.ip}…")
        fondo.execute { val l = try { puertosDe(r.net, e.ip) } catch (_: Exception) { null }; h.post {
            if (isDestroyed) return@post
            e.puertos = l; if (tab == EQUIPOS) refrescar()
            AlertDialog.Builder(this).setTitle("Puertos de ${e.etiqueta()}").setMessage(if (l == null) "No se pudo mirar" else if (l.isEmpty()) "Ninguno abierto de los ${PUERTOS_COMUNES.size} más comunes."
                else l.joinToString("\n") { "$it   ${servicio(it)}" + if (it in PUERTOS_MALOS || it == 23) "   ⚠" else "" }).setPositiveButton("Cerrar", null).show()
        } }
    }
    private fun ignorar(q: String) { cen.ignorar(q); avisar("Ya no se avisará de esto") }
    private fun verIgnorados() {
        val l = cen.ignorados()
        if (l.isEmpty()) AlertDialog.Builder(this).setTitle("Ignorados").setMessage("No ignoras nada todavía.\n\nToca una alerta y elige «Ignorar…» para no volver a ver avisos de esa IP, app o tipo.").setPositiveButton("Cerrar", null).show()
        else pregunta("Ignorados", "Estás ignorando:\n\n${l.joinToString("\n")}\n\n¿Borrar la lista y volver a recibir todos los avisos?", "Borrar lista", "Cerrar") { cen.olvidarIgnorados(); avisar("Lista de ignorados vaciada") }
    }

    private fun abrir(i: Intent): Boolean = try { startActivity(i); true } catch (_: ActivityNotFoundException) { false } catch (_: SecurityException) { false }
    private fun avisar(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()
    private fun copiar(t: String) { (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("CentroRed", t)); if (Build.VERSION.SDK_INT < 33) avisar("Copiado") }

    @Suppress("DEPRECATION")
    private fun pedirArchivo() {
        try {
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain")
                .putExtra(Intent.EXTRA_TITLE, "CentroRed_informe_${java.text.SimpleDateFormat("yyyy-MM-dd_HHmm", java.util.Locale.US).format(java.util.Date())}.txt"), PIDE_ARCHIVO)
        } catch (_: ActivityNotFoundException) { avisar("No hay app para guardar archivos") }
    }
    private fun guardar(u: Uri) = fondo.execute {
        val ok = try {
            if (apps == null) apps = leerApps(this)
            val n = listOf("", "ALERTAS", "FIREWALL", "QUIÉN ME HABLA", "DISPOSITIVOS", "PUERTOS ABIERTOS", "APPS", "CONEXIONES")
            val o = StringBuilder("CentroRed — informe  ${cuando(System.currentTimeMillis(), true)}\n$CREDITO\n")
            for (t in ALERTAS..CONEX) { val l = leer(t); o.append("\n===== ${n[t]} (${l.size}) =====\n"); l.forEach { o.append(it.texto()).append('\n') } }
            contentResolver.openOutputStream(u, "wt")!!.use { it.write(o.toString().toByteArray()) }
            true
        } catch (_: Exception) { false }
        h.post { avisar(if (ok) "Informe guardado" else "No se pudo guardar el informe") }
    }

    private fun ayuda() {
        AlertDialog.Builder(this).setTitle("Ayuda — CentroRed").setMessage(
            "CentroRed vigila tu red y tu teléfono y te avisa con notificaciones.\n\n" +
                "• PÁNICO: corta internet a todas las apps al instante. También en la notificación y en los ajustes rápidos.\n" +
                "• FIREWALL: corta apps o sitios, o déjalas solo con Wi-Fi. Necesita la captura.\n" +
                "• QUIÉN ME HABLA: cada IP con la que hablan tus apps, cuánto recibes y envías. Necesita la captura.\n" +
                "• DISPOSITIVOS: equipos de tu Wi-Fi. Avisa si entra uno nuevo o cambian los DNS del router.\n" +
                "• PUERTOS: avisa cuando una app abre un puerto en el teléfono.\n" +
                "• APPS: revisa las instaladas y avisa de cada una nueva.\n" +
                "• ALERTAS: escaneos (con los puertos trampa), pings (con el detector), tráfico muy alto y salidas a puertos de troyanos.\n\n" +
                "Lo que Android no permite sin root: ver la MAC de los demás equipos (salvo los Windows, que la dicen), quién toca un puerto cerrado y los procesos de otras apps.\n\n" +
                "La captura es una VPN local: no hay servidor, no se guarda el contenido y no convive con otra VPN. Con la pantalla apagada se dejan de barrer la red y los puertos para no gastar batería.\n\n$CREDITO").setPositiveButton("Cerrar", null).show()
    }
}
