// Busca al escribir en toda la memoria del móvil, por nombre, tipo, tamaño y fecha, y también dentro de los documentos.
package com.tiosistemas.buscador

import android.graphics.Bitmap
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** El índice vive fuera de la pantalla para no repetirlo al girar el móvil. */
object Indice { @Volatile var todo: List<Nodo> = emptyList(); @Volatile var cuando = 0L; @Volatile var ms = 0L }

class MainActivity : Pantalla() {
    override val nombre = "Buscador"; override val version = "1.0"; override val nombres = listOf("Archivos", "Dentro", "Carpetas")
    private lateinit var caja: EditText; private lateinit var fTipos: View; private lateinit var bOrden: TextView; private val bTipos = ArrayList<TextView>(); private var texto = ""; private var tipo: Tipo? = null; private var orden = Orden.FECHA; private var leyendo = false; private var avance = ""
    private var salen = listOf<Nodo>(); private var total = 0; private var pesan = 0L; private var error = ""; private var tarda = 0.0; private val hilo = Executors.newSingleThreadExecutor(); @Volatile private var turno = 0
    private var dentros = listOf<Pair<Nodo, String>>(); private var buscado = ""; @Volatile private var leeDentro = false; private var ocultos = false

    override fun onCreate(s: Bundle?) { orden = Orden.entries.firstOrNull { it.name == prefs().getString("orden", "") } ?: Orden.FECHA; ocultos = prefs().getBoolean("ocultos", false); super.onCreate(s) }
    override fun onResume() { super.onResume(); if (veArchivos() && (Indice.todo.isEmpty() || System.currentTimeMillis() - Indice.cuando > 20_000)) indexa() else busca() }
    override fun onDestroy() { super.onDestroy(); leeDentro = false; turno++; hilo.shutdownNow() }
    override fun onRequestPermissionsResult(n: Int, p: Array<String>, r: IntArray) { super.onRequestPermissionsResult(n, p, r); if (veArchivos()) indexa() }

    private fun indexa() { if (leyendo) return; leyendo = true; ponCabeza()
        thread { val t = System.nanoTime(); val l = ArrayList<Nodo>(); for (r in raices()) l += recorre(r, van = { n -> h.post { avance = "Leyendo la memoria… $n"; ponCabeza() } }).todo(); Indice.ms = (System.nanoTime() - t) / 1_000_000; Indice.todo = l; Indice.cuando = System.currentTimeMillis(); h.post { leyendo = false; avance = ""; busca() } } }

    /** Busca en otro hilo; si sigues escribiendo, la búsqueda vieja se tira. */
    private fun busca() { if (isDestroyed) return; val yo = ++turno; val tx = texto; val ti = tipo; val o = orden; val oc = ocultos; val carpetas = hoja == 2
        hilo.execute { if (yo != turno) return@execute; val t = System.nanoTime(); val c = Consulta(tx); if (ti != null && !carpetas) c.tipo = ti; if (c.solo == 0) c.solo = if (carpetas) 2 else 1; val l = if (c.error.isEmpty()) Indice.todo.filter { (oc || !it.oculto) && c.va(it) } else emptyList(); if (yo != turno) return@execute; val r = ordena(l, o).take(TOPE); val p = l.sumOf { it.tam }; val ms = (System.nanoTime() - t) / 1e6
            h.post { if (yo == turno) { salen = r; total = l.size; pesan = p; error = c.error; tarda = ms; pinta() } } } }

