// Reconoce cada formato y saca lo que lleva dentro.
package com.tiosistemas.metadatos

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Locale
import java.util.zip.InflaterInputStream
import java.util.zip.ZipInputStream

enum class Formato(val titulo: String, val ext: String, val mime: String) { JPEG("Foto JPEG", "jpg", "image/jpeg"), PNG("Imagen PNG", "png", "image/png"), WEBP("Imagen WebP", "webp", "image/webp"), GIF("Imagen GIF", "gif", "image/gif"), HEIF("Foto HEIC/AVIF", "heic", "image/heic"), MP4("Vídeo MP4", "mp4", "video/mp4"), TIFF("Foto TIFF/RAW", "tif", "image/tiff"), MP3("Audio MP3", "mp3", "audio/mpeg"), OFFICE("Documento de Office", "docx", "application/octet-stream"), PDF("Documento PDF", "pdf", "application/pdf"), OTRO("Archivo", "bin", "application/octet-stream") }

fun formato(f: Fuente): Formato { val c = f.letras(0, minOf(16L, f.tam).toInt()); return when {
    c.startsWith("\u00FF\u00D8\u00FF") -> Formato.JPEG; c.startsWith("\u0089PNG\r\n\u001A\n") -> Formato.PNG; c.startsWith("RIFF") && c.length >= 12 && c.substring(8, 12) == "WEBP" -> Formato.WEBP; c.startsWith("GIF8") -> Formato.GIF
    c.length >= 12 && c.substring(4, 8) == "ftyp" -> { val n = f.be32(0).coerceAtMost(200).toInt(); val m = f.letras(8, (n - 8).coerceAtLeast(4)); if (listOf("heic", "heix", "heim", "heis", "mif1", "msf1", "avif", "avis", "hevc", "hevx").any { it in m }) Formato.HEIF else Formato.MP4 }
    c.length >= 8 && c.substring(4, 8) in setOf("moov", "mdat", "wide") -> Formato.MP4; c.startsWith("II*\u0000") || c.startsWith("MM\u0000*") -> Formato.TIFF; c.startsWith("%PDF") -> Formato.PDF
    c.startsWith("ID3") || c.length > 1 && c[0].code == 0xFF && c[1].code in setOf(0xFB, 0xFA, 0xF3, 0xF2) -> Formato.MP3
    c.startsWith("PK\u0003\u0004") -> if (esOffice(f)) Formato.OFFICE else Formato.OTRO; else -> Formato.OTRO } }
private fun esOffice(f: Fuente) = try { ZipInputStream(f.corriente()).use { z -> (0 until 5).any { val n = z.nextEntry?.name ?: return@any false; n == "[Content_Types].xml" || n == "mimetype" && String(z.readBytes()).startsWith("application/vnd.oasis") } } } catch (_: IOException) { false } catch (_: IllegalArgumentException) { false }

/** [rapido]: para repasar miles de fotos; no mira qué hay escondido detrás de los JPEG. */
fun lee(f: Fuente, rapido: Boolean = false): Ficha { val t = formato(f); val r = Ficha(t.titulo)
    try { when (t) { Formato.JPEG -> jpeg(f, r, rapido); Formato.PNG -> png(f, r); Formato.WEBP -> webp(f, r); Formato.GIF -> gif(f, r); Formato.HEIF, Formato.MP4 -> cajas(f, r, t); Formato.TIFF -> leeExif(f, 0, r); Formato.MP3 -> mp3(f, r); Formato.OFFICE -> office(f, r); Formato.PDF -> pdf(f, r); Formato.OTRO -> {} } }
    catch (e: IOException) { r.mas("Archivo", "Aviso", "Está cortado o dañado: ${e.message}") }
    if (r.hayLugar) r.datos.add(0, Dato("Dónde", "Coordenadas", coord(r.lat, r.lon), Delata.LUGAR)); return r }

// ---------------------------------------------------------------------- JPEG
class Seg(val m: Int, val pos: Long, val fin: Long) { val datos get() = pos + 4 }
/** Trocea un JPEG. El trozo 0xDA (la imagen) llega hasta la marca siguiente. Devuelve también dónde acaba la foto. */
fun trozosJpeg(f: Fuente, rapido: Boolean = false): Pair<List<Seg>, Long> { val l = ArrayList<Seg>(); var p = 2L
    while (true) {
        if (f.u8(p) != 0xFF) { if (f.u8(p) < 0) return l to f.tam; p++; continue }; val m = f.u8(p + 1); if (m < 0) return l to f.tam; if (m == 0xFF) { p++; continue }
        if (m == 0xD9) return l to p + 2; if (m == 0 || m in 0xD0..0xD8 || m == 1) { p += 2; continue }
        var q = p + 2 + f.be16(p + 2); if (q > f.tam) return l to f.tam
        if (m == 0xDA && rapido) return l to f.tam
        if (m == 0xDA) { while (true) { val a = f.u8(q); if (a < 0) break; if (a == 0xFF) { val b = f.u8(q + 1); if (b < 0) { q = f.tam; break }; if (b != 0 && b !in 0xD0..0xD7 && b != 0xFF) break; q += if (b == 0xFF) 1 else 2 } else q++ } }
        l += Seg(m, p, q); p = q
    } }
