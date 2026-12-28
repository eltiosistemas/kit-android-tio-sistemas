// Lo que se decide antes de comprimir: tamaño, calidad y cuánto va a pesar. Sin tocar Android.
package com.tiosistemas.compresor

import java.nio.ByteBuffer
import java.nio.channels.SeekableByteChannel

/** [lado]: el lado corto del vídeo como mucho. [densidad]: bits por punto y fotograma. [foto]: el lado largo de una foto, 0 = igual. */
enum class Modo(val titulo: String, val explica: String, val lado: Int, val hevc: Boolean, val densidad: Double, val fps: Int, val foto: Int, val calidad: Int) {
    CALIDAD("Casi igual", "Mismo tamaño de imagen. Cuesta notar la diferencia.", 2160, true, .115, 60, 0, 85),
    EQUILIBRIO("Equilibrado", "Full HD. Se ve muy bien en el móvil y en redes.", 1080, false, .10, 60, 3000, 82),
    ENVIAR("Para enviar", "HD ligero, ideal para WhatsApp y Telegram.", 720, false, .085, 30, 2048, 78),
    MINIMO("Lo mínimo", "Pesa muy poco. Se nota, pero se entiende.", 480, false, .08, 30, 1280, 68),
    TOPE("Que pese como mucho…", "Eliges los MB y ajusto la calidad.", 1080, false, .10, 60, 0, 0);
    val deFoto get() = when (this) { EQUILIBRIO -> "Se ve muy bien en cualquier pantalla."; ENVIAR -> "Ideal para chats y redes."; MINIMO -> "Pesa muy poco. Al ampliar se nota."; else -> explica }
}
class Video(val ancho: Int, val alto: Int, val giro: Int, val fps: Double, val us: Long, val tam: Long, val bitsAudio: Long, val hdr: Boolean = false, val codec: String = "") {
    val bits get() = if (us <= 0) 0 else (tam * 8_000_000.0 / us - bitsAudio).toLong().coerceAtLeast(0)
}
class Plan(val ancho: Int, val alto: Int, val hevc: Boolean, val bits: Int, val fps: Double, val bitsAudio: Long) { fun pesa(us: Long) = ((bits + bitsAudio) * (us / 8e6) * 1.01).toLong() + 20_000 }

private fun par(v: Double) = maxOf(2, Math.round(v / 2).toInt() * 2)
/** Medidas nuevas con el lado corto en [lado] como mucho. Nunca agranda. */
fun medidas(w: Int, h: Int, lado: Int): Pair<Int, Int> { val e = minOf(1.0, lado.toDouble() / minOf(w, h)); return par(w * e) to par(h * e) }

/** Null si comprimir así no merece la pena, porque el vídeo ya va muy ajustado. */
fun plan(v: Video, m: Modo, mb: Int = 0, conSonido: Boolean = true): Plan? { val audio = if (conSonido) v.bitsAudio else 0; if (v.us <= 0) return null
    if (m != Modo.TOPE) { val (w, h) = medidas(v.ancho, v.alto, m.lado); val fps = minOf(v.fps, if (v.fps > m.fps + 1) m.fps.toDouble() else v.fps); val eq = minOf(fps, 30.0) + maxOf(0.0, fps - 30) * .5; val grande = if (minOf(w, h) > 1200) .75 else 1.0 // en 4K cada punto necesita menos
        val b = (w.toDouble() * h * eq * m.densidad * grande).toLong().coerceIn(200_000, 60_000_000)
        return if (b > v.bits * .8) null else Plan(w, h, m.hevc, b.toInt(), fps, audio) }
    val cabe = mb * 1_000_000L; if (cabe >= v.tam) return null; val b = (cabe * .95 * 8e6 / v.us - audio).toLong(); if (b < 120_000) return null
    val lado = when { b >= 3_500_000 -> 1080; b >= 1_300_000 -> 720; b >= 500_000 -> 480; else -> 360 }; val fps = if (b < 5_000_000 && v.fps > 31) 30.0 else v.fps; val (w, h) = medidas(v.ancho, v.alto, lado); return Plan(w, h, false, minOf(b, (v.bits * .9).toLong(), 20_000_000).toInt(), fps, audio) }
fun ahorro(antes: Long, despues: Long) = if (antes <= 0) 0 else ((antes - despues) * 100 / antes).toInt().coerceIn(0, 99)

/** Decide qué fotogramas se quedan al bajar de 60 a 30 por segundo. */
class Ritmo(fps: Double, original: Double) { private val paso = if (original > fps * 1.1) 1e6 / fps else 0.0; private var toca = Double.NaN
    fun entra(us: Long): Boolean { if (paso == 0.0) return true; if (toca.isNaN()) toca = us.toDouble(); if (us < toca - paso * .25) return false; toca += paso; if (toca < us) toca = us + paso * .5; return true } }

/** Escribe la fecha original dentro del MP4, para que la galería lo ponga en su día. Devuelve cuántas ha puesto. */
fun ponFecha(c: SeekableByteChannel, ms: Long): Int { val seg = ms / 1000 + 2_082_844_800L; var n = 0
    fun lee(p: Long, l: Int): ByteBuffer? { val b = ByteBuffer.allocate(l); c.position(p); while (b.hasRemaining()) if (c.read(b) < 0) return null; b.flip(); return b }
    fun mira(ini: Long, fin: Long, hondo: Int) { var p = ini; while (p + 8 <= fin) { val b = lee(p, 8) ?: return; var t = b.int.toLong() and 0xFFFFFFFFL; val k = ByteArray(4).also { b.get(it) }.toString(Charsets.ISO_8859_1); var cab = 8; if (t == 1L) { t = lee(p + 8, 8)?.long ?: return; cab = 16 } else if (t == 0L) t = fin - p; if (t < cab || p + t > fin) return
        when (k) { "moov", "trak", "mdia" -> if (hondo < 4) mira(p + cab, p + t, hondo + 1); "mvhd", "tkhd", "mdhd" -> { val v = lee(p + cab, 1)?.get()?.toInt() ?: return; val f = if (v == 1) ByteBuffer.allocate(16).putLong(seg).putLong(seg) else ByteBuffer.allocate(8).putInt(seg.toInt()).putInt(seg.toInt()); f.flip(); c.position(p + cab + 4); while (f.hasRemaining()) c.write(f); n++ } }
        p += t } }
    mira(0, c.size(), 0); return n }

fun nombreNuevo(n: String, ext: String) = n.substringBeforeLast('.', n).take(120) + "-comprimido." + ext
fun peso(b: Long): String { fun d(v: Double, u: String): String { return String.format(java.util.Locale.ROOT, if (v < 10) "%.1f" else "%.0f", v).removeSuffix(".0").replace('.', ',') + " " + u }
    return when { b >= 1_000_000_000 -> d(b / 1e9, "GB"); b >= 1_000_000 -> d(b / 1e6, "MB"); b >= 1000 -> d(b / 1e3, "kB"); else -> "$b bytes" } }
fun rato(us: Long): String { val s = us / 1_000_000; return if (s >= 3600) "%d:%02d:%02d".format(java.util.Locale.ROOT, s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(java.util.Locale.ROOT, s / 60, s % 60) }
fun cuantos(n: Int, uno: String, varios: String = uno + "s") = "$n ${if (n == 1) uno else varios}"
