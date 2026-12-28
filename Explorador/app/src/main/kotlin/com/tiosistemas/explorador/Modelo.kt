// Tipos, orden, formatos y búsqueda (equivale a modelo.h). Sin dependencias de Android.
//   Palabras sueltas: todas deben estar en el nombre (o comodines * ?)
//   ext:pdf,docx   tipo:imagen|video|audio|documento|codigo|comprimido|programa|carpeta
//   tam:>10mb  tam:<500kb   fecha:hoy|ayer|semana|mes|año|2026   contiene:"texto"
package com.tiosistemas.explorador

import java.io.File
import java.io.IOException
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

const val CREDITO = "Created by @tio.sistemas (TikTok)"
const val K_BG = 0xFF0F1116.toInt()
const val K_PANEL = 0xFF15181F.toInt()
const val K_INPUT = 0xFF1C2029.toInt()
const val K_BORDER = 0xFF303642.toInt()
const val K_TEXT = 0xFFE2E7EF.toInt()
const val K_DIM = 0xFF96A0AF.toInt()
const val K_ACCENT = 0xFFBE6EFF.toInt()
const val K_CYAN = 0xFF5AD7FF.toInt()
const val K_AQUA = 0xFF6EF0C8.toInt()
const val K_BLUE = 0xFF73A5FF.toInt()
const val K_GREEN = 0xFF50E68C.toInt()
const val K_YELLOW = 0xFFFFCD5A.toInt()
const val K_ORANGE = 0xFFFF9646.toInt()
const val K_RED = 0xFFFF5F5F.toInt()
const val K_MAGENTA = 0xFFD28CFF.toInt()

enum class Tipo(val palabra: String, val color: Int, exts: String) {
    OTRO("otro", K_TEXT, ""),
    CARPETA("carpeta", K_YELLOW, ""),
    IMAGEN("imagen", K_MAGENTA, "jpg jpeg jfif png gif bmp webp heic heif avif svg ico tif tiff dng"),
    VIDEO("video", K_ORANGE, "mp4 mkv avi mov webm 3gp m4v ts mpg mpeg flv wmv"),
    AUDIO("audio", K_AQUA, "mp3 wav flac ogg opus m4a aac wma amr mid"),
    DOCUMENTO("documento", K_BLUE, "pdf doc docx xls xlsx ppt pptx odt ods odp rtf txt md epub csv log"),
    CODIGO("codigo", K_CYAN, "c cpp h hpp cs java kt kts js mjs ts jsx tsx py rb go rs php sh bash bat ps1 html htm css json xml yml yaml toml ini cfg conf properties sql lua gradle"),
    COMPRIMIDO("comprimido", K_RED, "zip rar 7z tar gz bz2 xz tgz tbz2 txz zst lz4 cab cpio jar iso"),
    CIFRADO("cifrado", K_ACCENT, "tio tiokey pem sig"),
    PROGRAMA("programa", K_GREEN, "apk apks xapk exe msi dll so");

    val exts = exts.split(' ').filter { it.isNotEmpty() }.toSet()
    companion object { fun de(ext: String) = entries.firstOrNull { ext in it.exts } ?: OTRO }
}

class Elem(val archivo: File, val dir: Boolean, val tam: Long, val fecha: Long, val nombre: String = archivo.name, val extra: String = "") {
    val ruta: String get() = archivo.path
    val ext = if (dir) "" else extDe(nombre)
    val tipo = if (dir) Tipo.CARPETA else Tipo.de(ext)
}

fun extDe(n: String): String { val i = n.lastIndexOf('.'); return if (i <= 0) "" else n.substring(i + 1).lowercase(Locale.ROOT) }
fun fmt(f: String, vararg a: Any?): String = String.format(Locale.US, f, *a)

fun bytes(b: Long): String {
    var v = b.toDouble(); var i = 0
    while (v >= 1024 && i < 4) { v /= 1024; i++ }
    return if (i == 0) "$b B" else fmt("%.1f ", v) + listOf("B", "KB", "MB", "GB", "TB")[i]
}

