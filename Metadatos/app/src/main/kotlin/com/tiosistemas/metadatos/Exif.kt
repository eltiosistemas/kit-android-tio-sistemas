// EXIF, XMP e IPTC: los tres sitios donde las fotos guardan sus datos.
package com.tiosistemas.metadatos

import java.util.Locale

private val TIFF = mapOf(0x100 to "ImageWidth", 0x101 to "ImageHeight", 0x102 to "BitsPerSample", 0x103 to "Compression", 0x106 to "PhotometricInterpretation", 0x10D to "DocumentName", 0x10E to "ImageDescription", 0x10F to "Make", 0x110 to "Model", 0x112 to "Orientation", 0x115 to "SamplesPerPixel", 0x11A to "XResolution", 0x11B to "YResolution", 0x128 to "ResolutionUnit", 0x131 to "Software", 0x132 to "ModifyDate", 0x13B to "Artist", 0x13C to "HostComputer", 0x213 to "YCbCrPositioning", 0x201 to "ThumbnailOffset", 0x202 to "ThumbnailLength", 0x8298 to "Copyright", 0x4746 to "Rating",
    0x9C9B to "XPTitle", 0x9C9C to "XPComment", 0x9C9D to "XPAuthor", 0x9C9E to "XPKeywords", 0x9C9F to "XPSubject", 0xC612 to "DNGVersion", 0xC614 to "UniqueCameraModel", 0xC62F to "CameraSerialNumber", 0xC68B to "OriginalRawFileName",
    0x829A to "ExposureTime", 0x829D to "FNumber", 0x8822 to "ExposureProgram", 0x8827 to "ISO", 0x8830 to "SensitivityType", 0x9000 to "ExifVersion", 0x9003 to "DateTimeOriginal", 0x9004 to "CreateDate", 0x9010 to "OffsetTime", 0x9011 to "OffsetTimeOriginal", 0x9012 to "OffsetTimeDigitized", 0x9101 to "ComponentsConfiguration", 0x9102 to "CompressedBitsPerPixel", 0x9201 to "ShutterSpeedValue", 0x9202 to "ApertureValue", 0x9203 to "BrightnessValue", 0x9204 to "ExposureCompensation", 0x9205 to "MaxApertureValue", 0x9206 to "SubjectDistance", 0x9207 to "MeteringMode", 0x9208 to "LightSource", 0x9209 to "Flash", 0x920A to "FocalLength", 0x9214 to "SubjectArea", 0x927C to "MakerNote", 0x9286 to "UserComment", 0x9290 to "SubSecTime", 0x9291 to "SubSecTimeOriginal", 0x9292 to "SubSecTimeDigitized",
    0xA000 to "FlashpixVersion", 0xA001 to "ColorSpace", 0xA002 to "ExifImageWidth", 0xA003 to "ExifImageHeight", 0xA20E to "FocalPlaneXResolution", 0xA20F to "FocalPlaneYResolution", 0xA210 to "FocalPlaneResolutionUnit", 0xA217 to "SensingMethod", 0xA300 to "FileSource", 0xA301 to "SceneType", 0xA401 to "CustomRendered", 0xA402 to "ExposureMode", 0xA403 to "WhiteBalance", 0xA404 to "DigitalZoomRatio", 0xA405 to "FocalLengthIn35mmFormat", 0xA406 to "SceneCaptureType", 0xA407 to "GainControl", 0xA408 to "Contrast", 0xA409 to "Saturation", 0xA40A to "Sharpness", 0xA40C to "SubjectDistanceRange", 0xA420 to "ImageUniqueID", 0xA430 to "OwnerName", 0xA431 to "SerialNumber", 0xA432 to "LensInfo", 0xA433 to "LensMake", 0xA434 to "LensModel", 0xA435 to "LensSerialNumber", 0xA460 to "CompositeImage")
