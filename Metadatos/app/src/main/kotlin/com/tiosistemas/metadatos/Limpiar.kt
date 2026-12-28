// Hace una copia sin metadatos. La imagen y el vídeo no se vuelven a comprimir: se copian tal cual, sin perder calidad.
package com.tiosistemas.metadatos

import java.io.IOException
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class NoSePuede(m: String) : IOException(m)
/** La copia se describe como una lista de trozos: del original, bytes nuevos o ceros. */
class Plan { private class T(val de: Long, val n: Long, val b: ByteArray?); private val l = ArrayList<T>()
    fun copia(de: Long, hasta: Long) { if (hasta > de) l += T(de, hasta - de, null) }; fun pon(b: ByteArray) { l += T(-1, b.size.toLong(), b) }; fun ceros(n: Long) { if (n > 0) l += T(-1, n, null) }
    val tam get() = l.sumOf { it.n }
    fun escribe(f: Fuente, o: OutputStream, avance: (Long) -> Unit = {}) { val b = ByteArray(1 shl 18); val vacio = ByteArray(1 shl 18); var van = 0L; val e = f.corriente(); var donde = 0L
        for (t in l) { if (t.b != null) { o.write(t.b); van += t.n; continue }; var q = t.n; if (t.de >= 0) { var s = t.de - donde; if (s < 0) throw IllegalStateException("plan desordenado"); while (s > 0) { val x = e.read(b, 0, minOf(s, b.size.toLong()).toInt()); if (x < 0) throw IOException("El original está cortado"); s -= x }; donde = t.de + t.n }
            while (q > 0) { val k = minOf(q, b.size.toLong()).toInt(); val x = if (t.de >= 0) e.read(b, 0, k) else k; if (x < 0) throw IOException("El original está cortado"); o.write(if (t.de >= 0) b else vacio, 0, x); q -= x; van += x; avance(van) } } } }
private fun be32(v: Long) = ByteArray(4) { (v shr (24 - it * 8)).toByte() }; private fun le32(v: Long) = ByteArray(4) { (v shr it * 8).toByte() }

fun sePuede(t: Formato) = t !in setOf(Formato.TIFF, Formato.PDF, Formato.OTRO)
/** Escribe en [o] la copia limpia de [f]. */
fun limpia(f: Fuente, o: OutputStream, avance: (Long) -> Unit = {}) { val p = when (formato(f)) { Formato.JPEG -> jpegLimpio(f); Formato.PNG -> pngLimpio(f); Formato.WEBP -> webpLimpio(f); Formato.GIF -> gifLimpio(f); Formato.HEIF -> cajasLimpias(f, true); Formato.MP4 -> cajasLimpias(f, false); Formato.MP3 -> mp3Limpio(f); Formato.OFFICE -> { officeLimpio(f, o); return }; Formato.TIFF -> throw NoSePuede("En los RAW y TIFF los datos forman parte de la foto: quitarlos la rompería"); Formato.PDF -> throw NoSePuede("Los PDF solo se pueden ver"); Formato.OTRO -> throw NoSePuede("No conozco este tipo de archivo") }; p.escribe(f, o, avance); o.flush() }

private fun jpegLimpio(f: Fuente): Plan { val (l, fin) = trozosJpeg(f); if (l.none { it.m == 0xDA }) throw NoSePuede("La foto está dañada"); val giro = lee(f).giro; val p = Plan(); p.pon(byteArrayOf(-1, 0xD8.toByte())); var girada = giro !in 2..8
    fun gira() { if (!girada) { girada = true; val e = "Exif\u0000\u0000".toByteArray() + exifGiro(giro); p.pon(byteArrayOf(-1, 0xE1.toByte(), 0, (e.size + 2).toByte()) + e) } }
    for (s in l) when (clase(f, s)) { "JFIF" -> if (s.fin - s.datos >= 14) p.pon(byteArrayOf(-1, 0xE0.toByte(), 0, 16) + f.bytes(s.datos, 12) + byteArrayOf(0, 0)); "ICC", "ADOBE" -> { gira(); p.copia(s.pos, s.fin) }; "" -> { gira(); p.copia(s.pos, s.fin) }; else -> {} }
    if (fin <= f.tam && f.u8(fin - 2) == 0xFF && f.u8(fin - 1) == 0xD9) p.copia(fin - 2, fin) else p.pon(byteArrayOf(-1, 0xD9.toByte())); return p }

private val PNG_SI = setOf("IHDR", "PLTE", "IDAT", "IEND", "gAMA", "cHRM", "sRGB", "iCCP", "sBIT", "bKGD", "hIST", "tRNS", "pHYs", "sPLT", "acTL", "fcTL", "fdAT", "cICP", "mDCV", "cLLI")
private fun pngLimpio(f: Fuente): Plan { val l = trozosPng(f); if (l.none { it.first == "IDAT" } || l.last().first != "IEND") throw NoSePuede("La imagen está cortada"); val g = lee(f).giro; val p = Plan(); p.copia(0, 8)
    for ((t, q, n) in l) { if (t in PNG_SI) p.copia(q, q + 12 + n); if (t == "IHDR" && g in 2..8) { val c = "eXIf".toByteArray() + exifGiro(g); p.pon(be32(c.size - 4L) + c + be32(CRC32().apply { update(c) }.value)) } }; return p }
