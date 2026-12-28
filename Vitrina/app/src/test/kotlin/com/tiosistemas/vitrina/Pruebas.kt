package com.tiosistemas.vitrina

import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.Socket
import java.util.zip.ZipInputStream

class Pruebas {
    @get:Rule val t = TemporaryFolder()
    private lateinit var ver: File; private lateinit var sub: File; private lateinit var todo: File
    private val arbol = Arbol(); private val reg = Registro(); private val guardia = Guardia("secreta1")
    private lateinit var web: Web; private lateinit var ftp: Ftp
    private var galleta = ""

    @Before fun pon() {
        ver = t.newFolder("ver"); sub = t.newFolder("sub"); todo = t.newFolder("todo")
        File(t.root, "fuera.txt").writeText("PRIVADO"); File(t.root, "ver2").mkdir(); File(t.root, "ver2/x.txt").writeText("PRIVADO")
        File(ver, "día ñ+%.txt").writeText("0123456789"); File(ver, ".oculto").writeText("PRIVADO"); File(ver, "dir").mkdir(); File(ver, "dir/hijo.txt").writeText("hijo")
        File(ver, "mala.html").writeText("<script>alert(1)</script>")
        arbol.lista = listOf(Compartido("Ver", ver), Compartido("Subir", sub, Nivel.SUBIR), Compartido("Todo", todo, Nivel.TODO), Compartido("suelto.txt", File(ver, "dir/hijo.txt")))
        web = Web(arbol, guardia, reg, "Prueba", { _, _ -> null }) { it.toByteArray() }.apply { abre(0) }
        ftp = Ftp(arbol, guardia, reg).apply { abre(0) }
    }
    @After fun quita() { web.cierra(); ftp.cierra() }

    private class R(val codigo: Int, val cab: String, val cuerpo: ByteArray) { val texto get() = String(cuerpo) }
    private fun pide(linea: String, cab: String = "", cuerpo: ByteArray? = null, conSesion: Boolean = true, casa: String = "127.0.0.1"): R = Socket("127.0.0.1", web.puerto).use { s ->
        s.soTimeout = 10_000
        s.getOutputStream().write(("$linea HTTP/1.1\r\nHost: $casa\r\nConnection: close\r\n" + (if (conSesion && galleta.isNotEmpty()) "Cookie: vitrina=$galleta\r\n" else "") + (cuerpo?.let { "Content-Length: ${it.size}\r\n" } ?: "") + cab + "\r\n").toByteArray() + (cuerpo ?: ByteArray(0)))
        val d = s.getInputStream().readBytes(); val txt = String(d, Charsets.ISO_8859_1); val p = txt.indexOf("\r\n\r\n")
        var c = d.copyOfRange(p + 4, d.size)
        val cabeza = txt.substring(0, p)
        if ("chunked" in cabeza) {
            val o = java.io.ByteArrayOutputStream(); var i = 0
            while (true) { val f = String(c, i, minOf(12, c.size - i), Charsets.ISO_8859_1).substringBefore("\r\n"); val n = f.toInt(16); if (n == 0) break; i += f.length + 2; o.write(c, i, n); i += n + 2 }
            c = o.toByteArray()
        }
        R(txt.substring(9, 12).toInt(), cabeza, c)
    }
    private fun entra() { galleta = Regex("vitrina=(\\w+)").find(pide("POST /api/entrar", X, "secreta1".toByteArray()).cab)!!.groupValues[1] }

