// Esteganografía compatible con el Esteganógrafo de Windows (estego.h)
//   · Imágenes: bits bajos de B, G y R; salida PNG sin pérdida
//   · WAV: bit bajo de cada muestra     · Lo demás: adjunto al final (en MP4, dentro de una caja «free»)
//   · Con contraseña o llave las posiciones se reparten al azar
package com.tiosistemas.explorador

import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Deflater
import java.util.zip.Inflater
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

/** ARGB sin premultiplicar. */
class Imagen(val px: IntArray, val w: Int, val h: Int)
class Carga(val nombre: String?, val datos: ByteArray)      // nombre null = mensaje de texto

enum class Metodo(val texto: String) { AUTO("Automático"), UNBIT("1 bit (invisible)"), DOSBITS("2 bits (cabe el doble)"), ADJUNTO("Adjuntar al final") }

private val EXT_IMAGEN = setOf("png", "bmp", "jpg", "jpeg", "jfif", "gif", "tif", "tiff", "webp", "heic", "ico", "dib")
private const val TOPE = 200L shl 20

private fun empacar(c: Carga): ByteArray {
    val n = c.nombre.orEmpty().toByteArray().let { if (it.size > 1000) it.copyOf(1000) else it }
    return ByteBuffer.allocate(3 + n.size + c.datos.size).put(if (c.nombre == null) 1 else 2).putShort(n.size.toShort()).put(n).put(c.datos).array()
}
private fun desempacar(b: ByteArray): Carga {
    val nl = if (b.size < 3) -1 else ((b[1].toInt() and 255) shl 8) or (b[2].toInt() and 255)
    if (nl < 0 || b[0] !in 1..2 || 3 + nl > b.size) throw Fallo("Los datos están dañados")
    return Carga(if (b[0].toInt() == 1) null else nombreLimpio(String(b, 3, nl)), b.copyOfRange(3 + nl, b.size))
}

// --------------------------------------------------------------------- posiciones
private fun semilla(tag: String, secreto: String) = sha256((tag + secreto).toByteArray())

private class Perm(private val n: Long, sem: ByteArray?) {
    private val k = LongArray(4) { r -> if (sem == null) 0 else ByteBuffer.wrap(sem).getLong(r * 8) }
    private val on = sem != null
    private val mitad: Int; private val mask: Long
    init { var b = 2; while ((1L shl b) < n && b < 62) b++; mitad = (b + 1) / 2; mask = (1L shl mitad) - 1 }
    private fun f(r: Int, x: Long): Long {
        var z = x + k[r] + -0x61C8864680B583EBL * (r + 1)
        z = (z xor (z ushr 30)) * -0x40A7B892E31B1A47L
        z = (z xor (z ushr 27)) * -0x6B2FB644ECCEEE15L
        return (z xor (z ushr 31)) and mask
    }
    private fun enc(x: Long): Long { var l = x ushr mitad; var r = x and mask; for (i in 0..3) { val t = l xor f(i, r); l = r; r = t }; return (l shl mitad) or r }
    operator fun get(i: Long): Long { if (!on) return i; var y = enc(i); while (y >= n) y = enc(y); return y }
}

abstract class Ranuras(val n: Long) {
    abstract operator fun get(i: Long): Int
    abstract operator fun set(i: Long, v: Int)
    fun cabe(k: Int) = maxOf(0, n * k / 8 - 8)
}
class EnImagen(private val m: Imagen) : Ranuras(m.px.size * 3L) {
    override fun get(i: Long) = (m.px[(i / 3).toInt()] ushr ((i % 3).toInt() * 8)) and 255
    override fun set(i: Long, v: Int) { val p = (i / 3).toInt(); val s = (i % 3).toInt() * 8; m.px[p] = (m.px[p] and (255 shl s).inv()) or (v shl s) }
}
class EnWav(val b: ByteArray, private val ini: Int, tam: Int, private val paso: Int) : Ranuras((tam / paso).toLong()) {
    override fun get(i: Long) = b[ini + (i * paso).toInt()].toInt() and 255
    override fun set(i: Long, v: Int) { b[ini + (i * paso).toInt()] = v.toByte() }
}

