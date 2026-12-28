// Temas, búsqueda de apps, calculadora y textos (sin dependencias de Android, salvo colores)
package com.tiosistemas.launchermatrix

import java.text.Normalizer
import java.util.Locale
import kotlin.math.pow

const val CREDITO = "Created by @tio.sistemas (TikTok)"
const val GLIFOS = "ｱｲｳｴｵｶｷｸｹｺｻｼｽｾｿﾀﾁﾂﾃﾄﾅﾆﾇﾈﾉﾊﾋﾌﾍﾎﾏﾐﾑﾒﾓﾔﾕﾖﾗﾘﾙﾚﾛﾜﾝ0123456789:=*+<>"

enum class Tema(val nombre: String, val color: Int, val claro: Int) {
    MATRIX("matrix", 0xFF00FF66.toInt(), 0xFFD8FFE6.toInt()),
    CIAN("cian", 0xFF00E5FF.toInt(), 0xFFD9FBFF.toInt()),
    NEON("neon", 0xFFFF2BD6.toInt(), 0xFFFFDDF8.toInt()),
    ROJO("rojo", 0xFFFF3344.toInt(), 0xFFFFDDE0.toInt()),
    AMBAR("ambar", 0xFFFFB000.toInt(), 0xFFFFF0CC.toInt());

    fun siguiente() = entries[(ordinal + 1) % entries.size]

    companion object { fun de(n: String?) = entries.firstOrNull { it.nombre == normal(n.orEmpty()) } }
}

fun fmt(f: String, vararg a: Any?): String = String.format(Locale.US, f, *a)
fun alfa(color: Int, a: Int) = (color and 0xFFFFFF) or (a shl 24)

fun normal(s: String): String =
    Normalizer.normalize(s.trim().lowercase(Locale.ROOT), Normalizer.Form.NFD).filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }

/** Lo bien que encaja una búsqueda: 0 = exacta ... 4 = letras sueltas en orden, -1 = no encaja. */
fun encaje(nombre: String, busca: String): Int {
    val n = normal(nombre); val b = normal(busca)
    if (b.isEmpty()) return 3
    if (n == b) return 0
    if (n.startsWith(b)) return 1
    if (n.split(' ', '-', '.', '_').any { it.startsWith(b) }) return 2
    if (b in n) return 3
    if (b.length < 2) return -1
    var i = 0
    for (c in n) if (i < b.length && c == b[i]) i++
    return if (i == b.length) 4 else -1
}

fun <T> buscar(l: List<T>, busca: String, uso: (T) -> Double = { 0.0 }, nombre: (T) -> String): List<Pair<T, Int>> =
    l.map { it to encaje(nombre(it), busca) }.filter { it.second >= 0 }.sortedWith(compareBy({ it.second }, { -uso(it.first) }, { nombre(it.first).length }, { nombre(it.first) }))

/** Uso con olvido: lo reciente pesa más que lo de hace semanas. */
fun sumarUso(usos: Map<String, Double>, clave: String): Map<String, Double> =
    (usos.mapValues { it.value * 0.98 } + (clave to (usos[clave] ?: 0.0) * 0.98 + 1)).filterValues { it > 0.05 }

fun <T> mover(l: List<T>, x: T, pasos: Int): List<T> {
    val i = l.indexOf(x)
    if (i < 0) return l
    return (l - x).toMutableList().apply { add((i + pasos).coerceIn(0, size), x) }
}

/** Cambia la primera palabra si es un alias (una sola vez, para que no haya bucles). */
fun expandir(t: String, alias: Map<String, String>): String {
    val s = t.trim()
    val v = alias[normal(s.substringBefore(' '))] ?: return s
    return (v + " " + s.substringAfter(' ', "")).trim()
}

fun aTexto(m: Map<String, Any>) = m.entries.joinToString("\n") { "${it.key}\t${it.value}" }
fun aMapa(s: String?): Map<String, String> = s.orEmpty().split('\n').filter { '\t' in it }.associate { it.substringBefore('\t') to it.substringAfter('\t') }

fun medidor(pct: Double, n: Int = 12): String {
    val k = (pct / 100 * n + 0.5).toInt().coerceIn(0, n)
    return "█".repeat(k) + "░".repeat(n - k)
}

/** Calculadora: + - * / % ^ y paréntesis. null si la cuenta no es válida. */
fun calcular(t: String): Double? {
    val s = t.replace(" ", "").replace(',', '.').replace('x', '*').replace('×', '*').replace('÷', '/')
    if (s.length > 200) return null
    var i = 0
    class Mal : Exception()
    lateinit var suma: () -> Double
    lateinit var signo: () -> Double
    fun atomo(): Double {
        if (i < s.length && s[i] == '(') {
            i++
            val v = suma()
            if (i >= s.length || s[i] != ')') throw Mal()
            i++
            return v
        }
        val ini = i
        while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
        return s.substring(ini, i).toDoubleOrNull() ?: throw Mal()
    }
    fun potencia(): Double {
        val b = atomo()
        return if (i < s.length && s[i] == '^') { i++; b.pow(signo()) } else b
    }
    signo = { if (i < s.length && s[i] == '-') { i++; -signo() } else potencia() }
    fun producto(): Double {
        var v = signo()
        while (i < s.length && s[i] in "*/%") {
            val o = s[i++]; val d = signo()
            v = if (o == '*') v * d else if (o == '/') v / d else v % d
        }
        return v
    }
    suma = {
        var v = producto()
        while (i < s.length && s[i] in "+-") v = if (s[i++] == '+') v + producto() else v - producto()
        v
    }
    return try { suma().takeIf { i == s.length && !it.isNaN() && !it.isInfinite() } } catch (_: Mal) { null }
}

fun numero(d: Double) = if (d == Math.rint(d) && Math.abs(d) < 1e15) fmt("%.0f", d) else fmt("%.8f", d).trimEnd('0').trimEnd('.')

/** Texto a medio descifrar: la parte ya resuelta y el resto con símbolos al azar. */
fun descifrando(final: String, avance: Double, azar: (Int) -> Int): String {
    val k = (final.length * avance).toInt()
    return buildString { final.forEachIndexed { i, c -> append(if (i < k || c == ' ' || c == '\n') c else "01<>/#*+=%"[azar(10)]) } }
}
