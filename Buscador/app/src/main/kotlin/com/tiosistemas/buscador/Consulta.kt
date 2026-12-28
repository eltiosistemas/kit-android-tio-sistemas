// Entiende lo que escribes. La misma sintaxis que el Buscador del PC, y además no distingue tildes.
package com.tiosistemas.buscador

import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.util.Calendar
import java.util.zip.ZipFile

private const val CON = "áàäâãéèëêíìïîóòöôõúùüûñç"; private const val SIN = "aaaaaeeeeiiiiooooouuuunc"
/** Minúsculas y sin tildes: «Canción» y «cancion» son lo mismo. */
fun llano(s: String): String { var hace = false; for (c in s) if (c !in 'a'..'z' && c !in '0'..'9' && c != '.' && c != ' ' && c != '_' && c != '-') { hace = true; break }; if (!hace) return s
    val b = StringBuilder(s.length); for (c in s.lowercase()) { if (c in '\u0300'..'\u036f') continue; val i = if (c.code < 128) -1 else CON.indexOf(c); b.append(if (i >= 0) SIN[i] else c) }; return b.toString() }

enum class Orden(val titulo: String) { FECHA("Más nuevos"), TAMANO("Más grandes"), NOMBRE("Nombre"), VIEJOS("Más viejos"), RUTA("Carpeta") }
class Termino(val t: String, val no: Boolean, val comodin: Boolean, val ruta: Boolean)