private fun meter(s: Ranuras, k: Int, sem: ByteArray?, d: ByteArray, t: Tarea) {
    if (d.size > s.cabe(k)) throw Fallo("No cabe: hacen falta ${bytes(d.size.toLong())} y caben ${bytes(s.cabe(k))}. Usa otro archivo más grande, 2 bits o «adjuntar».")
    val b = ByteBuffer.allocate(8 + d.size).put("TSG1".toByteArray()).putInt(d.size).put(d).array()
    val p = Perm(s.n, sem)
    for (j in 0 until b.size * 8L) {
        val i = p[j / k]; val pos = (j % k).toInt(); val bit = (b[(j shr 3).toInt()].toInt() shr (7 - (j and 7).toInt())) and 1
        s[i] = (s[i] and (1 shl pos).inv()) or (bit shl pos)
        if (j and 0xFFFFF == 0L) t.paso(j / 8, b.size.toLong(), "Escondiendo")
    }
}
private fun sacarBits(s: Ranuras, k: Int, p: Perm, desde: Long, n: Int): ByteArray {
    val o = ByteArray(n)
    for (j in 0 until n * 8L) { val g = desde * 8 + j; val bit = (s[p[g / k]] shr (g % k).toInt()) and 1; val x = (j shr 3).toInt(); o[x] = (o[x].toInt() or (bit shl (7 - (j and 7).toInt()))).toByte() }
    return o
}
private fun buscarBits(s: Ranuras, k: Int, sem: ByteArray?): ByteArray? {
    if (s.n * k < 64) return null
    val p = Perm(s.n, sem); val c = ByteBuffer.wrap(sacarBits(s, k, p, 0, 8))
    if (c.int != 0x54534731) return null
    val l = c.int.toLong() and 0xFFFFFFFFL
    return if (l == 0L || l > s.cabe(k) || l > TOPE) null else sacarBits(s, k, p, 8, l.toInt())
}

// --------------------------------------------------------------------- adjunto al final: [datos][len 8][marca 8]
private fun marca(p: Prot) = if (p is Prot.Nada) "TIOSTEG!".toByteArray() else semilla("TIO-STEG-TAIL:", p.secreto).copyOf(8)

private fun adjuntar(f: File, salida: File, d: ByteArray, m: ByteArray, t: Tarea) = seguro(salida) { tmp ->
    val total = f.length(); var h = 0L
    tmp.outputStream().use { s ->
        val cab = ByteArray(12)
        f.inputStream().use { e -> val b = ByteArray(1 shl 18); while (true) { val n = e.read(b); if (n < 0) break; if (h == 0L) b.copyInto(cab, 0, 0, minOf(n, 12)); s.write(b, 0, n); h += n; t.paso(h, total, f.name) } }
        val o = DataOutputStream(s)
        if (String(cab, 4, 4, Charsets.ISO_8859_1) == "ftyp") { o.writeInt(24 + d.size); o.writeBytes("free") }
        o.write(d); o.writeLong(d.size.toLong()); o.write(m)
    }
}
private fun buscarFinal(f: File, marcas: List<ByteArray>): ByteArray? {
    RandomAccessFile(f, "r").use { r ->
        val n = r.length(); if (n < 17) return null
        r.seek(n - 16)
        val l = r.readLong(); val m = ByteArray(8).also { r.readFully(it) }
        if (marcas.none { it.contentEquals(m) } || l !in 1..(n - 16)) return null
        if (l > TOPE) throw Fallo("Lo que hay escondido es demasiado grande para abrirlo aquí (${bytes(l)})")
        r.seek(n - 16 - l)
        return ByteArray(l.toInt()).also { r.readFully(it) }
    }
}

// --------------------------------------------------------------------- esconder y encontrar
class Hueco(val cap1: Long, val cap2: Long, val texto: String)

private fun ranurasDe(f: File, cargar: (File) -> Imagen?): Pair<Ranuras, Imagen?>? = when (extDe(f.name)) {
    in EXT_IMAGEN -> (leerPng(f) ?: leerBmp(f) ?: cargar(f))?.let { EnImagen(it) to it }
    "wav" -> if (f.length() > TOPE) null else leerWav(f.readBytes())?.let { it to null }
    else -> null
}
fun hueco(f: File, cargar: (File) -> Imagen?): Hueco? = ranurasDe(f, cargar)?.let { (r, im) ->
    Hueco(r.cabe(1), r.cabe(2), (if (im != null) "Imagen ${im.w}×${im.h}" else "Audio WAV") + ": caben ${bytes(r.cabe(1))} (1 bit) o ${bytes(r.cabe(2))} (2 bits)")
}

