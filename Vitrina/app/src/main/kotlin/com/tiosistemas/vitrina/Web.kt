// Servidor web: la página, la lista de archivos en JSON, descargas (con reanudación), ZIP al vuelo y subidas.
// Sin dependencias de Android.
package com.tiosistemas.vitrina

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.Socket
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Miniatura en JPEG, o null si de ese archivo no se puede. */
typealias Miniaturas = (f: File, grande: Boolean) -> ByteArray?

class Web(
    private val arbol: Arbol, private val guardia: Guardia, private val reg: Registro,
    private val equipo: String, private val minis: Miniaturas, private val recurso: (String) -> ByteArray?,
) : Servidor("web", reg) {

    private class Pedido(val metodo: String, val ruta: String, val q: Map<String, List<String>>, val cab: Map<String, String>, val cuerpo: InputStream, val largo: Long, val ip: String) {
        fun uno(k: String) = q[k]?.firstOrNull().orEmpty()
    }

    private inner class Salida(private val s: OutputStream, val cabeza: Boolean, val seguir: Boolean) {
        var empezada = false
        fun cabecera(codigo: Int, tipo: String, largo: Long?, extra: Map<String, String> = emptyMap()) {
            empezada = true
            val b = StringBuilder("HTTP/1.1 $codigo ${MOTIVO[codigo] ?: "-"}\r\nContent-Type: $tipo\r\nX-Content-Type-Options: nosniff\r\nReferrer-Policy: no-referrer\r\nX-Frame-Options: SAMEORIGIN\r\n")
            b.append(if (largo != null) "Content-Length: $largo\r\n" else "Transfer-Encoding: chunked\r\n")
            b.append("Connection: ${if (seguir) "keep-alive" else "close"}\r\n")
            if ("Cache-Control" !in extra) b.append("Cache-Control: no-store\r\n")
            extra.forEach { (k, v) -> b.append("$k: $v\r\n") }
            s.write(b.append("\r\n").toString().toByteArray())
        }
        fun todo(codigo: Int, tipo: String, d: ByteArray, extra: Map<String, String> = emptyMap()) { cabecera(codigo, tipo, d.size.toLong(), extra); if (!cabeza) s.write(d); s.flush() }
        fun json(j: String, codigo: Int = 200, extra: Map<String, String> = emptyMap()) = todo(codigo, "application/json; charset=utf-8", j.toByteArray(), extra)
        fun error(codigo: Int, m: String, extra: Map<String, String> = emptyMap()) = json("""{"error":${txt(m)}}""", codigo, extra)
        fun crudo() = s
    }

    override fun atiende(c: Socket, ip: String) {
        c.soTimeout = 30_000
        val e = BufferedInputStream(c.getInputStream(), 65536); val s = BufferedOutputStream(c.getOutputStream(), 65536)
        while (true) if (!unPedido(e, s, ip)) break
        s.flush()
    }

    private fun unPedido(e: InputStream, s: OutputStream, ip: String): Boolean {
        var gastado = 0
        fun linea(): String? {
            val b = StringBuilder()
            while (true) {
                val k = e.read(); if (k < 0) return null
                if (++gastado > 65536) throw IOException("Cabecera enorme")
                if (k == 10) return b.toString().trimEnd('\r')
                b.append(k.toChar())
            }
        }
        val l1 = (linea() ?: return false).split(' ')
        val cab = HashMap<String, String>()
        while (true) { val l = linea() ?: return false; if (l.isEmpty()) break; val p = l.indexOf(':'); if (p > 0) cab[l.substring(0, p).trim().lowercase()] = l.substring(p + 1).trim() }
        val sale0 = Salida(s, false, false)
        if (l1.size != 3 || !l1[2].startsWith("HTTP/1.")) { sale0.error(400, "No se entiende"); return false }
        if (!casaValida(cab["host"])) { sale0.error(421, "Entra con la dirección IP que muestra la app"); return false }
        if ("transfer-encoding" in cab) { sale0.error(411, "Falta el tamaño"); return false }
        val largo = cab["content-length"]?.let { it.toLongOrNull()?.takeIf { n -> n >= 0 } ?: run { sale0.error(400, "Tamaño raro"); return false } } ?: 0L
        val cuerpo = Tope(e, largo)
        val metodo = l1[0]
        val seguir = l1[2] == "HTTP/1.1" && !cab["connection"].orEmpty().equals("close", true)
        val sale = Salida(s, metodo == "HEAD", seguir)
        reg.clientes[ip] = System.currentTimeMillis()
        try {
            val (r, q) = l1[1].let { t -> val i = t.indexOf('?'); if (i < 0) t to "" else t.substring(0, i) to t.substring(i + 1) }
            val p = Pedido(metodo, descifra(r, false), consulta(q), cab, cuerpo, largo, ip)
            if (cab["expect"].equals("100-continue", true) && puede(p)) { s.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray()); s.flush() }
            reparte(p, sale)
        } catch (x: NoSePuede) { if (sale.empezada) throw x; sale.error(x.codigo, x.message.orEmpty()) }
        catch (x: IllegalArgumentException) { if (sale.empezada) throw x; sale.error(400, "No se entiende") }
        s.flush()
        // Lo que no se leyó de una subida rechazada: un poco se tira; si es mucho, se cuelga
        if (cuerpo.falta > 0) { val b = ByteArray(65536); var n = 0; while (cuerpo.falta > 0 && n < 4_000_000) { val k = cuerpo.read(b, 0, b.size); if (k < 0) break; n += k } }
        return seguir && cuerpo.falta == 0L
    }

    private fun galleta(p: Pedido) = p.cab["cookie"]?.split(';')?.map { it.trim() }?.firstOrNull { it.startsWith("vitrina=") }?.substring(8)
    private fun puede(p: Pedido): Boolean {
        if (guardia.vale(galleta(p))) return true
        // Para wget, VLC y parecidos
        val b = p.cab["authorization"]?.takeIf { it.startsWith("Basic ", true) } ?: return false
        val par = try { String(Base64.getDecoder().decode(b.substring(6).trim())) } catch (_: IllegalArgumentException) { return false }
        return guardia.prueba(p.ip, par.substringAfter(':')) == true
    }

    private fun reparte(p: Pedido, s: Salida) {
        val lee = p.metodo == "GET" || p.metodo == "HEAD"
        // Otra página web no puede poner esta cabecera: así nadie manda órdenes con la sesión de otro
        if (!lee && (p.metodo != "POST" && p.metodo != "PUT" || p.cab["x-vitrina"] != "1")) throw NoSePuede(405, "Eso no se puede")
        if (lee) RECURSOS[p.ruta]?.let { (n, tipo) ->
            val d = recurso(n) ?: throw NoSePuede(404, "No existe")
            return s.todo(200, tipo, d, mapOf("Cache-Control" to "no-cache", "Content-Security-Policy" to CSP))
        }
        if (p.ruta == "/api/estado") return s.json("""{"equipo":${txt(equipo)},"dentro":${puede(p)},"clave":${guardia.pide}}""")
        if (p.ruta == "/api/entrar" && p.metodo == "POST") return entrar(p, s)
        if (!puede(p)) throw NoSePuede(401, "Hace falta la clave")
        when {
            p.ruta == "/api/lista" && lee -> lista(p, s)
            p.ruta == "/api/buscar" && lee -> {
                val r = arbol.buscaNombres(nodo(p.uno("ruta")), p.uno("q"))
                s.json("""{"items":[${r.joinToString(",") { item(it.f, it.ruta.substringBeforeLast('/')) }}]}""")
            }
            p.ruta.startsWith("/f/") && lee -> archivo(p, s, nodo(p.ruta.substring(2)))
            p.ruta.startsWith("/mini/") && lee -> {
                val d = minis(nodo(p.ruta.substring(5)).f, p.uno("g") == "1") ?: throw NoSePuede(404, "Sin miniatura")
                s.todo(200, "image/jpeg", d, mapOf("Cache-Control" to "private, max-age=86400"))
            }
            p.ruta.startsWith("/zip/") && lee -> zip(p, s, nodo(p.ruta.substring(4)))
            p.ruta == "/api/subir" && p.metodo == "PUT" -> {
                val d = nodo(p.uno("ruta"))
                if ("content-length" !in p.cab) throw NoSePuede(411, "Falta el tamaño")
                reg.activas.incrementAndGet()
                val f = try { arbol.guarda(d, p.uno("nombre"), p.cuerpo, p.largo, false) { reg.recibido.addAndGet(it.toLong()) } } finally { reg.activas.decrementAndGet() }
                reg.apunta(p.ip, "subió ${d.ruta}/${f.name}")
                s.json("""{"nombre":${txt(f.name)}}""")
            }
            p.ruta == "/api/carpeta" && p.metodo == "POST" -> { val d = nodo(p.uno("ruta")); arbol.carpeta(d, p.uno("nombre")); reg.apunta(p.ip, "creó ${d.ruta}/${p.uno("nombre")}"); s.json("{}") }
            p.ruta == "/api/borrar" && p.metodo == "POST" -> { val n = nodo(p.uno("ruta")); arbol.borra(n); reg.apunta(p.ip, "borró ${n.ruta}"); s.json("{}") }
            p.ruta == "/api/renombrar" && p.metodo == "POST" -> {
                val n = nodo(p.uno("ruta")); if (!Arbol.nombreValido(p.uno("nombre"))) throw NoSePuede(400, "Ese nombre no vale")
                arbol.renombra(n, File(n.f.parentFile, p.uno("nombre"))); reg.apunta(p.ip, "renombró ${n.ruta} a ${p.uno("nombre")}"); s.json("{}")
            }
            else -> throw NoSePuede(404, "No existe")
        }
    }

    private fun nodo(ruta: String) = arbol.busca(ruta) ?: throw NoSePuede(404, "Ya no está, o no se comparte")

    private fun entrar(p: Pedido, s: Salida) {
        if (p.largo > 1000) throw NoSePuede(400, "Demasiado largo")
        when (guardia.prueba(p.ip, String(p.cuerpo.readBytes()).trim())) {
            true -> { reg.apunta(p.ip, "entró en la web"); s.json("{}", 200, mapOf("Set-Cookie" to "vitrina=${guardia.sesion()}; Path=/; HttpOnly; SameSite=Strict; Max-Age=43200")) }
            false -> { reg.apunta(p.ip, "puso mal la clave"); s.error(403, "Esa no es la clave") }
            null -> s.error(429, "Demasiados intentos. Espera un minuto.")
        }
    }

    private fun item(f: File, en: String? = null): String {
        val d = f.isDirectory
        return """{"n":${txt(f.name)},"d":$d,"k":"${if (d) "carpeta" else Tipo.de(f.name).name.lowercase()}","t":${if (d) 0 else f.length()},"m":${f.lastModified()}${if (en != null) ",\"en\":${txt(en)}" else ""}}"""
    }

    private fun lista(p: Pedido, s: Salida) {
        val partes = Arbol.partes(p.uno("ruta")) ?: throw NoSePuede(404, "No existe")
        if (partes.isEmpty()) {
            val v = arbol.lista.filter { it.archivo.exists() }.map { c ->
                val d = c.archivo.isDirectory
                val n = if (d) c.archivo.list()?.count { Arbol.visible(it) } ?: 0 else 0
                val fotos = if (d) arbol.muestras(c) else if (Tipo.de(c.archivo.name).let { it == Tipo.IMAGEN || it == Tipo.VIDEO }) listOf("/" + c.nombre) else emptyList()
                val k = if (d) "carpeta" else Tipo.de(c.archivo.name).name.lowercase()
                """{"n":${txt(c.nombre)},"d":$d,"k":"$k","t":${if (d) 0 else c.archivo.length()},"m":${c.archivo.lastModified()},"cuantos":$n,"nivel":${c.nivel.ordinal},"fotos":[${fotos.joinToString(",") { txt(it) }}]}"""
            }
            return s.json("""{"raiz":true,"items":[${v.joinToString(",")}]}""")
        }
        val n = nodo(p.uno("ruta"))
        if (!n.f.isDirectory) throw NoSePuede(400, "Eso es un archivo")
        reg.apunta(p.ip, "miró ${n.ruta}")
        s.json("""{"nivel":${n.c.nivel.ordinal},"items":[${arbol.hijos(n).joinToString(",") { item(it) }}]}""")
    }

    private fun archivo(p: Pedido, s: Salida, n: Nodo) {
        if (!n.f.isFile) throw NoSePuede(400, "Eso es una carpeta")
        val baja = p.uno("bajar") == "1"
        // Se nombra por lo compartido: si le cambiaste el nombre, baja con el nuevo
        val tipo = Tipo.mime(n.f.name)
        val total = n.f.length()
        val extra = linkedMapOf("Accept-Ranges" to "bytes", "Last-Modified" to fechaHttp(n.f.lastModified()), "Cache-Control" to "private, no-cache", "Content-Disposition" to disposicion(baja, n.nombre))
        if (tipo != "application/pdf") extra["Content-Security-Policy"] = "sandbox; default-src 'none'; style-src 'unsafe-inline'; img-src data:"
        val rango = p.cab["range"]
        val r = if (rango == null || p.cab["if-range"].let { it != null && it != extra["Last-Modified"] }) null else tramo(rango, total)
        if (r != null && r.first < 0) return s.todo(416, "text/plain", ByteArray(0), mapOf("Content-Range" to "bytes */$total"))
        val de = r?.first ?: 0L; val hasta = r?.second ?: (total - 1); val cuantos = hasta - de + 1
        if (r != null) extra["Content-Range"] = "bytes $de-$hasta/$total"
        RandomAccessFile(n.f, "r").use { f ->
            s.cabecera(if (r != null) 206 else 200, tipo, cuantos, extra)
            if (s.cabeza) return
            if (baja) reg.apunta(p.ip, "bajó ${n.ruta}") else if (Tipo.de(n.f.name) != Tipo.IMAGEN || de == 0L) reg.apunta(p.ip, "abrió ${n.ruta}")
            f.seek(de)
            vuelca(cuantos) { b, k -> val x = f.read(b, 0, k); if (x > 0) s.crudo().write(b, 0, x); x }
        }
    }

    private fun vuelca(cuantos: Long, paso: (ByteArray, Int) -> Int) {
        reg.activas.incrementAndGet()
        try {
            val b = ByteArray(Arbol.BLOQUE); var falta = cuantos
            while (falta > 0) {
                val k = paso(b, minOf(falta, b.size.toLong()).toInt())
                if (k <= 0) throw IOException("El archivo cambió mientras se enviaba")
                falta -= k; reg.enviado.addAndGet(k.toLong())
            }
        } finally { reg.activas.decrementAndGet() }
    }

    private fun zip(p: Pedido, s: Salida, n: Nodo) {
        if (!n.f.isDirectory) throw NoSePuede(400, "Eso es un archivo")
        val nodos = p.q["n"]?.map { x -> if ('/' in x) throw NoSePuede(400, "Ese nombre no vale"); nodo(n.ruta + "/" + x) } ?: arbol.hijos(n).map { Nodo(n.c, it, n.ruta + "/" + it.name) }
        val nombre = (if (nodos.size == 1 && p.q["n"] != null) nodos[0].nombre else n.nombre) + ".zip"
        s.cabecera(200, "application/zip", null, mapOf("Content-Disposition" to disposicion(true, nombre)))
        if (s.cabeza) return
        reg.apunta(p.ip, "bajó en ZIP ${n.ruta}")
        val trozos = Trozos(s.crudo())
        reg.activas.incrementAndGet()
        try {
            // Sin comprimir: fotos y vídeos ya lo están, y así va a toda velocidad
            val z = ZipOutputStream(BufferedOutputStream(trozos, 65536)).apply { setLevel(Deflater.NO_COMPRESSION) }
            val b = ByteArray(Arbol.BLOQUE)
            fun mete(x: Nodo, dentro: String) {
                if (x.f.isDirectory) {
                    z.putNextEntry(ZipEntry("$dentro/").apply { time = x.f.lastModified() }); z.closeEntry()
                    for (h in try { arbol.hijos(x) } catch (_: NoSePuede) { return }) mete(Nodo(x.c, h, x.ruta + "/" + h.name), dentro + "/" + h.name)
                } else {
                    val e = try { x.f.inputStream() } catch (_: IOException) { return } // sin permiso: se salta
                    e.use {
                        z.putNextEntry(ZipEntry(dentro).apply { time = x.f.lastModified() })
                        while (true) { val k = it.read(b); if (k < 0) break; z.write(b, 0, k); reg.enviado.addAndGet(k.toLong()) }
                        z.closeEntry()
                    }
                }
            }
            nodos.forEach { mete(it, it.nombre) }
            z.finish(); z.flush(); trozos.fin()
        } finally { reg.activas.decrementAndGet() }
    }

    private class Trozos(private val s: OutputStream) : OutputStream() {
        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
        override fun write(b: ByteArray, o: Int, n: Int) { if (n == 0) return; s.write("${n.toString(16)}\r\n".toByteArray()); s.write(b, o, n); s.write(FIN) }
        override fun flush() = s.flush()
        fun fin() { s.write("0\r\n\r\n".toByteArray()); s.flush() }
        private companion object { val FIN = "\r\n".toByteArray() }
    }

    private class Tope(e: InputStream, var falta: Long) : FilterInputStream(e) {
        override fun read(): Int { if (falta <= 0) return -1; return super.read().also { if (it >= 0) falta-- } }
        override fun read(b: ByteArray, o: Int, n: Int): Int { if (falta <= 0) return -1; return super.read(b, o, minOf(n.toLong(), falta).toInt()).also { if (it > 0) falta -= it } }
        override fun available() = minOf(super.available().toLong(), falta).toInt()
        override fun close() {}
    }

    companion object {
        private val MOTIVO = mapOf(200 to "OK", 206 to "Partial Content", 400 to "Bad Request", 401 to "Unauthorized", 403 to "Forbidden", 404 to "Not Found", 405 to "Method Not Allowed",
            409 to "Conflict", 411 to "Length Required", 416 to "Range Not Satisfiable", 421 to "Misdirected Request", 429 to "Too Many Requests", 500 to "Internal Server Error", 507 to "Insufficient Storage")
        private val RECURSOS = mapOf("/" to ("index.html" to "text/html; charset=utf-8"), "/vitrina.css" to ("vitrina.css" to "text/css; charset=utf-8"),
            "/vitrina.js" to ("vitrina.js" to "text/javascript; charset=utf-8"), "/favicon.ico" to ("icono.svg" to "image/svg+xml"))
        private const val CSP = "default-src 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; media-src 'self'; connect-src 'self'; frame-src 'self'; form-action 'none'; base-uri 'none'"

        /** Solo por IP o localhost: un dominio de fuera que apunte aquí (DNS rebinding) no entra. */
        fun casaValida(h: String?): Boolean {
            val n = (h ?: return true).let { if (it.startsWith("[")) return true else it.substringBefore(':') }
            return n == "localhost" || Regex("\\d{1,3}(\\.\\d{1,3}){3}").matches(n)
        }
        /** Primer y último byte; (-1,-1) si el tramo no existe; null si no se entiende y se manda entero. */
        fun tramo(r: String, total: Long): Pair<Long, Long>? {
            val m = Regex("bytes=(\\d{0,18})-(\\d{0,18})").matchEntire(r.trim()) ?: return null
            val (a, b) = m.destructured
            if (a.isEmpty() && b.isEmpty()) return null
            if (a.isEmpty()) { val n = b.toLong(); return if (n == 0L || total == 0L) -1L to -1L else maxOf(0, total - n) to total - 1 }
            val de = a.toLong(); val hasta = if (b.isEmpty()) total - 1 else minOf(b.toLong(), total - 1)
            return if (de >= total) -1L to -1L else if (hasta < de) null else de to hasta
        }
        fun descifra(t: String, mas: Boolean): String {
            val o = java.io.ByteArrayOutputStream(t.length); var i = 0
            while (i < t.length) {
                val c = t[i]
                if (c == '%') {
                    if (i + 2 >= t.length) throw IllegalArgumentException()
                    o.write(t.substring(i + 1, i + 3).toInt(16)); i += 3
                } else { o.write(if (mas && c == '+') 32 else c.code); i++ }
            }
            return String(o.toByteArray())
        }
        fun consulta(q: String): Map<String, List<String>> = q.split('&').filter { it.isNotEmpty() }
            .groupBy({ descifra(it.substringBefore('='), true) }, { descifra(it.substringAfter('=', ""), true) })
        fun disposicion(baja: Boolean, n: String): String {
            val simple = n.map { if (it.code in 32..126 && it != '"' && it != '\\') it else '_' }.joinToString("")
            return "${if (baja) "attachment" else "inline"}; filename=\"$simple\"; filename*=UTF-8''${URLEncoder.encode(n, "UTF-8").replace("+", "%20").replace("*", "%2A")}"
        }
        private fun fechaHttp(t: Long) = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US).apply { timeZone = TimeZone.getTimeZone("GMT") }.format(Date(t))
        fun txt(s: String): String {
            val b = StringBuilder("\"")
            for (c in s) when {
                c == '"' || c == '\\' -> b.append('\\').append(c)
                c.code < 32 || c == '<' || c == '\u2028' || c == '\u2029' || c.isSurrogate() -> b.append(String.format("\\u%04x", c.code))
                else -> b.append(c)
            }
            return b.append('"').toString()
        }
    }
}