fun clase(f: Fuente, s: Seg): String { val c = f.letras(s.datos, minOf(40L, s.fin - s.datos).toInt()); return when { s.m == 0xE1 && c.startsWith("Exif\u0000") -> "EXIF"; s.m == 0xE1 && c.startsWith("http://ns.adobe.com/xap/") -> "XMP"; s.m == 0xE1 && c.startsWith("http://ns.adobe.com/xmp/ext") -> "XMP2"; s.m == 0xE2 && c.startsWith("ICC_PROFILE") -> "ICC"; s.m == 0xE2 && c.startsWith("MPF") -> "MPF"; s.m == 0xED && c.startsWith("Photoshop") -> "PS"; s.m == 0xEE && c.startsWith("Adobe") -> "ADOBE"; s.m == 0xE0 && c.startsWith("JFIF") -> "JFIF"; s.m == 0xEB -> "C2PA"; s.m == 0xFE -> "COM"; s.m in 0xE0..0xEF -> "APP"; else -> "" } }
private fun jpeg(f: Fuente, r: Ficha, rapido: Boolean) { val (l, fin) = trozosJpeg(f, rapido)
    for (s in l) { val n = (s.fin - s.datos).toInt(); when (clase(f, s)) {
        "EXIF" -> leeExif(Memoria(f.bytes(s.datos + 6, n - 6)), 0, r)
        "XMP" -> leeXmp(String(f.bytes(s.datos + 29, n - 29), Charsets.UTF_8), r); "XMP2" -> r.mas("XMP", "XMP ampliado", peso(n.toLong()), Delata.OCULTO)
        "PS" -> leePhotoshop(f.bytes(s.datos + 14, n - 14), r); "COM" -> r.mas("Comentario", "Comment", String(f.bytes(s.datos, n), Charsets.UTF_8), Delata.PERSONA)
        "JFIF" -> if (n >= 12) r.mas("Imagen", "JFIF", "${f.u8(s.datos + 5)}.0${f.u8(s.datos + 6)}, ${f.be16(s.datos + 8)}x${f.be16(s.datos + 10)}")
        "ICC" -> if (f.u8(s.datos + 12) == 1) icc(f.bytes(s.datos + 14, n - 14), r); "MPF" -> r.mas("Imagen", "Varias imágenes (MPF)", "Lleva otra imagen detrás: HDR, vista previa o retrato"); "C2PA" -> if (r.datos.none { it.nombre == C2PA }) r.mas("Procedencia", C2PA, "Lleva firma de origen o de edición", Delata.IA)
        "APP" -> r.mas("Otros bloques", "APP${s.m - 0xE0}", f.letras(s.datos, minOf(n, 24)).takeWhile { it in ' '..'~' } + " ($n bytes)")
        else -> if (s.m in 0xC0..0xCF && s.m != 0xC4 && s.m != 0xC8 && s.m != 0xCC && n >= 6) { r.mas("Imagen", "Tamaño", "${f.be16(s.datos + 3)} x ${f.be16(s.datos + 1)}"); r.mas("Imagen", "Colores", "${f.u8(s.datos)} bits, ${f.u8(s.datos + 5)} canales"); if (s.m == 0xC2) r.mas("Imagen", "Modo", "Progresivo") } } }
    if (fin < f.tam) { val c = f.letras(fin, minOf(4000L, f.tam - fin).toInt()); r.mas("Escondido", "Detrás de la foto", peso(f.tam - fin) + if ("ftyp" in c) " (un vídeo: foto en movimiento)" else if (c.startsWith("\u00FF\u00D8")) " (otra imagen)" else "", Delata.OCULTO) } }
const val C2PA = "Credenciales de contenido (C2PA)"
fun icc(b: ByteArray, r: Ficha) { val f = Memoria(b); if (b.size < 132) return; for (i in 0 until minOf(f.be32(128), 60)) { val e = 132 + i * 12; if (f.letras(e, 4) != "desc") continue; val p = f.be32(e + 4); val v = when (f.letras(p, 4)) { "desc" -> f.letras(p + 12, (f.be32(p + 8).toInt() - 1).coerceIn(0, 200)); "mluc" -> String(f.hasta(p + f.be32(p + 24), f.be32(p + 20).coerceAtMost(400)), Charsets.UTF_16BE); else -> "" }; r.mas("Imagen", "Perfil de color", v.trimEnd('\u0000')) } }