fun esconder(f: File, c: Carga, p: Prot, metodo: Metodo, t: Tarea, cargar: (File) -> Imagen?): File {
    if (c.datos.size > TOPE) throw Fallo("Demasiado grande para esconderlo (máximo ${bytes(TOPE)})")
    val d = sellar(empacar(c), p)
    val r = if (metodo == Metodo.ADJUNTO) null else ranurasDe(f, cargar)
    if (r == null && metodo != Metodo.ADJUNTO && metodo != Metodo.AUTO) throw Fallo("En este tipo de archivo solo se puede «adjuntar al final»")
    val ext = if (r?.second != null) "png" else f.extension
    val o = libre(f.parentFile!!, f.nameWithoutExtension + "_oculto" + if (ext.isEmpty()) "" else ".$ext")
    if (r == null) adjuntar(f, o, d, marca(p), t)
    else {
        meter(r.first, if (metodo == Metodo.DOSBITS) 2 else 1, if (p is Prot.Nada) null else semilla("TIO-STEG-POS:", p.secreto), d, t)
        seguro(o) { tmp -> tmp.outputStream().use { s -> val im = r.second; if (im != null) escribirPng(im, s) { y -> t.paso(y.toLong(), im.h.toLong(), "Guardando") } else s.write((r.first as EnWav).b) } }
    }
    return o
}

/** null si no hay nada (o no con esa contraseña). El texto dice dónde estaba y cómo iba cifrado. */
fun encontrar(f: File, pw: String, llaves: List<Llave>, cargar: (File) -> Imagen?): Pair<Carga, String>? {
    val ps = buildList { if (pw.isNotEmpty()) add(Prot.Clave(pw)); llaves.filter { it.mia }.forEach { add(Prot.Para(it)) }; add(Prot.Nada) }
    var donde = "adjunto al final del archivo"
    var d = buscarFinal(f, ps.map { marca(it) })
    if (d == null) ranurasDe(f, cargar)?.first?.let { s ->
        busca@ for (k in 1..2) for (p in ps) { d = buscarBits(s, k, if (p is Prot.Nada) null else semilla("TIO-STEG-POS:", p.secreto)); if (d != null) { donde = "en los bits bajos ($k bit)"; break@busca } }
    }
    val (b, como) = abrirSello(d ?: return null, pw, llaves)
    return desempacar(b) to "Estaba $donde, $como."
}

// --------------------------------------------------------------------- PNG, BMP y WAV exactos (ni un bit distinto)
private val FIRMA_PNG = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)

private fun paeth(a: Int, b: Int, c: Int): Int { val p = a + b - c; val x = abs(p - a); val y = abs(p - b); val z = abs(p - c); return if (x <= y && x <= z) a else if (y <= z) b else c }

/** PNG de 8 bits RGB o RGBA. null si es de otra clase: que lo abra Android. */
fun leerPng(f: File): Imagen? {
    if (f.length() !in 33..TOPE) return null
    val b = f.readBytes()
    if (!b.copyOf(8).contentEquals(FIRMA_PNG)) return null
    val x = ByteBuffer.wrap(b)
    val w = x.getInt(16); val h = x.getInt(20); val tipo = b[25].toInt()
    if (b[24].toInt() != 8 || (tipo != 2 && tipo != 6) || b[28].toInt() != 0 || w < 1 || h < 1 || w.toLong() * h > 60_000_000) return null
    val c = if (tipo == 6) 4 else 3
    val inf = Inflater(); val px = IntArray(w * h)
    try {
        var pos = 8; val fila = ByteArray(w * c + 1); var ant = ByteArray(w * c + 1); var y = 0; var lleno = 0
        while (pos + 12 <= b.size && y < h) {
            val l = x.getInt(pos); val nom = x.getInt(pos + 4)
            if (l < 0 || pos + 12L + l > b.size) return null
            if (nom == 0x74524E53) return null                     // tRNS: transparencia por color
            if (nom == 0x49444154) {
                inf.setInput(b, pos + 8, l)
                while (y < h) {
                    val n = inf.inflate(fila, lleno, fila.size - lleno)
                    if (n == 0) break
                    lleno += n
                    if (lleno < fila.size) continue
                    lleno = 0
                    val t = fila[0].toInt()
                    for (i in 1..w * c) {
                        val iz = if (i > c) fila[i - c].toInt() and 255 else 0; val ar = ant[i].toInt() and 255; val ai = if (i > c) ant[i - c].toInt() and 255 else 0
                        fila[i] = (fila[i] + when (t) { 0 -> 0; 1 -> iz; 2 -> ar; 3 -> (iz + ar) / 2; 4 -> paeth(iz, ar, ai); else -> return null }).toByte()
                    }
                    for (i in 0 until w) { val q = 1 + i * c; px[y * w + i] = ((if (c == 4) fila[q + 3].toInt() and 255 else 255) shl 24) or ((fila[q].toInt() and 255) shl 16) or ((fila[q + 1].toInt() and 255) shl 8) or (fila[q + 2].toInt() and 255) }
                    ant = fila.copyOf(); y++
                }
            }
            pos += 12 + l
        }
        return if (y == h) Imagen(px, w, h) else null
    } catch (_: DataFormatException) { return null } finally { inf.end() }
}

