// Comprueba la firma de un APK por su cuenta: quién lo firmó y si alguien lo tocó después. Esquemas v1, v2, v3 y v3.1.
package com.tiosistemas.revisaapk

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.MGF1ParameterSpec
import java.security.spec.PSSParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.jar.JarFile

/** [error]: por qué la firma no vale. [entera]: se ha comprobado que el contenido es el que se firmó. */
class Firma(val esquemas: List<String>, val certs: List<X509Certificate>, val error: String = "", val entera: Boolean = false) {
    val huellas = certs.map { hex(MessageDigest.getInstance("SHA-256").digest(it.encoded)) }.toSet()
    val vale get() = error.isEmpty() && certs.isNotEmpty()
    val dePruebas get() = certs.any { "CN=Android Debug" in it.subjectX500Principal.name }
    /** La clave de ejemplo de Android es pública: cualquiera puede firmar con ella. */
    val publica get() = certs.any { c -> c.subjectX500Principal.getName("RFC1779").let { "CN=Android," in it && "O=Android" in it } && "CN=Android Debug" !in c.subjectX500Principal.name }
}
fun hex(b: ByteArray) = buildString(b.size * 2) { for (x in b) { append("0123456789abcdef"[x.toInt() shr 4 and 15]); append("0123456789abcdef"[x.toInt() and 15]) } }
class Rota(m: String) : IOException(m)

private const val TROZO = 1 shl 20
private fun ByteBuffer.parte(): ByteBuffer { val n = int; if (n < 0 || n > remaining()) throw Rota("La firma está mal formada"); val b = slice().order(ByteOrder.LITTLE_ENDIAN); b.limit(n); position(position() + n); return b }
private fun ByteBuffer.bytes() = ByteArray(remaining()).also { duplicate().get(it) }
private inline fun ByteBuffer.cada(haz: (ByteBuffer) -> Unit) { while (hasRemaining()) haz(parte()) }

private class Zip(val r: RandomAccessFile) { val fin: Long; val central: Long; val bloque: Long; val pares = LinkedHashMap<Int, ByteBuffer>()
    init { val t = r.length(); val n = minOf(t, 65557L).toInt(); val b = ByteArray(n); r.seek(t - n); r.readFully(b); val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN); val i = (n - 22 downTo 0).firstOrNull { bb.getInt(it) == 0x06054b50 && (bb.getShort(it + 20).toInt() and 0xFFFF) == n - it - 22 } ?: throw Rota("No es un APK entero: le falta el final")
        fin = t - n + i; central = bb.getInt(i + 16).toLong() and 0xFFFFFFFFL; var ini = central
        if (central in 32..fin) { val c = ByteArray(24); r.seek(central - 24); r.readFully(c); val cb = ByteBuffer.wrap(c).order(ByteOrder.LITTLE_ENDIAN); if (String(c, 8, 16, Charsets.ISO_8859_1) == "APK Sig Block 42") { val tam = cb.getLong(0); ini = central - tam - 8; if (tam < 24 || tam > 64_000_000 || ini < 0) throw Rota("La firma está mal formada")
            val p = ByteArray((tam - 24).toInt()); r.seek(ini + 8); r.readFully(p); val pb = ByteBuffer.wrap(p).order(ByteOrder.LITTLE_ENDIAN); while (pb.remaining() >= 12) { val l = pb.long; if (l < 4 || l > pb.remaining()) throw Rota("La firma está mal formada"); val id = pb.int; val v = pb.slice().order(ByteOrder.LITTLE_ENDIAN); v.limit((l - 4).toInt()); pares[id] = v; pb.position(pb.position() + (l - 4).toInt()) } } }
        bloque = ini }
    /** El resumen de todo el archivo menos la propia firma, en trozos de 1 MB. */
    private val hechos = HashMap<String, ByteArray>()
    fun resumen(alg: String): ByteArray = hechos.getOrPut(alg) { val m = MessageDigest.getInstance(alg); val hojas = java.io.ByteArrayOutputStream(); var n = 0; val b = ByteArray(TROZO); val cab = ByteBuffer.allocate(5).order(ByteOrder.LITTLE_ENDIAN)
        fun hoja(l: Int) { cab.clear(); cab.put(0xa5.toByte()).putInt(l); m.update(cab.array()); m.update(b, 0, l); hojas.write(m.digest()); n++ }
        for ((a, z) in listOf(0L to bloque, central to fin)) { r.seek(a); var q = z - a; while (q > 0) { val l = minOf(q, TROZO.toLong()).toInt(); r.readFully(b, 0, l); hoja(l); q -= l } }
        val l = (r.length() - fin).toInt(); r.seek(fin); r.readFully(b, 0, l); ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).putInt(16, bloque.toInt()); hoja(l)
        cab.clear(); cab.put(0x5a.toByte()).putInt(n); m.update(cab.array()); m.digest(hojas.toByteArray()) }
}
private fun firmador(a: Int): Signature? = when (a) { 0x0101, 0x0102 -> { val h = if (a == 0x0101) "256" else "512"; (try { Signature.getInstance("SHA${h}withRSA/PSS") } catch (_: GeneralSecurityException) { Signature.getInstance("RSASSA-PSS") }).apply { setParameter(PSSParameterSpec("SHA-$h", "MGF1", MGF1ParameterSpec("SHA-$h"), h.toInt() / 8, 1)) } }
    0x0103, 0x0421 -> Signature.getInstance("SHA256withRSA"); 0x0104 -> Signature.getInstance("SHA512withRSA"); 0x0201, 0x0423 -> Signature.getInstance("SHA256withECDSA"); 0x0202 -> Signature.getInstance("SHA512withECDSA"); 0x0301, 0x0425 -> Signature.getInstance("SHA256withDSA"); else -> null }
