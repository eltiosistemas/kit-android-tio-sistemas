// Utilidades sin dependencias de Android (se prueban en app/src/test)
package com.tiosistemas.monitorsistema

import java.util.Locale
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

// Misma paleta que ui_oscuro.h
const val K_BG = 0xFF0F1116.toInt()
const val K_INPUT = 0xFF1C2029.toInt()
const val K_BORDER = 0xFF303642.toInt()
const val K_TEXT = 0xFFE2E7EF.toInt()
const val K_TEXT2 = 0xFFAAB4C3.toInt()
const val K_DIM = 0xFF8D97A6.toInt()
const val K_ACCENT = 0xFFBE6EFF.toInt()
const val K_CYAN = 0xFF5AD7FF.toInt()
const val K_BLUE = 0xFF73A5FF.toInt()
const val K_GREEN = 0xFF50E68C.toInt()
const val K_YELLOW = 0xFFFFCD5A.toInt()
const val K_ORANGE = 0xFFFF9646.toInt()
const val K_RED = 0xFFFF5F5F.toInt()
const val K_MAGENTA = 0xFFD28CFF.toInt()

const val CREDITO = "Created by @tio.sistemas (TikTok)"
const val HIST_N = 120

fun fmt(f: String, vararg a: Any?): String = String.format(Locale.US, f, *a)

fun bytes(b: Double): String {
    val u = arrayOf("B", "KB", "MB", "GB", "TB")
    var v = b
    var i = 0
    while (v >= 1024 && i < u.size - 1) { v /= 1024; i++ }
    return if (i == 0) fmt("%.0f B", v) else fmt("%.1f %s", v, u[i])
}

fun bytes(b: Long) = bytes(b.toDouble())
fun velocidad(b: Double) = bytes(b) + "/s"
/** Velocidad en 4 cifras como mucho, para sitios estrechos. */
fun velocidadCorta(b: Double): String {
    var v = b; var i = 0
    while (v >= 999.5 && i < 3) { v /= 1024; i++ }
    return fmt(if (i == 0 || v >= 99.95) "%.0f " else "%.1f ", v) + listOf("B/s", "KB/s", "MB/s", "GB/s")[i]
}
fun mbps(b: Double) = fmt("%.1f Mbps", b * 8 / 1_000_000)

fun duracion(ms: Long): String {
    val m = ms / 60000
    return when {
        m >= 60 -> "${m / 60} h ${m % 60} min"
        m >= 1 -> "$m min"
        else -> "${ms / 1000} s"
    }
}

fun nivelTexto(p: Double, alto: Double, crit: Double) = if (p >= crit) "CRÍTICO" else if (p >= alto) "ALTO" else "OK"
fun nivelColor(p: Double, alto: Double, crit: Double) = if (p >= crit) K_RED else if (p >= alto) K_ORANGE else K_GREEN

/** Tope redondo para la escala de la gráfica de red. */
fun topeRedondo(v: Double): Double {
    if (v <= 1) return 1.0
    var unidad = 1.0
    while (v / unidad >= 1024) unidad *= 1024
    val m = v / unidad
    val p = 10.0.pow(floor(log10(m)))
    val r = m / p
    val n = (if (r <= 1) 1 else if (r <= 2) 2 else if (r <= 5) 5 else 10) * p
    return if (n >= 1024) unidad * 1024 else n * unidad
}

/** Buscador: deben estar TODAS las palabras; con - delante, excluye. */
class Filtro(texto: String) {
    private val palabras = texto.lowercase().split(' ', '\t').filter { it.isNotEmpty() && it != "-" }
    fun pasa(contenido: String): Boolean {
        val c = contenido.lowercase()
        return palabras.all { if (it.startsWith("-")) !c.contains(it.substring(1)) else c.contains(it) }
    }
}

class Fila(
    val titulo: String,
    val sub: String = "",
    val valor: String = "",
    val color: Int = K_TEXT,
    val barra: Double = -1.0,
    val pkg: String? = null,
    val orden: DoubleArray = doubleArrayOf(),
    val detalle: String = "",
    val colorTitulo: Int = K_TEXT,
) {
    val buscable get() = "$titulo $sub $valor ${pkg ?: ""}"
    fun texto() = listOf(titulo, valor, sub).filter { it.isNotEmpty() }.joinToString("  |  ").replace("\n", "  ")
}

fun colorCarga(pct: Int) = if (pct <= 15) K_RED else if (pct <= 30) K_ORANGE else K_GREEN
fun colorTemp(t: Double) = if (t >= 45) K_RED else if (t >= 40) K_ORANGE else K_GREEN

/** Abrir o pausar una pantalla. Con pkg vacío: se apagó la pantalla o el teléfono. */
class EventoUso(val pkg: String, val clase: String, val abre: Boolean, val t: Long)

/** Tiempo en pantalla por app: en cada momento cuenta solo la última pantalla abierta. */
fun tiempoEnUso(ev: List<EventoUso>, desde: Long, hasta: Long): Map<String, Long> {
    val total = HashMap<String, Long>()
    var actual: EventoUso? = null
    fun cierra(t: Long) {
        actual?.let { total[it.pkg] = (total[it.pkg] ?: 0) + (t - it.t).coerceAtLeast(0) }
        actual = null
    }
    ev.forEachIndexed { i, e ->
        // Si lo primero es una pausa, esa app ya estaba abierta al empezar el periodo
        if (i == 0 && !e.abre && e.pkg.isNotEmpty()) actual = EventoUso(e.pkg, e.clase, true, desde)
        if (e.abre) { cierra(e.t); actual = e }
        else if (e.pkg.isEmpty() || (e.pkg == actual?.pkg && e.clase == actual?.clase)) cierra(e.t)
    }
    cierra(hasta)
    return total
}

fun nombrePuerto(p: Int) = when (p) {
    21 -> "FTP"; 22 -> "SSH"; 23 -> "Telnet"; 53 -> "DNS"; 80 -> "HTTP"; 443 -> "HTTPS"
    445 -> "SMB"; 1080 -> "Proxy SOCKS"; 3306 -> "MySQL"; 5432 -> "PostgreSQL"; 5555 -> "ADB por red"
    5900 -> "VNC"; 6379 -> "Redis"; 8022 -> "SSH de Termux"; 8080 -> "HTTP alternativo"
    8443 -> "HTTPS alternativo"; 9050 -> "Tor"
    else -> ""
}