// ---------------------------------------------------------------------- PNG, WebP y GIF
fun trozosPng(f: Fuente): List<Triple<String, Long, Long>> { val l = ArrayList<Triple<String, Long, Long>>(); var p = 8L; while (p + 12 <= f.tam) { val n = f.be32(p); val t = f.letras(p + 4, 4); if (p + 12 + n > f.tam) break; l += Triple(t, p, n); p += 12 + n; if (t == "IEND") break }; return l }
private fun infla(b: ByteArray, de: Int) = try { InflaterInputStream(ByteArrayInputStream(b, de, b.size - de)).use { i -> val o = ByteArrayOutputStream(); val x = ByteArray(8192); while (o.size() < 8_000_000) { val n = i.read(x); if (n < 0) break; o.write(x, 0, n) }; o.toByteArray() } } catch (_: IOException) { ByteArray(0) }
private fun png(f: Fuente, r: Ficha) { val l = trozosPng(f)
    for ((t, p, n) in l) { val d = p + 8; when (t) {
        "IHDR" -> { r.mas("Imagen", "Tamaño", "${f.be32(d)} x ${f.be32(d + 4)}"); r.mas("Imagen", "Colores", "${f.u8(d + 8)} bits, ${when (f.u8(d + 9)) { 0 -> "gris"; 2 -> "color"; 3 -> "paleta"; 4 -> "gris con transparencia"; else -> "color con transparencia" }}") }
        "tEXt", "zTXt", "iTXt" -> { val b = f.hasta(d, n); val k = b.indexOf(0); if (k > 0) { val nom = String(b, 0, k, Charsets.ISO_8859_1); val v = when (t) { "tEXt" -> letras(b.copyOfRange(k + 1, b.size)); "zTXt" -> String(infla(b, minOf(k + 2, b.size)), Charsets.UTF_8); else -> { var q = minOf(k + 3, b.size); repeat(2) { while (q < b.size && b[q].toInt() != 0) q++; q++ }; q = minOf(q, b.size); if (b.getOrNull(k + 1)?.toInt() == 1) String(infla(b, q), Charsets.UTF_8) else String(b, q, b.size - q, Charsets.UTF_8) } }
            if (nom == "XML:com.adobe.xmp") leeXmp(v, r) else if (nom.startsWith("Raw profile type")) { val h = v.filter { !it.isWhitespace() }; val i = h.indexOf("45786966"); r.mas("PNG", nom, "($n bytes)", Delata.OCULTO); if (i >= 0) { val x = h.substring(i).let { s -> ByteArray(s.length / 2) { j -> s.substring(j * 2, j * 2 + 2).toIntOrNull(16)?.toByte() ?: 0 } }; leeExif(Memoria(x), 6, r) } } else ponTexto(r, "PNG", nom, v) } }
        "eXIf" -> leeExif(Memoria(f.hasta(d, n)), 0, r); "tIME" -> r.mas("PNG", "ModifyDate", "%04d:%02d:%02d %02d:%02d:%02d".format(Locale.ROOT, f.be16(d), f.u8(d + 2), f.u8(d + 3), f.u8(d + 4), f.u8(d + 5), f.u8(d + 6)), Delata.FECHA); "pHYs" -> if (f.u8(d + 8) == 1) r.mas("Imagen", "Resolución", "${Math.round(f.be32(d) * .0254)} ppp")
        "iCCP" -> { val b = f.hasta(d, n); val k = b.indexOf(0); if (k >= 0) icc(infla(b, minOf(k + 2, b.size)), r) }; "acTL" -> r.mas("Imagen", "Animada", "${f.be32(d)} fotogramas"); "caBX" -> r.mas("Procedencia", C2PA, "Lleva firma de origen o de edición", Delata.IA) } }
    val fin = l.lastOrNull()?.let { it.second + 12 + it.third } ?: 8; if (fin < f.tam) r.mas("Escondido", "Detrás de la imagen", peso(f.tam - fin), Delata.OCULTO) }
fun trozosWebp(f: Fuente): List<Triple<String, Long, Long>> { val l = ArrayList<Triple<String, Long, Long>>(); var p = 12L; val fin = minOf(f.tam, 8 + f.le32(4)); while (p + 8 <= fin) { val n = f.le32(p + 4); if (p + 8 + n > f.tam) break; l += Triple(f.letras(p, 4), p, n); p += 8 + n + (n and 1) }; return l }
private fun webp(f: Fuente, r: Ficha) { for ((t, p, n) in trozosWebp(f)) { val d = p + 8; when (t) { "VP8X" -> { fun u(q: Long) = f.u8(q) or (f.u8(q + 1) shl 8) or (f.u8(q + 2) shl 16)
        r.mas("Imagen", "Tamaño", "${u(d + 4) + 1} x ${u(d + 7) + 1}") }; "EXIF" -> leeExif(Memoria(f.hasta(d, n)), if (f.letras(d, 4) == "Exif") 6 else 0, r); "XMP " -> leeXmp(String(f.hasta(d, n), Charsets.UTF_8), r); "ICCP" -> icc(f.hasta(d, n), r); "VP8 " -> r.mas("Imagen", "Compresión", "Con pérdida"); "VP8L" -> r.mas("Imagen", "Compresión", "Sin pérdida"); "ANIM" -> r.mas("Imagen", "Animada", "Sí"); "C2PA" -> r.mas("Procedencia", C2PA, "Lleva firma de origen o de edición", Delata.IA) } }
    val fin = 8 + f.le32(4); if (fin < f.tam) r.mas("Escondido", "Detrás de la imagen", peso(f.tam - fin), Delata.OCULTO) }