private fun resumenDe(a: Int) = when (a) { 0x0101, 0x0103, 0x0201, 0x0301 -> "SHA-256"; 0x0102, 0x0104, 0x0202 -> "SHA-512"; else -> null }

/** Comprueba un bloque v2 o v3: la firma, que la clave sea la del certificado y que el contenido no haya cambiado. */
private fun bloque(z: Zip, v: ByteBuffer, v3: Boolean, certs: MutableList<X509Certificate>): Boolean { val cf = CertificateFactory.getInstance("X.509"); var entera = true; var firmantes = 0
    v.parte().cada { s -> firmantes++; val datos = s.parte(); if (v3) { s.int; s.int }; val firmas = s.parte(); val clave = s.parte().bytes(); val crudo = datos.bytes(); var alguna = false
        val algs = ArrayList<Int>(); firmas.cada { f -> val a = f.int; algs += a; val x = f.parte().bytes(); val g = firmador(a) ?: return@cada; val kf = KeyFactory.getInstance(when (a) { 0x0201, 0x0202, 0x0423 -> "EC"; 0x0301, 0x0425 -> "DSA"; else -> "RSA" }); g.initVerify(kf.generatePublic(X509EncodedKeySpec(clave))); g.update(crudo); if (!g.verify(x)) throw Rota("La firma es falsa: no corresponde a su clave"); alguna = true }
        if (!alguna) throw Rota("Usa un tipo de firma que no conozco")
        val res = datos.parte(); val cs = datos.parte(); var primero = true; cs.cada { c -> val x = cf.generateCertificate(ByteArrayInputStream(c.bytes())) as X509Certificate; if (primero) { if (!x.publicKey.encoded.contentEquals(clave)) throw Rota("La firma es falsa: el certificado no es el de su clave"); certs += x; primero = false } }; if (primero) throw Rota("La firma no trae certificado")
        var visto = false; res.cada { d -> val a = d.int; val esperado = d.parte().bytes(); val alg = resumenDe(a); if (a in algs && alg != null) { if (!z.resumen(alg).contentEquals(esperado)) throw Rota("El archivo se modificó después de firmarlo"); visto = true } }; if (!visto) entera = false }
    if (firmantes == 0) throw Rota("La firma está vacía"); return entera }

/** La firma antigua (v1), archivo por archivo. */
private fun vieja(f: File): Firma { JarFile(f, true).use { j -> val b = ByteArray(1 shl 16); var certs: List<X509Certificate>? = null; val nombres = HashSet<String>()
    for (e in j.entries()) { if (!nombres.add(e.name)) throw Rota("Trae dos veces «${e.name}», un truco para engañar a la firma"); if (e.isDirectory || e.name.startsWith("META-INF/")) continue; try { j.getInputStream(e).use { s -> while (s.read(b) >= 0) Unit } } catch (_: SecurityException) { throw Rota("«${e.name}» se modificó después de firmarlo") }
        val c = e.codeSigners?.map { it.signerCertPath.certificates[0] as X509Certificate } ?: throw Rota(if (certs == null) "No está firmado" else "«${e.name}» no está firmado"); if (certs == null) certs = c else if (certs.toSet() != c.toSet()) throw Rota("Hay archivos firmados por personas distintas") }
    for (e in j.entries()) if (e.name.startsWith("META-INF/") && e.name.endsWith(".SF")) { val t = j.getInputStream(e).use { String(it.readBytes().copyOf(4000), Charsets.UTF_8) }; if ("X-Android-APK-Signed" in t) throw Rota("Le quitaron la firma moderna: alguien lo ha manipulado") }
    return Firma(listOf("v1"), certs ?: throw Rota("No está firmado"), entera = true) } }

fun firma(f: File): Firma { val certs = ArrayList<X509Certificate>(); val esq = ArrayList<String>()
    return try { RandomAccessFile(f, "r").use { r -> val z = Zip(r); var entera = true; for ((id, n) in listOf(0x7109871a to "v2", 0xf05368c0.toInt() to "v3", 0x1b93ad61 to "v3.1")) z.pares[id]?.let { esq += n; entera = bloque(z, it.duplicate().order(ByteOrder.LITTLE_ENDIAN), n != "v2", certs) && entera }
        if (esq.isEmpty()) vieja(f) else Firma(esq, certs.distinct(), entera = entera) } }
    catch (e: Rota) { Firma(esq, certs.distinct(), e.message!!) } catch (_: GeneralSecurityException) { Firma(esq, certs.distinct(), "La firma está mal formada") } catch (_: RuntimeException) { Firma(esq, certs.distinct(), "La firma está mal formada") } catch (e: IOException) { Firma(esq, certs.distinct(), "No se pudo leer: ${e.message}") } }
fun huella(f: File): String { val m = MessageDigest.getInstance("SHA-256"); val b = ByteArray(1 shl 18); f.inputStream().use { while (true) { val n = it.read(b); if (n < 0) break; m.update(b, 0, n) } }; return hex(m.digest()) }
/** El nombre que puso quien firmó. Lo escribe él mismo: no demuestra nada. */
fun quien(c: X509Certificate): String { val d = c.subjectX500Principal.getName("RFC2253"); fun p(k: String) = Regex("(?:^|,)$k=((?:\\\\.|[^,])*)").find(d)?.groupValues?.get(1)?.replace(Regex("\\\\(.)"), "$1")?.takeIf { it.isNotBlank() }
    return listOfNotNull(p("CN"), p("O")).distinct().joinToString(" · ").ifEmpty { d.take(80).ifEmpty { "sin nombre" } } }