private val GPS = listOf("GPSVersionID", "GPSLatitudeRef", "GPSLatitude", "GPSLongitudeRef", "GPSLongitude", "GPSAltitudeRef", "GPSAltitude", "GPSTimeStamp", "GPSSatellites", "GPSStatus", "GPSMeasureMode", "GPSDOP", "GPSSpeedRef", "GPSSpeed", "GPSTrackRef", "GPSTrack", "GPSImgDirectionRef", "GPSImgDirection", "GPSMapDatum", "GPSDestLatitudeRef", "GPSDestLatitude", "GPSDestLongitudeRef", "GPSDestLongitude", "GPSDestBearingRef", "GPSDestBearing", "GPSDestDistanceRef", "GPSDestDistance", "GPSProcessingMethod", "GPSAreaInformation", "GPSDateStamp", "GPSDifferential", "GPSHPositioningError")
private val DICE = mapOf(0x112 to mapOf(1 to "Normal", 2 to "Espejo horizontal", 3 to "Girada 180°", 4 to "Espejo vertical", 5 to "Espejo y girada 270°", 6 to "Girada 90°", 7 to "Espejo y girada 90°", 8 to "Girada 270°"), 0x128 to mapOf(1 to "Ninguna", 2 to "pulgadas", 3 to "cm"), 0xA210 to mapOf(1 to "Ninguna", 2 to "pulgadas", 3 to "cm"),
    0x8822 to mapOf(1 to "Manual", 2 to "Automático", 3 to "Prioridad de apertura", 4 to "Prioridad de velocidad", 5 to "Creativo", 6 to "Acción", 7 to "Retrato", 8 to "Paisaje"), 0x9207 to mapOf(1 to "Media", 2 to "Media ponderada al centro", 3 to "Puntual", 4 to "Varios puntos", 5 to "Matricial", 6 to "Parcial"), 0x9208 to mapOf(0 to "Desconocida", 1 to "Luz de día", 2 to "Fluorescente", 3 to "Bombilla", 4 to "Flash", 9 to "Buen tiempo", 10 to "Nublado", 11 to "Sombra"),
    0xA001 to mapOf(1 to "sRGB", 2 to "Adobe RGB", 65535 to "Sin calibrar"), 0xA402 to mapOf(0 to "Automática", 1 to "Manual", 2 to "Varias tomas"), 0xA403 to mapOf(0 to "Automático", 1 to "Manual"), 0xA406 to mapOf(0 to "Normal", 1 to "Paisaje", 2 to "Retrato", 3 to "Noche"), 0xA217 to mapOf(1 to "Sin definir", 2 to "Sensor de color de un chip"), 0x103 to mapOf(1 to "Sin comprimir", 6 to "JPEG", 7 to "JPEG"), 0xA401 to mapOf(0 to "Normal", 1 to "Personalizado"))
private fun delataExif(t: Int) = when (t) { 0x10F, 0x110, 0xC614, 0xA431, 0xA433, 0xA434, 0xA435, 0xC62F, 0x13C, 0xA420 -> Delata.APARATO; 0x132, 0x9003, 0x9004 -> Delata.FECHA; 0x131 -> Delata.PROGRAMA; 0x13B, 0x8298, 0xA430, 0x10E, 0x10D, 0x9286, 0x9C9B, 0x9C9C, 0x9C9D, 0x9C9E, 0x9C9F -> Delata.PERSONA; 0x927C -> Delata.OCULTO; else -> null }