/** (tipo, desde, hasta): COM, APP:nombre u OTRO. */
fun trozosGif(f: Fuente): List<Triple<String, Long, Long>> { val l = ArrayList<Triple<String, Long, Long>>(); fun tabla(x: Int) = if (x and 128 != 0) 3L shl ((x and 7) + 1) else 0L
    fun sub(q0: Long): Long { var q = q0; while (true) { val n = f.u8(q); if (n < 0) return f.tam; q += 1 + n; if (n == 0) return minOf(q, f.tam) } }
    var p = 13 + tabla(f.u8(10)); l += Triple("OTRO", 0L, p)
    while (true) { when (f.u8(p)) { 0x21 -> { val k = f.u8(p + 1); val q = sub(p + 2); l += Triple(if (k == 0xFE) "COM" else if (k == 0xFF) "APP:" + f.letras(p + 3, 11) else "OTRO", p, q); p = q }; 0x2C -> { val q = sub(p + 10 + tabla(f.u8(p + 9)) + 1); l += Triple("OTRO", p, q); p = q }; 0x3B -> { l += Triple("OTRO", p, p + 1); return l }; else -> return l } } }
private fun gif(f: Fuente, r: Ficha) { fun u(p: Long) = f.u8(p) or (f.u8(p + 1) shl 8)
    r.mas("Imagen", "Tamaño", "${u(6)} x ${u(8)}"); val l = trozosGif(f)
    for ((t, a, b) in l) when { t == "COM" -> r.mas("GIF", "Comment", String(ByteArrayOutputStream().also { o -> var q = a + 2; while (true) { val n = f.u8(q); if (n <= 0) break; o.write(f.hasta(q + 1, n.toLong())); q += 1 + n } }.toByteArray(), Charsets.UTF_8), Delata.PERSONA); t == "APP:XMP DataXMP" -> leeXmp(String(f.hasta(a + 14, b - a - 14), Charsets.UTF_8), r); t.startsWith("APP:") -> r.mas("GIF", "Bloque", t.substring(4)) }
    if (l.last().third < f.tam) r.mas("Escondido", "Detrás de la imagen", peso(f.tam - l.last().third), Delata.OCULTO) }

// ---------------------------------------------------------------------- cajas: MP4, MOV, HEIC y AVIF
class Caja(val t: String, val pos: Long, val datos: Long, val fin: Long)
fun cajasDe(f: Fuente, de: Long, hasta: Long): List<Caja> { val l = ArrayList<Caja>(); var p = de
    while (p + 8 <= hasta && l.size < 20000) { var n = f.be32(p); var d = p + 8; if (n == 1L) { if (p + 16 > hasta) break; n = f.be64(p + 8); d = p + 16 } else if (n == 0L) n = hasta - p; val t = f.letras(p + 4, 4); if (n < d - p || p + n > hasta) break; l += Caja(t, p, if (t == "uuid") d + 16 else d, p + n); p += n }; return l }
fun Fuente.hijas(c: Caja, salta: Long = 0) = cajasDe(this, c.datos + salta, c.fin)
/** En los MOV la caja «meta» no lleva los 4 bytes de versión y en los MP4 sí. */
fun Fuente.hijasMeta(c: Caja) = if (c.datos + 8 <= c.fin && letras(c.datos + 4, 4) == "hdlr") hijas(c) else hijas(c, 4)
fun uuid(f: Fuente, c: Caja) = f.bytes(c.datos - 16, 16).joinToString("") { "%02x".format(Locale.ROOT, it) }
const val UUID_XMP = "be7acfcb97a942e89c71999491e3afac"
private val QT = mapOf("©nam" to "Title", "©ART" to "Artist", "©alb" to "Album", "©day" to "Date", "©cmt" to "Comment", "©too" to "Encoder", "©swr" to "Software", "©mak" to "Make", "©mod" to "Model", "©xyz" to "GPSCoordinates", "©gen" to "Genre", "©wrt" to "Composer", "©aut" to "Author", "cprt" to "Copyright", "desc" to "Description", "©des" to "Description", "©fmt" to "Format", "©inf" to "Information")
private fun iso6709(v: String, r: Ficha) = Regex("([+-]\\d+(?:\\.\\d+)?)([+-]\\d+(?:\\.\\d+)?)").find(v)?.let { m -> r.lugar(m.groupValues[1].toDouble(), m.groupValues[2].toDouble()) }
private fun desde1904(s: Long) = if (s <= 0) "" else java.text.SimpleDateFormat("yyyy:MM:dd HH:mm:ss 'UTC'", Locale.ROOT).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date((s - 2082844800L) * 1000))
private fun duracion(s: Double) = if (s < 60) "${num(Math.round(s * 100) / 100.0)} s" else { val t = Math.round(s); if (t >= 3600) "%d:%02d:%02d".format(Locale.ROOT, t / 3600, t / 60 % 60, t % 60) else "%d:%02d".format(Locale.ROOT, t / 60, t % 60) }

