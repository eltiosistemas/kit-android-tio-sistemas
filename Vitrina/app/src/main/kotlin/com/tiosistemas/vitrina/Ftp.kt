// Servidor FTP: mismas carpetas, misma clave y mismos permisos que la web. Sin dependencias de Android.
package com.tiosistemas.vitrina

import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class Ftp(private val arbol: Arbol, private val guardia: Guardia, private val reg: Registro) : Servidor("ftp", reg) {
    override fun atiende(c: Socket, ip: String) = Sesion(c, ip).use { it.charla() }

    private inner class Sesion(private val c: Socket, private val ip: String) : AutoCloseable {
        private val e = BufferedInputStream(c.getInputStream()); private val s = c.getOutputStream()
        private var dentro = !guardia.pide
        private var aqui = "/"
        private var pasivo: ServerSocket? = null
        private var activo: InetSocketAddress? = null
        private var desde = 0L
        private var mueve: Nodo? = null

        private fun di(t: String) { s.write("$t\r\n".toByteArray()); s.flush() }
        private fun linea(): String? {
            val b = java.io.ByteArrayOutputStream()
            while (true) {
                val k = e.read(); if (k < 0) return null
                if (k == 10) return String(b.toByteArray()).trimEnd('\r')
                if (b.size() > 8192) throw IOException("Línea enorme")
                // Órdenes de Telnet que algunos clientes mandan antes de ABOR
                if (k < 0xF0 || b.size() > 0) b.write(k)
            }
        }

        fun charla() {
            c.soTimeout = 300_000
            di("220 Vitrina")
            while (true) {
                val l = try { linea() } catch (_: java.net.SocketTimeoutException) { di("421 Demasiado tiempo callado"); null } ?: return
                val orden = l.substringBefore(' ').uppercase(); val a = l.substringAfter(' ', "")
                reg.clientes[ip] = System.currentTimeMillis()
                try { if (!haz(orden, a)) return }
                catch (x: NoSePuede) { di("${if (x.codigo == 507) 552 else 550} ${x.message}") }
            }
        }

        override fun close() { try { pasivo?.close() } catch (_: IOException) {} }

        private fun absoluta(a: String): String {
            val p = ArrayList<String>()
            for (x in (if (a.startsWith("/")) a else "$aqui/$a").split('/')) when (x) { "", "." -> {}; ".." -> p.removeLastOrNull(); else -> p += x }
            return "/" + p.joinToString("/")
        }
        private fun nodo(a: String) = arbol.busca(absoluta(a)) ?: throw NoSePuede(404, "No existe")
        /** La carpeta donde va algo nuevo y su nombre. */
        private fun destino(a: String): Pair<Nodo, String> {
            val r = absoluta(a); val d = r.substringBeforeLast('/')
            if (d.isEmpty()) throw NoSePuede(403, "Aquí no: entra en una carpeta compartida")
            return nodo(d) to r.substringAfterLast('/')
        }

        private fun haz(orden: String, a: String): Boolean {
            when (orden) {
                "QUIT" -> { di("221 Adios"); return false }
                "USER" -> { dentro = !guardia.pide; di(if (dentro) "230 Pasa" else "331 Falta la clave"); return true }
                "PASS" -> {
                    if (dentro) { di("230 Pasa"); return true }
                    when (guardia.prueba(ip, a)) {
                        true -> { dentro = true; reg.apunta(ip, "entró por FTP"); di("230 Pasa") }
                        false -> { reg.apunta(ip, "puso mal la clave (FTP)"); Thread.sleep(700); di("530 Esa no es la clave") }
                        null -> { di("421 Demasiados intentos, espera un minuto"); return false }
                    }
                    return true
                }
                "FEAT" -> { di("211-Extras\r\n UTF8\r\n SIZE\r\n MDTM\r\n REST STREAM\r\n EPSV\r\n EPRT\r\n MLST type*;size*;modify*;\r\n211 Fin"); return true }
                "OPTS" -> { di(if (a.uppercase().startsWith("UTF8") || a.uppercase().startsWith("MLST")) "200 Bien" else "501 No"); return true }
                "NOOP" -> { di("200 Bien"); return true }
                "SYST" -> { di("215 UNIX Type: L8"); return true }
                "AUTH" -> { di("502 Sin cifrado"); return true }
            }
            if (!dentro) { di("530 Entra primero"); return true }
            if (orden != "REST" && orden !in TRAEN && orden !in ABREN) desde = 0
            when (orden) {
                "TYPE", "ALLO", "SITE" -> di("200 Bien")
                "MODE" -> di(if (a.equals("S", true)) "200 Bien" else "504 No")
                "STRU" -> di(if (a.equals("F", true)) "200 Bien" else "504 No")
                "PWD", "XPWD" -> di("257 \"${aqui.replace("\"", "\"\"")}\"")
                "CWD", "XCWD", "CDUP", "XCUP" -> {
                    val r = absoluta(if (orden == "CDUP" || orden == "XCUP") ".." else a)
                    if (r != "/" && !nodo(r).f.isDirectory) throw NoSePuede(400, "No es una carpeta")
                    aqui = r; di("250 Bien")
                }
                "PASV" -> {
                    if (c.localAddress !is Inet4Address) { di("425 Usa EPSV"); return true }
                    val p = abrePasivo()
                    di("227 Modo pasivo (${c.localAddress.hostAddress.orEmpty().replace('.', ',')},${p / 256},${p % 256})")
                }
                "EPSV" -> di("229 Modo pasivo (|||${abrePasivo()}|)")
                "PORT" -> {
                    val n = a.split(',').map { it.trim().toIntOrNull() ?: -1 }
                    if (n.size != 6 || n.any { it !in 0..255 }) di("501 No se entiende") else aceptaActivo(n.take(4).joinToString("."), n[4] * 256 + n[5])
                }
                "EPRT" -> { val n = a.split(a.firstOrNull() ?: '|'); if (n.size < 4) di("501 No se entiende") else aceptaActivo(n[2], n[3].toIntOrNull() ?: 0) }
                "REST" -> { val n = a.trim().toLongOrNull(); if (n == null || n < 0) di("501 No") else { desde = n; di("350 Desde $n") } }
                "SIZE" -> { val n = nodo(a); if (!n.f.isFile) throw NoSePuede(400, "No es un archivo"); di("213 ${n.f.length()}") }
                "MDTM" -> di("213 ${UTC(nodo(a).f.lastModified())}")
                "MLST" -> { val r = absoluta(a); di("250-Aqui va\r\n ${if (r == "/") "type=dir; /" else nodo(r).let { hechos(it.f, r) }}\r\n250 Fin") }
                "LIST", "NLST", "MLSD" -> lista(orden, a)
                "RETR" -> {
                    val n = nodo(a); if (!n.f.isFile) throw NoSePuede(400, "No es un archivo")
                    val de = desde; desde = 0
                    RandomAccessFile(n.f, "r").use { f ->
                        f.seek(minOf(de, f.length()))
                        datos { d ->
                            val o = d.getOutputStream(); val b = ByteArray(Arbol.BLOQUE)
                            while (true) { val k = f.read(b); if (k < 0) break; o.write(b, 0, k); reg.enviado.addAndGet(k.toLong()) }
                            reg.apunta(ip, "bajó por FTP ${n.ruta}")
                        }
                    }
                }
                "STOR" -> {
                    if (desde != 0L) { desde = 0; di("504 Las subidas no se reanudan"); return true }
                    val (d, nombre) = destino(a); val f = arbol.nuevo(d, nombre)
                    if (f.exists()) try { Arbol.exige(d, Nivel.TODO) } catch (_: NoSePuede) { throw NoSePuede(409, "Ya existe y no se puede pisar") }
                    datos { x ->
                        arbol.guarda(d, nombre, x.getInputStream(), -1, d.c.nivel == Nivel.TODO) { reg.recibido.addAndGet(it.toLong()) }
                        reg.apunta(ip, "subió por FTP ${d.ruta}/$nombre")
                    }
                }
                "MKD", "XMKD" -> { val (d, n) = destino(a); arbol.carpeta(d, n); reg.apunta(ip, "creó ${d.ruta}/$n"); di("257 \"${absoluta(a).replace("\"", "\"\"")}\"") }
                "DELE" -> { val n = nodo(a); if (n.f.isDirectory) throw NoSePuede(400, "Es una carpeta"); arbol.borra(n); reg.apunta(ip, "borró ${n.ruta}"); di("250 Borrado") }
                "RMD", "XRMD" -> {
                    val n = nodo(a); Arbol.exige(n, Nivel.TODO)
                    if (!n.f.isDirectory) throw NoSePuede(400, "No es una carpeta")
                    if (n.f.list()?.isNotEmpty() != false) throw NoSePuede(409, "No está vacía")
                    arbol.borra(n); reg.apunta(ip, "borró ${n.ruta}"); di("250 Borrada")
                }
                "RNFR" -> { val n = nodo(a); Arbol.exige(n, Nivel.TODO); mueve = n; di("350 ¿A dónde?") }
                "RNTO" -> {
                    val n = mueve; mueve = null
                    if (n == null) { di("503 Primero RNFR"); return true }
                    val (d, nombre) = destino(a); arbol.renombra(n, arbol.nuevo(d, nombre)); reg.apunta(ip, "movió ${n.ruta} a ${d.ruta}/$nombre"); di("250 Hecho")
                }
                "ABOR" -> { cierraDatos(); di("226 Nada en marcha") }
                "STAT", "HELP" -> di("211 Vitrina")
                else -> di("502 No la conozco")
            }
            return true
        }

        // ------------------------------------------------------------- conexión de datos
        private fun cierraDatos() { try { pasivo?.close() } catch (_: IOException) {}; pasivo = null; activo = null }
        private fun abrePasivo(): Int { cierraDatos(); return ServerSocket().apply { bind(InetSocketAddress(c.localAddress, 0), 1); soTimeout = 15_000; pasivo = this }.localPort }
        /** Solo hacia quien está conectado: que no usen el teléfono para tocar a otros equipos. */
        private fun aceptaActivo(dir: String, p: Int) {
            val ok = p in 1024..65535 && dir.all { it.isDigit() || it in ".:abcdefABCDEF" } && dir.isNotEmpty() && InetAddress.getByName(dir) == c.inetAddress
            if (!ok) { di("500 Esa dirección no"); return }
            cierraDatos(); activo = InetSocketAddress(c.inetAddress, p); di("200 Bien")
        }
        private fun datos(usa: (Socket) -> Unit) {
            val p = pasivo; val t = activo
            if (p == null && t == null) { di("425 Primero PASV o PORT"); return }
            di("150 Va")
            reg.activas.incrementAndGet()
            try {
                val d = try {
                    if (p != null) { var x = p.accept(); while (x.inetAddress != c.inetAddress) { x.close(); x = p.accept() }; x }
                    else Socket().apply { connect(t, 15_000) }
                } catch (_: IOException) { di("425 No se pudo abrir la conexión de datos"); return }
                try { d.use { it.soTimeout = 60_000; usa(it) } }
                catch (x: NoSePuede) { throw x } catch (_: IOException) { di("426 Se cortó"); return }
                di("226 Listo")
            } finally { reg.activas.decrementAndGet(); cierraDatos() }
        }

        // ------------------------------------------------------------- listas
        private fun lista(orden: String, a: String) {
            // «LIST -la carpeta»: las opciones se saltan
            val que = if (orden == "MLSD") a else a.trim().split(' ').dropWhile { it.startsWith("-") }.joinToString(" ")
            val r = absoluta(que)
            val fs: List<Pair<String, File>> = if (r == "/") arbol.lista.filter { it.archivo.exists() }.map { it.nombre to it.archivo }
                else nodo(r).let { n -> if (n.f.isDirectory) arbol.hijos(n).map { it.name to it } else listOf(n.nombre to n.f) }
            val medio = 182 * 86400_000L; val ya = System.currentTimeMillis()
            val cerca = SimpleDateFormat("MMM dd HH:mm", Locale.US); val lejos = SimpleDateFormat("MMM dd  yyyy", Locale.US)
            val t = fs.joinToString("") { (n, f) ->
                when (orden) {
                    "NLST" -> n
                    "MLSD" -> hechos(f, n)
                    else -> { val m = f.lastModified(); "${if (f.isDirectory) "drwxr-xr-x" else "-rw-r--r--"} 1 vitrina vitrina ${if (f.isDirectory) 0 else f.length()} ${(if (ya - m in 0..medio) cerca else lejos).format(Date(m))} $n" }
                } + "\r\n"
            }
            datos { it.getOutputStream().write(t.toByteArray()) }
        }
        private fun hechos(f: File, n: String) = "type=${if (f.isDirectory) "dir" else "file"};${if (f.isDirectory) "" else "size=${f.length()};"}modify=${UTC(f.lastModified())}; $n"
    }

    private companion object {
        val TRAEN = setOf("RETR", "STOR"); val ABREN = setOf("PASV", "EPSV", "PORT", "EPRT", "TYPE")
        fun UTC(t: Long): String = SimpleDateFormat("yyyyMMddHHmmss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(t))
    }
}
