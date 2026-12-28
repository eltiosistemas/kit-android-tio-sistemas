// =====================================================================
//  MonitorSistema para Android - equivalente de la herramienta de Windows
//  Resumen · Apps · Discos · Red · Conexiones · Amenazas
//  Kotlin puro, sin librerías externas.
//  Created by @tio.sistemas (TikTok)
// =====================================================================
package com.tiosistemas.monitorsistema

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.appwidget.AppWidgetManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.Editable
import android.text.SpannableStringBuilder
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.RemoteViews
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private companion object {
        const val RESUMEN = 0; const val APPS = 1; const val DISCOS = 2; const val RED = 3; const val CONEX = 4; const val AMENAZAS = 5
        const val PEDIR_ARCHIVO = 1
        const val AVISOS_INICIO = 2; const val AVISOS_BOTON = 3
        val NOMBRES = listOf("Resumen", "Apps", "Discos", "Red", "Conexiones", "Amenazas")
    }

    private val ui = Handler(Looper.getMainLooper())
    private val reloj = Executors.newSingleThreadExecutor()    // muestreo de cada segundo
    private val trabajo = Executors.newSingleThreadExecutor()  // cargas largas
    private lateinit var sis: Sistema
    private lateinit var adaptador: Adaptador

    private var tab = RESUMEN
    private val datos = arrayOfNulls<List<Fila>>(NOMBRES.size)
    private val orden = IntArray(NOMBRES.size)
    private val cargando = BooleanArray(NOMBRES.size)
    private var conSistema = false
    private var dias = 0
    private var puertos: List<Fila>? = null
    private var progPuertos = -1
    private var escaneo: Resultado? = null
    private var progEscaneo: String? = null
    private var teniaAcceso = false
    private var visible = false
    private var fueAAjustes = false
    private var avisoPermiso: AlertDialog? = null
    private val prefs by lazy { getSharedPreferences("ajustes", MODE_PRIVATE) }

    private lateinit var pestanas: List<TextView>
    private lateinit var panelResumen: View
    private lateinit var panelLista: View
    private lateinit var info: TextView
    private lateinit var botones: LinearLayout
    private lateinit var buscar: EditText
    private lateinit var estado: TextView
    private lateinit var bFija: TextView
    private var podiaExplicar = false

    // Resumen
    private lateinit var tEquipo: TextView
    private lateinit var tHora: TextView
    private lateinit var tCpu: TextView
    private lateinit var tCpu2: TextView
    private lateinit var tRam: TextView
    private lateinit var tRam2: TextView
    private lateinit var tRed: TextView
    private lateinit var tRed2: TextView
    private lateinit var tBat: TextView
    private lateinit var tBat2: TextView
    private lateinit var tDisco: TextView
    private lateinit var tAvisos: TextView
    private lateinit var cAvisos: Tarjeta
    private lateinit var bRam: Barra
    private lateinit var bBat: Barra
    private lateinit var bDisco: Barra
    private lateinit var gCpu: Grafica
    private lateinit var gRam: Grafica
    private lateinit var gRed: Grafica

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sis = Sistema(applicationContext)
        adaptador = Adaptador(this)
        teniaAcceso = tieneAccesoUso(this)
        setContentView(construir())
        cambiar(RESUMEN)
        if (savedInstanceState == null) {
            // Primero las notificaciones; al contestar sigue el acceso de uso
            if (Build.VERSION.SDK_INT >= 33 && BarraFija.querida(this) && !BarraFija.permitida(this)) pedirNotificaciones(AVISOS_INICIO)
            else pedirAccesoAlInicio()
        }
    }

    override fun onResume() {
        super.onResume()
        visible = true
        ui.post(tic)
        ajustarBarra()
        val acceso = tieneAccesoUso(this)
        if (acceso != teniaAcceso) {
            teniaAcceso = acceso
            datos[APPS] = null; datos[RED] = null
            if (tab == APPS || tab == RED) cambiar(tab)
            if (acceso) { avisoPermiso?.dismiss(); avisar("Acceso de uso activado") }
        } else if (fueAAjustes && !acceso) pedirAcceso(alInicio = false)   // volvió sin activarlo: ofrece la ayuda
        fueAAjustes = false
    }

    override fun onPause() {
        visible = false
        ui.removeCallbacks(tic)
        trabajo.execute { Widget.actualizar(applicationContext) }
        super.onPause()
    }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        reloj.shutdownNow(); trabajo.shutdownNow()
        super.onDestroy()
    }

    private val tic = object : Runnable {
        override fun run() {
            if (!visible) return
            reloj.execute { sis.tomar(); ui.post { if (visible) pintarResumen() } }
            ui.removeCallbacks(this)
            ui.postDelayed(this, 1000)
        }
    }

    // ------------------------------------------------------------- interfaz
    private fun construir(): View {
        val raiz = FrameLayout(this).apply { setBackgroundColor(K_BG) }
        raiz.addView(ImageView(this).apply {
            setImageResource(R.drawable.fondo); scaleType = ImageView.ScaleType.CENTER_CROP
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, FrameLayout.LayoutParams(LLENO, LLENO))

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        raiz.addView(col, FrameLayout.LayoutParams(LLENO, LLENO))
        col.setOnApplyWindowInsetsListener { v, i -> margenes(v, i); i }

        val cab = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(8), dp(10), dp(4)) }
        cab.addView(texto("MonitorSistema", 20f, K_ACCENT, true), LinearLayout.LayoutParams(0, JUSTO, 1f))
        cab.addView(boton("Guardar reporte") { pedirArchivo() })
        col.addView(cab)

        val tira = LinearLayout(this).apply { setPadding(dp(8), 0, dp(8), 0) }
        pestanas = NOMBRES.mapIndexed { i, n ->
            texto(n, 14f, K_TEXT2, true).apply {
                gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(12), 0, dp(12), 0)
                setOnClickListener { cambiar(i) }
                tira.addView(this)
            }
        }
        col.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(tira) })

        val zona = FrameLayout(this)
        panelResumen = construirResumen()
        panelLista = construirLista()
        zona.addView(panelResumen); zona.addView(panelLista)
        col.addView(zona, LinearLayout.LayoutParams(LLENO, 0, 1f))

        estado = texto("", 12f, K_TEXT2).apply { setPadding(dp(12), dp(6), dp(12), dp(6)); setBackgroundColor(0xE00B0D11.toInt()); maxLines = 1 }
        col.addView(estado, LinearLayout.LayoutParams(LLENO, JUSTO))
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
        gravity = Gravity.CENTER; minHeight = dp(40); setPadding(dp(12), 0, dp(12), 0)
        background = fondo(K_INPUT, if (activo) K_ACCENT else K_BORDER, dp(8).toFloat())
        setOnClickListener { accion() }
        layoutParams = LinearLayout.LayoutParams(JUSTO, JUSTO).apply { marginEnd = dp(8) }
    }

    private fun construirResumen(): View {
        val l = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(6), dp(10), 0) }
        Tarjeta(this, "ESTADO DEL SISTEMA", K_ACCENT).also { tHora = it.texto(26f, K_TEXT, true); tEquipo = it.texto(); l.addView(it) }
        cAvisos = Tarjeta(this, "CONCLUSIÓN", K_GREEN).also { tAvisos = it.texto(); l.addView(it) }
        Tarjeta(this, "CPU (PROCESADOR)", K_ORANGE).also {
            tCpu = it.texto(26f, K_GREEN, true); tCpu2 = it.texto(13f)
            gCpu = it.mete(Grafica(this, sis.hCpu.v, null, K_ORANGE, 0), 80); l.addView(it)
        }
        Tarjeta(this, "MEMORIA RAM", K_BLUE).also {
            tRam = it.texto(26f, K_GREEN, true); tRam2 = it.texto(13f); bRam = it.mete(Barra(this), 6)
            gRam = it.mete(Grafica(this, sis.hRam.v, null, K_BLUE, 0), 80); l.addView(it)
        }
        Tarjeta(this, "RED (TODO EL TELÉFONO)", K_GREEN).also {
            tRed = it.texto(18f, K_GREEN, true); tRed2 = it.texto(13f)
            gRed = it.mete(Grafica(this, sis.hBaja.v, sis.hSube.v, K_GREEN, K_ORANGE), 80); l.addView(it)
        }
        Tarjeta(this, "BATERÍA", K_YELLOW).also { tBat = it.texto(26f, K_GREEN, true); tBat2 = it.texto(13f); bBat = it.mete(Barra(this), 6); l.addView(it) }
        Tarjeta(this, "ALMACENAMIENTO", K_MAGENTA).also { tDisco = it.texto(); bDisco = it.mete(Barra(this), 6); l.addView(it) }
        bFija = boton("") { cambiarBarra() }
        l.addView(bFija, LinearLayout.LayoutParams(LLENO, JUSTO).apply { bottomMargin = dp(10) })
        l.addView(boton("Añadir widget a la pantalla de inicio") { ofrecerWidget() }, LinearLayout.LayoutParams(LLENO, JUSTO).apply { bottomMargin = dp(10) })
        l.addView(texto(CREDITO, 12f, K_ACCENT).apply { gravity = Gravity.CENTER; setPadding(0, dp(4), 0, dp(14)) }, LinearLayout.LayoutParams(LLENO, JUSTO))
        return ScrollView(this).apply { addView(l) }
    }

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
                override fun afterTextChanged(s: Editable?) = mostrar()
            })
        }
        l.addView(buscar, LinearLayout.LayoutParams(LLENO, JUSTO).apply { topMargin = dp(8) })
        info = texto("", 13f, K_TEXT2).apply { setPadding(dp(4), dp(8), dp(4), dp(8)); setBackgroundColor(0xB80A0C12.toInt()) }
        l.addView(info, LinearLayout.LayoutParams(LLENO, JUSTO).apply { topMargin = dp(8); bottomMargin = dp(4) })
        l.addView(ListView(this).apply {
            adapter = adaptador; dividerHeight = dp(1)
            setOnItemClickListener { _, _, i, _ -> menuFila(adaptador.getItem(i)) }
        }, LinearLayout.LayoutParams(LLENO, 0, 1f))
        return l
    }

    private fun cambiar(t: Int) {
        tab = t
        pestanas.forEachIndexed { i, v ->
            v.setTextColor(if (i == t) K_ACCENT else K_TEXT2)
            v.isSelected = i == t
            if (i == t) v.post { v.requestRectangleOnScreen(Rect(0, 0, v.width, v.height)) }
        }
        panelResumen.visibility = if (t == RESUMEN) View.VISIBLE else View.GONE
        panelLista.visibility = if (t == RESUMEN) View.GONE else View.VISIBLE
        if (t == RESUMEN) return
        ponerBotones()
        if (datos[t] == null && t != AMENAZAS) cargar(t)
        mostrar()
    }

    private fun ponerBotones() {
        botones.removeAllViews()
        fun mas(t: String, activo: Boolean = false, f: () -> Unit) { botones.addView(boton(t, activo, f)) }
        fun ordenar(vararg n: String?) = n.forEachIndexed { i, s -> if (s != null) mas(s, orden[tab] == i) { orden[tab] = i; ponerBotones(); mostrar() } }
        if ((tab == APPS || tab == RED) && !teniaAcceso) mas("Dar acceso de uso", true) { pedirAcceso(alInicio = false) }
        when (tab) {
            APPS -> {
                if (teniaAcceso) ordenar("Más usadas hoy", "Más grandes", "Nombre") else ordenar("Más grandes", null, "Nombre")
                mas("Incluir sistema", conSistema) { conSistema = !conSistema; ponerBotones(); cargar(APPS) }
                mas("Actualizar") { cargar(APPS) }
            }
            DISCOS -> mas("Volver a leer") { cargar(DISCOS) }
            RED -> {
                listOf("Hoy" to 0, "7 días" to 6, "30 días" to 29).forEach { (n, d) -> mas(n, dias == d) { dias = d; ponerBotones(); cargar(RED) } }
                ordenar("Total", "Datos móviles", "Subida")
                mas("Actualizar") { cargar(RED) }
            }
            CONEX -> {
                mas("Buscar puertos abiertos") { buscarPuertos() }
                mas("Actualizar") { cargar(CONEX) }
            }
            AMENAZAS -> mas(if (escaneo == null) "Escanear ahora" else "Escanear de nuevo") { escanearAhora() }
        }
    }

    // ------------------------------------------------------------- cargas
    private fun cargar(t: Int) {
        cargando[t] = true
        mostrar()
        val s = conSistema; val d = dias
        trabajo.execute {
            val r = try { leer(t, s, d) } catch (_: Exception) { emptyList() }
            ui.post {
                // Si cambió la opción mientras cargaba, llega otra carga detrás
                if (s == conSistema && d == dias) { cargando[t] = false; datos[t] = r; mostrar() }
            }
        }
    }

    private fun leer(t: Int, sistema: Boolean, d: Int): List<Fila> = when (t) {
        APPS -> filasApps(this, sistema)
        DISCOS -> filasDiscos(this)
        RED -> filasRed(this, d)
        CONEX -> filasRedes(this)
        else -> emptyList()
    }

    private fun buscarPuertos() {
        if (progPuertos >= 0) return
        progPuertos = 0
        mostrar()
        Thread {
            val r = filasPuertos(applicationContext) { p -> ui.post { if (progPuertos >= 0) { progPuertos = p; if (tab == CONEX) ponerInfo() } } }
            ui.post { progPuertos = -1; puertos = r; mostrar() }
        }.start()
    }

    private fun escanearAhora() {
        if (progEscaneo != null) return
        progEscaneo = "empezando"
        mostrar()
        trabajo.execute {
            val r = try {
                escanear(applicationContext) { p -> ui.post { if (progEscaneo != null) { progEscaneo = p; if (tab == AMENAZAS) ponerInfo() } } }
            } catch (_: Exception) { null }
            ui.post {
                progEscaneo = null
                if (r == null) avisar("No se pudo completar el escaneo") else { escaneo = r; datos[AMENAZAS] = filasAmenazas(r) }
                if (tab == AMENAZAS) ponerBotones()
                mostrar()
            }
        }
    }

    private fun filasAmenazas(r: Resultado) = r.sospechas.map {
        val c = when (it.nivel) { ALTO -> K_RED; MEDIO -> K_ORANGE; else -> K_DIM }
        Fila(it.elemento, it.motivo, when (it.nivel) { ALTO -> "ALTO"; MEDIO -> "MEDIO"; else -> "BAJO" }, c, pkg = it.pkg)
    }

    private fun ordenadas(t: Int): List<Fila> {
        val l = datos[t].orEmpty()
        val o = orden[t]
        return when (t) {
            APPS, RED -> if (t == APPS && o == 2) l.sortedBy { it.titulo.lowercase() }
                         else l.sortedWith(compareByDescending<Fila> { it.orden.getOrElse(o) { 0.0 } }.thenBy { it.titulo.lowercase() })
            CONEX -> l + puertos.orEmpty()
            else -> l
        }
    }

    private fun mostrar() {
        if (tab == RESUMEN) return
        val f = Filtro(buscar.text.toString())
        adaptador.filas = ordenadas(tab).filter { f.pasa(it.buscable) }
        ponerInfo()
    }

    private fun ponerInfo() {
        val n = adaptador.count
        val sinAcceso = !teniaAcceso && (tab == APPS || tab == RED)
        val t = when (tab) {
            APPS -> if (sinAcceso) "$n apps. Para ver el tiempo de uso y el tamaño real, pulsa «Dar acceso de uso»."
                    else "$n apps  ·  tiempo en pantalla de hoy. Android no deja ver la CPU ni la RAM de otras apps."
            DISCOS -> "Almacenamiento, batería y temperatura."
            RED -> if (sinAcceso) "Para ver los datos que gasta cada app, pulsa «Dar acceso de uso»."
                   else "$n apps  ·  consumo " + when (dias) { 0 -> "de hoy"; 6 -> "de los últimos 7 días"; else -> "de los últimos 30 días" }
            CONEX -> when {
                progPuertos >= 0 -> "Probando los 65535 puertos TCP de este teléfono...  $progPuertos %"
                puertos != null -> "${puertos!!.size} puerto(s) TCP abiertos en este teléfono."
                else -> "Redes activas. Android no deja ver a qué IP se conecta cada app, pero sí buscar tus puertos abiertos."
            }
            else -> {
                val r = escaneo
                when {
                    progEscaneo != null -> "Escaneando...  $progEscaneo"
                    r == null -> "Pulsa «Escanear ahora». NO es un antivirus y NO borra nada: solo muestra SOSPECHAS."
                    else -> "${r.revisadas} apps revisadas:  ${r.cuenta(ALTO)} altas, ${r.cuenta(MEDIO)} medias, ${r.cuenta(BAJO)} bajas. Son sospechas, no virus confirmados."
                }
            }
        }
        info.pon(if (cargando[tab]) "Cargando..." else t, if (sinAcceso) K_ORANGE else K_TEXT2)
    }

    // ------------------------------------------------------------- resumen
    private fun equipo() = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}"
    private fun procesador() = if (Build.VERSION.SDK_INT >= 31) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else Build.HARDWARE
    private fun encendido(): String {
        val s = SystemClock.elapsedRealtime() / 1000
        return "${s / 86400} días, ${s / 3600 % 24} horas, ${s / 60 % 60} min"
    }
    private fun fecha(f: String) = SimpleDateFormat(f, Locale("es", "ES")).format(Date())

    private fun avisos(): List<Pair<String, Int>> {
        val l = ArrayList<Pair<String, Int>>()
        if (sis.cpuReal && sis.cpu >= 85) l.add(fmt("El procesador está casi al máximo (%.0f %%).", sis.cpu) to K_RED)
        if (sis.ramBaja || sis.ramPct >= 90) l.add(fmt("RAM CRÍTICA (%.0f %%): el teléfono puede ir lento.", sis.ramPct) to K_RED)
        else if (sis.ramPct >= 75) l.add(fmt("RAM alta (%.0f %%): cierra apps que no uses.", sis.ramPct) to K_ORANGE)
        for (u in sis.unidades) {
            if (u.pct >= 90) l.add(fmt("%s casi llena (%.0f %%): libera espacio pronto.", u.nombre, u.pct) to K_RED)
            else if (u.pct >= 80) l.add(fmt("%s con poco espacio (%.0f %%).", u.nombre, u.pct) to K_ORANGE)
        }
        sis.bateria?.let { b ->
            if (b.temp >= 45) l.add(fmt("Batería caliente (%.0f °C): deja descansar el teléfono.", b.temp) to K_RED)
            if (b.saludMala) l.add("Salud de la batería: ${b.salud}." to K_RED)
            if (b.pct <= 15 && !b.cargando) l.add("Batería baja (${b.pct} %)." to K_ORANGE)
        }
        estadoTermico(this)?.let { (t, mal) -> if (mal) l.add("Temperatura del teléfono: $t." to K_RED) }
        escaneo?.let {
            if (it.cuenta(ALTO) > 0) l.add("Amenazas: ${it.cuenta(ALTO)} sospecha(s) ALTA(S). Mira la pestaña Amenazas." to K_RED)
            else if (it.cuenta(MEDIO) > 0) l.add("Amenazas: nada grave, ${it.cuenta(MEDIO)} cosa(s) para revisar." to K_YELLOW)
        }
        if (l.isEmpty()) l.add("Todo bien: el teléfono tiene recursos de sobra." to K_GREEN)
        return l
    }

    private fun pintarResumen() {
        estado.pon("RAM ${fmt("%.0f", sis.ramPct)} %   ▼ ${velocidad(sis.bajada)}   ▲ ${velocidad(sis.subida)}" + (sis.bateria?.let { "   Bat. ${it.pct} %" } ?: ""))
        if (tab != RESUMEN) return
        tHora.pon(fecha("HH:mm:ss"))
        tEquipo.pon("${fecha("EEEE dd/MM/yyyy")}\n${equipo()}  ·  Android ${Build.VERSION.RELEASE}\n" +
            "Procesador ${procesador()}  ·  ${sis.nucleos} núcleos\nRAM ${bytes(sis.ramTotal)}\nEncendido ${encendido()}")

        if (sis.cpu < 0) { tCpu.pon("—", K_DIM); tCpu2.pon("Este teléfono no deja leer la CPU") }
        else {
            tCpu.pon(fmt("%.0f %%", sis.cpu), if (sis.cpu >= 85) K_RED else if (sis.cpu >= 50) K_YELLOW else K_GREEN)
            tCpu2.pon(if (sis.cpuReal) "uso de ${sis.nucleos} núcleos" else "velocidad de los núcleos (Android no da el uso real)\n${sis.frecuencias}")
        }
        val rc = nivelColor(sis.ramPct, 75.0, 90.0)
        tRam.pon(fmt("%.0f %%  ", sis.ramPct) + nivelTexto(sis.ramPct, 75.0, 90.0), rc)
        tRam2.pon("En uso ${bytes(sis.ramTotal - sis.ramLibre)} de ${bytes(sis.ramTotal)}  ·  libre ${bytes(sis.ramLibre)}")
        bRam.pon(sis.ramPct / 100, rc)

        tRed.pon("▼ ${velocidad(sis.bajada)}    ▲ ${velocidad(sis.subida)}")
        val tope = topeRedondo(maxOf(1024.0, sis.hBaja.v.max(), sis.hSube.v.max()) * 1.1)
        tRed2.pon("${mbps(sis.bajada)} bajando, ${mbps(sis.subida)} subiendo\nSesión ▼ ${bytes(sis.totBajada)}  ▲ ${bytes(sis.totSubida)}  ·  escala ${velocidad(tope)}")
        gRed.tope = tope

        sis.bateria?.let { b ->
            val c = colorCarga(b.pct)
            tBat.pon("${b.pct} %", c)
            tBat2.pon((if (b.cargando) "Cargando (${b.fuente})" else "Usando la batería") + fmt("  ·  %.1f °C", b.temp) + "  ·  salud ${b.salud}")
            bBat.pon(b.pct / 100.0, c)
        }
        sis.unidades.firstOrNull()?.let { u -> bDisco.pon(u.pct / 100, nivelColor(u.pct, 80.0, 90.0)) }
        tDisco.pon(sis.unidades.joinToString("\n") {
            "${it.nombre}  ${fmt("%.1f %%", it.pct)}  ${nivelTexto(it.pct, 80.0, 90.0)}\nusado ${bytes(it.total - it.libre)} de ${bytes(it.total)}  ·  libre ${bytes(it.libre)}" })

        val av = avisos()
        val s = SpannableStringBuilder()
        av.forEachIndexed { i, (t, c) ->
            val ini = s.length
            s.append(if (i > 0) "\n• $t" else "• $t")
            s.setSpan(ForegroundColorSpan(c), ini, s.length, 0)
        }
        tAvisos.text = s
        cAvisos.color(if (av.any { it.second == K_RED }) K_RED else if (av.any { it.second != K_GREEN }) K_ORANGE else K_GREEN)
        gCpu.invalidate(); gRam.invalidate(); gRed.invalidate()
    }

    // ------------------------------------------------------------- acciones
    private fun avisar(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()

    private fun abrir(i: Intent): Boolean = try { startActivity(i); true } catch (_: ActivityNotFoundException) { false } catch (_: SecurityException) { false }

    private fun copiar(t: String) {
        (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("MonitorSistema", t))
        if (Build.VERSION.SDK_INT < 33) avisar("Copiado")
    }

    // ------------------------------------------------------------- barra de notificaciones
    private fun ajustarBarra() {
        BarraFija.ajustar(this)
        bFija.text = if (BarraFija.activa(this)) "Quitar la barra de notificaciones" else "Poner la barra de notificaciones"
    }

    private fun cambiarBarra() {
        BarraFija.guardar(this, !BarraFija.activa(this))
        if (!BarraFija.querida(this) || BarraFija.permitida(this)) ajustarBarra()
        else if (Build.VERSION.SDK_INT >= 33) pedirNotificaciones(AVISOS_BOTON)
        else ajustesNotificaciones()
    }

    private fun pedirNotificaciones(codigo: Int) {
        if (Build.VERSION.SDK_INT < 33) return
        podiaExplicar = shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), codigo)
    }

    private fun ajustesNotificaciones() {
        avisar("Activa las notificaciones de MonitorSistema")
        if (Build.VERSION.SDK_INT < 26 ||
            !abrir(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))) infoApp(packageName)
    }

    override fun onRequestPermissionsResult(codigo: Int, permisos: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(codigo, permisos, r)
        if (codigo != AVISOS_INICIO && codigo != AVISOS_BOTON) return
        if (!BarraFija.permitida(this)) {
            // Si Android ya no muestra la pregunta, solo se puede activar en Ajustes
            val bloqueada = Build.VERSION.SDK_INT >= 33 && !podiaExplicar && !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
            if (codigo == AVISOS_BOTON && bloqueada) ajustesNotificaciones() else BarraFija.guardar(this, false)
        }
        ajustarBarra()
        if (codigo == AVISOS_INICIO) pedirAccesoAlInicio()
    }

    private fun pedirAccesoAlInicio() {
        if (!teniaAcceso && !prefs.getBoolean("noPedir", false)) pedirAcceso(alInicio = true)
    }

    /** Este no lo pregunta Android: hay que activarlo a mano en Ajustes. */
    private fun pedirAcceso(alInicio: Boolean) {
        val d = AlertDialog.Builder(this).setTitle(if (alInicio) "Permiso necesario" else "Acceso de uso")
            .setMessage("MonitorSistema necesita el «acceso de uso» para mostrar el tiempo de uso, el tamaño y los datos que gasta cada app. " +
                "Todo se queda en tu teléfono.\n\nEn la pantalla que se abre, activa MonitorSistema." +
                if (alInicio) "" else "\n\nSi el interruptor sale gris o dice «restringido»: pulsa «Info de la app», toca ⋮ arriba a la derecha, " +
                    "elige «Permitir configuración restringida» (o «ajustes restringidos») y vuelve a intentarlo.")
            .setPositiveButton("Activar") { _, _ ->
                fueAAjustes = abrir(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:$packageName"))) ||
                    abrir(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            }
            .setNegativeButton("Ahora no", null)
        if (alInicio) d.setNeutralButton("No preguntar más") { _, _ -> prefs.edit().putBoolean("noPedir", true).apply() }
        else d.setNeutralButton("Info de la app") { _, _ -> infoApp(packageName) }
        avisoPermiso?.dismiss()
        avisoPermiso = d.show()
    }

    /** Muestra el widget tal como quedará y ofrece ponerlo en la pantalla de inicio. */
    private fun ofrecerWidget() {
        trabajo.execute {
            val v = Widget.vista(applicationContext)
            ui.post { if (!isFinishing) mostrarWidget(v) }
        }
    }

    private fun mostrarWidget(v: RemoteViews) {
        val marco = FrameLayout(this).apply { setPadding(dp(16), dp(16), dp(16), 0) }
        marco.addView(v.apply(this, marco), FrameLayout.LayoutParams(LLENO, dp(130)))
        val m = AppWidgetManager.getInstance(this)
        val d = AlertDialog.Builder(this).setTitle("Widget").setView(marco).setNegativeButton("Cerrar", null)
        if (Build.VERSION.SDK_INT >= 26 && m.isRequestPinAppWidgetSupported)
            d.setPositiveButton("Añadir a inicio") { _, _ -> m.requestPinAppWidget(ComponentName(this, Widget::class.java), null, null) }
        else d.setMessage("Para ponerlo: mantén pulsada la pantalla de inicio, elige Widgets y busca MonitorSistema.")
        d.show()
    }

    private fun infoApp(p: String) { abrir(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$p"))) }

    private fun menuFila(f: Fila) {
        val op = ArrayList<Pair<String, () -> Unit>>()
        val p = f.pkg
        if (p != null) {
            packageManager.getLaunchIntentForPackage(p)?.let { i -> op.add("Abrir la app" to { abrir(i); Unit }) }
            op.add("Información (forzar cierre, permisos)" to { infoApp(p) })
            if (tab != RED) op.add("Ver sus datos de red" to { buscar.setText(f.titulo); cambiar(RED) })
            op.add("Huella SHA-256 y VirusTotal" to { huella(p) })
            if (p != packageName) op.add("Desinstalar..." to { abrir(Intent(Intent.ACTION_DELETE, Uri.parse("package:$p"))); Unit })
        }
        op.add("Copiar" to { copiar(f.texto() + if (f.detalle.isEmpty()) "" else "  |  ${f.detalle}") })
        AlertDialog.Builder(this).setTitle(f.titulo + if (f.detalle.isEmpty()) "" else "\n${f.detalle}")
            .setItems(op.map { it.first }.toTypedArray()) { _, i -> op[i].second() }.show()
    }

    private fun huella(p: String) {
        avisar("Calculando la huella...")
        trabajo.execute {
            val h = try { sha256(packageManager.getApplicationInfo(p, 0).sourceDir) } catch (_: Exception) { null }
            ui.post {
                if (isFinishing) return@post
                if (h == null) { avisar("No se pudo leer el APK"); return@post }
                AlertDialog.Builder(this).setTitle("SHA-256 del APK").setMessage("$h\n\nVirusTotal recibe solo la huella, no el archivo.")
                    .setPositiveButton("Abrir VirusTotal") { _, _ -> abrir(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.virustotal.com/gui/file/$h"))) }
                    .setNeutralButton("Copiar") { _, _ -> copiar(h) }
                    .setNegativeButton("Cerrar", null).show()
            }
        }
    }

    // ------------------------------------------------------------- reporte
    private fun pedirArchivo() {
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain")
            .putExtra(Intent.EXTRA_TITLE, "Reporte_${fecha("yyyy-MM-dd_HH-mm-ss")}.txt")
        @Suppress("DEPRECATION")
        try { startActivityForResult(i, PEDIR_ARCHIVO) } catch (_: ActivityNotFoundException) { avisar("No hay app para guardar archivos") }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val uri = data?.data
        if (requestCode != PEDIR_ARCHIVO || resultCode != RESULT_OK || uri == null) return
        avisar("Preparando el reporte...")
        val conclusion = avisos().map { it.first }
        val amenazas = datos[AMENAZAS]; val abiertos = puertos
        trabajo.execute {
            val ok = try {
                contentResolver.openOutputStream(uri, "wt")!!.use { it.write(reporte(conclusion, amenazas, abiertos).toByteArray()) }
                true
            } catch (_: Exception) { false }
            ui.post { avisar(if (ok) "Reporte guardado" else "No se pudo guardar el reporte") }
        }
    }

    private fun reporte(conclusion: List<String>, amenazas: List<Fila>?, abiertos: List<Fila>?): String {
        val o = StringBuilder()
        val sep = "=".repeat(70)
        fun titulo(t: String) { o.append("\n$sep\n   $t\n$sep\n") }
        fun filas(l: List<Fila>?, vacio: String) { if (l.isNullOrEmpty()) o.append("($vacio)\n") else l.forEach { o.append("  - ${it.texto()}\n") } }
        o.append("$sep\n   MONITOR DEL SISTEMA - REPORTE COMPLETO\n   $CREDITO\n$sep\n")
        o.append("Equipo      : ${equipo()}\nSistema     : Android ${Build.VERSION.RELEASE}\nProcesador  : ${procesador()} (${sis.nucleos} núcleos)\n")
        o.append("Fecha/Hora  : ${fecha("EEEE dd/MM/yyyy HH:mm:ss")}\nEncendido   : ${encendido()}\n")
        o.append("RAM         : ${bytes(sis.ramTotal - sis.ramLibre)} de ${bytes(sis.ramTotal)} (${fmt("%.1f %%", sis.ramPct)}) ${nivelTexto(sis.ramPct, 75.0, 90.0)}\n")
        titulo("CONCLUSIÓN"); conclusion.forEach { o.append("  - $it\n") }
        titulo(if (tieneAccesoUso(this)) "APPS: LAS MÁS USADAS HOY" else "APPS: LAS MÁS GRANDES"); filas(filasApps(this, false).sortedByDescending { it.orden[0] }.take(40), "sin datos")
        titulo("DISCOS Y BATERÍA"); filas(filasDiscos(this), "sin datos")
        titulo("RED: DATOS POR APP (HOY)"); filas(filasRed(this, 0).sortedByDescending { it.orden[0] }.take(40), "sin datos o falta el acceso de uso")
        titulo("CONEXIONES"); filas(filasRedes(this), "sin red")
        titulo("PUERTOS TCP ABIERTOS"); filas(abiertos, if (abiertos == null) "no se buscaron" else "ninguno")
        titulo("AMENAZAS (SOLO SOSPECHAS; NO ES UN ANTIVIRUS)"); filas(amenazas, if (amenazas == null) "no se hizo el escaneo" else "nada sospechoso")
        return o.toString()
    }
}