private fun cajas(f: Fuente, r: Ficha, t: Formato) { val top = cajasDe(f, 0, f.tam)
    for (c in top) when (c.t) { "ftyp" -> { val m = f.letras(c.datos, 4); r.mas("Vídeo e imagen", "Marca del formato", m.trim()); if (t == Formato.HEIF && m.startsWith("avi")) r.tipo = "Imagen AVIF" else if (m == "qt  ") r.tipo = "Vídeo MOV"; if (t == Formato.MP4 && m.startsWith("M4A")) r.tipo = "Audio M4A" }
        "moov" -> moov(f, c, r); "meta" -> if (t == Formato.HEIF) heif(f, c, r) else itunes(f, c, r); "uuid" -> if (uuid(f, c) == UUID_XMP) leeXmp(String(f.hasta(c.datos, c.fin - c.datos), Charsets.UTF_8), r) else r.mas("Otros bloques", "uuid", "${uuid(f, c)} (${peso(c.fin - c.pos)})", if (uuid(f, c) == "d8fec3d61b0e483c92975828877ec481") Delata.IA else null)
        "mpvd" -> r.mas("Escondido", "Vídeo dentro de la foto", peso(c.fin - c.pos), Delata.OCULTO); "udta" -> udta(f, c, r) }
    val fin = top.lastOrNull()?.fin ?: 0; if (fin < f.tam) r.mas("Escondido", "Detrás del final", peso(f.tam - fin), Delata.OCULTO) }
private fun moov(f: Fuente, m: Caja, r: Ficha) { var n = 0
    for (c in f.hijas(m)) when (c.t) {
        "mvhd" -> { val v1 = f.u8(c.datos) == 1; r.mas("Vídeo", "CreateDate", desde1904(if (v1) f.be64(c.datos + 4) else f.be32(c.datos + 4)), Delata.FECHA); r.mas("Vídeo", "ModifyDate", desde1904(if (v1) f.be64(c.datos + 12) else f.be32(c.datos + 8)), Delata.FECHA); val e = if (v1) f.be32(c.datos + 20) else f.be32(c.datos + 12); val d = if (v1) f.be64(c.datos + 24) else f.be32(c.datos + 16); if (e > 0) r.mas("Vídeo", "Duración", duracion(d.toDouble() / e)) }
        "trak" -> pista(f, c, r, ++n); "udta" -> udta(f, c, r); "meta" -> itunes(f, c, r); "uuid" -> if (uuid(f, c) == UUID_XMP) leeXmp(String(f.hasta(c.datos, c.fin - c.datos), Charsets.UTF_8), r) } }
/** Busca una caja por su camino dentro de otra. */
fun Fuente.baja(c: Caja, vararg camino: String): Caja? { var x = c; for (t in camino) x = hijas(x).firstOrNull { it.t == t } ?: return null; return x }
fun tipoPista(f: Fuente, trak: Caja) = f.baja(trak, "mdia", "hdlr")?.let { f.letras(it.datos + 8, 4) }.orEmpty()
private fun pista(f: Fuente, trak: Caja, r: Ficha, n: Int) { val h = tipoPista(f, trak); val g = "Pista $n: ${when (h) { "vide" -> "vídeo"; "soun" -> "sonido"; "meta", "camm" -> "datos"; "text", "sbtl", "subt" -> "subtítulos"; else -> h }}"; val sd = f.baja(trak, "mdia", "minf", "stbl", "stsd"); val e = sd?.let { cajasDe(f, it.datos + 8, it.fin).firstOrNull() }; var seg = 0.0
    f.baja(trak, "mdia", "mdhd")?.let { c -> val v1 = f.u8(c.datos) == 1; val es = f.be32(c.datos + if (v1) 20 else 12); val d = if (v1) f.be64(c.datos + 24) else f.be32(c.datos + 16); if (es > 0) seg = d.toDouble() / es; r.mas(g, "Fecha", desde1904(if (v1) f.be64(c.datos + 4) else f.be32(c.datos + 4)), Delata.FECHA) }
    if (e != null) r.mas(g, "Códec", e.t); if (h == "vide" && e != null) { r.mas(g, "Tamaño", "${f.be16(e.datos + 24)} x ${f.be16(e.datos + 26)}"); f.baja(trak, "mdia", "minf", "stbl", "stsz")?.let { if (seg > 0) r.mas(g, "Imágenes por segundo", num(Math.round(f.be32(it.datos + 8) / seg * 100) / 100.0)) }; val k = f.u8(e.datos + 42).coerceIn(0, 31); r.mas(g, "Compresor", f.letras(e.datos + 43, k), Delata.PROGRAMA)
        f.baja(trak, "tkhd")?.let { c -> val q = c.datos + if (f.u8(c.datos) == 1) 52 else 40; val a = f.be32(q).toInt(); val b = f.be32(q + 4).toInt(); r.mas(g, "Giro", when { a == 0 && b > 0 -> "90°"; a == 0 && b < 0 -> "270°"; a < 0 -> "180°"; else -> "" }) } }
    if (h == "soun" && e != null) r.mas(g, "Sonido", "${f.be16(e.datos + 16)} canales, ${f.be16(e.datos + 24)} Hz")
    if (h == "meta" || h == "camm") r.mas(g, "Datos grabados con el vídeo", if (e?.t == "gpmd" || h == "camm" || e?.t == "camm") "Movimiento y quizá el recorrido GPS" else "Sí", Delata.OCULTO)
    f.hijas(trak).forEach { if (it.t == "udta") udta(f, it, r) else if (it.t == "meta") itunes(f, it, r) } }