/** Lee un bloque TIFF/EXIF que empieza en [base]. Las posiciones de dentro cuentan desde ahí. */
fun leeExif(f: Fuente, base: Long, r: Ficha, prefijo: String = "EXIF") {
    val le = when (f.letras(base, 2)) { "II" -> true; "MM" -> false; else -> return }
    fun b(p: Long) = f.u8(p).toLong().also { if (it < 0) throw java.io.EOFException("EXIF cortado") }
    fun u16(p: Long) = (if (le) b(p) or (b(p + 1) shl 8) else b(p) shl 8 or b(p + 1)).toInt()
    fun u32(p: Long) = if (le) u16(p).toLong() or (u16(p + 2).toLong() shl 16) else u16(p).toLong() shl 16 or u16(p + 2).toLong()
    val vistos = HashSet<Long>()
    fun ifd(off: Long, clase: String) {
        if (off < 8 || base + off + 2 > f.tam || !vistos.add(off) || vistos.size > 40) return
        val n = u16(base + off); val gps = HashMap<Int, List<Double>>(); val gpsT = HashMap<Int, String>(); val grupo = when (clase) { "GPS" -> "GPS"; "MINI" -> "Miniatura guardada dentro"; else -> prefijo }
        for (i in 0 until n) {
            val e = base + off + 2 + i * 12L; if (e + 12 > f.tam) break
            val tag = u16(e); val tipo = u16(e + 2); val cuantos = u32(e + 4); val t = intArrayOf(0, 1, 1, 2, 4, 8, 1, 1, 2, 4, 8, 4, 8, 4).getOrElse(tipo) { 0 }; if (t == 0) continue
            val largo = cuantos * t; val p = if (largo <= 4) e + 8 else base + u32(e + 8); if (largo > 50_000_000 || p + largo > f.tam) continue
            if (tag == 0x8769) { ifd(u32(e + 8), "EXIF"); continue }; if (tag == 0x8825) { ifd(u32(e + 8), "GPS"); continue }; if (tag == 0xA005) continue
            if (tag == 0x14A) { for (k in 0 until minOf(cuantos, 6)) ifd(u32(if (cuantos == 1L) e + 8 else base + u32(e + 8) + k * 4), "SUB"); continue }
            if (tag == 0x02BC) { leeXmp(String(f.hasta(p, largo), Charsets.UTF_8), r); continue }; if (tag == 0x83BB) { leeIptc(f.hasta(p, largo), r); continue }
            if (tag in setOf(0x111, 0x117, 0x144, 0x145, 0x8773, 0xEA1C)) continue // posiciones internas: no dicen nada
            val nums = if (tipo == 2 || tipo == 7 && tag != 0xA300 && tag != 0xA301) emptyList() else (0 until minOf(cuantos, 16)).map { k -> val q = p + k * t; when (tipo) { 3 -> u16(q).toDouble(); 8 -> u16(q).toShort().toDouble(); 4, 13 -> u32(q).toDouble(); 9 -> u32(q).toInt().toDouble(); 5 -> u32(q + 4).let { d -> if (d == 0L) 0.0 else u32(q).toDouble() / d }; 10 -> u32(q + 4).toInt().let { d -> if (d == 0) 0.0 else u32(q).toInt().toDouble() / d }; 6 -> b(q).toByte().toDouble(); 11 -> java.lang.Float.intBitsToFloat(u32(q).toInt()).toDouble(); 12 -> { val a = u32(q); val c = u32(q + 4); java.lang.Double.longBitsToDouble(if (le) c shl 32 or a else a shl 32 or c) }; else -> b(q).toDouble() } }
            fun crudo() = f.hasta(p, minOf(largo, 60_000))
            var v = when {
                tag in 0x9C9B..0x9C9F -> String(crudo(), Charsets.UTF_16LE).trimEnd('\u0000')
                clase == "GPS" && (tag == 0x1B || tag == 0x1C) || clase != "GPS" && tag == 0x9286 -> crudo().let { c -> val k = String(c.copyOf(8), Charsets.ISO_8859_1); val x = c.copyOfRange(minOf(8, c.size), c.size); if (k.startsWith("UNICODE")) String(x, if (le) Charsets.UTF_16LE else Charsets.UTF_16BE) else String(if (k.startsWith("ASCII") || k.startsWith("JIS") || k.all { it == '\u0000' }) x else c, Charsets.UTF_8) }.trimEnd('\u0000', ' ')
                tipo == 2 -> letras(crudo()).trimEnd('\u0000')
                tag == 0x9000 || tag == 0xA000 -> String(crudo(), Charsets.ISO_8859_1)
                tag == 0x927C || tipo == 7 && largo > 16 -> "($largo bytes)"
                tipo == 7 && nums.isEmpty() -> crudo().joinToString(" ") { "%02x".format(Locale.ROOT, it) }
                else -> nums.joinToString(" ") { num(it) } + if (cuantos > 16) " …" else "" }
            if (clase == "GPS") { if (nums.isNotEmpty()) gps[tag] = nums; gpsT[tag] = v; val nom = GPS.getOrElse(tag) { "GPS 0x%02x".format(Locale.ROOT, tag) }
                if (tag == 7 && nums.size == 3) v = "%02d:%02d:%02d UTC".format(Locale.ROOT, nums[0].toInt(), nums[1].toInt(), nums[2].toInt()); if ((tag == 2 || tag == 4 || tag == 20 || tag == 22) && nums.size == 3) v = "${num(nums[0])}° ${num(nums[1])}' ${num(nums[2])}\""
                if (tag == 6) v = "$v m"; r.mas(grupo, nom, v, if (tag in setOf(2, 4, 6, 27, 28, 20, 22)) Delata.LUGAR else if (tag == 29 || tag == 7) Delata.FECHA else null); continue }
            if (clase == "" && tag == 0x112) r.giro = nums.firstOrNull()?.toInt() ?: 1
            val x = nums.firstOrNull(); if (x != null) { DICE[tag]?.get(x.toInt())?.let { v = it }; when (tag) { 0x829A -> v = if (x > 0 && x < .5) "1/${Math.round(1 / x)} s" else "${num(x)} s"; 0x829D -> v = "f/${num(x)}"; 0x920A -> v = "${num(x)} mm"; 0xA405 -> v = "${num(x)} mm"; 0x9204 -> v = "${num(x)} EV"; 0x9209 -> v = if (x.toInt() and 1 == 1) "Saltó" else "No saltó"; 0x9206 -> v = "${num(x)} m" } }
            r.mas(grupo, TIFF[tag] ?: "Tag 0x%04x".format(Locale.ROOT, tag), v, if (clase == "MINI") null else delataExif(tag))
        }
        if (clase == "GPS") { fun g(k: Int, ref: Int, neg: String) = gps[k]?.takeIf { it.isNotEmpty() }?.let { l -> (l[0] + l.getOrElse(1) { 0.0 } / 60 + l.getOrElse(2) { 0.0 } / 3600) * if (gpsT[ref]?.trim()?.uppercase() == neg) -1 else 1 }
            val la = g(2, 1, "S"); val lo = g(4, 3, "W"); if (la != null && lo != null) r.lugar(la, lo) }
        if (clase == "") { val q = base + off + 2 + n * 12L; if (q + 4 <= f.tam) ifd(u32(q), "MINI") }
    }
    ifd(u32(base + 4), "")
}
/** UTF-8 si lo es; si no, la codificación antigua, que nunca falla. */
fun letras(b: ByteArray): String = String(b, Charsets.UTF_8).let { if ('\uFFFD' in it) String(b, Charsets.ISO_8859_1) else it }
/** Un EXIF mínimo que solo dice cómo está girada la foto; sin él saldría tumbada. */
fun exifGiro(g: Int) = byteArrayOf(0x4D, 0x4D, 0, 42, 0, 0, 0, 8, 0, 1, 1, 0x12, 0, 3, 0, 0, 0, 1, 0, g.toByte(), 0, 0, 0, 0, 0, 0)