fun escribirPng(m: Imagen, salida: OutputStream, fila: (Int) -> Unit = {}) {
    val alfa = m.px.any { it ushr 24 != 255 }; val c = if (alfa) 4 else 3
    val o = DataOutputStream(BufferedOutputStream(salida, 1 shl 16))
    fun trozo(n: String, d: ByteArray, l: Int = d.size) { val nb = n.toByteArray(); val k = CRC32().apply { update(nb); update(d, 0, l) }; o.writeInt(l); o.write(nb); o.write(d, 0, l); o.writeInt(k.value.toInt()) }
    o.write(FIRMA_PNG)
    trozo("IHDR", ByteBuffer.allocate(13).putInt(m.w).putInt(m.h).put(8).put(if (alfa) 6 else 2).put(0).put(0).put(0).array())
    val d = Deflater(6); val buf = ByteArray(1 shl 16)
    var act = ByteArray(m.w * c); var ant = ByteArray(m.w * c); val sal = ByteArray(m.w * c + 1); sal[0] = 4
    fun vacia() { while (true) { val n = d.deflate(buf); if (n == 0) break; trozo("IDAT", buf, n) } }
    for (y in 0 until m.h) {
        for (i in 0 until m.w) { val p = m.px[y * m.w + i]; val q = i * c; act[q] = (p shr 16).toByte(); act[q + 1] = (p shr 8).toByte(); act[q + 2] = p.toByte(); if (alfa) act[q + 3] = (p ushr 24).toByte() }
        for (i in act.indices) sal[i + 1] = (act[i] - paeth(if (i >= c) act[i - c].toInt() and 255 else 0, ant[i].toInt() and 255, if (i >= c) ant[i - c].toInt() and 255 else 0)).toByte()
        d.setInput(sal); vacia()
        val t = ant; ant = act; act = t
        if (y and 63 == 0) fila(y)
    }
    d.finish(); vacia(); d.end()
    trozo("IEND", ByteArray(0)); o.flush()
}

fun leerBmp(f: File): Imagen? {
    if (f.length() !in 54..TOPE) return null
    val b = f.readBytes(); val x = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
    if (b[0] != 'B'.code.toByte() || b[1] != 'M'.code.toByte()) return null
    val ini = x.getInt(10); val w = x.getInt(18); val h0 = x.getInt(22); val h = abs(h0)
    if (x.getShort(28).toInt() != 24 || x.getInt(30) != 0 || w !in 1..30000 || h !in 1..30000) return null
    val paso = (w * 3 + 3) and 3.inv()
    if (ini < 54 || ini + paso.toLong() * h > b.size) return null
    return Imagen(IntArray(w * h) { i -> val y = i / w; val q = ini + (if (h0 > 0) h - 1 - y else y) * paso + i % w * 3; (255 shl 24) or ((b[q + 2].toInt() and 255) shl 16) or ((b[q + 1].toInt() and 255) shl 8) or (b[q].toInt() and 255) }, w, h)
}

fun leerWav(b: ByteArray): EnWav? {
    if (b.size < 44 || String(b, 0, 4, Charsets.ISO_8859_1) != "RIFF" || String(b, 8, 4, Charsets.ISO_8859_1) != "WAVE") return null
    val x = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
    var p = 12L; var bits = 0; var tag = 0
    while (p + 8 <= b.size) {
        val i = p.toInt(); val l = x.getInt(i + 4).toLong() and 0xFFFFFFFFL
        when (String(b, i, 4, Charsets.ISO_8859_1)) {
            "fmt " -> if (l >= 16 && i + 24 <= b.size) { tag = x.getShort(i + 8).toInt() and 0xFFFF; bits = x.getShort(i + 22).toInt(); if (tag == 0xFFFE && l >= 40 && i + 34 <= b.size) tag = x.getShort(i + 32).toInt() }
            "data" -> return if ((tag == 1 || tag == 3) && bits >= 8 && bits % 8 == 0) EnWav(b, i + 8, minOf(l, b.size - p - 8).toInt(), bits / 8) else null
        }
        p += 8 + l + (l and 1)
    }
    return null
}