class Consulta(texto: String, ahora: Long = System.currentTimeMillis()) {
    val terminos = ArrayList<Termino>(); val ext = HashSet<String>(); var min = 0L; var max = Long.MAX_VALUE; var desde = Long.MIN_VALUE; var hasta = Long.MAX_VALUE; var solo = 0; var tipo: Tipo? = null; var error = ""; private var re: Regex? = null; private var tam = false
    val vacia get() = terminos.isEmpty() && ext.isEmpty() && !tam && desde == Long.MIN_VALUE && hasta == Long.MAX_VALUE && solo == 0 && tipo == null && re == null
    init { if (texto.startsWith("re:")) { val r = texto.substring(3).trim(); if (r.isNotEmpty()) try { re = Regex(r, RegexOption.IGNORE_CASE) } catch (_: IllegalArgumentException) { error = "Esa expresión no es válida" } } else for (x in trocea(texto)) uno(x, ahora) }
    private fun uno(x: String, ahora: Long) { val i = x.indexOf(':'); val k = if (i > 1) x.substring(0, i).lowercase() else ""; val v = if (i > 0) x.substring(i + 1) else ""
        when (k) {
            "ext" -> { ext += v.split(';', ',').map { it.trim().lowercase().trimStart('.', '*') }.filter { it.isNotEmpty() } }
            "size", "tam" -> { if (v.isEmpty()) return; val d = v.indexOf(".."); fun p(s: String) = bytes(s) ?: run { error = "Tamaño no válido: $x (ejemplo: tam:>10mb)"; 0L }
                tam = true
                when { d >= 0 -> { min = p(v.substring(0, d)); max = p(v.substring(d + 2)) }; v.startsWith(">=") -> min = p(v.substring(2)); v.startsWith("<=") -> max = p(v.substring(2)); v.startsWith(">") -> min = p(v.substring(1)) + 1; v.startsWith("<") -> max = p(v.substring(1)) - 1; else -> { min = p(v.removePrefix("=")); max = min } } }
            "dm", "fecha" -> { if (v.isEmpty()) return; val d = v.indexOf(".."); val a = fecha(if (d >= 0) v.substring(0, d) else v, ahora); val b = if (d >= 0) fecha(v.substring(d + 2), ahora) else a; if (a == null || b == null) error = "Fecha no válida: $x (ejemplo: fecha:hoy, fecha:2026-12)" else { desde = a.first; hasta = b.second } }
            "tipo", "type" -> when (llano(v)) { "" -> {}; "carpeta", "folder", "dir" -> solo = 2; "archivo", "file" -> solo = 1; else -> tipo = Tipo.entries.firstOrNull { llano(it.titulo).startsWith(llano(v).trimEnd('s')) || it.name == v.uppercase() }.also { if (it == null) error = "No conozco el tipo «$v»" } }
            else -> { var t = if (k == "ruta" || k == "path") v else x; val no = t.length > 1 && t[0] == '!'; if (no) t = t.substring(1); if (t.isEmpty()) return; val l = llano(t).replace('\\', '/'); terminos += Termino(l, no, '*' in l || '?' in l, k == "ruta" || k == "path" || '/' in l) }
        } }
    fun va(n: Nodo): Boolean { if (solo == 1 && n.dir || solo == 2 && !n.dir) return false; if (n.dir && (tipo != null || ext.isNotEmpty() || tam)) return false
        if (n.tam < min || n.tam > max && !n.dir) return false; if (n.fecha < desde || n.fecha >= hasta) return false; if (tipo != null && n.tipo != tipo) return false; if (ext.isNotEmpty() && extDe(n.nombre) !in ext) return false
        re?.let { return it.containsMatchIn(n.nombre) }; if (terminos.isEmpty()) return true; val nom = llano(n.nombre); var ruta: String? = null
        for (t in terminos) { val s = if (t.ruta) ruta ?: llano(n.ruta).also { ruta = it } else nom; if ((if (t.comodin) comodin(s, t.t) else t.t in s) == t.no) return false }; return true }
    companion object {
        fun trocea(s: String): List<String> { val l = ArrayList<String>(); val b = StringBuilder(); var q = false; for (c in s) { if (c == '"') { q = !q; continue }; if (!q && c.isWhitespace()) { if (b.isNotEmpty()) l += b.toString(); b.clear() } else b.append(c) }; if (b.isNotEmpty()) l += b.toString(); return l }
        /** 1 kB son 1000 bytes, como en los Ajustes de Android. */
        fun bytes(s: String): Long? { val m = Regex("(\\d+(?:[.,]\\d+)?)\\s*(b|k|kb|m|mb|g|gb|t|tb)?", RegexOption.IGNORE_CASE).matchEntire(s.trim()) ?: return null; return (m.groupValues[1].replace(',', '.').toDouble() * when (m.groupValues[2].lowercase().take(1)) { "k" -> 1e3; "m" -> 1e6; "g" -> 1e9; "t" -> 1e12; else -> 1.0 }).toLong() }
        fun fecha(s: String, ahora: Long): Pair<Long, Long>? { val c = Calendar.getInstance().apply { timeInMillis = ahora; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }; val hoy = c.timeInMillis; val d = 86_400_000L
            when (llano(s)) { "hoy", "today" -> return hoy to Long.MAX_VALUE; "ayer", "yesterday" -> { c.add(Calendar.DAY_OF_MONTH, -1); return c.timeInMillis to hoy }; "semana", "week" -> return ahora - 7 * d to Long.MAX_VALUE; "mes", "month" -> return ahora - 30 * d to Long.MAX_VALUE; "ano", "year" -> return ahora - 365 * d to Long.MAX_VALUE }
            val m = Regex("(\\d{4})(?:-(\\d{1,2})(?:-(\\d{1,2}))?)?").matchEntire(s) ?: return null; val (a, me, di) = m.destructured; if (me.isNotEmpty() && me.toInt() !in 1..12 || di.isNotEmpty() && di.toInt() !in 1..31) return null
            c.set(a.toInt(), if (me.isEmpty()) 0 else me.toInt() - 1, if (di.isEmpty()) 1 else di.toInt()); val x = c.timeInMillis; c.add(if (me.isEmpty()) Calendar.YEAR else if (di.isEmpty()) Calendar.MONTH else Calendar.DAY_OF_MONTH, 1); return x to c.timeInMillis }
        fun comodin(s: String, p: String): Boolean { var i = 0; var j = 0; var e = -1; var m = 0; while (i < s.length) { if (j < p.length && (p[j] == '?' || p[j] == s[i]) && p[j] != '*') { i++; j++ } else if (j < p.length && p[j] == '*') { e = j++; m = i } else if (e >= 0) { j = e + 1; i = ++m } else return false }; while (j < p.length && p[j] == '*') j++; return j == p.length }
    }
}
fun ordena(l: List<Nodo>, o: Orden): List<Nodo> { val porNombre = compareBy<Nodo> { llano(it.nombre) }; return when (o) { Orden.FECHA -> l.sortedByDescending { it.fecha }; Orden.VIEJOS -> l.sortedBy { it.fecha }; Orden.TAMANO -> l.sortedByDescending { it.tam }; Orden.NOMBRE -> l.sortedWith(porNombre); Orden.RUTA -> l.sortedWith(compareBy<Nodo> { llano(it.padre?.ruta.orEmpty()) }.then(porNombre)) } }