private val SIN = listOf("&lt;" to "<", "&gt;" to ">", "&quot;" to "\"", "&apos;" to "'", "&#xA;" to "\n", "&#10;" to "\n", "&amp;" to "&")
private fun limpio(s: String) = SIN.fold(s) { a, (x, y) -> a.replace(x, y) }.trim()
private fun delataTexto(n: String): Delata? { val l = n.lowercase().substringAfter(':'); return when {
    "gps" in l || l in setOf("city", "country", "state", "location", "sublocation", "countryname", "countrycode", "city.name", "province") || l.startsWith("location") -> Delata.LUGAR
    l in setOf("make", "model", "lens", "lensmodel", "serialnumber", "lensserialnumber", "cameraserialnumber", "device", "manufacturer") -> Delata.APARATO
    l in setOf("creatortool", "software", "producer", "softwareagent", "application", "encoder", "tool", "generator") -> Delata.PROGRAMA
    l in setOf("parameters", "prompt", "workflow", "negative_prompt", "digitalsourcetype", "credit") -> Delata.IA
    "date" in l || l in setOf("created", "modified", "when", "creation time") -> Delata.FECHA
    l in setOf("creator", "author", "artist", "rights", "copyright", "title", "description", "subject", "keywords", "comment", "personname", "lastmodifiedby", "usercomment", "ownername", "company", "manager", "authorsposition", "captionwriter", "headline", "category", "caption") -> Delata.PERSONA
    else -> null } }
