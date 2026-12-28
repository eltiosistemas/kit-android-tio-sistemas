// Enseña en qué se va la memoria: resumen, carpetas en mapa, archivos grandes y repetidos. Nada se borra sin preguntarte.
package com.tiosistemas.queocupa

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Process
import android.os.storage.StorageManager
import android.provider.Settings
import android.view.View
import android.widget.LinearLayout
import java.io.File
import java.io.IOException
import kotlin.concurrent.thread

class Medida(val paquete: String, val nombre: String, val app: Long, val datos: Long, val cache: Long) { val tam get() = app + datos }
/** Lo leído vive fuera de la pantalla para no repetirlo al girar el móvil. */
object Datos { @Volatile var arboles: List<Nodo> = emptyList(); @Volatile var todo: List<Nodo> = emptyList(); @Volatile var cuando = 0L; @Volatile var apps: List<Medida>? = null; @Volatile var tirados: List<Tirado> = emptyList(); @Volatile var grupos: List<Grupo>? = null; @Volatile var total = 0L; @Volatile var libre = 0L }

class MainActivity : Pantalla() {
    private enum class Sitio { APPS, PAPELERA }
    private class Lista(val titulo: String, val explica: String, val l: () -> List<Nodo>)
    override val nombre = "QueOcupa"; override val version = "1.0"; override val nombres = listOf("Resumen", "Carpetas", "Grandes", "Repetidos")
    private var leyendo = false; private var avance = ""; private var tipo: Tipo? = null; @Volatile private var compara = false; private lateinit var mapa: Mapa; private var trabaja = false

    override fun onResume() { super.onResume(); if (veArchivos() && !trabaja && !compara && (Datos.todo.isEmpty() || System.currentTimeMillis() - Datos.cuando > 20_000)) lee() else pinta() }
    override fun onDestroy() { super.onDestroy(); compara = false }
    override fun onRequestPermissionsResult(n: Int, p: Array<String>, r: IntArray) { super.onRequestPermissionsResult(n, p, r); if (veArchivos()) lee() }

    private fun lee() { if (leyendo) return; leyendo = true; pinta()
        thread { val g = getSystemService(StorageStatsManager::class.java); try { Datos.total = g.getTotalBytes(StorageManager.UUID_DEFAULT); Datos.libre = g.getFreeBytes(StorageManager.UUID_DEFAULT) } catch (_: IOException) {}
            val a = raices().map { r -> recorre(r, van = { n -> h.post { avance = "Midiendo… $n archivos"; ponCabeza() } }) }; val t = a.flatMap { it.todo() }; val p = Papelera(raices()).ver(); val m = if (veUso()) apps() else null
            h.post { val vivos = t.toHashSet(); val nuevos = Datos.grupos?.mapNotNull { g -> g.l.filter { it in vivos }.takeIf { it.size > 1 }?.let { Grupo(it) } }; Datos.arboles = a; Datos.todo = t; Datos.tirados = p; Datos.apps = m; Datos.grupos = nuevos; Datos.cuando = System.currentTimeMillis(); leyendo = false; avance = ""
                // Las páginas abiertas apuntan al árbol viejo: se cambian por las nuevas
                val por = (t + a).associateBy { it.ruta }; val q = pila.mapNotNull { if (it is Nodo) por[it.ruta] else it }; pila.clear(); pila.addAll(q); pinta() } } }