// ---------------------------------------------------------------------- buscar dentro
private val LEIBLE = setOf("txt", "md", "csv", "log", "json", "xml", "html", "htm", "css", "js", "ts", "kt", "java", "py", "c", "cpp", "h", "cs", "php", "sql", "sh", "bat", "ini", "conf", "yml", "yaml", "toml", "srt", "vtt", "ics", "vcf", "rtf", "properties", "gradle", "lrc")
private val DENTRO = mapOf("docx" to Regex("word/(document|header\\d*|footer\\d*)\\.xml"), "xlsx" to Regex("xl/(sharedStrings|worksheets/[^/]+)\\.xml"), "pptx" to Regex("ppt/slides/[^/]+\\.xml"), "odt" to Regex("content\\.xml"), "ods" to Regex("content\\.xml"), "odp" to Regex("content\\.xml"), "epub" to Regex(".*\\.x?html?"))
fun seLee(n: Nodo) = !n.dir && n.tam in 1..50_000_000 && extDe(n.nombre).let { it in LEIBLE || it in DENTRO }
/** Devuelve el trozo de texto donde aparece, o null. */
fun dentro(f: File, busca: String, sigue: () -> Boolean = { true }): String? { val q = llano(busca); val z = DENTRO[extDe(f.name)]
    fun mira(s: String, n: Int): String? { val i = llano(s).indexOf(q); if (i < 0) return null; val a = (i - 30).coerceIn(0, s.length); return (if (n > 0) "línea $n: " else "") + (if (a > 0) "…" else "") + s.substring(a, minOf(s.length, i + q.length + 50).coerceAtLeast(a)).trim() + "…" }
    try { if (z != null) ZipFile(f).use { c -> for (e in c.entries()) if (sigue() && z.matches(e.name) && e.size < 60_000_000) { val x = c.getInputStream(e).use { String(it.readBytes(), Charsets.UTF_8) }.replace(Regex("</(w:p|a:p|text:p|si|p|h\\d|c|row)>"), "\n").replace(Regex("<[^>]+>"), "").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">"); for (l in x.lineSequence()) mira(l, 0)?.let { return it } } }
        else { val b = ByteArray(4000); val n = f.inputStream().use { it.read(b) }; val u16 = n > 1 && (b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte() || b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte()); val cs = if (u16) Charsets.UTF_16 else if (n > 0 && '\uFFFD' in String(b, 0, if (n == b.size) n - 4 else n, Charsets.UTF_8)) Charsets.ISO_8859_1 else Charsets.UTF_8
            f.bufferedReader(cs).use { r: BufferedReader -> var k = 0; while (sigue()) { val l = r.readLine() ?: break; k++; mira(l, k)?.let { return it } } } } } catch (_: IOException) {} catch (_: IllegalArgumentException) {}; return null }