private fun udta(f: Fuente, u: Caja, r: Ficha) { for (c in f.hijas(u)) { val n = (c.fin - c.datos).toInt().coerceAtMost(5_000_000); val nom = QT[c.t]; when {
    c.t == "meta" -> itunes(f, c, r); c.t == "XMP_" -> leeXmp(String(f.hasta(c.datos, n.toLong()), Charsets.UTF_8), r)
    c.t.startsWith("©") && n >= 4 -> { val v = String(f.hasta(c.datos + 4, minOf(f.be16(c.datos).toLong(), n - 4L)), Charsets.UTF_8); ponQt(r, "Vídeo", nom ?: c.t, v) }
    c.t == "loci" -> { var p = c.datos + 6; while (p < c.fin && f.u8(p) != 0) p++; p++; if (p + 9 <= c.fin) { val lo = f.be32(p + 1).toInt() / 65536.0; val la = f.be32(p + 5).toInt() / 65536.0; r.mas("Vídeo", "Location", coord(la, lo), Delata.LUGAR); r.lugar(la, lo) } }
    else -> r.mas("Otros bloques", c.t, peso(c.fin - c.pos), if (c.t.startsWith("sm") || c.t == "GPMF" || c.t == "SDLN") Delata.OCULTO else null) } } }
private fun ponQt(r: Ficha, g: String, n: String, v: String) { val gps = n == "GPSCoordinates" || "location.ISO6709" in n; val l = n.lowercase().substringAfterLast('.'); if (gps) iso6709(v, r)
    r.mas(g, n, v, if (gps || "location" in n) Delata.LUGAR else when (l) { "make", "model", "manufacturer" -> Delata.APARATO; "software", "encoder", "version" -> Delata.PROGRAMA; "date", "creationdate" -> Delata.FECHA; "title", "artist", "author", "comment", "description", "copyright", "album", "composer", "displayname", "information" -> Delata.PERSONA; else -> null }) }
private fun itunes(f: Fuente, m: Caja, r: Ficha) { val l = f.hijasMeta(m); val claves = l.firstOrNull { it.t == "keys" }?.let { k -> f.hijas(k, 8).map { f.letras(it.datos, (it.fin - it.datos).toInt().coerceAtMost(200)) } }.orEmpty()
    for (c in l.firstOrNull { it.t == "ilst" }?.let { f.hijas(it) }.orEmpty()) { val d = f.hijas(c).firstOrNull { it.t == "data" } ?: continue; val tipo = f.be32(d.datos).toInt(); val n = d.fin - d.datos - 8; val i = f.be32(c.pos + 4).toInt(); val nom = QT[c.t] ?: claves.getOrNull(i - 1) ?: c.t
        val v = when (tipo) { 1 -> String(f.hasta(d.datos + 8, n), Charsets.UTF_8); 13, 14 -> "Imagen de portada (${peso(n)})"; 21, 22 -> { var x = 0L; for (k in 0 until minOf(n, 8)) x = x shl 8 or f.u8(d.datos + 8 + k).toLong(); x.toString() }; 23 -> if (n == 4L) num(java.lang.Float.intBitsToFloat(f.be32(d.datos + 8).toInt()).toDouble()) else "($n bytes)"; else -> "($n bytes)" }; ponQt(r, "Vídeo", nom, v) }
    l.filter { it.t == "xml " }.forEach { leeXmp(String(f.hasta(it.datos + 4, it.fin - it.datos - 4), Charsets.UTF_8), r) } }

