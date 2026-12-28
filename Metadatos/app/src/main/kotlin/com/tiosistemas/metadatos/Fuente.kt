// De dónde se leen los bytes: a trozos, para no cargar un vídeo entero en memoria.
package com.tiosistemas.metadatos

import java.io.EOFException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

abstract class Fuente {
    abstract val tam: Long
    protected abstract fun crudo(pos: Long, b: ByteArray, de: Int, n: Int): Int
    private val bloque = ByteArray(65536); private var ini = -1L; private var fin = -1L
    /** Un byte, o -1 si se acabó. */
    fun u8(p: Long): Int {
        if (p < 0 || p >= tam) return -1
        if (p < ini || p >= fin || ini < 0) { ini = p and 0xFFFFL.inv(); var n = 0; val t = minOf(65536L, tam - ini).toInt(); while (n < t) { val x = crudo(ini + n, bloque, n, t - n); if (x <= 0) break; n += x }; fin = ini + n; if (p >= fin) return -1 }
        return bloque[(p - ini).toInt()].toInt() and 255
    }
    private fun ex(p: Long) = u8(p).also { if (it < 0) throw EOFException("El archivo está cortado") }
    fun be16(p: Long) = ex(p) shl 8 or ex(p + 1)
    fun be32(p: Long) = be16(p).toLong() shl 16 or be16(p + 2).toLong()
    fun be64(p: Long) = be32(p) shl 32 or be32(p + 4)
    fun le32(p: Long) = ex(p).toLong() or (ex(p + 1).toLong() shl 8) or (ex(p + 2).toLong() shl 16) or (ex(p + 3).toLong() shl 24)
    fun bytes(p: Long, n: Int): ByteArray { if (n < 0 || p < 0 || p + n > tam) throw EOFException("El archivo está cortado"); return ByteArray(n) { u8(p + it).toByte() } }
    /** Como [bytes], pero se conforma con lo que haya. */
    fun hasta(p: Long, n: Long) = bytes(p, minOf(n, tam - p).coerceIn(0, MAX_BLOQUE).toInt())
    fun letras(p: Long, n: Int) = if (p + n > tam) "" else String(bytes(p, n), Charsets.ISO_8859_1)
    fun corriente(): InputStream = object : InputStream() { var p = 0L; override fun read() = u8(p).also { if (it >= 0) p++ }
        override fun read(b: ByteArray, o: Int, n: Int): Int { if (n == 0) return 0; if (p >= tam) return -1; val x = crudo(p, b, o, minOf(n.toLong(), tam - p).toInt()); if (x <= 0) return -1; p += x; return x } }
    companion object { const val MAX_BLOQUE = 32L * 1024 * 1024 }
}
class Memoria(private val b: ByteArray) : Fuente() { override val tam = b.size.toLong(); override fun crudo(pos: Long, b: ByteArray, de: Int, n: Int): Int { val x = minOf(n.toLong(), tam - pos).toInt(); if (x > 0) System.arraycopy(this.b, pos.toInt(), b, de, x); return x } }
class Canal(private val c: FileChannel) : Fuente() { override val tam = c.size(); override fun crudo(pos: Long, b: ByteArray, de: Int, n: Int) = c.read(ByteBuffer.wrap(b, de, n), pos) }

/** Qué clase de cosa cuenta de ti cada dato. */
enum class Delata(val titulo: String, val porque: String) { LUGAR("Dónde", "El sitio donde se hizo"), APARATO("Con qué aparato", "Marca, modelo o número de serie"), PERSONA("Quién", "Nombres, autor o textos escritos"), FECHA("Cuándo", "Día y hora"), PROGRAMA("Con qué programa", "App o programa que lo creó o editó"), IA("Hecho con IA", "Instrucciones o firma de una IA"), OCULTO("Cosas escondidas", "Datos guardados dentro que no se ven") }
class Dato(val grupo: String, val nombre: String, val valor: String, val delata: Delata? = null)

class Ficha(var tipo: String) {
    val datos = ArrayList<Dato>(); var lat = Double.NaN; var lon = Double.NaN; var giro = 1
    val hayLugar get() = !lat.isNaN() && !lon.isNaN()
    fun mas(g: String, n: String, v: String, d: Delata? = null) { val t = v.trim { it <= ' ' }; if (t.isNotEmpty() && datos.size < 3000) datos += Dato(g, n, if (t.length > 2000) t.take(2000) + "… (${t.length} letras)" else t, d) }
    fun lugar(la: Double, lo: Double) { if (la in -90.0..90.0 && lo in -180.0..180.0 && !(la == 0.0 && lo == 0.0) && !hayLugar) { lat = la; lon = lo } }
    val delatan get() = datos.filter { it.delata != null }
    fun texto(nombre: String) = buildString { append("$nombre ($tipo)\n"); for ((g, l) in datos.groupBy { it.grupo }) { append("\n[$g]\n"); for (d in l) append("${d.nombre.padEnd(28)}: ${d.valor.replace("\n", " ")}\n") } }
}
fun num(v: Double): String = if (v == Math.rint(v) && Math.abs(v) < 1e15) v.toLong().toString() else String.format(java.util.Locale.ROOT, "%.4f", v).trimEnd('0').trimEnd('.')
fun peso(b: Long): String = when { b >= 1_000_000_000 -> num(Math.round(b / 1e7) / 100.0) + " GB"; b >= 1_000_000 -> num(Math.round(b / 1e5) / 10.0) + " MB"; b >= 1000 -> "${Math.round(b / 1e3)} kB"; else -> "$b bytes" }.replace('.', ',')
fun coord(la: Double, lo: Double): String = String.format(java.util.Locale.ROOT, "%.6f, %.6f", la, lo)
