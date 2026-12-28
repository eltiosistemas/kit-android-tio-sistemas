// Motor del editor de imágenes: ajustes, desenfoque, pixelado y quitar fondo (de imagen.h). Sin Android.
package com.tiosistemas.explorador

import java.util.stream.IntStream
import kotlin.math.abs
import kotlin.math.sqrt

class Ajuste(val brillo: Int = 0, val contraste: Int = 0, val sat: Int = 0, val calor: Int = 0, val nitidez: Int = 0, val borroso: Int = 0, val vineta: Int = 0, val sepia: Boolean = false, val invertir: Boolean = false)

val FILTROS = listOf(
    "Ninguno" to Ajuste(), "Vivo" to Ajuste(4, 12, 35, 0, 15), "Cálido" to Ajuste(3, 5, 10, 35, 0, 0, 15), "Frío" to Ajuste(0, 8, -5, -35, 0, 0, 10),
    "B y N" to Ajuste(0, 15, -100, 0, 10, 0, 20), "Sepia" to Ajuste(4, 0, 0, 0, 0, 0, 25, sepia = true), "Vintage" to Ajuste(5, -12, -30, 25, 0, 0, 45),
    "Cine" to Ajuste(-4, 22, -15, -8, 10, 0, 35), "Dramático" to Ajuste(-8, 38, -20, 0, 25, 0, 55), "Brillante" to Ajuste(18, 5, 15, 5), "Invertir" to Ajuste(invertir = true))

private fun t255(v: Int) = if (v < 0) 0 else if (v > 255) 255 else v
private fun filas(h: Int, f: (Int) -> Unit) = IntStream.range(0, h).parallel().forEach { f(it) }

/** Desenfoque de caja, dos pasadas. Los transparentes no manchan los bordes. */
fun desenfocar(p: IntArray, w: Int, h: Int, rad: Int): IntArray {
    if (rad < 1) return p.copyOf()
    fun pasada(s: IntArray, n: Int, m: Int, pasoI: Int, pasoJ: Int): IntArray {
        val d = IntArray(s.size)
        filas(m) { j ->
            var a = 0L; var r = 0L; var g = 0L; var b = 0L; var c = 0
            fun suma(i: Int, k: Int) { val q = s[j * pasoJ + i * pasoI]; val al = (q ushr 24) * k; a += al; r += (q shr 16 and 255) * al; g += (q shr 8 and 255) * al; b += (q and 255) * al; c += k }
            for (i in 0 until minOf(rad, n)) suma(i, 1)
            for (i in 0 until n) {
                if (i + rad < n) suma(i + rad, 1)
                if (i - rad - 1 >= 0) suma(i - rad - 1, -1)
                d[j * pasoJ + i * pasoI] = if (a == 0L) 0 else ((a / c).toInt() shl 24) or ((r / a).toInt() shl 16) or ((g / a).toInt() shl 8) or (b / a).toInt()
            }
        }
        return d
    }
    var x = p
    repeat(2) { x = pasada(x, w, h, 1, w); x = pasada(x, h, w, w, 1) }
    return x
}

fun pixelar(p: IntArray, w: Int, h: Int, lado: Int) {
    for (by in 0 until h step lado) for (bx in 0 until w step lado) {
        var a = 0L; var r = 0L; var g = 0L; var b = 0L; var n = 0
        for (y in by until minOf(h, by + lado)) for (x in bx until minOf(w, bx + lado)) { val q = p[y * w + x]; a += q ushr 24; r += q shr 16 and 255; g += q shr 8 and 255; b += q and 255; n++ }
        val c = ((a / n).toInt() shl 24) or ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (b / n).toInt()
        for (y in by until minOf(h, by + lado)) for (x in bx until minOf(w, bx + lado)) p[y * w + x] = c
    }
}