/** Un dato suelto de un HEIC/AVIF: qué es y en qué trozos del archivo está. */
class Pieza(val id: Long, val tipo: String, val mime: String, val trozos: List<Pair<Long, Long>>)
fun piezas(f: Fuente, m: Caja): List<Pieza> { val l = f.hijas(m, 4); val donde = HashMap<Long, List<Pair<Long, Long>>>(); val idat = l.firstOrNull { it.t == "idat" }?.datos ?: 0
    l.firstOrNull { it.t == "iloc" }?.let { c -> val v = f.u8(c.datos); var p = c.datos + 4; val a = f.be16(p); p += 2; val so = a shr 12; val sl = a shr 8 and 15; val sb = a shr 4 and 15; val si = if (v > 0) a and 15 else 0; val n = if (v < 2) f.be16(p).toLong().also { p += 2 } else f.be32(p).also { p += 4 }
        fun u(k: Int): Long { val x = when (k) { 0 -> 0L; 4 -> f.be32(p); 8 -> f.be64(p); else -> throw IOException("índice raro") }; p += k; return x }
        for (i in 0 until n) { val id = if (v < 2) f.be16(p).toLong().also { p += 2 } else f.be32(p).also { p += 4 }; val modo = if (v > 0) (f.be16(p) and 15).also { p += 2 } else 0; p += 2; val base = u(sb); val k = f.be16(p); p += 2; val e = ArrayList<Pair<Long, Long>>(); repeat(k) { u(si); val o = u(so); val t = u(sl); if (modo <= 1) e += (base + o + if (modo == 1) idat else 0) to t }; donde[id] = e } }
    return l.firstOrNull { it.t == "iinf" }?.let { c -> cajasDe(f, c.datos + if (f.u8(c.datos) == 0) 6 else 8, c.fin).filter { it.t == "infe" }.mapNotNull { e -> val v = f.u8(e.datos); if (v < 2) return@mapNotNull null; var p = e.datos + 4; val id = if (v == 2) f.be16(p).toLong() else f.be32(p); p += if (v == 2) 4 else 6; val t = f.letras(p, 4); p += 4; while (p < e.fin && f.u8(p) != 0) p++; p++; val mi = StringBuilder(); if (t == "mime") while (p < e.fin && f.u8(p) > 0) mi.append(f.u8(p++).toChar()); Pieza(id, t, mi.toString(), donde[id].orEmpty()) } }.orEmpty() }
private fun Fuente.junta(l: List<Pair<Long, Long>>) = ByteArrayOutputStream().also { o -> for ((a, n) in l) o.write(hasta(a, n)) }.toByteArray()
private fun heif(f: Fuente, m: Caja, r: Ficha) { val l = piezas(f, m)
    f.hijas(m, 4).firstOrNull { it.t == "iprp" }?.let { f.baja(it, "ipco") }?.let { c -> f.hijas(c).filter { it.t == "ispe" }.maxByOrNull { f.be32(it.datos + 4) }?.let { r.mas("Imagen", "Tamaño", "${f.be32(it.datos + 4)} x ${f.be32(it.datos + 8)}") }; f.hijas(c).firstOrNull { it.t == "colr" && f.letras(it.datos, 4) in setOf("prof", "rICC") }?.let { icc(f.hasta(it.datos + 4, it.fin - it.datos - 4), r) } }
    for (x in l) when { x.tipo == "Exif" -> { val b = f.junta(x.trozos); if (b.size > 12) leeExif(Memoria(b), 4 + Memoria(b).be32(0), r) }; x.mime == "application/rdf+xml" -> leeXmp(String(f.junta(x.trozos), Charsets.UTF_8), r); x.tipo == "mime" -> r.mas("Otros bloques", x.mime, peso(x.trozos.sumOf { it.second })) } }