    // ------------------------------------------------------------------ apps
    @Suppress("DEPRECATION") private fun veUso() = getSystemService(AppOpsManager::class.java).checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName) == AppOpsManager.MODE_ALLOWED
    private fun apps(): List<Medida> { val s = getSystemService(StorageStatsManager::class.java); return packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0).map { it.activityInfo.applicationInfo }.distinctBy { it.packageName }.mapNotNull { a -> try { s.queryStatsForPackage(StorageManager.UUID_DEFAULT, a.packageName, Process.myUserHandle()).let { Medida(a.packageName, a.loadLabel(packageManager).toString(), it.appBytes, it.dataBytes, it.cacheBytes) } } catch (_: PackageManager.NameNotFoundException) { null } catch (_: IOException) { null } catch (_: SecurityException) { null } }.sortedByDescending { it.tam } }

    // ------------------------------------------------------------------ pintar
    override fun ponControles(l: LinearLayout) { mapa = Mapa(this) { entra(it) }; l.addView(mapa, LinearLayout.LayoutParams(LLENO, dp(250))) }
    private fun carpetaVista(): Nodo? = pila.lastOrNull().let { p -> if (p is Nodo) p.takeIf { it.dir } else if (p == null && hoja == 1) Datos.arboles.firstOrNull() else null }
    override fun cuidaControles() { val c = carpetaVista(); val si = c != null && c.tam > 0 && sel.isEmpty(); mapa.ve(si); if (si) mapa.pon(c) }
    override fun cabeza(): Pair<String, String> { val p = pila.lastOrNull(); val s = avance.ifEmpty { if (leyendo) "Midiendo…" else "" }; return when (p) {
        is Nodo -> nom(p) to s.ifEmpty { "${peso(p.tam)}${if (p.dir) " · ${cuantos(p.cuantos, "archivo")}" else ""}" }; is Lista -> p.titulo to s.ifEmpty { p.l().let { "${cuantos(it.size, "archivo")} · ${peso(it.sumOf { n -> n.tam })}" } }; Sitio.APPS -> "Apps" to s.ifEmpty { "Lo que ocupa cada una" }; Sitio.PAPELERA -> "Papelera" to s.ifEmpty { "${cuantos(Datos.tirados.size, "cosa")} · ${peso(Datos.tirados.sumOf { it.tam })}" }
        else -> nombre to s.ifEmpty { if (!veArchivos()) "Mira en qué se va tu memoria" else "${cuantos(Datos.todo.count { !it.dir }, "archivo")} · ${peso(Datos.arboles.sumOf { it.tam })}" } } }
    override fun nada() = if (Datos.todo.isEmpty() && veArchivos()) "Midiendo…" else if (pila.lastOrNull() == Sitio.PAPELERA) "La papelera está vacía" else "No hay nada"
    private fun nom(n: Nodo) = if (n.padre == null) (if ("/emulated/" in n.nombre) "Memoria del móvil" else "Tarjeta SD") else n.nombre
    private fun sitio(n: Nodo) = n.padre?.ruta.orEmpty().replaceFirst(Regex("^/storage/emulated/\\d+"), "Memoria").replaceFirst(Regex("^/storage/[^/]+"), "Tarjeta SD")
    private fun mini(n: Nodo) = if (!n.dir && (n.tipo == Tipo.FOTO || n.tipo == Tipo.VIDEO)) n.ruta else null
    private fun fila(n: Nodo, mayor: Long, extra: String = "") = Fila(nuevo().mas(if (n.dir) "▸ " else "", Piel.hoy.gris).mas(nom(n), Piel.hoy.tinta, true).mas("  ${peso(n.tam)}", tono(domina(n)), true).mas(if (n.dir) "\n${cuantos(n.cuantos, "archivo")}" else "\n${sitio(n)} · ${cuando(n.fecha, "dd/MM/yyyy")}", Piel.hoy.gris).also { if (extra.isNotEmpty()) it.mas("\n$extra", color("verde")) }, icono = mini(n), id = if (n.dir) null else n, barra = if (mayor > 0) n.tam.toFloat() / mayor else 0f, tono = tono(domina(n))) { entra(n) }
    override fun icono(de: Any, px: Int): Bitmap? = (de as String).let { s -> if (s.startsWith("app:")) packageManager.getApplicationIcon(s.substring(4)).let { d -> Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888).also { d.setBounds(0, 0, px, px); d.draw(Canvas(it)) } } else miniatura(s, px) }

    override fun filas(): List<Fila> { val p = pila.lastOrNull(); val q = Piel.hoy; if (!veArchivos()) return listOf(Fila(nuevo().mas("Primero déjame ver tus archivos\n", q.tinta, true).mas("Android te lleva a una pantalla con un interruptor: «Permitir acceso para gestionar todos los archivos». Actívalo y vuelve.\n\nQueOcupa no tiene permiso de internet, y no borra nada sin preguntarte.", q.gris)), bot("Dar permiso") { pideArchivos() })
        if (Datos.todo.isEmpty()) return emptyList()
        return when (p) { is Nodo -> if (p.dir) carpeta(p) else archivo(p); is Lista -> { val l = p.l().sortedByDescending { it.tam }; listOf(Fila(nuevo().mas(p.explica, q.gris).mas("\nDeja pulsado uno para elegir varios.", q.gris))) + l.take(TOPE).map { fila(it, l[0].tam) } }; Sitio.APPS -> deApps(); Sitio.PAPELERA -> papelera(); else -> when (hoja) { 0 -> resumen(); 1 -> Datos.arboles.firstOrNull()?.let { carpeta(it) }.orEmpty() + Datos.arboles.drop(1).map { fila(it, 0) }; 2 -> grandes(); else -> repes() } } }

    private fun resumen(): List<Fila> = ArrayList<Fila>().apply { val q = Piel.hoy; val total = Datos.total; val libre = Datos.libre; val usado = total - libre
        val interno = Datos.arboles.firstOrNull(); val mios = interno?.tam ?: 0; val pap = Datos.tirados.sumOf { it.tam }
        if (total > 0) add(Fila(nuevo().mas("Libre: ${peso(libre)}", if (libre < total / 10) color("rojo") else color("verde"), true).mas("\nUsado ${peso(usado)} de ${peso(total)} (${usado * 100 / total} %)", q.tinta), barra = usado.toFloat() / total, tono = if (libre < total / 10) color("rojo") else color("verde")))
        add(cab("Tus archivos")); val por = Datos.todo.filter { !it.dir }.groupBy { it.tipo }; val mayor = por.values.maxOfOrNull { l -> l.sumOf { it.tam } } ?: 0
        for ((t, l) in por.entries.sortedByDescending { e -> e.value.sumOf { it.tam } }) { val s = l.sumOf { it.tam }; add(Fila(nuevo().mas(t.titulo, q.tinta, true).mas("  ${peso(s)}", tono(t), true).mas("\n${cuantos(l.size, "archivo")}", q.gris), barra = s.toFloat() / mayor, tono = tono(t)) { entra(Lista(t.titulo, "De mayor a menor.") { Datos.todo.filter { !it.dir && it.tipo == t } }) }) }
        val resto = (usado - mios - pap).coerceAtLeast(0); val m = Datos.apps; add(cab("Lo demás")); add(Fila(nuevo().mas("Apps y Android", q.tinta, true).mas("  ${peso(resto)}", color("cian"), true).mas(if (m == null) "\nToca para ver cuánto ocupa cada app" else "\nTus apps suman ${peso(m.sumOf { it.tam })}. El resto es Android y carpetas privadas", q.gris)) { entra(Sitio.APPS) })
        add(Fila(nuevo().mas("Papelera", q.tinta, true).mas("  ${peso(pap)}", if (pap > 0) color("rojo") else q.gris, true).mas(if (pap > 0) "\nSigue ocupando sitio hasta que la vacíes" else "\nVacía", q.gris)) { entra(Sitio.PAPELERA) })
        val i = ideas(Datos.todo, System.currentTimeMillis()); if (i.isNotEmpty()) { add(cab("Por dónde empezar a limpiar")); for (x in i) add(Fila(nuevo().mas(x.titulo, q.tinta, true).mas("  ${peso(x.tam)}", color("amarillo"), true).mas("\n${cuantos(x.l.size, "archivo")}. ${x.explica}", q.gris)) { entra(Lista(x.titulo, x.explica) { ideas(Datos.todo, System.currentTimeMillis()).firstOrNull { it.titulo == x.titulo }?.l.orEmpty() }) }) } }

    private fun carpeta(c: Nodo): List<Fila> { val l = c.hijos.sortedByDescending { it.tam }; val m = l.firstOrNull()?.tam ?: 0; return l.take(TOPE).map { fila(it, m) } + if (l.size > TOPE) listOf(Fila("Y ${l.size - TOPE} más pequeños.")) else emptyList() }
    private fun grandes(): List<Fila> { val l = Datos.todo.filter { !it.dir && (tipo == null || it.tipo == tipo) }.sortedByDescending { it.tam }.take(300); return listOf(bot("Ver: ${tipo?.titulo ?: "Todo"} (cambiar)") { elige("Ver", (listOf<Tipo?>(null) + Tipo.entries).map { t -> (t?.titulo ?: "Todo") to { tipo = t; pinta(); lista.setSelection(0) } }) }) + l.map { fila(it, l[0].tam) } }
    private fun archivo(n: Nodo): List<Fila> = ArrayList<Fila>().apply { val q = Piel.hoy; add(Fila(nuevo().mas(n.nombre, q.tinta, true).mas("\n${sitio(n)}\n${peso(n.tam)} · ${cuando(n.fecha)}", q.gris), icono = mini(n))); if (!File(n.ruta).exists()) { add(Fila(nuevo().mas("Ya no está ahí.", color("rojo")))); return@apply }; add(bot("Abrir") { lanza(abreCon(n.ruta)) }); add(bot("Compartir") { lanza(manda(listOf(n.ruta))) }); n.padre?.let { c -> add(bot("Ver su carpeta") { entra(c) }) }; add(bot("A la papelera") { tira(listOf(n)) }) }

    private fun repes(): List<Fila> = ArrayList<Fila>().apply { val q = Piel.hoy; val g = Datos.grupos
        if (compara) { add(bot("Parar") { compara = false; pinta() }); return@apply }
        if (g == null) { add(Fila(nuevo().mas("Busca archivos idénticos\n", q.tinta, true).mas("Compara el contenido, no el nombre: solo salen los que son iguales byte a byte. Dos fotos parecidas no cuentan.", q.gris))); add(bot("Buscar repetidos") { comparar() }); return@apply }
        add(Fila(nuevo().mas(if (g.isEmpty()) "No hay repetidos" else "Puedes recuperar ${peso(g.sumOf { it.sobra })}", q.tinta, true).mas(if (g.isEmpty()) "" else "\n${cuantos(g.sumOf { it.l.size - 1 }, "copia")} de ${cuantos(g.size, "archivo")}. Siempre se queda uno.", q.gris)))
        if (g.isNotEmpty()) add(bot("Elegir todas las copias que sobran") { sel.clear(); sel.addAll(g.take(TOPE).flatMap { it.copias }); pinta() }); add(bot("Buscar otra vez") { comparar() })
        for (x in g.take(TOPE)) { add(cab("${x.l.size} iguales de ${peso(x.tam)}")); val b = x.buena; for (n in listOf(b) + x.copias) add(fila(n, 0, if (n === b) "Esta se queda" else "")) } }
    private fun comparar() { if (compara || leyendo) return; compara = true; val l = Datos.todo; avance = "Comparando…"; pinta(); thread { var u = 0L; val g = repetidos(l, sigue = { compara }, van = { a, b -> val t = System.currentTimeMillis(); if (t - u > 300) { u = t; h.post { if (compara) { avance = "Comparando… ${if (b > 0) a * 100 / b else 0} % de ${peso(b)}"; ponCabeza() } } } }); h.post { if (compara) Datos.grupos = g; compara = false; avance = ""; pinta() } } }

    private fun deApps(): List<Fila> { val q = Piel.hoy; val m = Datos.apps ?: return listOf(Fila(nuevo().mas("Falta un permiso\n", q.tinta, true).mas("Android pide que actives tú el «Acceso a datos de uso» para decir cuánto ocupa cada app. Es opcional.\n\nSi sale en gris: Ajustes > Apps > QueOcupa > ⋮ > Permitir ajustes restringidos.", q.gris)), bot("Dar permiso") { Datos.cuando = 0; lanza(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:$packageName")), Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }, bot("Ver el almacenamiento de Android") { lanza(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)) })
        return listOf(Fila(nuevo().mas("Toca una para ir a sus ajustes: ahí se borra su caché o se desinstala.", q.gris))) + m.map { a -> Fila(nuevo().mas(a.nombre, q.tinta, true).mas("  ${peso(a.tam)}", color("cian"), true).mas("\nApp ${peso(a.app)} · datos ${peso(a.datos)}${if (a.cache > 1_000_000) " (caché ${peso(a.cache)})" else ""}", q.gris), icono = "app:" + a.paquete, barra = a.tam.toFloat() / m[0].tam, tono = color("cian")) { Datos.cuando = 0; lanza(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${a.paquete}"))) } } }
    private fun papelera(): List<Fila> { val q = Piel.hoy; val l = Datos.tirados; if (l.isEmpty()) return emptyList(); return listOf(Fila(nuevo().mas("Es la misma papelera que usan Explorador y Buscador. Toca algo para recuperarlo.", q.gris)), bot("Vaciar la papelera (${peso(l.sumOf { it.tam })})") { vacia(l) }) + l.map { t -> Fila(nuevo().mas(t.f.name, q.tinta, true).mas("  ${peso(t.tam)}", color("rojo"), true).mas("\nEstaba en ${File(t.origen).parent.orEmpty().replaceFirst(Regex("^/storage/emulated/\\d+"), "Memoria")}\nTirado el ${cuando(t.cuando)}", q.gris), icono = if (Tipo.de(t.f.name) in setOf(Tipo.FOTO, Tipo.VIDEO) && t.f.isFile) t.f.path else null) { elige(t.f.name, listOf("Recuperar" to { faena("Recuperado") { Papelera(raices()).restaura(t); Unit } }, "Borrar para siempre" to { vacia(listOf(t)) })) } } }

    override fun deSeleccion(): List<Pair<String, () -> Unit>> = listOf<Pair<String, () -> Unit>>("Papelera ${peso(sel.filterIsInstance<Nodo>().sumOf { it.tam })}" to { tira(sel.filterIsInstance<Nodo>()) }, "Compartir" to { lanza(manda(sel.filterIsInstance<Nodo>().take(100).map { it.ruta })); Unit }) + if (hoja == 3 && pila.isEmpty()) emptyList() else listOf<Pair<String, () -> Unit>>("Todos" to { sel.addAll(filas().mapNotNull { it.id }); pinta() })
    override fun deMenu(): List<Pair<String, () -> Unit>> = listOf("Medir otra vez" to { if (veArchivos() && !trabaja && !compara) lee(); Unit }, "Papelera" to { if (veArchivos()) entra(Sitio.PAPELERA) })

    // ------------------------------------------------------------------ tirar y borrar
    private fun faena(bien: String, hace: () -> Unit) { if (trabaja) return; trabaja = true; avance = "Un momento…"; ponCabeza(); thread { val e = try { hace(); "" } catch (x: Exception) { x.message ?: "No se pudo" }; h.post { trabaja = false; avance = ""; sel.clear(); dice(e.ifEmpty { bien }); Datos.cuando = 0; lee() } } }
    private fun tira(l: List<Nodo>) { if (l.isEmpty() || trabaja) return; val sin = seQuedanSin(Datos.grupos.orEmpty(), l.toSet()); val deRepes = hoja == 3 && pila.isEmpty()
        dialogo().setTitle("A la papelera").setMessage((if (l.size == 1) "«${l[0].nombre}»" else "${l.size} archivos") + ", ${peso(l.sumOf { it.tam })}." + (if (sin.isNotEmpty()) "\n\nOJO: de ${cuantos(sin.size, "archivo")} has elegido TODAS las copias, no quedaría ninguna." else "") + "\n\nPuedes recuperarlos desde la papelera. El sitio se libera al vaciarla.").setPositiveButton("Mover") { _, _ ->
            faena("En la papelera: ${peso(l.sumOf { it.tam })}") { val p = Papelera(raices()); val mal = ArrayList<String>()
                for (n in l) try { if (!igual(n)) throw IOException("${n.nombre} ha cambiado"); if (deRepes && sin.isEmpty()) { val g = Datos.grupos.orEmpty().firstOrNull { n in it.l }; val elegidos = l.toHashSet(); if (g != null && g.l.none { it !in elegidos && igual(it) }) throw IOException("De ${n.nombre} ya no queda otra copia") }; p.tira(File(n.ruta)) } catch (e: IOException) { mal += e.message ?: n.nombre }
                if (mal.isNotEmpty()) throw IOException("No moví ${mal.size}: ${mal[0]}") } }.setNegativeButton("Cancelar", null).show() }
    private fun vacia(l: List<Tirado>) { dialogo().setTitle("Borrar para siempre").setMessage((if (l.size == 1) "«${l[0].f.name}»" else "${l.size} cosas") + ", ${peso(l.sumOf { it.tam })}.\n\nEsto no se puede deshacer.").setPositiveButton("Borrar") { _, _ -> faena("Borrado: ${peso(l.sumOf { it.tam })} libres") { val p = Papelera(raices()); l.forEach { p.borra(it) } } }.setNegativeButton("Cancelar", null).show() }

    private companion object { const val TOPE = 500 }
    override val limites = """PUEDE:
• Medir todos tus archivos y enseñarlos en un mapa
• Encontrar repetidos exactos, comparando el contenido
• Decir cuánto ocupa cada app, si le das el permiso de uso
• Mandar a la papelera y vaciarla, siempre preguntando

NO puede:
• Ver por dentro los datos privados de cada app (Android/data): Android lo prohíbe
• Borrar la caché de otras apps: te lleva a sus ajustes
• Encontrar fotos parecidas, solo idénticas
• Decidir por ti qué sobra: mira antes de tirar

La papelera es la misma de Explorador. Sigue ocupando sitio hasta que la vacías.

No tiene permiso de internet."""
}