private fun webpLimpio(f: Fuente): Plan { val l = trozosWebp(f); if (l.none { it.first == "VP8 " || it.first == "VP8L" || it.first == "ANMF" }) throw NoSePuede("La imagen está cortada"); val g = lee(f).giro; val si = setOf("VP8 ", "VP8L", "VP8X", "ALPH", "ANIM", "ANMF", "ICCP"); val gira = g in 2..8 && l.any { it.first == "VP8X" }; val q = l.filter { it.first in si }; val x = exifGiro(g)
    val p = Plan(); p.pon("RIFF".toByteArray() + le32(4 + q.sumOf { 8 + it.third + (it.third and 1) } + if (gira) 8L + x.size else 0) + "WEBP".toByteArray())
    for ((t, a, n) in q) if (t == "VP8X") { val b = f.bytes(a, 8 + n.toInt()); b[8] = (b[8].toInt() and 0x0C.inv() or if (gira) 8 else 0).toByte(); p.pon(b) } else { p.copia(a, minOf(f.tam, a + 8 + n)); if (n and 1 == 1L) p.pon(byteArrayOf(0)) }
    if (gira) p.pon("EXIF".toByteArray() + le32(x.size.toLong()) + x); return p }
private fun gifLimpio(f: Fuente): Plan { val p = Plan(); val l = trozosGif(f); for ((t, a, b) in l) if (t == "OTRO" || t == "APP:NETSCAPE2.0" || t == "APP:ANIMEXTS1.0") p.copia(a, b); if (f.u8(l.last().second) != 0x3B) p.pon(byteArrayOf(0x3B)); return p }
private fun mp3Limpio(f: Fuente): Plan { var a = id3(f); var b = f.tam; if (b - a > 128 && f.letras(b - 128, 3) == "TAG") b -= 128; if (b - a > 32 && f.letras(b - 32, 8) == "APETAGEX") { val n = f.le32(b - 20) + if (f.u8(b - 9) and 128 != 0) 32 else 0; if (n <= b - a) b -= n }; while (a < b && f.u8(a) == 0) a++; if (a >= b) throw NoSePuede("El audio está vacío"); return Plan().apply { copia(a, b) } }