// ---------------------------------------------------------------------- MP3, Office y PDF
fun id3(f: Fuente) = if (f.letras(0, 3) == "ID3" && f.tam > 10) 10L + (f.u8(6) shl 21 or (f.u8(7) shl 14) or (f.u8(8) shl 7) or f.u8(9)) + if (f.u8(5) and 16 != 0) 10 else 0 else 0L
private val ID3 = mapOf("TIT2" to "Title", "TPE1" to "Artist", "TALB" to "Album", "TYER" to "Date", "TDRC" to "Date", "TCON" to "Genre", "TENC" to "Encoded-by", "TSSE" to "Encoder", "TCOM" to "Composer", "TCOP" to "Copyright", "TRCK" to "Track", "TPE2" to "AlbumArtist", "TT2" to "Title", "TP1" to "Artist", "TAL" to "Album")
private fun mp3(f: Fuente, r: Ficha) { val fin = minOf(id3(f), f.tam); val v = f.u8(3); if (fin > 0) { r.mas("MP3", "ID3", "2.$v"); var p = 10L; val c = if (v == 2) 6 else 10
    fun texto(b: ByteArray): String = if (b.isEmpty()) "" else String(b, 1, b.size - 1, when (b[0].toInt()) { 1 -> Charsets.UTF_16; 2 -> Charsets.UTF_16BE; 3 -> Charsets.UTF_8; else -> Charsets.ISO_8859_1 }).trimEnd('\u0000').replace("\u0000", " / ")
    while (p + c < fin && f.u8(p) != 0) { val id = f.letras(p, if (v == 2) 3 else 4); val n = when (v) { 2 -> (f.u8(p + 3) shl 16 or f.be16(p + 4)).toLong(); 4 -> (f.u8(p + 4) shl 21 or (f.u8(p + 5) shl 14) or (f.u8(p + 6) shl 7) or f.u8(p + 7)).toLong(); else -> f.be32(p + 4) }; if (n <= 0 || p + c + n > fin) break
        when { id.startsWith("T") -> ponTexto(r, "MP3", ID3[id] ?: id, texto(f.hasta(p + c, n))); id == "APIC" || id == "PIC" -> r.mas("MP3", "Carátula", peso(n), Delata.OCULTO); id == "COMM" || id == "COM" -> r.mas("MP3", "Comment", texto(f.hasta(p + c, n)).drop(3), Delata.PERSONA); else -> r.mas("MP3", id, peso(n)) }; p += c + n } }
    if (f.tam > 128 && f.letras(f.tam - 128, 3) == "TAG") { val q = f.tam - 125; for ((i, n) in listOf("Title", "Artist", "Album").withIndex()) r.mas("MP3 (ID3v1)", n, f.letras(q + i * 30, 30).trimEnd('\u0000', ' '), Delata.PERSONA); r.mas("MP3 (ID3v1)", "Date", f.letras(q + 90, 4).trimEnd('\u0000'), Delata.FECHA) } }
private fun office(f: Fuente, r: Ficha) { ZipInputStream(f.corriente()).use { z -> var img = 0; while (true) { val e = z.nextEntry ?: break; when { e.name == "docProps/core.xml" || e.name == "docProps/app.xml" || e.name == "docProps/custom.xml" || e.name == "meta.xml" -> { val x = String(z.readBytes(), Charsets.UTF_8); if (e.name == "docProps/app.xml") Regex("<(\\w+)>([^<]+)</\\1>").findAll(x).forEach { m -> ponTexto(r, "Documento", m.groupValues[1], m.groupValues[2]) } else if (e.name == "docProps/custom.xml") r.mas("Documento", "Propiedades propias", Regex("name=\"([^\"]+)\"").findAll(x).joinToString(", ") { it.groupValues[1] }, Delata.PERSONA) else leeXmp(x, r, "Documento") }; e.name.contains("/media/") -> img++; e.name.endsWith("comments.xml") -> r.mas("Documento", "Comentarios", "Lleva comentarios con sus autores", Delata.PERSONA) } }; if (img > 0) r.mas("Documento", "Imágenes dentro", "$img") } }
private fun pdf(f: Fuente, r: Ficha) { if (f.tam > Fuente.MAX_BLOQUE) { r.mas("PDF", "Aviso", "Es demasiado grande para leerlo entero"); return }; val s = String(f.bytes(0, f.tam.toInt()), Charsets.ISO_8859_1); r.mas("PDF", "Versión", s.drop(5).take(3)); val hojas = Regex("/Type\\s*/Page[^s]").findAll(s).count(); if (hojas > 0) r.mas("PDF", "Páginas", "$hojas")
    if ("/Encrypt" in s) r.mas("PDF", "Protegido", "Está cifrado: sus datos no se pueden leer") else for (m in Regex("/(Title|Author|Creator|Producer|Subject|Keywords|CreationDate|ModDate)\\s*(\\((?:\\\\.|[^\\\\)])*\\)|<[0-9A-Fa-f\\s]*>)").findAll(s).distinctBy { it.value }.take(60)) { val c = m.groupValues[2]; val b = if (c[0] == '<') c.filter { it.isLetterOrDigit() }.chunked(2).mapNotNull { it.toIntOrNull(16)?.toByte() }.toByteArray() else Regex("\\\\([0-7]{1,3}|.)", RegexOption.DOT_MATCHES_ALL).replace(c.substring(1, c.length - 1)) { x -> val y = x.groupValues[1]; y.toIntOrNull(8)?.let { (it and 255).toChar().toString() } ?: when (y) { "n" -> "\n"; "r", "t" -> " "; else -> y } }.toByteArray(Charsets.ISO_8859_1)
        val n = m.groupValues[1]; r.mas("PDF", n, if (b.size > 1 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte()) String(b, Charsets.UTF_16) else String(b, Charsets.ISO_8859_1), if (n == "Creator") Delata.PROGRAMA else delataPdf(n)) }
    Regex("<x:xmpmeta.*?</x:xmpmeta>", RegexOption.DOT_MATCHES_ALL).findAll(s).take(5).forEach { leeXmp(String(it.value.toByteArray(Charsets.ISO_8859_1), Charsets.UTF_8), r) } }
private fun delataPdf(n: String) = when (n) { "Producer" -> Delata.PROGRAMA; "CreationDate", "ModDate" -> Delata.FECHA; else -> Delata.PERSONA }
