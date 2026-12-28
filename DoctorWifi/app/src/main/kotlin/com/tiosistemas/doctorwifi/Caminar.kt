// Las cuentas de caminar: calor de la señal, pasos, recorrido y dónde puede estar el router. Sin Android.
package com.tiosistemas.doctorwifi

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

object Senal {
    /** Señal típica a un metro del router, según la banda. */
    fun aUnMetro(mhz: Int) = when { mhz < 3000 -> -38f; mhz < 5925 -> -44f; else -> -46f }
    fun banda(mhz: Int) = when { mhz <= 0 -> "?"; mhz < 3000 -> "2,4 GHz"; mhz < 5925 -> "5 GHz"; else -> "6 GHz" }
    fun canal(mhz: Int) = when { mhz == 2484 -> 14; mhz in 2400..2500 -> (mhz - 2407) / 5; mhz in 5000..5924 -> (mhz - 5000) / 5; mhz >= 5925 -> (mhz - 5950) / 5; else -> 0 }

    /** De 0 (helado) a 1 (pegado al router). */
    fun calor(dbm: Float) = ((dbm + 85f) / 50f).coerceIn(0f, 1f)
    fun palabra(dbm: Float) = when { dbm > -48 -> "¡Te quemas!"; dbm > -60 -> "Caliente"; dbm > -70 -> "Tibio"; dbm > -80 -> "Frío"; else -> "Helado" }

    /** Distancia aproximada (mínima y máxima, en metros). Las paredes la hacen parecer mayor. */
    fun metros(dbm: Float, mhz: Int): Pair<Float, Float> {
        val d = 10f.pow((aUnMetro(mhz) - dbm) / 30f)
        return d / 1.6f to d * 1.6f
    }
    fun metrosTexto(dbm: Float, mhz: Int): String {
        val (a, b) = metros(dbm, mhz)
        return when { b < 2f -> "a menos de 2 m"; a < 1f -> "a 1 o 2 m"; b > 30f -> "a más de ${a.roundToInt()} m"; else -> "entre ${a.roundToInt()} y ${maxOf(b.roundToInt(), a.roundToInt() + 1)} m" }
    }
}

/** Suaviza la señal y dice si mejora o empeora al moverse. */
class Pulso {
    private val ultimas = ArrayDeque<Float>()
    var valor = Float.NaN; private set
    /** Más de 0: te acercas. */
    var cambio = 0f; private set
    fun entra(dbm: Int) {
        valor = if (valor.isNaN()) dbm.toFloat() else valor * .45f + dbm * .55f
        ultimas += valor; while (ultimas.size > 4) ultimas.removeFirst()
        cambio = valor - ultimas.first()
    }
    fun rumbo() = when { ultimas.size < 2 -> 0; cambio >= 2.5f -> 1; cambio <= -2.5f -> -1; else -> 0 }
    fun borra() { ultimas.clear(); valor = Float.NaN; cambio = 0f }
}

/** Cuenta pasos con el acelerómetro: picos de fuerza separados por un ritmo humano. */
class Pasos {
    private var grave = 9.81f; private var suave = 0f; private var arriba = false; private var pico = 0f
    private var tPaso = 0L; private var tAntes = 0L; private var seguidos = 0
    /** Devuelve cuántos pasos nuevos hay (los dos primeros se confirman con el segundo: así un meneo no cuenta). */
    fun mide(x: Float, y: Float, z: Float, ms: Long): Int {
        val dt = if (tAntes == 0L) .02f else ((ms - tAntes) / 1000f).coerceIn(.001f, .1f); tAntes = ms
        val f = sqrt(x * x + y * y + z * z)
        grave += (f - grave) * (dt / (.8f + dt)); suave += (f - grave - suave) * (dt / (.06f + dt))
        if (!arriba) { if (suave > ALTO) { arriba = true; pico = suave } ; return 0 }
        pico = maxOf(pico, suave)
        if (suave > 0f) return 0
        arriba = false
        val hueco = ms - tPaso
        if (hueco < 280 || pico > 14f) return 0
        tPaso = ms
        seguidos = if (hueco < 1400) seguidos + 1 else 1
        return when (seguidos) { 1 -> 0; 2 -> 2; else -> 1 }
    }
    private companion object { const val ALTO = .75f }
}

class Marca(val x: Float, val y: Float, val dbm: Float)
class Baliza(val x: Float, val y: Float, val duda: Float)

/** El recorrido en metros. Rumbo en radianes: 0 es el eje Y y crece hacia la derecha. */
class Camino(var paso: Float = .7f) {
    var x = 0f; private set
    var y = 0f; private set
    var rumbo = 0f
    var pasos = 0; private set
    val marcas = ArrayList<Marca>()
    val linea = ArrayList<FloatArray>().apply { add(floatArrayOf(0f, 0f)) }

