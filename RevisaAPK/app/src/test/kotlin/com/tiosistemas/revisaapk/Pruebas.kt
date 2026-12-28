package com.tiosistemas.revisaapk

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class Pruebas {
    @get:Rule val tmp = TemporaryFolder()
    private fun r(n: String) = File(javaClass.classLoader!!.getResource(n)!!.toURI())
    private fun toca(n: String, donde: (ByteArray) -> Int): File { val b = r(n).readBytes(); val i = donde(b); b[i] = (b[i] + 1).toByte(); return tmp.newFile().apply { writeBytes(b) } }
    private fun ByteArray.busca(t: String): Int { val x = t.toByteArray(Charsets.ISO_8859_1); return (0..size - x.size).last { i -> x.indices.all { this[i + it] == x[it] } } }
    private val nada = Dentro(emptySet(), 1, emptyList(), emptyMap(), emptySet(), 1); private val buena by lazy { firma(r("v3.apk")) }; private val otra by lazy { firma(r("v2.apk")) }
    private fun p(vararg pe: String, sdk: Int = 35, cod: Long = 5, g: Set<String> = emptySet()) = Paquete("Banco", "com.banco", "5", cod, 26, sdk, pe.map { "android.permission.$it" }.toSet(), g.map { "android.permission.$it" }.toSet())
    private fun j(p: Paquete, f: Firma = buena, d: Dentro = nada, i: Puesta? = null, g: List<Puesta> = emptyList()) = juzga(p, f, d, i, g, 36, listOf("arm64-v8a"))
    private fun List<Aviso>.tiene(t: String, n: Int) = assertTrue("$t en ${map { "${it.nivel} ${it.titulo}" }}", any { t in it.titulo && it.nivel == n })

    @Test fun firmasBuenas() { for ((n, e) in listOf("v1.apk" to listOf("v1"), "v2.apk" to listOf("v2"), "v3.apk" to listOf("v2", "v3"))) { val f = firma(r(n)); assertEquals("$n ${f.error}", "", f.error); assertTrue(n, f.vale && f.entera); assertEquals(e, f.esquemas); assertEquals(1, f.certs.size) }
        assertTrue(otra.dePruebas); assertFalse(otra.publica); assertEquals("Otra Persona", quien(buena.certs[0])); assertFalse(buena.dePruebas); assertNotEquals(buena.huellas, otra.huellas); assertEquals(firma(r("v1.apk")).huellas, otra.huellas) }
    @Test fun modificada() { for (n in listOf("v2.apk", "v3.apk")) { val f = firma(toca(n) { 200 }); assertFalse(f.vale); assertTrue(f.error, "se modificó" in f.error); assertFalse("también el índice", firma(toca(n) { it.size - 40 }).vale) }; assertFalse(firma(toca("v1.apk") { it.size / 2 }).vale) }
    @Test fun firmaFalsa() { val b = r("v3.apk").readBytes(); val i = b.busca("Otra Persona"); b[i] = 'X'.code.toByte(); assertFalse(firma(tmp.newFile().apply { writeBytes(b) }).vale) }
    @Test fun firmaModernaQuitada() { val z = tmp.newFile("q.apk"); ZipOutputStream(z.outputStream()).use { o -> java.util.zip.ZipFile(r("v2.apk")).use { a -> for (e in a.entries()) { o.putNextEntry(ZipEntry(e.name)); a.getInputStream(e).copyTo(o); o.closeEntry() } } }; val f = firma(z); assertFalse(f.vale); assertTrue(f.error, "manipulado" in f.error || "firmado" in f.error) }
    @Test fun basura() { assertFalse(firma(tmp.newFile().apply { writeBytes(ByteArray(5000) { it.toByte() }) }).vale); assertFalse(firma(tmp.newFile()).vale); val b = r("v2.apk").readBytes(); for (n in listOf(100, b.size / 2, b.size - 5)) assertFalse(firma(tmp.newFile().apply { writeBytes(b.copyOf(n)) }).vale) }
    @Test fun huellaIgualQueApksigner() { val e = System.getProperty("java.io.tmpdir"); assertNotNull(e); assertEquals(64, huella(r("v3.apk")).length); assertEquals(64, buena.huellas.single().length) }

    @Test fun loDeDentro() { val d = dentro(r("v3.apk")); assertTrue(d.dex >= 1); assertTrue(d.escondidos.isEmpty()); assertNull(principal(r("v3.apk")))
        val z = tmp.newFile("x.xapk"); ZipOutputStream(z.outputStream()).use { o -> for (n in listOf("icon.png", "config.es.apk", "com.x.apk")) { o.putNextEntry(ZipEntry(n)); o.write(if (n == "com.x.apk") r("v3.apk").readBytes() else ByteArray(9)); o.closeEntry() }; o.putNextEntry(ZipEntry("assets/datos.bin")); o.write(r("v3.apk").readBytes()); o.closeEntry() }
        assertEquals("com.x.apk", principal(z)); assertTrue("assets/datos.bin" in dentro(z).escondidos); try { principal(tmp.newFile("n.apk").apply { ZipOutputStream(outputStream()).use { it.putNextEntry(ZipEntry("a.txt")); it.closeEntry() } }); fail() } catch (_: java.io.IOException) {} }
    @Test fun textosDelDex() { java.util.zip.ZipFile(r("v3.apk")).use { z -> val b = z.getInputStream(z.getEntry("classes.dex")).readBytes(); val t = Textos(java.nio.ByteBuffer.wrap(b)); val l = (0 until t.n).map { t.en(it) }; assertEquals("vienen ordenados", l.sorted(), l); assertTrue(t.hay("Ljava/lang/")); assertFalse(t.hay("Lno/existe/")); assertEquals(l.count { it.startsWith("Ljava/") }, t.empiezan("Ljava/").count()) } }
    @Test fun sitios() { assertEquals("api.cosa.com", sitio("https://API.cosa.com/v1?x")); assertNull(sitio("http://schemas.android.com/apk")); assertNull(sitio("https://%s/x")); assertNull(sitio("https://")); assertEquals("8.8.4.4", sitio("http://8.8.4.4:80/")); assertTrue(ipDeFuera("45.3.2.1")); assertFalse(ipDeFuera("192.168.1.1")); assertFalse(ipDeFuera("127.0.0.1")) }

    @Test fun limpia() { val l = j(p("VIBRATE")); assertEquals("No veo nada raro", veredicto(l)); l.tiene("No tiene internet", 0); l.tiene("No se ha tocado", 0) }
    @Test fun troyano() { val l = j(p("INTERNET", "READ_SMS", "SYSTEM_ALERT_WINDOW", g = setOf("BIND_ACCESSIBILITY_SERVICE"))); l.tiene("troyanos", 3); l.tiene("SMS", 2); assertTrue(veredicto(l).startsWith("Mejor no")); assertTrue(j(p("SYSTEM_ALERT_WINDOW")).none { it.nivel >= 2 }) }
    @Test fun segunDeDondeViene() { val q = p("INTERNET", "SYSTEM_ALERT_WINDOW", g = setOf("BIND_ACCESSIBILITY_SERVICE")); assertEquals(2, juzga(q, buena, nada, null, emptyList(), 36, listOf("x"), true, true).first().nivel); assertEquals(3, j(q).first().nivel); j(p("INTERNET", g = setOf("BIND_DEVICE_ADMIN"))).tiene("muy delicado", 2); assertTrue(revisa("com.android.vending")); assertFalse(revisa(null)) }
    @Test fun comparada() { val mia = Puesta("Banco", "com.banco", "4", 4, buena.huellas, setOf("android.permission.CAMERA")); j(p("CAMERA"), i = mia).tiene("Misma firma", 0); assertTrue(j(p("CAMERA"), i = mia).none { "cosas nuevas" in it.titulo }); j(p("CAMERA", "READ_SMS"), i = mia).tiene("cosas nuevas", 2); j(p(), f = otra, i = mia).tiene("otra persona", 3); j(p(cod = 3), i = mia).tiene("más vieja", 2); j(p(cod = 4), i = mia).tiene("misma versión", 1)
        j(p(), f = otra, g = listOf(mia)).tiene("Se llama igual", 2); assertTrue("del mismo autor no avisa", j(p(), g = listOf(mia)).none { "llama igual" in it.titulo }) }
    @Test fun otrosAvisos() { j(p(sdk = 22)).tiene("Se salta", 3); j(p(sdk = 26)).tiene("muy viejo", 2); j(p(), f = Firma(emptyList(), emptyList(), "No está firmado")).tiene("Firma rota", 3); val d = Dentro(setOf("x86"), 1, listOf("assets/a.apk"), mapOf("Facebook" to ""), setOf("api.telegram.org", "45.3.2.1"), 9); val l = j(p(), d = d); l.tiene("procesador", 1); l.tiene("otra app", 2); l.tiene("1 rastreador", 1); l.tiene("poco habituales", 2); l.tiene("sin nombre", 2); assertEquals("17", android(37)); assertEquals("12", android(31)); assertEquals("13", android(33)); assertEquals("9", android(28)) }
}