/** MP4, MOV y HEIC: se escriben ceros encima de los datos sin mover nada de sitio, así el vídeo sigue funcionando. */
private fun cajasLimpias(f: Fuente, foto: Boolean): Plan {
    val tapa = java.util.TreeMap<Long, Pair<Long, ByteArray?>>() // desde -> (cuánto, con qué)
    fun ceros(a: Long, b: Long) { if (b > a) { val v = tapa[a]; if (v == null || v.first < b - a) tapa[a] = (b - a) to null } }
    fun fuera(c: Caja) { val d = if (c.t == "uuid") c.datos - 16 else c.datos; tapa[c.pos + 4] = 4L to "free".toByteArray(); ceros(d, c.fin) }
    val top = cajasDe(f, 0, f.tam); val moov = top.firstOrNull { it.t == "moov" }; val metas = top.filter { it.t == "meta" }
    if (foto && metas.isEmpty() && moov == null || !foto && moov == null) throw NoSePuede("El archivo está cortado o es de un tipo raro")
    val datosTxt = setOf("vide", "soun", "text", "sbtl", "subt", "clcp", "tmcd", "pict", "auxv", "hint")
    for (c in top) when (c.t) { "ftyp", "mdat", "moof", "mfra", "sidx", "ssix", "styp", "pdin", "prft", "moov" -> {}; "wide" -> {}; "free", "skip" -> ceros(c.datos, c.fin); "meta" -> if (foto) { val l = piezas(f, c); for (x in l) if (x.tipo == "Exif" || x.tipo == "mime" || x.tipo == "uri ") { if (x.trozos.isEmpty()) throw NoSePuede("No encuentro dónde guarda sus datos"); var resto = if (x.tipo == "Exif") byteArrayOf(0, 0, 0, 0) + exifGiro(1) else if (x.mime == "application/rdf+xml") "<x:xmpmeta xmlns:x=\"adobe:ns:meta/\"/>".toByteArray() else ByteArray(0)
            for ((a, n0) in x.trozos) { val n = if (n0 == 0L) throw NoSePuede("Guarda los datos de una forma que no sé borrar") else n0; if (a < 0 || a + n > f.tam) throw NoSePuede("El archivo está cortado"); val k = minOf(n, resto.size.toLong()).toInt(); if (k > 0) tapa[a] = k.toLong() to resto.copyOf(k); resto = resto.copyOfRange(k, resto.size); ceros(a + k, a + n) } } } else fuera(c); else -> fuera(c) }
    if (moov != null) { val rota = f.hijas(moov).any { it.t == "mvex" }
        fun fechas(c: Caja) { val v1 = f.u8(c.datos) == 1; ceros(c.datos + 4, c.datos + if (v1) 20 else 12) }
        for (c in f.hijas(moov)) when (c.t) { "mvhd" -> fechas(c); "mvex", "iods", "cmov" -> {}; "trak" -> { val h = tipoPista(f, c)
            if (h !in datosTxt) { if (rota) throw NoSePuede("Lleva una pista de datos que no sé borrar en este tipo de vídeo"); for ((a, n) in muestras(f, c)) ceros(a, a + n); fuera(c) }
            else for (x in f.hijas(c)) when (x.t) { "tkhd" -> fechas(x); "udta", "meta" -> fuera(x); "uuid" -> if (uuid(f, x) == UUID_XMP) fuera(x); "mdia" -> { for (y in f.hijas(x)) if (y.t == "mdhd") fechas(y) else if (y.t == "hdlr") ceros(y.datos + 24, y.fin) else if (y.t == "udta" || y.t == "meta") fuera(y)
                if (h == "vide") f.baja(x, "minf", "stbl", "stsd")?.let { s -> for (e in cajasDe(f, s.datos + 8, s.fin)) if (e.datos + 74 <= e.fin) ceros(e.datos + 42, e.datos + 74) } } } }
            else -> fuera(c) } }
    val p = Plan(); var q = 0L; val fin = top.last().fin // lo que haya detrás de la última caja se tira
    for ((a, v) in tapa) { val b = a + v.first; if (b <= q) continue; if (a > q) p.copia(q, a); if (v.second != null && a >= q) p.pon(v.second!!) else p.ceros(b - maxOf(a, q)); q = b }
    p.copia(q, fin); if (p.tam != fin) throw NoSePuede("No me cuadran las cuentas; mejor no tocarlo"); return p
}
/** Dónde está cada dato de una pista dentro del vídeo. */
private fun muestras(f: Fuente, trak: Caja): List<Pair<Long, Long>> { val s = f.baja(trak, "mdia", "minf", "stbl") ?: return emptyList(); val h = f.hijas(s).associateBy { it.t }; val sz = h["stsz"] ?: throw NoSePuede("Lleva una pista de datos que no sé borrar"); val sc = h["stsc"] ?: return emptyList(); val co = h["stco"] ?: h["co64"] ?: return emptyList(); val fijo = f.be32(sz.datos + 4); val total = f.be32(sz.datos + 8); val r = ArrayList<Pair<Long, Long>>(); val nc = f.be32(co.datos + 4); val ns = f.be32(sc.datos + 4); var k = 0L; var i = 0L
    for (c in 0 until nc) { while (i + 1 < ns && f.be32(sc.datos + 8 + (i + 1) * 12) <= c + 1) i++; val por = if (ns == 0L) 0 else f.be32(sc.datos + 12 + i * 12); val a = if (co.t == "co64") f.be64(co.datos + 8 + c * 8) else f.be32(co.datos + 8 + c * 4); var n = 0L; for (x in 0 until por) if (k < total) { n += if (fijo != 0L) fijo else f.be32(sz.datos + 12 + k * 4); k++ }; if (a < 0 || a + n > f.tam) throw NoSePuede("El vídeo está cortado"); if (n > 0) r += a to n }
    return r }

private fun officeLimpio(f: Fuente, o: OutputStream) { val xml = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"; val nuevo = mapOf("docProps/core.xml" to "$xml<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\"/>", "docProps/app.xml" to "$xml<Properties xmlns=\"http://schemas.openxmlformats.org/officeDocument/2006/extended-properties\"/>", "docProps/custom.xml" to "$xml<Properties xmlns=\"http://schemas.openxmlformats.org/officeDocument/2006/custom-properties\"/>", "meta.xml" to "$xml<office:document-meta xmlns:office=\"urn:oasis:names:tc:opendocument:xmlns:office:1.0\" office:version=\"1.2\"/>")
    val z = ZipOutputStream(o); ZipInputStream(f.corriente()).use { e -> while (true) { val x = e.nextEntry ?: break; var b = nuevo[x.name]?.toByteArray() ?: e.readBytes(); if ("/media/" in x.name || x.name.startsWith("Pictures/")) try { val m = Memoria(b); if (sePuede(formato(m))) b = java.io.ByteArrayOutputStream().also { s -> limpia(m, s) }.toByteArray() } catch (_: IOException) {}
        z.putNextEntry(ZipEntry(x.name).apply { time = 315_619_200_000L; if (x.name == "mimetype") { method = ZipEntry.STORED; size = b.size.toLong(); crc = CRC32().apply { update(b) }.value } }); z.write(b); z.closeEntry() } }; z.finish(); z.flush() }