    // ------------------------------------------------------------------ pintar
    override fun ponControles(l: LinearLayout) { val q = Piel.hoy
        caja = EditText(this).apply { textSize = 15f; typeface = q.letra; setTextColor(q.tinta); setHintTextColor(q.gris); setSingleLine(); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS; imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI; minHeight = dp(50); setPadding(dp(12), 0, dp(12), 0); background = forma(q.claro, q.linea); setText(texto); setSelection(texto.length)
            setOnEditorActionListener { _, _, _ -> cierraTeclado(); if (hoja == 1) buscaDentro(); true }
            addTextChangedListener(object : TextWatcher { override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun afterTextChanged(s: Editable?) { if (texto != s.toString()) { texto = s.toString(); lista.setSelection(0); busca() } } }) }
        l.addView(LinearLayout(this).apply { addView(caja, LinearLayout.LayoutParams(0, JUSTO, 1f)); addView(boton("✕") { caja.setText(""); tipo = null; busca() }.apply { contentDescription = "Borrar la búsqueda"; minWidth = dp(48) }, LinearLayout.LayoutParams(JUSTO, LLENO).apply { leftMargin = dp(6) }) })
        bTipos.clear(); val f = LinearLayout(this); bOrden = boton("") { elige("Ordenar por", Orden.entries.map { o -> o.titulo to { orden = o; prefs().edit().putString("orden", o.name).apply(); lista.setSelection(0); busca() } }) }; f.addView(bOrden)
        for (t in listOf<Tipo?>(null) + Tipo.entries.filter { it != Tipo.OTRO }) bTipos += boton(t?.titulo?.removePrefix("Instaladores ") ?: "Todo") { tipo = t; lista.setSelection(0); busca() }.also { b -> b.tag = t; f.addView(b, LinearLayout.LayoutParams(JUSTO, JUSTO).apply { leftMargin = dp(6) }) }
        fTipos = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(f) }; l.addView(fTipos, LinearLayout.LayoutParams(LLENO, JUSTO).apply { topMargin = dp(6) }) }
    override fun cuidaControles() { controles.ve(pila.isEmpty() && sel.isEmpty() && veArchivos()); fTipos.ve(hoja != 1); bOrden.text = "↕ ${orden.titulo}"; bTipos.forEach { it.ve(hoja == 0); val si = it.tag == tipo; it.isSelected = si; it.setTextColor(if (si) Piel.hoy.fondo else Piel.hoy.tinta); it.background = forma(if (si) Piel.hoy.tinta else Piel.hoy.claro, Piel.hoy.linea) }; caja.hint = when (hoja) { 1 -> "Texto dentro de los documentos"; 2 -> "Nombre de la carpeta"; else -> "Nombre del archivo" } }
    override fun cabeza(): Pair<String, String> { val p = pila.lastOrNull(); return if (p is Nodo) p.nombre to if (p.dir) "Carpeta · ${cuantos(p.cuantos, "archivo")}" else p.tipo.titulo else nombre to avance.ifEmpty { if (!veArchivos()) "Encuentra cualquier archivo de tu móvil" else if (leyendo && Indice.todo.isEmpty()) "Leyendo la memoria…" else if (hoja == 1) (if (buscado.isEmpty()) "Busca en textos, Word, Excel y PowerPoint" else "${dentros.size} con «$buscado»") else "${cuantos(total, if (hoja == 2) "carpeta" else "archivo")} · ${peso(pesan)} · ${if (tarda < 10) String.format(java.util.Locale.ROOT, "%.1f", tarda).replace('.', ',') else tarda.toInt()} ms" } }
    override fun nada() = if (Indice.todo.isEmpty() && veArchivos()) "Leyendo la memoria…" else error.ifEmpty { if (hoja == 1) (if (buscado.isEmpty()) "Escribe un texto y pulsa buscar en el teclado" else if (leeDentro) "Buscando…" else "Ningún documento lo contiene") else "No hay nada con eso.\nPrueba con menos palabras." }
    private fun carpeta(n: Nodo) = n.padre?.ruta.orEmpty().replaceFirst(Regex("^/storage/emulated/\\d+"), "Memoria").replaceFirst(Regex("^/storage/[^/]+"), "Tarjeta SD")
    private fun fila(n: Nodo, extra: String = "") = Fila(nuevo().mas(n.nombre, if (n.dir) color("amarillo") else Piel.hoy.tinta, true).mas("\n${carpeta(n)}", Piel.hoy.gris).mas("\n${if (n.dir) cuantos(n.cuantos, "archivo") + " · " else ""}${peso(n.tam)} · ${cuando(n.fecha)}", color("cian")).also { if (extra.isNotEmpty()) it.mas("\n$extra", color("amarillo")) }, icono = if (n.tipo == Tipo.FOTO || n.tipo == Tipo.VIDEO) n.ruta else null, id = if (n.dir) null else n) { entra(n) }
    override fun icono(de: Any, px: Int): Bitmap? = miniatura(de as String, px)

    override fun filas(): List<Fila> { val p = pila.lastOrNull(); val q = Piel.hoy; return when {
        !veArchivos() -> listOf(Fila(nuevo().mas("Primero déjame ver tus archivos\n", q.tinta, true).mas("Android te lleva a una pantalla con un interruptor: «Permitir acceso para gestionar todos los archivos». Actívalo y vuelve.\n\nBuscador no tiene permiso de internet: nada sale del móvil.", q.gris)), bot("Dar permiso") { pideArchivos() })
        p is Nodo -> detalle(p); hoja == 1 -> (if (leeDentro) listOf(bot("Parar") { leeDentro = false; pinta() }) else if (texto.isNotBlank() && texto != buscado) listOf(bot("Buscar «${texto.trim()}» dentro") { cierraTeclado(); buscaDentro() }) else emptyList()) + dentros.map { (n, t) -> fila(n, t) }
        else -> (if (texto.isEmpty() && tipo == null && hoja == 0) listOf(bot("Trucos para buscar") { ayuda() }) else emptyList()) + salen.map { fila(it) } + if (total > salen.size && salen.isNotEmpty()) listOf(Fila("Y ${total - salen.size} más. Escribe algo más para afinar.")) else emptyList() } }

    private fun detalle(n: Nodo): List<Fila> = ArrayList<Fila>().apply { val q = Piel.hoy; val f = File(n.ruta)
        add(Fila(nuevo().mas(n.nombre, q.tinta, true).mas("\n${carpeta(n)}\n${peso(n.tam)} · ${cuando(n.fecha)}", q.gris), icono = if (n.tipo == Tipo.FOTO || n.tipo == Tipo.VIDEO) n.ruta else null)); if (!f.exists()) { add(Fila(nuevo().mas("Ya no está ahí: se movió o se borró.", color("rojo")))); return@apply }
        if (!n.dir) { add(bot("Abrir") { lanza(abreCon(n.ruta)) }); add(bot("Compartir") { lanza(manda(listOf(n.ruta))) }) }
        n.padre?.let { c -> if (!n.dir && c.padre != null) add(bot("Ver su carpeta") { entra(c) }) }; add(bot("Copiar la ruta") { copia(n.ruta) }); if (!n.dir) add(bot("A la papelera") { tira(listOf(n)) })
        if (n.dir) { val l = n.hijos.sortedWith(compareByDescending<Nodo> { it.dir }.thenBy { llano(it.nombre) }); add(cab("Dentro (${l.size})")); for (x in l.take(TOPE)) add(fila(x)) } }

    override fun deSeleccion(): List<Pair<String, () -> Unit>> = listOf("Compartir" to { lanza(manda(sel.filterIsInstance<Nodo>().map { it.ruta })) }, "Papelera" to { tira(sel.filterIsInstance<Nodo>()) }, "Todos" to { sel.addAll(filas().mapNotNull { it.id }); pinta() })
    override fun deMenu(): List<Pair<String, () -> Unit>> = listOf("Trucos para buscar" to { ayuda() }, (if (ocultos) "No ver lo oculto" else "Ver también lo oculto") to { ocultos = !ocultos; prefs().edit().putBoolean("ocultos", ocultos).apply(); busca() }, "Leer la memoria otra vez" to { if (veArchivos()) indexa() })
    private fun ayuda() { dialogo().setTitle("Trucos").setMessage(TRUCOS).setPositiveButton("Entendido", null).show() }

    private fun tira(l: List<Nodo>) { if (l.isEmpty()) return; dialogo().setTitle("A la papelera").setMessage((if (l.size == 1) "«${l[0].nombre}»" else "${l.size} archivos") + ", ${peso(l.sumOf { it.tam })}.\n\nPuedes recuperarlo desde QueOcupa o Explorador. El espacio no se libera hasta vaciar la papelera.").setPositiveButton("Mover") { _, _ -> thread { val p = Papelera(raices()); val mal = ArrayList<String>(); val van = HashSet<Nodo>(); for (n in l) try { p.tira(File(n.ruta)); van += n } catch (e: Exception) { mal += e.message ?: n.nombre }
        h.post { van.forEach { it.quita() }; Indice.todo = Indice.todo.filter { it !in van }; dentros = dentros.filter { it.first !in van }; sel.clear(); pila.removeAll { it in van }; dice(if (mal.isEmpty()) "En la papelera" else "No pude con ${mal.size}: ${mal[0]}"); busca() } } }.setNegativeButton("Cancelar", null).show() }

    private fun buscaDentro() { val q = texto.trim(); if (q.length < 2) { dice("Escribe al menos 2 letras"); return }; if (leeDentro) return; leeDentro = true; buscado = q; dentros = emptyList(); val l = Indice.todo.filter { (ocultos || !it.oculto) && seLee(it) }.sortedByDescending { it.fecha }; val n = AtomicInteger(); val r = java.util.Collections.synchronizedList(ArrayList<Pair<Nodo, String>>()); val x = Executors.newFixedThreadPool(4)
        for (f in l) x.execute { if (leeDentro) { try { dentro(File(f.ruta), q) { leeDentro }?.let { r += f to it } } catch (_: OutOfMemoryError) {}; val k = n.incrementAndGet(); if (k % 25 == 0) h.post { if (leeDentro) { avance = "Leyendo $k de ${l.size} documentos · ${r.size} con «$q»"; dentros = synchronized(r) { r.toList() }; pinta() } } } }
        x.shutdown(); thread { x.awaitTermination(1, TimeUnit.HOURS); h.post { leeDentro = false; avance = ""; dentros = synchronized(r) { r.toList() }.sortedByDescending { it.first.fecha }; pinta() } }; avance = "Leyendo ${l.size} documentos…"; pinta() }

    private companion object { const val TOPE = 1000
        const val TRUCOS = """factura 2026
   las dos palabras, en cualquier orden
!copia
   que NO lleve «copia»
"mis fotos"
   frase con espacios
*.pdf   foto??.jpg
   comodines
ext:jpg;png
   por extensión
tam:>100mb   tam:1mb..10mb
   por tamaño
fecha:hoy   fecha:semana   fecha:2026-12
   por fecha (también ayer, mes, año)
tipo:video
   foto, video, audio, documentos…
ruta:whatsapp
   en el nombre de la carpeta
re:^IMG_\d+
   expresión regular

Se pueden juntar:
ruta:whatsapp tipo:video tam:>20mb

Deja pulsado un archivo para elegir varios.""" }
    override val limites = """PUEDE:
• Buscar en toda la memoria y en la tarjeta SD, sin importar tildes ni mayúsculas
• Buscar texto dentro de TXT, Word, Excel, PowerPoint, OpenDocument, EPUB y código

NO puede:
• Entrar en los datos privados de cada app (Android/data): Android lo prohíbe
• Leer dentro de PDF ni reconocer texto en fotos
• Avisar al instante de archivos nuevos: vuelve a leer la memoria cada vez que abres la app

Las miniaturas y carpetas ocultas (empiezan por punto) no salen; se activan en Más.

Lo que tiras va a la misma papelera que usa Explorador.

No tiene permiso de internet."""
}