private val FECHA = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm", Locale.US)
fun fechaTexto(ms: Long): String = if (ms <= 0) "" else FECHA.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
fun duracion(ms: Long): String { val s = ms / 1000; return if (s >= 3600) fmt("%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) else fmt("%d:%02d", s / 60, s % 60) }

fun elemDe(f: File): Elem? = try {
    val a = Files.readAttributes(f.toPath(), BasicFileAttributes::class.java)
    Elem(f, a.isDirectory, if (a.isDirectory) 0 else a.size(), a.lastModifiedTime().toMillis())
} catch (_: IOException) { null } catch (_: SecurityException) { null }

/** null si no se puede leer. */
fun leerCarpeta(ruta: String, ocultos: Boolean): List<Elem>? =
    File(ruta).listFiles()?.filter { ocultos || !it.name.startsWith(".") }?.mapNotNull(::elemDe)

/** Nombres "naturales": foto2 antes que foto10. */
fun natural(a: String, b: String): Int {
    var i = 0; var j = 0
    while (i < a.length && j < b.length) {
        if (a[i] in '0'..'9' && b[j] in '0'..'9') {
            var ni = i; while (ni < a.length && a[ni] in '0'..'9') ni++
            var nj = j; while (nj < b.length && b[nj] in '0'..'9') nj++
            val x = a.substring(i, ni).trimStart('0'); val y = b.substring(j, nj).trimStart('0')
            val c = if (x.length != y.length) x.length - y.length else x.compareTo(y)
            if (c != 0) return c
            i = ni; j = nj
        } else {
            val c = a[i].lowercaseChar().compareTo(b[j].lowercaseChar())
            if (c != 0) return c
            i++; j++
        }
    }
    return (a.length - i).compareTo(b.length - j).let { if (it != 0) it else a.compareTo(b) }
}

enum class Orden(val nombre: String) { NOMBRE("Nombre"), TAMANO("Tamaño"), FECHA("Fecha"), TIPO("Tipo") }

fun ordenar(l: List<Elem>, o: Orden, asc: Boolean): List<Elem> {
    val n = Comparator<Elem> { a, b -> natural(a.nombre, b.nombre) }
    val c: Comparator<Elem> = when (o) {
        Orden.NOMBRE -> n
        Orden.TAMANO -> compareBy<Elem> { it.tam }.then(n)
        Orden.FECHA -> compareBy<Elem> { it.fecha }.then(n)
        Orden.TIPO -> compareBy<Elem>({ it.tipo.ordinal }, { it.ext }).then(n)
    }
    return l.sortedWith(compareBy<Elem> { !it.dir }.then(if (asc) c else c.reversed()))
}

fun normal(s: String): String = Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
    .filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }

// --------------------------------------------------------------------- búsqueda
class Consulta(texto: String, hoy: LocalDate = LocalDate.now(), zona: ZoneId = ZoneId.systemDefault()) {
    private val palabras = ArrayList<String>()
    private val comodines = ArrayList<Regex>()
    private var exts: Set<String>? = null
    private var tipo: Tipo? = null
    private var min = 0L; private var max = Long.MAX_VALUE; private var conTam = false
    private var desde = 0L; private var hasta = Long.MAX_VALUE
    var contiene = ""; private set
    var error: String? = null; private set

    init {
        for (m in Regex("""(\w+):"([^"]*)"|"([^"]*)"|(\S+)""").findAll(texto)) {
            val t = m.groupValues[4]
            val k = if (m.groupValues[1].isNotEmpty()) m.groupValues[1] else if (':' in t) t.substringBefore(':') else ""
            val v = if (m.groupValues[1].isNotEmpty()) m.groupValues[2] else t.substringAfter(':', "")
            when (normal(k)) {
                "ext" -> exts = v.lowercase(Locale.ROOT).split(',').map { it.trim().trimStart('.') }.filter { it.isNotEmpty() }.toSet()
                "tipo" -> tipo = Tipo.entries.firstOrNull { it.palabra == normal(v) }.also { if (it == null) error = "tipo desconocido: $v" }
                "tam" -> tam(v)
                "fecha" -> fecha(normal(v), hoy, zona)
                "contiene" -> contiene = v
                else -> {
                    val p = m.groupValues[3].ifEmpty { t }
                    if ('*' in p || '?' in p) comodines.add(Regex(normal(p).map { if (it == '*') ".*" else if (it == '?') "." else Regex.escape(it.toString()) }.joinToString("")))
                    else if (p.isNotEmpty()) palabras.add(normal(p))
                }
            }
        }
    }

    private fun tam(v: String) {
        val m = Regex("""([<>]?)=?(\d+(?:[.,]\d+)?)\s*([kmgt]?)b?""").matchEntire(v.lowercase(Locale.ROOT))
        if (m == null) { error = "tamaño no válido: $v"; return }
        val n = (m.groupValues[2].replace(',', '.').toDouble() * (1L shl (10 * (" kmgt".indexOf(m.groupValues[3].ifEmpty { " " }))))).toLong()
        conTam = true
        if (m.groupValues[1] == "<") max = n else min = n
    }

    private fun fecha(v: String, hoy: LocalDate, zona: ZoneId) {
        fun ms(d: LocalDate) = d.atStartOfDay(zona).toInstant().toEpochMilli()
        when (v) {
            "hoy" -> desde = ms(hoy)
            "ayer" -> { desde = ms(hoy.minusDays(1)); hasta = ms(hoy) - 1 }
            "semana" -> desde = ms(hoy.minusDays(6))
            "mes" -> desde = ms(hoy.minusDays(29))
            "ano" -> desde = ms(hoy.minusDays(364))
            else -> {
                val a = v.toIntOrNull()?.takeIf { it in 1970..2200 }
                if (a == null) error = "fecha no válida: $v"
                else { desde = ms(LocalDate.of(a, 1, 1)); hasta = ms(LocalDate.of(a + 1, 1, 1)) - 1 }
            }
        }
    }

    /** Todo menos contiene:, que hay que mirar dentro del archivo. */
    fun pasa(e: Elem): Boolean {
        if (exts != null && (e.dir || e.ext !in exts!!)) return false
        if (tipo != null && e.tipo != tipo) return false
        if (conTam && (e.dir || e.tam < min || e.tam > max)) return false
        if (e.fecha !in desde..hasta) return false
        if (contiene.isNotEmpty() && e.dir) return false
        val n = normal(e.nombre)
        return palabras.all { it in n } && comodines.all { it.matches(n) }
    }
}

private val SIN_TEXTO = Tipo.IMAGEN.exts + Tipo.VIDEO.exts + Tipo.AUDIO.exts + Tipo.COMPRIMIDO.exts + Tipo.PROGRAMA.exts + setOf("pdf", "docx", "xlsx", "pptx", "db", "bin", "img")

/** Trozo donde aparece el texto, o null. Se saltan binarios. */
fun buscarDentro(e: Elem, texto: String, parar: AtomicBoolean): String? {
    if (e.ext in SIN_TEXTO || e.tam > 50L shl 20 || e.tam == 0L) return null
    try {
        e.archivo.inputStream().buffered().use { s ->
            s.mark(4096)
            val cab = ByteArray(2048); val n = s.read(cab)
            s.reset()
            val u16 = n >= 2 && ((cab[0] == 0xFF.toByte() && cab[1] == 0xFE.toByte()) || (cab[0] == 0xFE.toByte() && cab[1] == 0xFF.toByte()))
            if (!u16 && (0 until n).any { cab[it] == 0.toByte() }) return null
            val r = s.reader(if (u16) Charsets.UTF_16 else Charsets.UTF_8)
            val b = CharArray(65536); var resto = ""
            while (!parar.get()) {
                val k = r.read(b)
                if (k < 0) return null
                val t = resto + String(b, 0, k)
                val i = t.indexOf(texto, ignoreCase = true)
                if (i >= 0) return t.substring(maxOf(0, i - 30), minOf(t.length, i + texto.length + 50)).replace(Regex("\\s+"), " ").trim()
                resto = t.takeLast(texto.length)
            }
        }
    } catch (_: IOException) { }
    return null
}

/** Recorre la carpeta; llama a [halla] con cada resultado. */
fun buscarEn(raiz: File, q: Consulta, ocultos: Boolean, parar: AtomicBoolean, tope: Int = 5000, halla: (Elem) -> Unit): Int {
    var n = 0
    val cola = ArrayDeque(listOf(raiz))
    while (cola.isNotEmpty() && !parar.get() && n < tope) {
        for (f in cola.removeFirst().listFiles() ?: continue) {
            if (parar.get() || n >= tope) break
            if (!ocultos && f.name.startsWith(".")) continue
            val e = elemDe(f) ?: continue
            if (e.dir && !Files.isSymbolicLink(f.toPath())) cola.addLast(f)
            if (!q.pasa(e)) continue
            val donde = f.parent.orEmpty().removePrefix(raiz.path).trimStart('/')
            val r = if (q.contiene.isEmpty()) Elem(f, e.dir, e.tam, e.fecha, extra = donde)
                    else buscarDentro(e, q.contiene, parar)?.let { Elem(f, false, e.tam, e.fecha, extra = "«$it»") }
            if (r != null) { n++; halla(r) }
        }
    }
    return n
}

// --------------------------------------------------------------------- texto
class Texto(val texto: String, val binario: Boolean, val completo: Boolean, val editable: Boolean)

fun leerTexto(f: File, tope: Int = 128 * 1024): Texto {
    val b = f.inputStream().use { s ->
        val o = ByteArray(tope); var n = 0
        while (n < tope) { val k = s.read(o, n, tope - n); if (k < 0) break; n += k }
        o.copyOf(n)
    }
    val completo = f.length() <= b.size
    if (b.size >= 2 && ((b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte()) || (b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte())))
        return Texto(String(b, Charsets.UTF_16), false, completo, false)
    if (b.any { it == 0.toByte() }) return Texto(hex(b.copyOf(minOf(b.size, 4096))), true, completo && b.size <= 4096, false)
    // El corte puede partir una letra: se prueba quitando hasta 3 bytes
    for (q in 0..(if (completo) 0 else 3)) try {
        val t = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(java.nio.ByteBuffer.wrap(b, 0, maxOf(0, b.size - q))).toString()
        return Texto(t, false, completo, completo)
    } catch (_: java.nio.charset.CharacterCodingException) { }
    return Texto(String(b, charset("windows-1252")), false, completo, false)
}

fun hex(b: ByteArray): String = b.toList().chunked(8).mapIndexed { i, l ->
    fmt("%04X  ", i * 8) + l.joinToString(" ") { fmt("%02X", it) }.padEnd(23) + "  " + l.joinToString("") { val c = it.toInt() and 255; if (c in 32..126) c.toChar().toString() else "." }
}.joinToString("\n")

class Trozo(val ini: Int, val fin: Int, val color: Int)

private const val CLAVES = "abstract|as|async|await|bool|boolean|break|case|catch|char|class|const|continue|def|default|delete|do|done|double|echo|elif|else|enum|except|export|extends|false|False|fi|final|finally|float|for|from|fun|function|global|if|implements|import|in|int|interface|is|lambda|let|long|namespace|new|nil|None|not|null|object|or|and|override|package|pass|private|protected|public|return|self|static|string|struct|super|switch|then|this|throw|true|True|try|typedef|using|val|var|void|when|while|with|yield"

/** Colores para código: comentarios, cadenas, números y palabras clave. */
fun colorear(t: String, ext: String): List<Trozo> {
    if (Tipo.de(ext) != Tipo.CODIGO) return emptyList()
    val almohadilla = ext in setOf("py", "rb", "sh", "bash", "yml", "yaml", "toml", "conf", "cfg", "properties", "ps1", "php")
    val com = when (ext) {
        "html", "htm", "xml" -> "<!--[\\s\\S]*?-->"
        "json" -> "(?!)"
        "sql", "lua" -> "--.*"
        "bat" -> "(?im:^\\s*(?:rem|::).*)"
        "ini" -> "(?m:^\\s*[;#].*)"
        else -> (if (almohadilla) "(?<![\\w\$\\{])#.*" + (if (ext == "php") "|" else "") else "") + (if (!almohadilla || ext == "php") "(?<!:)//.*|/\\*[\\s\\S]*?\\*/" else "")
    }
    val r = Regex("(?<c>$com)|(?<s>\"(?:\\\\.|[^\"\\\\\n])*\"|'(?:\\\\.|[^'\\\\\n])*')|(?<n>\\b(?:0x[0-9a-fA-F]+|\\d+(?:\\.\\d+)?)\\b)|(?<k>\\b(?:$CLAVES)\\b)")
    return r.findAll(t.take(40_000)).map { m ->
        val c = if (m.groups[1] != null) K_DIM else if (m.groups[2] != null) K_GREEN else if (m.groups[3] != null) K_ORANGE else K_MAGENTA
        Trozo(m.range.first, m.range.last + 1, c)
    }.toList()
}

fun cuantos(n: Int, que: String) = if (n == 1) "1 $que" else "$n ${que}s"