    fun anda(n: Int) { repeat(n) { x += paso * kotlin.math.sin(rumbo); y += paso * kotlin.math.cos(rumbo); pasos++; linea += floatArrayOf(x, y) }; while (linea.size > 3000) linea.removeAt(0) }
    /** Apunta la señal aquí; en el mismo sitio se promedia en vez de repetirse. */
    fun marca(dbm: Float) {
        val u = marcas.lastOrNull()
        if (u != null && hypot(u.x - x, u.y - y) < .6f) marcas[marcas.size - 1] = Marca(u.x, u.y, (u.dbm + dbm) / 2) else marcas += Marca(x, y, dbm)
        if (marcas.size > 400) marcas.removeAt(0)
    }
    fun borra() { x = 0f; y = 0f; pasos = 0; marcas.clear(); linea.clear(); linea += floatArrayOf(0f, 0f) }

    companion object {
        /**
         * Prueba el router en cada punto de una cuadrícula y mira cuál explica mejor lo medido.
         * [Baliza.duda] son los metros de margen; null si aún no hay datos bastantes.
         */
        fun busca(todas: List<Marca>, mhz: Int): Baliza? {
            if (todas.size < 5) return null
            val cada = (todas.size + 99) / 100; val m = todas.filterIndexed { i, _ -> (todas.size - 1 - i) % cada == 0 }
            val x0 = m.minOf { it.x } - 15; val x1 = m.maxOf { it.x } + 15; val y0 = m.minOf { it.y } - 15; val y1 = m.maxOf { it.y } + 15
            if (hypot(x1 - x0 - 30, y1 - y0 - 30) < 4f) return null
            val ref = Senal.aUnMetro(mhz); val nx = (x1 - x0).toInt().coerceAtMost(80); val ny = (y1 - y0).toInt().coerceAtMost(80)
            val logs = DoubleArray((nx + 1) * (ny + 1) * CAIDA.size); val d = DoubleArray(m.size); var mejor = Double.NEGATIVE_INFINITY; var q = 0
            for (i in 0..nx) for (j in 0..ny) {
                val cx = x0 + (x1 - x0) * i / nx; val cy = y0 + (y1 - y0) * j / ny
                for (k in m.indices) d[k] = 10 * log10(maxOf(hypot(m[k].x - cx, m[k].y - cy), .7f).toDouble())
                for (n in CAIDA) {
                    var s = 0.0; for (k in m.indices) s += m[k].dbm + n * d[k]
                    // La potencia del router no se sabe: se ajusta, sin alejarla mucho de lo normal
                    val a = (s / VAR + ref / VARREF) / (m.size / VAR + 1 / VARREF)
                    var e = (a - ref) * (a - ref) / VARREF
                    for (k in m.indices) { val v = m[k].dbm + n * d[k] - a; e += v * v / VAR }
                    logs[q++] = -e / 2; if (-e / 2 > mejor) mejor = -e / 2
                }
            }
            var t = 0.0; var sx = 0.0; var sy = 0.0; var sxx = 0.0; var syy = 0.0; q = 0
            for (i in 0..nx) for (j in 0..ny) {
                val cx = x0 + (x1 - x0) * i / nx; val cy = y0 + (y1 - y0) * j / ny
                for (n in CAIDA) { val p = exp(logs[q++] - mejor); t += p; sx += p * cx; sy += p * cy; sxx += p * cx * cx; syy += p * cy * cy }
            }
            sx /= t; sy /= t
            return Baliza(sx.toFloat(), sy.toFloat(), sqrt(maxOf(0.0, sxx / t - sx * sx + syy / t - sy * sy)).toFloat())
        }
        /** Con más margen que esto no se enseña: sería inventar. */
        const val DUDA = 6f
        private const val VAR = 18.0; private const val VARREF = 36.0
        private val CAIDA = doubleArrayOf(2.4, 3.0, 3.6) // cuánto cae la señal al alejarse: de casa abierta a muchas paredes

        /** «delante», «a tu derecha»… según hacia dónde miras. */
        fun haciaDonde(dx: Float, dy: Float, rumbo: Float): String {
            var a = Math.toDegrees((atan2(dx, dy) - rumbo).toDouble()); while (a > 180) a -= 360; while (a < -180) a += 360
            return when { abs(a) < 30 -> "delante de ti"; abs(a) > 150 -> "detrás de ti"; a in 30.0..60.0 -> "delante, a la derecha"; a in -60.0..-30.0 -> "delante, a la izquierda"; a in 120.0..150.0 -> "detrás, a la derecha"; a in -150.0..-120.0 -> "detrás, a la izquierda"; a > 0 -> "a tu derecha"; else -> "a tu izquierda" }
        }
    }
}