    @Test fun sinClaveNoSeVeNada() {
        for (r in listOf("/api/lista?ruta=/", "/f/Ver/mala.html", "/zip/Ver", "/mini/Ver/a.jpg", "/api/buscar?ruta=/Ver&q=a")) assertEquals(r, 401, pide("GET $r").codigo)
        assertEquals(401, pide("PUT /api/subir?ruta=/Subir&nombre=a", X, ByteArray(3)).codigo); assertEquals(0, sub.list()!!.size)
        assertEquals(200, pide("GET /").codigo); assertTrue("\"dentro\":false" in pide("GET /api/estado").texto)
        assertEquals(403, pide("POST /api/entrar", X, "mala".toByteArray()).codigo)
        entra(); assertEquals(200, pide("GET /api/lista?ruta=/").codigo)
        guardia.cambia("otra1234"); assertEquals(401, pide("GET /api/lista?ruta=/").codigo)
        guardia.cambia(null); assertEquals(200, pide("GET /api/lista?ruta=/", conSesion = false).codigo)
    }
    @Test fun trasVariosFallosHayQueEsperar() {
        repeat(Guardia.MAX) { assertEquals(403, pide("POST /api/entrar", X, "mala".toByteArray()).codigo) }
        assertEquals(429, pide("POST /api/entrar", X, "secreta1".toByteArray()).codigo)
        assertEquals(true, guardia.prueba("127.0.0.1", "secreta1", System.currentTimeMillis() + 61_000))
    }
    @Test fun noSeSaleDeLoCompartido() {
        entra()
        for (r in listOf("/f/Ver/../fuera.txt", "/f/Ver/%2e%2e/fuera.txt", "/f/Ver/..%2ffuera.txt", "/f/Ver/..%5cfuera.txt", "/f/Ver/.oculto", "/f/../fuera.txt", "/f/Ver2/x.txt", "/f/ver2/x.txt", "/f//etc/passwd", "/f/Ver/%00")) {
            val x = pide("GET $r"); assertTrue("$r ${x.codigo}", x.codigo in 400..404); assertFalse(r, "PRIVADO" in x.texto)
        }
        assertFalse(".oculto" in pide("GET /api/lista?ruta=/Ver").texto)
        assertFalse(Arbol.dentro(File(t.root, "ver2/x.txt"), ver))
        for (n in listOf("../x", ".x", "a/b", "a%5cb", "")) assertEquals(n, 400, pide("PUT /api/subir?ruta=/Todo&nombre=$n", X, ByteArray(1)).codigo)
    }
    @Test fun descargaConTramos() {
        entra(); val u = "/f/Ver/d%C3%ADa%20%C3%B1+%25.txt"
        assertEquals("0123456789", pide("GET $u").texto)
        pide("GET $u", "Range: bytes=2-4\r\n").let { assertEquals(206, it.codigo); assertEquals("234", it.texto); assertTrue("bytes 2-4/10" in it.cab) }
        assertEquals("89", pide("GET $u", "Range: bytes=-2\r\n").texto); assertEquals("789", pide("GET $u", "Range: bytes=7-\r\n").texto)
        assertEquals(416, pide("GET $u", "Range: bytes=10-\r\n").codigo)
        pide("HEAD $u").let { assertEquals(0, it.cuerpo.size); assertTrue("Content-Length: 10" in it.cab) }
        assertTrue("attachment" in pide("GET $u?bajar=1").cab); assertEquals("hijo", pide("GET /f/suelto.txt").texto)
        pide("GET /f/Ver/mala.html").let { assertTrue("text/plain" in it.cab && "sandbox" in it.cab) }
    }
    @Test fun zipEntero() {
        entra()
        fun nombres(d: ByteArray) = ZipInputStream(d.inputStream()).use { z -> generateSequence { z.nextEntry }.associate { it.name to String(z.readBytes()) } }
        val m = nombres(pide("GET /zip/Ver").cuerpo)
        assertEquals("hijo", m["dir/hijo.txt"]); assertEquals("0123456789", m["día ñ+%.txt"]); assertFalse(m.keys.any { "oculto" in it })
        assertEquals(setOf("dir/", "dir/hijo.txt"), nombres(pide("GET /zip/Ver?n=dir").cuerpo).keys)
        assertTrue(pide("GET /zip/Ver?n=..%2Ffuera.txt").codigo >= 400)
    }
    @Test fun permisosDeCadaCarpeta() {
        entra(); val d = "hola".toByteArray()
        assertEquals(403, pide("PUT /api/subir?ruta=/Ver&nombre=a.txt", X, d).codigo)
        assertEquals(200, pide("PUT /api/subir?ruta=/Subir&nombre=a.txt", X, d).codigo); assertTrue("a (1).txt" in pide("PUT /api/subir?ruta=/Subir&nombre=a.txt", X, d).texto)
        assertEquals(setOf("a.txt", "a (1).txt"), sub.list()!!.toSet())
        assertEquals(403, pide("POST /api/borrar?ruta=/Subir/a.txt", X, ByteArray(0)).codigo)
        assertEquals(200, pide("POST /api/carpeta?ruta=/Todo&nombre=n", X, ByteArray(0)).codigo); File(todo, "n/z").writeText("z")
        assertEquals(200, pide("POST /api/renombrar?ruta=/Todo/n&nombre=m", X, ByteArray(0)).codigo)
        assertEquals(200, pide("POST /api/borrar?ruta=/Todo/m", X, ByteArray(0)).codigo); assertEquals(0, todo.list()!!.size)
        assertEquals(403, pide("POST /api/borrar?ruta=/Todo", X, ByteArray(0)).codigo); assertTrue(todo.exists())
    }
    @Test fun otraPaginaNoPuedeMandar() {
        entra()
        assertEquals(405, pide("POST /api/borrar?ruta=/Todo/x", "", ByteArray(0)).codigo); assertEquals(405, pide("OPTIONS /api/borrar", "").codigo)
        assertEquals(421, pide("GET /api/lista?ruta=/", casa = "malo.example.com").codigo)
        assertEquals("\"\\u003c\\\"\\\\\\u000a\"", Web.txt("<\"\\\n"))
    }
    @Test fun subidaCortadaNoDejaRestos() {
        entra()
        Socket("127.0.0.1", web.puerto).use { it.getOutputStream().write("PUT /api/subir?ruta=/Subir&nombre=g HTTP/1.1\r\nHost: 127.0.0.1\r\nCookie: vitrina=$galleta\r\nX-Vitrina: 1\r\nContent-Length: 1000\r\n\r\nabc".toByteArray()); Thread.sleep(300) }
        Thread.sleep(500); assertEquals(0, sub.list()!!.size)
    }

