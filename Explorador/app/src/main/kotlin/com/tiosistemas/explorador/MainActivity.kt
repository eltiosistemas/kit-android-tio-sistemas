// =====================================================================
//  Explorador para Android - pestañas, vista previa, buscador y Termux
//  Equivalente de la herramienta de Windows. Kotlin puro, sin librerías.
//  Created by @tio.sistemas (TikTok)
// =====================================================================
package com.tiosistemas.explorador

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Outline
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.FileObserver
import android.os.Handler
import android.os.Looper
import android.os.storage.StorageManager
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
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
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

private class Pestana(var ruta: String) {
    val atras = ArrayList<String>()
    val sitio = HashMap<String, Int>()      // por dónde iba la lista en cada carpeta
    var elems: List<Elem> = emptyList()
    var error: String? = null
    var busqueda: String? = null
}

private const val PEDIR_ARCHIVOS = 1
private const val PEDIR_TERMUX = 2

class MainActivity : Activity(), Vista.Acciones, Editor.Casa {
    private val ui = Handler(Looper.getMainLooper())
    private val disco = Executors.newSingleThreadExecutor()
    private val obra = Executors.newSingleThreadExecutor()
    private val prefs by lazy { getSharedPreferences("ajustes", MODE_PRIVATE) }
    private val casa: String = Environment.getExternalStorageDirectory().path
    private lateinit var minis: Miniaturas

    private val pestanas = ArrayList<Pestana>()
    private var cual = 0
    private val p get() = pestanas[cual]
    private var orden = Orden.NOMBRE; private var asc = true
    private var cuadros = false; private var ocultos = false
    private var favoritos: List<String> = emptyList()
    private val marcados = LinkedHashSet<String>()
    private var porta: List<File> = emptyList(); private var cortar = false
    private var serie = 0
    private var parar = AtomicBoolean()
    private var buscando = false
    private var vigila: FileObserver? = null
    private var vista: Vista? = null
    private var editor: Editor? = null
    private var trasTermux: (() -> Unit)? = null
    private var ultimoAtras = 0L
    private var avisado = false