fun ajustar(p: IntArray, w: Int, h: Int, a: Ajuste): IntArray {
    var s = if (a.borroso > 0) desenfocar(p, w, h, maxOf(1, a.borroso * maxOf(w, h) / 2000)) else p
    if (a.nitidez > 0) {
        val o = s; val b = desenfocar(o, w, h, 1); val k = a.nitidez * 256 / 50
        s = IntArray(o.size); val d = s
        filas(h) { y -> for (i in y * w until (y + 1) * w) { val q = o[i]; val z = b[i]
            fun c(n: Int): Int { val v = q shr n and 255; return t255(v + ((v - (z shr n and 255)) * k shr 8)) shl n }
            d[i] = (q and (255 shl 24)) or c(16) or c(8) or c(0) } }
    }
    val lr = IntArray(256); val lg = IntArray(256); val lb = IntArray(256); val k = (100.0 + a.contraste) / 100
    for (v in 0..255) { val x = (v - 128) * k + 128 + a.brillo * 1.28; lr[v] = t255((x + a.calor * 0.45).toInt()); lg[v] = t255((x + a.calor * 0.08).toInt()); lb[v] = t255((x - a.calor * 0.45).toInt()) }
    val sat = maxOf(0, 256 + a.sat * 256 / 100); val vk = a.vineta / 100.0; val o = s; val d = IntArray(o.size)
    filas(h) { y ->
        for (x in 0 until w) {
            val q = o[y * w + x]
            var r = lr[q shr 16 and 255]; var g = lg[q shr 8 and 255]; var b = lb[q and 255]
            if (sat != 256) { val l = (r * 77 + g * 150 + b * 29) shr 8; r = t255(l + ((r - l) * sat shr 8)); g = t255(l + ((g - l) * sat shr 8)); b = t255(l + ((b - l) * sat shr 8)) }
            if (a.sepia) { val r2 = t255((r * 101 + g * 197 + b * 48) shr 8); val g2 = t255((r * 89 + g * 176 + b * 43) shr 8); b = t255((r * 70 + g * 137 + b * 34) shr 8); r = r2; g = g2 }
            if (a.invertir) { r = 255 - r; g = 255 - g; b = 255 - b }
            if (vk > 0) {
                val dx = (x - w / 2.0) / (w / 2.0); val dy = (y - h / 2.0) / (h / 2.0)
                val t = ((sqrt(dx * dx + dy * dy) / 1.4142 - 0.35) / 0.65).coerceIn(0.0, 1.0); val m = (256 * (1 - vk * 0.85 * t * t * (3 - 2 * t))).toInt()
                r = r * m shr 8; g = g * m shr 8; b = b * m shr 8
            }
            d[y * w + x] = (q and (255 shl 24)) or (r shl 16) or (g shl 8) or b
        }
    }
    return d
}

private fun dif(a: Int, b: Int) = if (a ushr 24 < 8 && b ushr 24 < 8) 0 else
    maxOf(abs((a shr 16 and 255) - (b shr 16 and 255)), abs((a shr 8 and 255) - (b shr 8 and 255)), abs((a and 255) - (b and 255)), abs((a ushr 24) - (b ushr 24)))

/** Vuelve transparente lo parecido al punto tocado (o a los bordes si x < 0). Devuelve cuántos píxeles. */
fun quitarFondo(p: IntArray, w: Int, h: Int, x: Int, y: Int, tol: Int): Int {
    val ref: Int; val pila = IntArray(w * h + 2 * (w + h) + 4); var n = 0
    if (x >= 0) { ref = p[y * w + x]; pila[n++] = y * w + x }
    else {
        val borde = (0 until w).flatMap { listOf(it, (h - 1) * w + it) } + (0 until h).flatMap { listOf(it * w, it * w + w - 1) }
        val g = borde.groupBy { p[it] and 0xF0F0F0F0.toInt() }.maxByOrNull { it.value.size }!!.value
        ref = p[g[g.size / 2]]
        for (i in borde) if (dif(p[i], ref) <= tol) pila[n++] = i
    }
    val suave = maxOf(1, tol / 2 + 6); val visto = BooleanArray(w * h); var quitados = 0
    // Se marca al meter en la pila: así nunca entra dos veces el mismo
    var k = 0; for (i in 0 until n) if (!visto[pila[i]]) { visto[pila[i]] = true; pila[k++] = pila[i] }; n = k
    while (n > 0) {
        val i = pila[--n]; val d = dif(p[i], ref)
        if (d > tol) { if (d < tol + suave) p[i] = (p[i] and 0xFFFFFF) or (((p[i] ushr 24) * (d - tol) / suave) shl 24); continue }
        p[i] = p[i] and 0xFFFFFF; quitados++
        val cx = i % w; val cy = i / w
        if (cx > 0 && !visto[i - 1]) { visto[i - 1] = true; pila[n++] = i - 1 }
        if (cx < w - 1 && !visto[i + 1]) { visto[i + 1] = true; pila[n++] = i + 1 }
        if (cy > 0 && !visto[i - w]) { visto[i - w] = true; pila[n++] = i - w }
        if (cy < h - 1 && !visto[i + w]) { visto[i + w] = true; pila[n++] = i + w }
    }
    return quitados
}
