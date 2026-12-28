// Lo que se calcula sin tocar Android: repetidos, viejos, grandes y el reparto del mapa.
package com.tiosistemas.queocupa

import java.io.File
import java.io.IOException
import java.security.MessageDigest

const val DIA = 86_400_000L

class Grupo(val l: List<Nodo>) { val tam get() = l[0].tam; val sobra get() = tam * (l.size - 1)
    /** La que conviene conservar: la de la cámara, y si no, la más antigua. La de dentro de Android/ (WhatsApp) la última: se pierde al desinstalar la app. */
    val buena: Nodo get() = l.minWith(compareBy<Nodo> { if ("/DCIM/" in it.ruta) 0 else if ("/Android/" in it.ruta) 3 else if ("/Download/" in it.ruta) 2 else 1 }.thenBy { it.fecha }.thenBy { it.ruta.length }.thenBy { it.ruta })
    val copias: List<Nodo> get() = buena.let { b -> l.filter { it !== b } } }

private fun huella(f: File, trozos: Boolean, sigue: () -> Boolean): String? = try { val m = MessageDigest.getInstance("SHA-256"); val b = ByteArray(1 shl 17)
    f.inputStream().use { s -> if (trozos) { val n = s.read(b, 0, 65536); if (n > 0) m.update(b, 0, n); val t = f.length(); if (t > 131072) { s.channel.position(t - 65536); val k = s.read(b, 0, 65536); if (k > 0) m.update(b, 0, k) } } else while (true) { if (!sigue()) return null; val n = s.read(b); if (n < 0) break; m.update(b, 0, n) } }
    m.digest().joinToString("") { "%02x".format(java.util.Locale.ROOT, it) } } catch (_: IOException) { null } catch (_: SecurityException) { null }

/** Archivos idénticos byte a byte: primero por tamaño, luego el principio y el final, y al final entero. */
fun repetidos(l: List<Nodo>, minimo: Long = 10_000, sigue: () -> Boolean = { true }, van: (Long, Long) -> Unit = { _, _ -> }): List<Grupo> {
    fun parte(g: List<List<Nodo>>, trozos: Boolean, alLeer: (Nodo) -> Unit) = g.flatMap { x -> if (!sigue()) return@flatMap emptyList(); val m = HashMap<String, MutableList<Nodo>>(); for (n in x) { if (!sigue()) break; huella(File(n.ruta), trozos, sigue)?.let { m.getOrPut(it) { ArrayList() } += n }; alLeer(n) }; m.values.filter { it.size > 1 } }
    val a = l.filter { !it.dir && !it.oculto && it.tam >= minimo }.groupBy { it.tam }.values.filter { it.size > 1 }; val b = parte(a, true) {}
    val total = b.sumOf { g -> g.sumOf { it.tam } }; var va = 0L
    val c = parte(b, false) { va += it.tam; van(va, total) }; return if (sigue()) c.map { Grupo(it) }.sortedByDescending { it.sobra } else emptyList()
}
/** ¿Sigue siendo el mismo archivo que se comparó? */
fun igual(n: Nodo) = File(n.ruta).let { it.isFile && it.length() == n.tam && Math.abs(it.lastModified() - n.fecha) < 2000 }
/** De cada grupo tiene que quedar al menos uno. Devuelve los grupos que se quedarían sin ninguno. */
fun seQuedanSin(g: List<Grupo>, tirar: Set<Nodo>) = g.filter { x -> x.l.all { it in tirar } }

class Idea(val titulo: String, val explica: String, val l: List<Nodo>) { val tam = l.sumOf { it.tam } }
fun ideas(l: List<Nodo>, hoy: Long): List<Idea> { val f = l.filter { !it.dir && !it.oculto }; fun en(n: Nodo, t: String) = n.ruta.contains(t, true)
    return listOf(
    Idea("Instaladores APK", "Una vez instalada la app ya no hacen falta, salvo que los guardes a propósito.", f.filter { it.tipo == Tipo.APK }),
    Idea("Descargas de hace más de 3 meses", "Lo que bajaste y quizá olvidaste.", f.filter { en(it, "/Download/") && it.fecha < hoy - 90 * DIA }),
    Idea("Capturas de hace más de 1 mes", "Suelen ser para un momento.", f.filter { (en(it, "/Screenshots/") || en(it, "/Capturas")) && it.fecha < hoy - 30 * DIA }),
    Idea("Vídeos de más de 100 MB", "Pocos archivos y mucho sitio.", f.filter { it.tipo == Tipo.VIDEO && it.tam > 100_000_000 }),
    Idea("WhatsApp de hace más de 6 meses", "Fotos, vídeos y audios de chats viejos.", f.filter { en(it, "WhatsApp") && it.fecha < hoy - 180 * DIA && it.tipo in setOf(Tipo.FOTO, Tipo.VIDEO, Tipo.AUDIO) })).filter { it.l.isNotEmpty() }.sortedByDescending { it.tam } }

class Hueco(val x: Float, val y: Float, val w: Float, val h: Float)
/** Reparte un rectángulo en trozos proporcionales, lo más cuadrados posible (treemap «squarified»). Los pesos van de mayor a menor. */
fun reparte(p: List<Long>, w: Float, h: Float): List<Hueco> { val r = ArrayList<Hueco>(); val suma = p.sum().toDouble(); if (suma <= 0 || w <= 0 || h <= 0) return r; val esc = w.toDouble() * h / suma; var x = 0.0; var y = 0.0; var aw = w.toDouble(); var ah = h.toDouble(); var i = 0
    while (i < p.size) { val lado = minOf(aw, ah); var j = i; var s = 0.0; var peor = Double.MAX_VALUE
        while (j < p.size) { val s2 = s + p[j] * esc; val mx = p[i] * esc; val mn = maxOf(p[j] * esc, 1e-9); val q = maxOf(lado * lado * mx / (s2 * s2), s2 * s2 / (lado * lado * mn)); if (q > peor) break; peor = q; s = s2; j++ }
        val g = if (lado > 0) s / lado else 0.0; var k = 0.0
        for (z in i until j) { val t = if (g > 0) p[z] * esc / g else 0.0; r += if (aw >= ah) Hueco(x.toFloat(), (y + k).toFloat(), g.toFloat(), t.toFloat()) else Hueco((x + k).toFloat(), y.toFloat(), t.toFloat(), g.toFloat()); k += t }
        if (aw >= ah) { x += g; aw -= g } else { y += g; ah -= g }; i = j }
    return r }