// --------------------------------------------------------------------- analizar: ¿este archivo esconde algo?
private fun empieza(b: ByteArray, s: String, en: Int = 0) = b.size >= en + s.length && s.indices.all { b[en + it] == s[it].code.toByte() }
fun tipoReal(b: ByteArray): String = when {
    empieza(b, "\u0089PNG") -> "PNG"
    empieza(b, "\u00FF\u00D8\u00FF") -> "JPEG"
    empieza(b, "GIF8") -> "GIF"
    empieza(b, "RIFF") && empieza(b, "WAVE", 8) -> "WAV"
    empieza(b, "RIFF") && empieza(b, "AVI ", 8) -> "AVI"
    empieza(b, "RIFF") && empieza(b, "WEBP", 8) -> "WebP"
    empieza(b, "ftyp", 4) -> "MP4 / MOV"
    empieza(b, "\u001A\u0045\u00DF\u00A3") -> "MKV / WebM"
    empieza(b, "ID3") || empieza(b, "\u00FF\u00FB") || empieza(b, "\u00FF\u00F3") -> "MP3"
    empieza(b, "fLaC") -> "FLAC"
    empieza(b, "OggS") -> "OGG"
    empieza(b, "PK\u0003\u0004") -> "ZIP / Office / APK"
    empieza(b, "Rar!") -> "RAR"
    empieza(b, "7z\u00BC\u00AF") -> "7-Zip"
    empieza(b, "%PDF") -> "PDF"
    empieza(b, "\u007FELF") -> "programa de Linux / Android"
    empieza(b, "TIOCRYP1") -> "cifrado .tio"
    empieza(b, "MZ") -> "programa de Windows"
    empieza(b, "BM") -> "BMP"
    else -> "desconocido"
}

/** Dónde termina de verdad: lo que haya después está pegado. */
private fun finReal(b: ByteArray, tipo: String): Int {
    val x = ByteBuffer.wrap(b)
    when (tipo) {
        "PNG" -> { var p = 8L; while (p + 12 <= b.size) { val l = x.getInt(p.toInt()).toLong() and 0xFFFFFFFFL; if (p + 12 + l > b.size) break; val fin = empieza(b, "IEND", p.toInt() + 4); p += 12 + l; if (fin) return p.toInt() } }
        "JPEG" -> {
            var p = 2
            while (p + 4 <= b.size && b[p] == 0xFF.toByte()) {
                val m = b[p + 1].toInt() and 255
                if (m == 0xD9) return p + 2
                if (m == 0xFF) { p++; continue }
                if (m in 0xD0..0xD8 || m == 1) { p += 2; continue }
                p += 2 + (x.getShort(p + 2).toInt() and 0xFFFF)
                if (m == 0xDA) while (p + 1 < b.size && !(b[p] == 0xFF.toByte() && b[p + 1] != 0.toByte() && (b[p + 1].toInt() and 255) !in 0xD0..0xD7)) p++
            }
        }
        "MP4 / MOV" -> { var p = 0L; while (p + 8 <= b.size) { var l = x.getInt(p.toInt()).toLong() and 0xFFFFFFFFL; if (l == 1L && p + 16 <= b.size) l = x.getLong(p.toInt() + 8); if (l == 0L) return b.size; if (l < 8 || l > b.size - p) break; p += l }; return p.toInt() }
    }
    return b.size
}