private val XLI = Regex("<([A-Za-z][\\w.-]*:[\\w.-]+)(?:\\s[^>]*)?>\\s*<rdf:(?:Bag|Seq|Alt)[^>]*>(.*?)</rdf:(?:Bag|Seq|Alt)>\\s*</\\1>", RegexOption.DOT_MATCHES_ALL); private val LI = Regex("<rdf:li[^>]*>([^<]*)</rdf:li>")
private val XEL = Regex("<([A-Za-z][\\w.-]*:[\\w.-]+)(?:\\s[^<>]*)?>([^<]+)</\\1>"); private val XAT = Regex("\\s([A-Za-z][\\w.-]*:[\\w.-]+)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')")
fun leeXmp(t: String, r: Ficha, grupo: String = "XMP") {
    val x = if (t.length > 3_000_000) t.take(3_000_000) else t
    fun va(n: String, v: String) { if (n.startsWith("xmlns:") || n.startsWith("rdf:") || n.startsWith("x:") || n.startsWith("xml:")) return; val c = limpio(v); r.mas(grupo, n, if (c.length > 400 && ' ' !in c) "(${c.length} letras de datos)" else c, delataTexto(n)) }
    val sin = XLI.replace(x) { m -> va(m.groupValues[1], LI.findAll(m.groupValues[2]).joinToString(", ") { it.groupValues[1] }); "" }
    for (m in XAT.findAll(sin)) va(m.groupValues[1], m.groupValues[2] + m.groupValues[3]); for (m in XEL.findAll(sin)) va(m.groupValues[1], m.groupValues[2])
}
fun ponTexto(r: Ficha, g: String, n: String, v: String) = r.mas(g, n, v, delataTexto(n))

private val IPTC = mapOf(5 to "ObjectName", 25 to "Keywords", 55 to "DateCreated", 60 to "TimeCreated", 65 to "OriginatingProgram", 80 to "By-line", 85 to "By-lineTitle", 90 to "City", 92 to "Sub-location", 95 to "Province-State", 101 to "Country", 103 to "TransmissionReference", 105 to "Headline", 110 to "Credit", 115 to "Source", 116 to "CopyrightNotice", 120 to "Caption-Abstract", 122 to "Writer-Editor", 40 to "SpecialInstructions")
fun leeIptc(b: ByteArray, r: Ficha) { var i = 0; fun u(k: Int) = b[k].toInt() and 255
    while (i + 5 <= b.size && u(i) == 0x1C) { val rec = u(i + 1); val t = u(i + 2); val n = u(i + 3) shl 8 or u(i + 4); if (n > 32767 || i + 5 + n > b.size) break
        if (rec == 2 && t != 0) r.mas("IPTC", IPTC[t] ?: "Dato $t", String(b, i + 5, n, Charsets.UTF_8), when (t) { 55, 60 -> Delata.FECHA; 90, 92, 95, 101 -> Delata.LUGAR; 65 -> Delata.PROGRAMA; in IPTC.keys -> Delata.PERSONA; else -> null }); i += 5 + n } }
/** Bloques de Photoshop: dentro puede ir el IPTC. */
fun leePhotoshop(b: ByteArray, r: Ficha) { var i = 0; fun u(k: Int) = b[k].toInt() and 255
    while (i + 12 <= b.size && String(b, i, 4, Charsets.ISO_8859_1) == "8BIM") { val id = u(i + 4) shl 8 or u(i + 5); val ln = u(i + 6); val p = i + 6 + (ln + 2) / 2 * 2; if (p + 4 > b.size) break; val n = (u(p) shl 24) or (u(p + 1) shl 16) or (u(p + 2) shl 8) or u(p + 3); if (n < 0 || p + 4 + n > b.size) break
        if (id == 0x0404) leeIptc(b.copyOfRange(p + 4, p + 4 + n), r); i = p + 4 + (n + 1) / 2 * 2 } }