    private lateinit var raiz: FrameLayout
    private lateinit var titulo: TextView
    private lateinit var tiraPest: LinearLayout
    private lateinit var rolloPest: HorizontalScrollView
    private lateinit var migas: LinearLayout
    private lateinit var rolloMigas: HorizontalScrollView
    private lateinit var barraBuscar: LinearLayout
    private lateinit var campo: EditText
    private lateinit var rejilla: GridView
    private lateinit var vacio: TextView
    private lateinit var estado: TextView
    private lateinit var barraPegar: LinearLayout
    private lateinit var acciones: LinearLayout
    private lateinit var lateral: FrameLayout
    private lateinit var panel: LinearLayout
    private val adaptador = Lista()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        minis = Miniaturas(applicationContext, dp(110))
        orden = Orden.entries.getOrElse(prefs.getInt("orden", 0)) { Orden.NOMBRE }; asc = prefs.getBoolean("asc", true)
        cuadros = prefs.getBoolean("cuadros", false); ocultos = prefs.getBoolean("ocultos", false)
        favoritos = lineas("favoritos")
        lineas("pestanas").ifEmpty { listOf(casa) }.mapTo(pestanas) { Pestana(it) }
        cual = prefs.getInt("cual", 0).coerceIn(pestanas.indices)
        setContentView(construir())
        ponerModo(); cargar()
        if (b == null && !conPermiso()) pedirPermiso()
    }

    override fun onResume() { super.onResume(); cargar(); vigilar() }
    override fun onPause() {
        vigila?.stopWatching(); vigila = null
        prefs.edit().putString("pestanas", pestanas.joinToString("\n") { it.ruta }).putInt("cual", cual).apply()
        super.onPause()
    }
    override fun onStop() { vista?.pausar(); super.onStop() }
    override fun onDestroy() { parar.set(true); vista?.cerrar(); editor?.cerrar(); minis.cerrar(); disco.shutdownNow(); obra.shutdown(); ui.removeCallbacksAndMessages(null); super.onDestroy() }

    private fun lineas(k: String) = prefs.getString(k, "").orEmpty().split('\n').filter { it.isNotEmpty() }

    @Deprecated("Deprecated in Java")
    @SuppressLint("GestureBackNavigation")
    override fun onBackPressed() {
        when {
            editor != null -> editor!!.salir()
            vista != null -> vista!!.salir()
            lateral.visibility == View.VISIBLE -> cerrarLateral()
            marcados.isNotEmpty() -> { marcados.clear(); pintar() }
            barraBuscar.visibility == View.VISIBLE -> cerrarBusqueda()
            p.atras.isNotEmpty() -> ir(p.atras.removeAt(p.atras.lastIndex), false)
            p.ruta != casa && !esRaiz(p.ruta) -> subir()
            System.currentTimeMillis() - ultimoAtras < 2500 -> @Suppress("DEPRECATION") super.onBackPressed()
            else -> { ultimoAtras = System.currentTimeMillis(); avisar("Pulsa atrás otra vez para salir") }
        }
    }

    // ------------------------------------------------------------- permiso
    private fun conPermiso() = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    private fun pedirPermiso() {
        AlertDialog.Builder(this).setTitle("Permiso necesario")
            .setMessage("Para ver y ordenar tus archivos, Explorador necesita el «acceso a todos los archivos».\n\nTodo se queda en tu teléfono: la app no tiene permiso de Internet.")
            .setPositiveButton("Activar") { _, _ ->
                if (Build.VERSION.SDK_INT >= 30) {
                    if (!abrir(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))) abrir(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                } else requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE), PEDIR_ARCHIVOS)
            }.setNegativeButton("Ahora no", null).show()
    }

    /** GrapheneOS: con «Storage Scopes» el sistema dice que hay permiso, pero esconde las carpetas. */
    private fun avisoAmbitos() {
        if (avisado) return
        avisado = true
        AlertDialog.Builder(this).setTitle("Faltan tus carpetas")
            .setMessage("El teléfono solo me deja ver «Android». Suele ser por «Storage Scopes» (GrapheneOS), que limita lo que ve la app.\n\nPara verlo todo: Ajustes de la app › Storage Scopes › «Turn off». Después vuelve aquí y toca «Activar» para dar el permiso completo.\n\nSi prefieres enseñarme solo algunas carpetas, añádelas en esa misma pantalla.")
            .setPositiveButton("Abrir ajustes") { _, _ -> abrir(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }
            .setNegativeButton("Seguir así", null).show()
    }

    override fun onRequestPermissionsResult(c: Int, l: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(c, l, r)
        if (c == PEDIR_ARCHIVOS) cargar()
        if (c == PEDIR_TERMUX) { val f = trasTermux; trasTermux = null; if (Termux.permitido(this)) f?.let { conTermux(it) } else avisar("Sin ese permiso no puedo abrir Termux en la carpeta") }
    }

    // ------------------------------------------------------------- interfaz
    private fun construir(): View {
        raiz = FrameLayout(this).apply { setBackgroundColor(K_BG) }
        raiz.addView(ImageView(this).apply { setImageResource(R.drawable.fondo); scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0.55f; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, FrameLayout.LayoutParams(LLENO, LLENO))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val cab = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), dp(4), dp(4), 0) }
        cab.addView(icono(R.drawable.i_menu, "Sitios y favoritos") { abrirLateral() })
        titulo = texto("Explorador", 20f, K_ACCENT, true).apply { setSingleLine(); ellipsize = TextUtils.TruncateAt.END; setPadding(dp(6), 0, 0, 0) }
        cab.addView(titulo, LinearLayout.LayoutParams(0, JUSTO, 1f))
        cab.addView(icono(R.drawable.i_buscar, "Buscar") { abrirBusqueda() })
        cab.addView(icono(R.drawable.i_mas, "Más opciones") { menuCarpeta() })
        col.addView(cab)

        tiraPest = LinearLayout(this).apply { setPadding(dp(8), 0, dp(8), 0) }
        rolloPest = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(tiraPest) }
        col.addView(rolloPest)

        migas = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), 0, dp(8), 0) }
        rolloMigas = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; background = caja(0xC01C2029.toInt(), K_BORDER); addView(migas) }
        col.addView(rolloMigas, LinearLayout.LayoutParams(LLENO, dp(42)).apply { setMargins(dp(10), dp(6), dp(10), 0) })

        campo = EditText(this).apply {
            hint = "factura  *.pdf  tam:>10mb  contiene:\"hola\""; textSize = 14f; setTextColor(K_TEXT); setHintTextColor(K_DIM); background = null; setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setOnEditorActionListener { _, _, _ -> buscar(text.toString()); true }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { if (p.busqueda == null) pintar() }
            })
        }
        barraBuscar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; background = caja(0xF01C2029.toInt(), K_ACCENT); visibility = View.GONE; setPadding(dp(10), 0, 0, 0)
            addView(campo, LinearLayout.LayoutParams(0, dp(46), 1f))
            addView(icono(R.drawable.i_buscar, "Buscar en las subcarpetas", K_ACCENT, 42) { buscar(campo.text.toString()) })
            addView(icono(R.drawable.i_orden, "Filtros", K_TEXT, 42) { filtros() })
            addView(icono(R.drawable.i_cerrar, "Cerrar búsqueda", K_DIM, 42) { cerrarBusqueda() })
        }
        col.addView(barraBuscar, LinearLayout.LayoutParams(LLENO, JUSTO).apply { setMargins(dp(10), dp(6), dp(10), 0) })

        rejilla = GridView(this).apply {
            clipToPadding = false; setPadding(dp(6), dp(6), dp(6), dp(6)); selector = caja(0x30BE6EFF, 0); isFastScrollEnabled = true
            setOnItemClickListener { _, _, i, _ -> tocar(adaptador.l[i]) }
            setOnItemLongClickListener { _, _, i, _ -> marcar(adaptador.l[i]); true }
        }
        vacio = texto("", 15f, K_DIM).apply { gravity = Gravity.CENTER; setPadding(dp(30), 0, dp(30), 0); setOnClickListener { if (!conPermiso()) pedirPermiso() } }
        val zona = FrameLayout(this)
        zona.addView(rejilla, FrameLayout.LayoutParams(LLENO, LLENO)); zona.addView(vacio, FrameLayout.LayoutParams(LLENO, LLENO))
        rejilla.emptyView = vacio
        col.addView(zona, LinearLayout.LayoutParams(LLENO, 0, 1f).apply { setMargins(dp(4), dp(6), dp(4), 0) })

        estado = texto("", 12f, K_DIM).apply { setSingleLine(); ellipsize = TextUtils.TruncateAt.END; setPadding(dp(14), dp(5), dp(14), dp(5)); setBackgroundColor(0xE00B0D11.toInt()) }
        col.addView(estado, LinearLayout.LayoutParams(LLENO, JUSTO))
        barraPegar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(0xFF2A1B3A.toInt()); setPadding(dp(14), 0, dp(4), 0) }
        col.addView(barraPegar, LinearLayout.LayoutParams(LLENO, JUSTO))
        acciones = LinearLayout(this).apply { setBackgroundColor(0xF50B0D11.toInt()) }
        col.addView(acciones, LinearLayout.LayoutParams(LLENO, JUSTO))
        raiz.addView(col, FrameLayout.LayoutParams(LLENO, LLENO))

        panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(14), dp(14), dp(24)) }
        val rollo = ScrollView(this).apply { setBackgroundColor(K_PANEL); addView(panel); isClickable = true }
        lateral = FrameLayout(this).apply { setBackgroundColor(0x99000000.toInt()); visibility = View.GONE; addView(rollo, FrameLayout.LayoutParams(dp(300), LLENO)); setOnClickListener { cerrarLateral() } }
        raiz.addView(lateral, FrameLayout.LayoutParams(LLENO, LLENO))
        for (v in listOf(col, rollo)) v.setOnApplyWindowInsetsListener { w, i -> margenes(w, i); i }
        return raiz
    }

    @Suppress("DEPRECATION")
    private fun margenes(v: View, i: WindowInsets) {
        if (Build.VERSION.SDK_INT >= 30) {
            val m = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
            v.setPadding(m.left, m.top, m.right, m.bottom)
        } else v.setPadding(i.systemWindowInsetLeft, i.systemWindowInsetTop, i.systemWindowInsetRight, i.systemWindowInsetBottom)
    }

    private fun ponerModo() {
        rejilla.adapter = null
        rejilla.numColumns = if (cuadros) GridView.AUTO_FIT else 1
        rejilla.columnWidth = dp(104); rejilla.verticalSpacing = dp(if (cuadros) 6 else 1); rejilla.horizontalSpacing = dp(4)
        rejilla.adapter = adaptador
    }

    // ------------------------------------------------------------- carpetas
    private fun raices(): List<Pair<String, File>> {
        val sm = getSystemService(StorageManager::class.java)
        val l = getExternalFilesDirs(null).filterNotNull().mapNotNull { f ->
            val r = File(f.path.substringBefore("/Android/data/"))
            if (r.path == f.path) null else (if (r.path == casa) "Memoria interna" else sm.getStorageVolume(r)?.getDescription(this) ?: r.name) to r
        }
        return l.ifEmpty { listOf("Memoria interna" to File(casa)) }
    }
    private val papelera by lazy { Papelera(raices().map { it.second }) }
    private fun esRaiz(r: String) = r == PAPELERA || raices().any { it.second.path == r }
    private fun nombreDe(r: String) = if (r == PAPELERA) "Papelera" else if (r == casa) "Memoria interna" else File(r).name

    private fun ir(ruta: String, historial: Boolean = true) {
        if (ruta != PAPELERA && !File(ruta).isDirectory) { avisar("Esa carpeta ya no existe"); if (ruta != casa) ir(casa, false); return }
        p.sitio[p.ruta] = rejilla.firstVisiblePosition
        if (historial && p.ruta != ruta) p.atras.add(p.ruta)
        if (p.atras.size > 60) p.atras.removeAt(0)
        ocultarBusqueda(); marcados.clear()
        p.ruta = ruta; p.elems = emptyList()
        cargar(true); vigilar()
    }

    private fun subir() { if (!esRaiz(p.ruta)) File(p.ruta).parent?.let { ir(it) } else avisar("Ya estás arriba del todo") }

    private fun cargar(volver: Boolean = false) {
        val t = p; val n = ++serie; val ruta = t.ruta; val oc = ocultos; val o = orden; val a = asc
        if (t.busqueda != null) { pintar(); return }
        disco.execute {
            val l = try { if (!conPermiso()) null else if (ruta == PAPELERA) papelera.ver() else leerCarpeta(ruta, oc) } catch (_: Exception) { null }
            val r = if (ruta == PAPELERA) l.orEmpty().sortedByDescending { it.fecha } else ordenar(l.orEmpty(), o, a)
            ui.post {
                if (n != serie || t !== p || t.ruta != ruta || t.busqueda != null) return@post
                t.elems = r
                t.error = if (l != null) null else if (conPermiso()) "Android no deja ver esta carpeta" else "Falta el permiso para ver tus archivos.\nToca aquí para activarlo."
                marcados.retainAll(r.map { it.ruta }.toSet())
                pintar()
                if (volver) rejilla.setSelection(t.sitio[ruta] ?: 0)
                if (ruta == casa && l != null && l.none { it.dir && it.nombre != "Android" }) avisoAmbitos()
            }
        }
    }

    private val refresca = Runnable { cargar() }
    @Suppress("DEPRECATION")
    private fun vigilar() {
        vigila?.stopWatching()
        vigila = if (p.ruta == PAPELERA) null else object : FileObserver(p.ruta, CREATE or DELETE or MOVED_FROM or MOVED_TO or CLOSE_WRITE) {
            override fun onEvent(e: Int, n: String?) { ui.removeCallbacks(refresca); ui.postDelayed(refresca, 500) }
        }.apply { startWatching() }
    }

    private fun tocar(e: Elem) {
        if (marcados.isNotEmpty()) { marcar(e); return }
        if (p.ruta == PAPELERA) { menuPapelera(e); return }
        if (e.dir) { ir(e.ruta); return }
        val l = adaptador.l.filter { !it.dir }
        teclado(false)
        vista = Vista(this, l, l.indexOf(e), this).also {
            it.setOnApplyWindowInsetsListener { w, i -> margenes(w, i); i }
            raiz.addView(it, FrameLayout.LayoutParams(LLENO, LLENO)); it.requestApplyInsets()
            it.alpha = 0f; it.animate().alpha(1f).setDuration(140).start()
        }
    }

    private fun marcar(e: Elem) { if (!marcados.remove(e.ruta)) marcados.add(e.ruta); pintar() }
    private fun elegidos() = adaptador.l.filter { it.ruta in marcados }

    // ------------------------------------------------------------- pintar
    private fun pintar() {
        val t = p
        val filtro = campo.text.toString()
        val q = if (t.busqueda == null && barraBuscar.visibility == View.VISIBLE && filtro.isNotBlank()) Consulta(filtro) else null
        val l = if (q == null) t.elems else t.elems.filter { q.pasa(it) }
        adaptador.l = l; adaptador.notifyDataSetChanged()
        vacio.text = if (buscando) "Buscando..." else t.error ?: if (t.busqueda != null) "Nada encontrado" else if (q != null) "Nada con ese nombre aquí.\nPulsa la lupa para buscar en las subcarpetas." else if (t.ruta == PAPELERA) "La papelera está vacía" else "Carpeta vacía"
        titulo.text = if (marcados.isEmpty()) "Explorador" else if (marcados.size == 1) "1 elegido" else "${marcados.size} elegidos"

        tiraPest.removeAllViews()
        pestanas.forEachIndexed { i, x ->
            val on = i == cual
            tiraPest.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL; background = caja(if (on) 0xFF2A1B3A.toInt() else 0xB015181F.toInt(), if (on) K_ACCENT else K_BORDER); setPadding(dp(12), 0, if (pestanas.size > 1) 0 else dp(12), 0)
                addView(texto(if (x.busqueda != null) "🔎 ${x.busqueda}" else nombreDe(x.ruta), 13f, if (on) K_TEXT else K_DIM, on).apply { setSingleLine(); ellipsize = TextUtils.TruncateAt.END; maxWidth = dp(150) })
                if (pestanas.size > 1) addView(icono(R.drawable.i_cerrar, "Cerrar pestaña", K_DIM, 34) { cerrarPestana(i) }.apply { scaleX = 0.7f; scaleY = 0.7f })
                setOnClickListener { cambiarPestana(i) }
                setOnLongClickListener { menuPestana(i); true }
                if (on) post { rolloPest.smoothScrollTo((left - dp(60)).coerceAtLeast(0), 0) }
            }, LinearLayout.LayoutParams(JUSTO, dp(40)).apply { marginEnd = dp(6) })
        }
        tiraPest.addView(icono(R.drawable.i_nuevo, "Pestaña nueva", K_ACCENT, 42) { nuevaPestana(casa) }, LinearLayout.LayoutParams(dp(42), dp(40)))

        migas.removeAllViews()
        fun miga(n: String, r: String, ult: Boolean) = migas.addView(texto(n, 13f, if (ult) K_ACCENT else K_TEXT, ult).apply { gravity = Gravity.CENTER; setPadding(dp(6), 0, dp(6), 0); setOnClickListener { if (!ult || p.busqueda != null) ir(r) } }, LinearLayout.LayoutParams(JUSTO, LLENO))
        if (t.ruta == PAPELERA) miga("Papelera", PAPELERA, true)
        else {
            val (n, r) = raices().firstOrNull { t.ruta == it.second.path || t.ruta.startsWith(it.second.path + "/") } ?: ("/" to File("/"))
            val partes = t.ruta.removePrefix(r.path).split('/').filter { it.isNotEmpty() }
            miga(n, r.path, partes.isEmpty())
            var x = r.path.trimEnd('/')
            partes.forEachIndexed { i, s -> x += "/$s"; migas.addView(texto("›", 15f, K_DIM)); miga(s, x, i == partes.lastIndex) }
        }
        rolloMigas.post { rolloMigas.fullScroll(View.FOCUS_RIGHT) }

        val sel = elegidos()
        val nd = l.count { it.dir }
        val libre = try { File(if (t.ruta == PAPELERA) casa else t.ruta).usableSpace } catch (_: Exception) { 0 }
        estado.text = if (sel.isNotEmpty()) "${sel.size} de ${l.size}  ·  ${bytes(sel.sumOf { it.tam })}" + if (sel.any { it.dir }) " sin contar carpetas" else ""
            else (if (t.busqueda != null) cuantos(l.size, "resultado") + (if (buscando) "..." else "") else "${cuantos(nd, "carpeta")}, ${cuantos(l.size - nd, "archivo")}  ·  ${bytes(l.sumOf { it.tam })}") + "  ·  ${bytes(libre)} libres"
        pintarAcciones(sel)
    }

    private fun accion(res: Int, t: String, color: Int = K_TEXT, activa: Boolean = true, larga: (() -> Unit)? = null, f: () -> Unit) {
        acciones.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(0, dp(7), 0, dp(7)); alpha = if (activa) 1f else 0.35f; contentDescription = t
            addView(ImageView(context).apply { setImageResource(res); setColorFilter(color) }); addView(texto(t, 11f, K_DIM).apply { gravity = Gravity.CENTER; setSingleLine() })
            if (activa) setOnClickListener { f() }
            if (larga != null) setOnLongClickListener { larga(); true }
        }, LinearLayout.LayoutParams(0, JUSTO, 1f))
    }

    private fun pintarAcciones(sel: List<Elem>) {
        acciones.removeAllViews()
        val pap = p.ruta == PAPELERA
        when {
            pap -> {
                val x = sel.ifEmpty { p.elems }
                accion(R.drawable.i_subir, if (sel.isEmpty()) "Restaurar todo" else "Restaurar", K_GREEN, x.isNotEmpty()) { restaurar(x) }
                accion(R.drawable.i_borrar, if (sel.isEmpty()) "Vaciar papelera" else "Eliminar", K_RED, x.isNotEmpty()) { eliminar(x) }
            }
            sel.isNotEmpty() -> {
                val fs = sel.map { it.archivo }
                accion(R.drawable.i_copiar, "Copiar", K_CYAN) { guardarPorta(fs, false) }
                accion(R.drawable.i_mover, "Mover", K_ORANGE) { guardarPorta(fs, true) }
                accion(R.drawable.i_util, "Utilidades", K_MAGENTA) { menu("Utilidades", util.para(sel)) }
                accion(R.drawable.i_compartir, "Compartir", K_BLUE, sel.none { it.dir }) { compartir(sel) }
                accion(R.drawable.i_borrar, "Borrar", K_RED) { tirar(sel) }
                accion(R.drawable.i_mas, "Más") { menuElegidos(sel) }
            }
            else -> {
                accion(R.drawable.i_subir, "Subir", activa = !esRaiz(p.ruta)) { subir() }
                accion(R.drawable.i_nuevo, "Nuevo", K_GREEN) { menuNuevo() }
                accion(if (cuadros) R.drawable.i_lista else R.drawable.i_cuadros, if (cuadros) "Lista" else "Cuadros") { cuadros = !cuadros; prefs.edit().putBoolean("cuadros", cuadros).apply(); ponerModo(); pintar() }
                accion(R.drawable.i_orden, orden.nombre + if (asc) " ↑" else " ↓") { menuOrden() }
                accion(R.drawable.i_termux, "Termux", K_ACCENT, larga = { ayudaTermux(null) }) { termuxAqui(File(p.ruta)) }
            }
        }
        barraPegar.removeAllViews()
        barraPegar.visibility = if (porta.isEmpty() || pap) View.GONE else View.VISIBLE
        if (porta.isNotEmpty()) {
            barraPegar.addView(texto((if (cortar) "Mover " else "Copiar ") + if (porta.size == 1) porta[0].name else "${porta.size} elementos", 14f).apply { setSingleLine(); ellipsize = TextUtils.TruncateAt.MIDDLE }, LinearLayout.LayoutParams(0, JUSTO, 1f))
            barraPegar.addView(texto("PEGAR AQUÍ", 14f, K_ACCENT, true).apply { gravity = Gravity.CENTER; setPadding(dp(12), 0, dp(12), 0); setOnClickListener { pegar() } }, LinearLayout.LayoutParams(JUSTO, dp(48)))
            barraPegar.addView(icono(R.drawable.i_cerrar, "Cancelar", K_DIM) { porta = emptyList(); pintar() })
        }
    }

    private inner class Lista : BaseAdapter() {
        var l: List<Elem> = emptyList()
        override fun getCount() = l.size
        override fun getItem(i: Int) = l[i]
        override fun getItemId(i: Int) = i.toLong()

        private fun mini(lado: Int) = ImageView(this@MainActivity).apply {
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, dp(8).toFloat()) }
            layoutParams = LinearLayout.LayoutParams(dp(lado), dp(lado))
        }
        private fun crear() = LinearLayout(this@MainActivity).apply {
            if (cuadros) {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(4), dp(8), dp(4), dp(8))
                addView(mini(84)); addView(texto("", 12f).apply { gravity = Gravity.CENTER; setLines(2); ellipsize = TextUtils.TruncateAt.MIDDLE; setPadding(0, dp(6), 0, 0) }, LinearLayout.LayoutParams(LLENO, JUSTO))
            } else {
                gravity = Gravity.CENTER_VERTICAL; setPadding(dp(10), dp(8), dp(12), dp(8)); addView(mini(46))
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL; setPadding(dp(13), 0, 0, 0)
                    addView(texto("", 15f).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.MIDDLE }); addView(texto("", 12f, K_DIM).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(2), 0, 0) })
                }, LinearLayout.LayoutParams(0, JUSTO, 1f))
            }
        }

        override fun getView(i: Int, v: View?, g: ViewGroup): View {
            val e = l[i]; val f = v as? LinearLayout ?: crear()
            val im = f.getChildAt(0) as ImageView
            val nombre = if (cuadros) f.getChildAt(1) as TextView else (f.getChildAt(1) as LinearLayout).getChildAt(0) as TextView
            nombre.text = e.nombre; nombre.setTextColor(if (e.dir || e.tipo != Tipo.OTRO) e.tipo.color else K_TEXT)
            if (!cuadros) ((f.getChildAt(1) as LinearLayout).getChildAt(1) as TextView).text =
                listOf(if (e.dir) "" else bytes(e.tam), fechaTexto(e.fecha), if (p.ruta == PAPELERA) "de ${File(e.extra).parent}" else e.extra).filter { it.isNotEmpty() }.joinToString("  ·  ")
            f.background = if (e.ruta in marcados) caja(0x55BE6EFF, K_ACCENT) else caja(0x8C10131A.toInt(), 0)
            f.isActivated = e.ruta in marcados
            val k = "${e.ruta}|${e.fecha}"
            if (im.tag != k) {
                im.tag = k
                val b = if (minis.tiene(e)) minis.ya(e) else null
                if (b != null) poner(im, b, e) else {
                    im.scaleType = ImageView.ScaleType.FIT_CENTER; im.setImageDrawable(IconoTipo(e))
                    if (minis.tiene(e)) minis.pedir(e, { im.tag == k }) { poner(im, it, e) }
                }
            }
            return f
        }
        private fun poner(im: ImageView, b: Bitmap, e: Elem) { im.scaleType = if (e.ext == "apk") ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP; im.setImageBitmap(b) }
    }

    // ------------------------------------------------------------- pestañas
    private fun nuevaPestana(r: String) { p.sitio[p.ruta] = rejilla.firstVisiblePosition; pestanas.add(cual + 1, Pestana(r)); activar(cual + 1) }
    private fun cambiarPestana(i: Int) { if (i != cual) { p.sitio[p.ruta] = rejilla.firstVisiblePosition; activar(i) } }
    private fun activar(i: Int) {
        pararBusqueda(); cual = i; marcados.clear()
        val b = p.busqueda
        barraBuscar.visibility = if (b == null) View.GONE else View.VISIBLE; campo.setText(b.orEmpty())
        pintar(); cargar(true); vigilar()
    }
    private fun cerrarPestana(i: Int) {
        if (pestanas.size == 1) return
        val era = i == cual
        pestanas.removeAt(i)
        if (era) activar(cual.coerceAtMost(pestanas.lastIndex)) else { if (i < cual) cual--; pintar() }
    }
    private fun menuPestana(i: Int) = menu(nombreDe(pestanas[i].ruta), listOf(
        "Duplicar" to { cambiarPestana(i); nuevaPestana(pestanas[i].ruta) }, "Cerrar" to { cerrarPestana(i) },
        "Cerrar las demás" to { val x = pestanas[i]; pestanas.clear(); pestanas.add(x); activar(0) }))

    // ------------------------------------------------------------- lateral
    private fun abrirLateral() {
        teclado(false); panel.removeAllViews()
        fun cabeza(t: String) = panel.addView(texto(t, 12f, K_ACCENT, true).apply { setPadding(dp(4), dp(14), 0, dp(6)) })
        fun sitio(n: String, r: String, color: Int = K_TEXT, larga: (() -> Unit)? = null) = panel.addView(texto(n, 15f, color).apply {
            gravity = Gravity.CENTER_VERTICAL; minHeight = dp(46); setPadding(dp(12), 0, dp(8), 0); if (r == p.ruta) background = caja(0x33BE6EFF, 0)
            setOnClickListener { cerrarLateral(); ir(r) }; if (larga != null) setOnLongClickListener { larga(); true }
        }, LinearLayout.LayoutParams(LLENO, JUSTO))
        panel.addView(texto("Explorador", 22f, K_ACCENT, true).apply { setPadding(dp(4), 0, 0, 0) })
        cabeza("DISCOS")
        for ((n, r) in raices()) {
            sitio(n, r.path)
            val t = r.totalSpace.coerceAtLeast(1); val u = t - r.usableSpace; val k = (u * 100 / t).toInt()
            panel.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; progress = k; progressTintList = android.content.res.ColorStateList.valueOf(if (k >= 90) K_RED else if (k >= 80) K_ORANGE else K_GREEN) }, LinearLayout.LayoutParams(LLENO, dp(8)).apply { setMargins(dp(12), 0, dp(12), 0) })
            panel.addView(texto("${bytes(r.usableSpace)} libres de ${bytes(t)}", 12f, K_DIM).apply { setPadding(dp(12), dp(4), 0, 0) })
        }
        if (favoritos.isNotEmpty()) { cabeza("FAVORITOS (mantén pulsado para quitar)"); for (f in favoritos) sitio("★  ${nombreDe(f)}", f, K_YELLOW) { favorito(f); abrirLateral() } }
        cabeza("ACCESOS RÁPIDOS")
        for ((n, r) in listOf("Descargas" to "Download", "Cámara" to "DCIM/Camera", "Capturas" to "Pictures/Screenshots", "Imágenes" to "Pictures", "Vídeos" to "Movies", "Música" to "Music", "Documentos" to "Documents",
            "WhatsApp" to "Android/media/com.whatsapp/WhatsApp/Media", "Telegram" to "Download/Telegram")) if (File(casa, r).isDirectory) sitio(n, "$casa/$r")
        cabeza("OTROS"); sitio("Papelera", PAPELERA, K_RED)
        panel.addView(texto("Llaves de cifrado", 15f, K_ACCENT).apply { gravity = Gravity.CENTER_VERTICAL; minHeight = dp(46); setPadding(dp(12), 0, dp(8), 0); setOnClickListener { cerrarLateral(); util.llaves() } }, LinearLayout.LayoutParams(LLENO, JUSTO))
        panel.addView(texto("Reproductor: libVLC (LGPL 2.1) · Compresor: libarchive (BSD)\n" + CREDITO, 11f, K_DIM).apply { setPadding(dp(4), dp(20), 0, 0) })
        lateral.visibility = View.VISIBLE; lateral.requestApplyInsets()
        lateral.getChildAt(0).apply { translationX = -dp(300).toFloat(); animate().translationX(0f).setDuration(170).start() }
    }
    private fun cerrarLateral() { lateral.visibility = View.GONE }
    private fun favorito(r: String) { favoritos = if (r in favoritos) favoritos - r else favoritos + r; prefs.edit().putString("favoritos", favoritos.joinToString("\n")).apply() }

    // ------------------------------------------------------------- buscar
    private fun abrirBusqueda() {
        if (p.ruta == PAPELERA) { avisar("En la papelera no se busca"); return }
        barraBuscar.visibility = View.VISIBLE; campo.requestFocus(); teclado(true)
    }
    private fun pararBusqueda() { parar.set(true); buscando = false }
    private fun ocultarBusqueda() { pararBusqueda(); p.busqueda = null; barraBuscar.visibility = View.GONE; campo.setText(""); teclado(false) }
    private fun cerrarBusqueda() { ocultarBusqueda(); marcados.clear(); cargar(true) }

    private fun buscar(t: String) {
        if (t.isBlank()) return
        val q = Consulta(t)
        q.error?.let { avisar(it); return }
        teclado(false); pararBusqueda(); marcados.clear()
        val x = AtomicBoolean(); parar = x; buscando = true
        val pe = p; pe.busqueda = t; pe.elems = emptyList(); pe.error = null; pintar()
        val r = File(pe.ruta); val oc = ocultos
        Thread {
            val lote = ArrayList<Elem>(); var ultimo = 0L
            fun suelta(fin: Boolean) {
                val l = ArrayList(lote); lote.clear()
                ui.post { if (!x.get()) { if (fin) buscando = false; pe.elems += l; if (fin) pe.elems = ordenar(pe.elems, orden, asc); if (pe === p) pintar() } }
            }
            val n = buscarEn(r, q, oc, x) { lote.add(it); val h = System.currentTimeMillis(); if (h - ultimo > 300) { ultimo = h; suelta(false) } }
            suelta(true)
            if (n >= 5000) ui.post { if (!x.get()) avisar("Se muestran los primeros 5000") }
        }.start()
    }

    private fun filtros() {
        fun mete(s: String) { val k = s.substringBefore(':'); campo.setText((campo.text.toString().split(' ').filter { it.isNotEmpty() && !it.startsWith("$k:") } + s).joinToString(" ")); campo.setSelection(campo.text.length - if (s.endsWith("\"\"")) 1 else 0) }
        menu("Filtros", listOf(
            "Tipo..." to { menu("Tipo", Tipo.entries.drop(1).map { t -> t.palabra to { mete("tipo:${t.palabra}") } }) },
            "Tamaño..." to { menu("Tamaño", listOf(">1mb", ">10mb", ">100mb", ">1gb", "<100kb").map { s -> s to { mete("tam:$s") } }) },
            "Fecha..." to { menu("Fecha", listOf("hoy", "ayer", "semana", "mes", "año").map { s -> s to { mete("fecha:$s") } }) },
            "Texto dentro de los archivos" to { mete("contiene:\"\"") },
            "Cómo buscar" to { AlertDialog.Builder(this).setTitle("Cómo buscar").setMessage("Al escribir se filtra esta carpeta. La lupa busca también en las subcarpetas.\n\nfactura 2026 → todas las palabras\n*.pdf  foto_??.jpg → comodines\next:pdf,docx\ntipo:imagen\ntam:>100mb  tam:<50kb\nfecha:hoy  fecha:2025\ncontiene:\"texto\" → dentro de los archivos\n\nSe pueden combinar.").setPositiveButton("Entendido", null).show(); Unit }))
    }

    // ------------------------------------------------------------- menús
    internal fun menu(t: String, l: List<Pair<String, () -> Unit>>) { AlertDialog.Builder(this).setTitle(t).setItems(l.map { it.first }.toTypedArray()) { _, i -> l[i].second() }.show() }

    private fun menuOrden() = menu("Ordenar por", Orden.entries.map { o -> (if (o == orden) (if (asc) "↑  " else "↓  ") else "     ") + o.nombre to {
        if (o == orden) asc = !asc else { orden = o; asc = o == Orden.NOMBRE || o == Orden.TIPO }
        prefs.edit().putInt("orden", orden.ordinal).putBoolean("asc", asc).apply()
        p.elems = ordenar(p.elems, orden, asc); pintar(); rejilla.setSelection(0)
    } })

    private fun menuNuevo() = menu("Nuevo", listOf(
        "Carpeta" to { pedirNombre("Carpeta nueva", "Carpeta nueva") { n -> val f = File(p.ruta, n); if (f.exists()) avisar("Ya existe") else if (f.mkdir()) cargar() else avisar("No se pudo crear") } },
        "Documento de texto" to { pedirNombre("Documento nuevo", "nuevo.txt") { n -> try { if (File(p.ruta, n).createNewFile()) cargar() else avisar("Ya existe") } catch (_: IOException) { avisar("No se pudo crear") } } }))

    private fun menuCarpeta() {
        val r = p.ruta
        val l = ArrayList<Pair<String, () -> Unit>>()
        if (adaptador.l.isNotEmpty()) l.add("Seleccionar todo" to { marcados.addAll(adaptador.l.map { it.ruta }); pintar() })
        l.add((if (ocultos) "Esconder" else "Mostrar") + " archivos ocultos" to { ocultos = !ocultos; prefs.edit().putBoolean("ocultos", ocultos).apply(); cargar() })
        if (r != PAPELERA) {
            l.add((if (r in favoritos) "Quitar de" else "Añadir a") + " favoritos" to { favorito(r); avisar(if (r in favoritos) "Añadida a favoritos" else "Quitada de favoritos") })
            l.add("Copiar ruta" to { copiar(r) }); l.add("Propiedades" to { propiedades(listOfNotNull(elemDe(File(r)))) })
            l.add("Preparar Termux" to { ayudaTermux(null) })
        }
        l.add("Actualizar" to { cargar() })
        menu(nombreDe(r), l)
    }

    private fun menuElegidos(sel: List<Elem>) {
        val l = ArrayList<Pair<String, () -> Unit>>(); val e = sel[0]
        fun fin(f: () -> Unit): () -> Unit = { marcados.clear(); pintar(); f() }
        if (sel.size == 1) {
            if (e.dir) {
                l.add("Abrir en pestaña nueva" to fin { nuevaPestana(e.ruta) }); l.add("Abrir Termux aquí" to fin { termuxAqui(e.archivo) })
                l.add((if (e.ruta in favoritos) "Quitar de" else "Añadir a") + " favoritos" to fin { favorito(e.ruta) })
            } else {
                l.add("Abrir con..." to fin { abrirCon(e) })
                l += extras(e)
            }
            if (p.busqueda != null) l.add("Ir a su carpeta" to { e.archivo.parent?.let { ir(it) }; Unit })
            l.add("Copiar ruta" to { copiar(e.ruta) })
        }
        if (sel.size == 1) l.add(0, "Renombrar" to { renombrar(e) })
        l.add("Propiedades" to { propiedades(sel) })
        if (sel.size < adaptador.l.size) l.add("Seleccionar todo" to { marcados.addAll(adaptador.l.map { it.ruta }); pintar() })
        menu(if (sel.size == 1) e.nombre else "${sel.size} elementos", l)
    }

    private fun extras(e: Elem): List<Pair<String, () -> Unit>> = buildList {
        if (Termux.orden(e.archivo) != null) add("Ejecutar en Termux" to { termux(e) })
        if (e.tipo == Tipo.CODIGO || e.ext in setOf("txt", "md", "log", "csv") || e.tipo == Tipo.OTRO) add("Editar con nano en Termux" to { conTermux { Termux.lanzar(this@MainActivity, e.archivo.parentFile!!, "nano", e.archivo) } })
        add("Abrir Termux en su carpeta" to { termuxAqui(e.archivo.parentFile!!) })
    }

    override fun menu(e: Elem) = menu(e.nombre, listOf<Pair<String, () -> Unit>>("🧰 Utilidades..." to { menu("Utilidades", util.para(listOf(e))) }) + extras(e) + listOf(
        "Copiar" to { guardarPorta(listOf(e.archivo), false); cerrarVista() }, "Mover" to { guardarPorta(listOf(e.archivo), true); cerrarVista() },
        "Copiar ruta" to { copiar(e.ruta) }, "Propiedades" to { propiedades(listOf(e)) }, "Borrar" to { tirar(listOf(e)) }))

    private fun menuPapelera(e: Elem) = menu(e.nombre, listOf("Restaurar en ${File(e.extra).parent}" to { restaurar(listOf(e)) }, "Eliminar para siempre" to { eliminar(listOf(e)) }))

    private fun pedirNombre(t: String, ini: String, f: (String) -> Unit) {
        val c = EditText(this).apply { setText(ini); setSingleLine(); setTextColor(K_TEXT); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS; setSelection(0, ini.lastIndexOf('.').takeIf { it > 0 } ?: ini.length) }
        val d = AlertDialog.Builder(this).setTitle(t).setView(FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(c) }).setPositiveButton("Aceptar", null).setNegativeButton("Cancelar", null).create()
        d.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        d.show(); c.requestFocus()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { val n = c.text.toString().trim(); val m = nombreMalo(n); if (m != null) c.error = m else { d.dismiss(); f(n) } }
    }

    // ------------------------------------------------------------- operaciones
    private fun guardarPorta(l: List<File>, corta: Boolean) { porta = l; cortar = corta; marcados.clear(); pintar(); avisar("Ve a la carpeta de destino y pulsa «Pegar aquí»") }

    private fun pegar() {
        val l = porta.filter { it.exists() }; val d = File(p.ruta); val c = cortar
        if (l.isEmpty()) { avisar("Esos archivos ya no están"); porta = emptyList(); pintar(); return }
        trabajar(if (c) "Moviendo" else "Copiando") { t -> if (c) t.mover(l, d) else t.copiar(l, d); ui.post { porta = emptyList(); pintar() }; if (c) "Movido" else "Copiado" }
    }

    private fun renombrar(e: Elem) = pedirNombre("Renombrar", e.nombre) { n ->
        val d = File(e.archivo.parentFile, n)
        if (n == e.nombre) return@pedirNombre
        // En la memoria del teléfono, «Foto» y «foto» son el mismo nombre
        if (d.exists() && !n.equals(e.nombre, true)) avisar("Ya existe otro con ese nombre")
        else if (e.archivo.renameTo(d)) { marcados.clear(); if (p.busqueda != null) quitarDeLista(listOf(e)) else cargar() } else avisar("No se pudo renombrar")
    }

    private fun quitarDeLista(l: List<Elem>) { val r = l.map { it.ruta }.toSet(); p.elems = p.elems.filter { it.ruta !in r }; marcados.clear(); if (p.busqueda != null) pintar() else cargar() }

    private fun tirar(l: List<Elem>) = confirmar(if (l.size == 1) "¿Mover «${l[0].nombre}» a la papelera?" else "¿Mover ${l.size} elementos a la papelera?") {
        trabajar("Borrando") { papelera.tirar(l.map { it.archivo }); ui.post { if (vista != null) cerrarVista(); quitarDeLista(l) }; "En la papelera" }
    }
    private fun restaurar(l: List<Elem>) = trabajar("Restaurando") { l.forEach { papelera.restaurar(it) }; "Restaurado" }
    private fun eliminar(l: List<Elem>) = confirmar((if (l.size == 1) "¿Eliminar «${l[0].nombre}» para siempre?" else "¿Eliminar ${l.size} elementos para siempre?") + "\nNo se puede deshacer.") {
        trabajar("Eliminando") { papelera.eliminar(l); "Eliminado" }
    }
    override fun extraer(e: Elem, solo: String?) = util.extraer(e.archivo, solo)
    override fun descifrar(e: Elem) = util.descifrar(listOf(e.archivo))
    override fun editar(e: Elem) {
        editor = Editor(this, e.archivo, this).also { it.setOnApplyWindowInsetsListener { w, i -> margenes(w, i); i }; raiz.addView(it, FrameLayout.LayoutParams(LLENO, LLENO)); it.requestApplyInsets() }
    }
    override fun cerrarEditor(guardado: File?) { editor?.let { it.cerrar(); raiz.removeView(it) }; editor = null; if (guardado != null) { if (vista != null) cerrarVista(); desmarcar() } }

    // Para las herramientas
    private val util by lazy { Herramientas(this) }
    private var elegido: ((Uri) -> Unit)? = null
    override fun elegir(mime: String, f: (Uri) -> Unit) {
        elegido = f
        try { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType(mime).addCategory(Intent.CATEGORY_OPENABLE), 7) } catch (_: ActivityNotFoundException) { avisar("No hay selector de archivos") }
    }
    @Deprecated("Deprecated in Java")
    override fun onActivityResult(c: Int, r: Int, d: Intent?) { @Suppress("DEPRECATION") super.onActivityResult(c, r, d); val f = elegido; elegido = null; if (c == 7 && r == RESULT_OK) d?.data?.let { f?.invoke(it) } }
    internal fun desmarcar() { marcados.clear(); cargar() }
    internal fun recargar() = cargar()
    internal fun carpetaActual() = if (p.ruta == PAPELERA) null else File(p.ruta)
    internal fun aPapelera(l: List<File>) = papelera.tirar(l)

    /** Hace [f] fuera del hilo principal, con avance y botón de cancelar. Devuelve el aviso final. */
    internal fun trabajar(t: String, f: (Tarea) -> String) {
        val barra = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { isIndeterminate = true; max = 1000 }
        val txt = texto("Preparando...", 13f, K_DIM).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.MIDDLE }
        val tarea = Tarea { h, total, n -> ui.post { barra.isIndeterminate = false; if (total > 0) barra.progress = (h * 1000 / total).toInt(); txt.text = "$n\n${bytes(h)} de ${bytes(total)}" } }
        val d = AlertDialog.Builder(this).setTitle(t).setCancelable(false).setNegativeButton("Cancelar") { _, _ -> tarea.parar.set(true) }
            .setView(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(14), dp(22), 0); addView(txt); addView(barra) }).create()
        val enseña = Runnable { if (!isFinishing) d.show() }
        ui.postDelayed(enseña, 350)      // si es rápido, ni se ve
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        obra.execute {
            val m = try { f(tarea) } catch (e: Exception) { if (e is Cancelada) "Cancelado" else "No se pudo: ${e.message ?: "error"}" }
            ui.post { ui.removeCallbacks(enseña); if (d.isShowing) d.dismiss(); window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); if (!isDestroyed) { if (m.isNotEmpty()) avisar(m); cargar() } }
        }
    }

    private fun propiedades(l: List<Elem>) {
        if (l.isEmpty()) return
        val e = l[0]; val uno = l.size == 1; val x = AtomicBoolean()
        val base = if (uno) "Ruta: ${e.ruta}\nTipo: ${e.tipo.palabra}\nModificado: ${fechaTexto(e.fecha)}\n" else "${l.size} elementos\n"
        val t = texto(base + "Tamaño: calculando...", 14f).apply { setPadding(dp(24), dp(12), dp(24), 0); setTextIsSelectable(true) }
        val d = AlertDialog.Builder(this).setTitle(if (uno) e.nombre else "Propiedades").setView(ScrollView(this).apply { addView(t) }).setPositiveButton("Cerrar", null).setOnDismissListener { x.set(true) }
        if (uno && !e.dir) d.setNeutralButton("SHA-256", null)
        val v = d.show()
        v.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener { b ->
            b.isEnabled = false
            Thread { val h = try { sha256(e.archivo, x) } catch (_: IOException) { "no se pudo leer" }; ui.post { t.append("\nSHA-256: $h") } }.start()
        }
        Thread {
            var nf = 0; var nd = 0; var b = 0L
            val cola = ArrayDeque(l.map { it.archivo })
            while (cola.isNotEmpty() && !x.get()) { val f = elemDe(cola.removeFirst()) ?: continue; if (f.dir) { nd++; f.archivo.listFiles()?.let { cola.addAll(it) } } else { nf++; b += f.tam } }
            ui.post { t.text = base + "Tamaño: ${bytes(b)} (${fmt("%,d", b)} bytes)" + if (nd > 0) "\nContiene: $nf archivos y ${nd - l.count { it.dir }} carpetas" else "" }
        }.start()
    }

    // ------------------------------------------------------------- otras apps y Termux
    private fun abrir(i: Intent): Boolean = try { startActivity(i); true } catch (_: ActivityNotFoundException) { false } catch (_: SecurityException) { false }

    override fun abrirCon(e: Elem) {
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(Proveedor.uri(e.archivo), mime(e.archivo)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (!abrir(if (e.ext == "apk") i else Intent.createChooser(i, e.nombre))) avisar("No hay app para abrirlo")
    }
    override fun compartir(e: Elem) = compartir(listOf(e))
    private fun compartir(l: List<Elem>) {
        val u = ArrayList(l.map { Proveedor.uri(it.archivo) })
        val t = l.map { mime(it.archivo) }.distinct().singleOrNull() ?: "*/*"
        val i = if (u.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, u[0]) else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, u)
        i.type = t; i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        i.clipData = ClipData.newRawUri("", u[0]).apply { u.drop(1).forEach { addItem(ClipData.Item(it)) } }
        if (!abrir(Intent.createChooser(i, "Compartir"))) avisar("No se pudo compartir")
    }

    private fun conTermux(f: () -> Unit) {
        when {
            !Termux.instalado(this) -> avisar("Termux no está instalado (búscalo en F-Droid)")
            !Termux.permitido(this) -> { trasTermux = f; requestPermissions(arrayOf(Termux.PERMISO), PEDIR_TERMUX) }
            !prefs.getBoolean("termux", false) -> ayudaTermux(f)
            else -> try { f(); if (!prefs.getBoolean("termuxAviso", false)) { prefs.edit().putBoolean("termuxAviso", true).apply(); Toast.makeText(this, "¿No se abrió en la carpeta? Mantén pulsado el botón Termux para prepararlo", Toast.LENGTH_LONG).show() } } catch (e: Exception) { avisar("Termux no respondió: ${e.message}") }
        }
    }

    private fun ayudaTermux(f: (() -> Unit)?) {
        val d = AlertDialog.Builder(this).setTitle("Preparar Termux").setMessage("Solo una vez: Termux tiene que aceptar órdenes de otras apps y poder ver tus archivos.\n\n1. Pulsa «Copiar y abrir»\n2. En Termux, mantén pulsado, elige «Paste» y pulsa Intro\n3. Acepta el permiso de archivos y vuelve aquí\n\n" +
            "Con esto, las apps a las que des el permiso «ejecutar comandos en Termux» podrán usarlo. Puedes deshacerlo quitando la línea allow-external-apps de ~/.termux/termux.properties.")
            .setPositiveButton("Ya lo hice") { _, _ -> prefs.edit().putBoolean("termux", true).apply(); f?.let { conTermux(it) } }
            .setNeutralButton("Copiar y abrir", null).setNegativeButton("Cancelar", null).show()
        // La ventana sigue aquí al volver de Termux; antes de copiar no se puede dar por hecho
        val ya = d.getButton(AlertDialog.BUTTON_POSITIVE).apply { isEnabled = false; alpha = 0.4f }
        d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            copiar(Termux.PREPARAR); ya.isEnabled = true; ya.alpha = 1f
            if (!Termux.instalado(this) || !Termux.abrir(this)) avisar("Termux no está instalado (búscalo en F-Droid)")
        }
    }

    private fun termuxAqui(d: File) = conTermux { Termux.lanzar(this, d) }
    override fun termux(e: Elem) {
        val o = Termux.orden(e.archivo) ?: return
        confirmar("¿Ejecutar «${e.nombre}» con $o en Termux?\n\nHazlo solo si sabes qué hace: podrá tocar tus archivos.") { conTermux { Termux.lanzar(this, e.archivo.parentFile!!, o, e.archivo) } }
    }

    // ------------------------------------------------------------- varios
    override fun cerrarVista() { vista?.let { it.cerrar(); raiz.removeView(it) }; vista = null; cargar() }
    override fun cambio() = cargar()
    override fun avisar(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()
    override fun confirmar(t: String, si: () -> Unit) { AlertDialog.Builder(this).setMessage(t).setPositiveButton("Sí") { _, _ -> si() }.setNegativeButton("No", null).show() }
    private fun copiar(t: String) { getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Explorador", t)); if (Build.VERSION.SDK_INT < 33) avisar("Copiado") }
    private fun teclado(si: Boolean) { val m = getSystemService(InputMethodManager::class.java); if (si) campo.post { m.showSoftInput(campo, 0) } else { m.hideSoftInputFromWindow(raiz.windowToken, 0); campo.clearFocus() } }
}