    // ------------------------------------------------------------------------------ FTP
    private inner class Cli : AutoCloseable {
        val s = Socket("127.0.0.1", ftp.puerto).apply { soTimeout = 10_000 }; val e = s.getInputStream().bufferedReader()
        init { assertTrue(e.readLine().startsWith("220")) }
        fun di(o: String): String { s.getOutputStream().write("$o\r\n".toByteArray()); return lee() }
        fun lee(): String { var l = e.readLine(); while (l.length < 4 || l[3] == '-' || !l[0].isDigit()) l = e.readLine(); return l }
        fun entra() = apply { di("USER vitrina"); assertTrue(di("PASS secreta1").startsWith("230")) }
        fun datos(o: String, manda: ByteArray? = null): Pair<String, String> {
            val p = di("EPSV").substringAfter("|||").substringBefore('|').toInt()
            Socket("127.0.0.1", p).use { d ->
                val r = di(o); if (!r.startsWith("150")) return r to ""
                if (manda != null) { d.getOutputStream().write(manda); d.shutdownOutput(); return lee() to "" }
                val t = String(d.getInputStream().readBytes()); return lee() to t
            }
        }
        override fun close() = s.close()
    }
    @Test fun ftpPideClave() = Cli().use { c ->
        assertTrue(c.di("LIST").startsWith("530")); assertTrue(c.di("USER anonymous").startsWith("331")); assertTrue(c.di("PASS x").startsWith("530")); assertTrue(c.di("RETR /Ver/mala.html").startsWith("530")); c.entra(); Unit
    }
    @Test fun ftpListaYBaja() = Cli().use { c ->
        c.entra(); assertTrue(c.datos("LIST -la").second.let { "Ver" in it && "Todo" in it })
        assertTrue(c.di("CWD Ver").startsWith("250")); val l = c.datos("MLSD").second; assertTrue("día ñ+%.txt" in l); assertFalse(".oculto" in l)
        assertEquals("0123456789", c.datos("RETR día ñ+%.txt").second); c.di("REST 7"); assertEquals("789", c.datos("RETR día ñ+%.txt").second); assertEquals("0123456789", c.datos("RETR día ñ+%.txt").second)
        assertTrue(c.di("CWD ../../..").startsWith("250")); assertTrue(c.di("PWD").contains("\"/\""))
        for (r in listOf("/fuera.txt", "/Ver/../../fuera.txt", "/Ver/.oculto")) assertTrue(c.di("SIZE $r").startsWith("550"))
    }
    @Test fun ftpRespetaPermisos() = Cli().use { c ->
        c.entra(); val d = "uno".toByteArray()
        assertTrue(c.datos("STOR /Ver/a", d).first.startsWith("550")); assertTrue(c.datos("STOR /Subir/a", d).first.startsWith("226")); assertTrue(c.datos("STOR /Subir/a", d).first.startsWith("550"))
        assertTrue(c.di("DELE /Subir/a").startsWith("550")); assertTrue(c.di("RNFR /Subir/a").startsWith("550")); assertTrue(c.di("RMD /Subir").startsWith("550")); assertTrue(c.di("MKD /x").startsWith("550"))
        assertTrue(c.datos("STOR /Todo/a", d).first.startsWith("226")); assertTrue(c.datos("STOR /Todo/a", "dos".toByteArray()).first.startsWith("226")); assertEquals("dos", File(todo, "a").readText())
        c.di("MKD /Todo/d"); assertTrue(c.di("RNFR /Todo/a").startsWith("350")); assertTrue(c.di("RNTO /Todo/d/b").startsWith("250")); assertTrue(c.di("RMD /Todo/d").startsWith("550"))
        assertTrue(c.di("DELE /Todo/d/b").startsWith("250")); assertTrue(c.di("RMD /Todo/d").startsWith("250")); assertEquals(0, todo.list()!!.size)
    }
    @Test fun ftpNoTocaAOtrosEquipos() = Cli().use { c -> c.entra(); assertTrue(c.di("PORT 192,168,1,1,31,144").startsWith("500")); assertTrue(c.di("PORT 127,0,0,1,0,22").startsWith("500")) }

    @Test fun nombresYRed() {
        assertEquals("Fotos 2", Arbol.nombreLibre("Fotos", listOf("Fotos"))); assertEquals("a 2.txt", Arbol.nombreLibre("a.txt", listOf("a.txt"))); assertEquals("a b", Arbol.nombreLibre(".a/b", emptyList()))
        fun l(a: String) = Red.local(java.net.InetAddress.getByName(a))
        assertTrue(l("192.168.1.5") && l("10.0.0.1") && l("127.0.0.1") && l("fd00::1")); assertFalse(l("8.8.8.8") || l("100.64.0.1") || l("2001:4860::1"))
    }
    private companion object { const val X = "X-Vitrina: 1\r\n" }
}