private fun lnGamma(x: Double): Double {
    val c = doubleArrayOf(76.18009172947146, -86.50532032941677, 24.01409824083091, -1.231739572450155, 0.1208650973866179e-2, -0.5395239384953e-5)
    var y = x; var s = 1.000000000190015; for (v in c) s += v / ++y
    return -(x + 5.5 - (x + 0.5) * ln(x + 5.5)) + ln(2.5066282746310005 * s / x)
}
private fun gammaP(a: Double, x: Double): Double {
    if (x <= 0) return 0.0
    if (x < a + 1) { var ap = a; var d = 1 / a; var s = d; for (n in 0..499) { ap++; d *= x / ap; s += d; if (d < s * 1e-12) break }; return s * exp(-x + a * ln(x) - lnGamma(a)) }
    var b = x + 1 - a; var c = 1e300; var d = 1 / b; var h = d
    for (i in 1..499) { val an = -i * (i - a); b += 2; d = 1 / (an * d + b); c = b + an / c; val e = d * c; h *= e; if (abs(e - 1) < 1e-12) break }
    return 1 - exp(-x + a * ln(x) - lnGamma(a)) * h
}
/** Chi-cuadrado de Westfeld-Pfitzmann: cerca de 1 = bits bajos rellenados en orden. */
fun chi(s: Ranuras, n: Long): Double {
    val h = LongArray(256); for (i in 0 until n) h[s[i]]++
    var c = 0.0; var g = 0
    for (i in 0..127) { val e = (h[2 * i] + h[2 * i + 1]) / 2.0; if (e >= 5) { c += (h[2 * i] - e) * (h[2 * i] - e) / e; g++ } }
    return if (g < 2) 0.0 else 1 - gammaP((g - 1) / 2.0, c / 2)
}

fun analizar(f: File, pw: String, llaves: List<Llave>, t: Tarea, cargar: (File) -> Imagen?): String {
    if (f.length() > TOPE) throw Fallo("Demasiado grande para analizarlo (máximo ${bytes(TOPE)})")
    val b = f.readBytes(); val tipo = tipoReal(b); val o = StringBuilder("Tipo real: $tipo  ·  ${bytes(b.size.toLong())}\n"); var raro = false
    fun ojo(x: String) { o.append("⚠ $x\n"); raro = true }
    t.paso(1, 4, "Buscando datos ocultos")
    val ext = extDe(f.name)
    if ((tipo == "PNG") != (ext == "png") && tipo in setOf("PNG", "JPEG", "programa de Windows", "ZIP / Office / APK") && Tipo.de(ext) == Tipo.IMAGEN || tipo == "programa de Windows" && ext !in setOf("exe", "dll", "msi")) ojo("La extensión .$ext no coincide con lo que es de verdad.")
    try { encontrar(f, pw, llaves, cargar)?.let { (c, d) -> ojo("Contiene ${if (c.nombre == null) "un mensaje" else "el archivo «${c.nombre}»"}. $d") } }
    catch (e: Fallo) { ojo("Tiene datos del Esteganógrafo, pero: ${e.message}") }
    val fin = finReal(b, tipo)
    if (fin < b.size) { val q = tipoReal(b.copyOfRange(fin, minOf(b.size, fin + 64))); ojo("Hay ${bytes((b.size - fin).toLong())} pegados después del final real" + if (q == "desconocido") "." else ": parece $q.") }
    else if (tipo in setOf("PNG", "JPEG", "MP4 / MOV")) o.append("No hay nada pegado después del final.\n")
    t.paso(2, 4, "Buscando otros archivos dentro")
    for ((s, n) in listOf("PK\u0003\u0004" to "ZIP", "Rar!\u001A\u0007" to "RAR", "7z\u00BC\u00AF\u0027\u001C" to "7-Zip", "%PDF-" to "PDF", "TIOCRYP1" to ".tio")) {
        if (n == "ZIP" && tipo.startsWith("ZIP") || n == "PDF" && tipo == "PDF") continue
        val c = s[0].code.toByte()
        for (i in 16 until b.size - s.length) if (b[i] == c && empieza(b, s, i)) { ojo("Hay una firma de $n dentro (posición $i)."); break }
    }
    t.paso(3, 4, "Analizando los bits bajos")
    ranurasDe(f, cargar)?.first?.takeIf { it.n >= 1000 }?.let { s ->
        var u = 0L; for (i in 0 until s.n) u += s[i] and 1
        val p5 = chi(s, maxOf(1000, s.n / 20))
        o.append(fmt("\nBits bajos: %.2f%% de unos (al azar sería 50%%)\nProbabilidad de relleno en orden: %.1f%% al principio, %.1f%% en total\n", 100.0 * u / s.n, 100 * p5, 100 * chi(s, s.n)))
        if (p5 > 0.95) { if (tipo == "JPEG") o.append("En un JPEG eso no indica nada: se pierde al comprimir.\n") else ojo("El principio parece rellenado con datos ocultos.") }
        else o.append("Lo escondido con contraseña y repartido al azar casi no se detecta así.\n")
    }
    return o.append(if (raro) "\nRESULTADO: ⚠ hay señales de datos ocultos." else "\nRESULTADO: sin señales claras de datos ocultos.").toString()
}
