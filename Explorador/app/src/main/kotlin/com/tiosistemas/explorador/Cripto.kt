// Cifrado compatible con el Esteganógrafo de Windows (cripto.h): .tio, .tiokey, .pem y .sig
//   · AES-256-GCM con contraseña (PBKDF2-SHA256, 310 000 vueltas)
//   · RSA-OAEP + AES-256-GCM con la llave pública de alguien
//   · Firmas RSA-PSS SHA-256
package com.tiosistemas.explorador

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.RSAPrivateCrtKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.MGF1ParameterSpec
import java.security.spec.PSSParameterSpec
import java.security.spec.RSAPrivateCrtKeySpec
import java.security.spec.X509EncodedKeySpec
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.zip.CRC32
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.PSource
import javax.crypto.spec.SecretKeySpec

private const val VUELTAS = 310_000
private val MARCA = "TIOCRYP1".toByteArray()
private const val BLOQUE = 1 shl 20
private val azar = SecureRandom()

/** Error que se puede enseñar tal cual. */
class Fallo(t: String) : IOException(t)

fun azarosos(n: Int) = ByteArray(n).also { azar.nextBytes(it) }
fun sha256(b: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(b)
fun hexa(b: ByteArray, grupos: Boolean = false) = b.toList().chunked(2).joinToString(if (grupos) ":" else "") { p -> p.joinToString("") { fmt("%02X", it) } }

/** Cómo se protege: nada, contraseña o la llave pública de alguien. */
sealed class Prot {
    object Nada : Prot()
    class Clave(val pw: String) : Prot()
    class Para(val llave: Llave) : Prot()
    /** De aquí salen la marca y las posiciones en la esteganografía. */
    val secreto get() = when (this) { is Nada -> ""; is Clave -> pw; is Para -> hexa(llave.huella) }
}

private fun pbkdf(pw: String, sal: ByteArray, n: Int): ByteArray {
    if (pw.isEmpty()) throw Fallo("Escribe la contraseña")
    if (n !in 1000..50_000_000) throw Fallo("Archivo dañado")
    val e = PBEKeySpec(pw.toCharArray(), sal, n, 256)
    try { return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(e).encoded } finally { e.clearPassword() }
}

private fun gcm(modo: Int, k: SecretKeySpec, nonce: ByteArray, aad: ByteArray): Cipher =
    Cipher.getInstance("AES/GCM/NoPadding").apply { init(modo, k, GCMParameterSpec(128, nonce)); updateAAD(aad) }
private fun aes(k: ByteArray) = SecretKeySpec(k, "AES").also { k.fill(0) }

private fun oaep(modo: Int, k: java.security.Key) = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding").apply {
    init(modo, k, OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT))
}
private fun pss(): Signature = (try { Signature.getInstance("SHA256withRSA/PSS") } catch (_: GeneralSecurityException) { Signature.getInstance("RSASSA-PSS") })
    .apply { setParameter(PSSParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, 32, 1)) }

// --------------------------------------------------------------------- llaves
class Llave(val nombre: String, val publica: ByteArray, val sellada: ByteArray?, val archivo: File? = null) {
    val mia get() = sellada != null
    val huella = sha256(publica)
    val rsa: PublicKey = try { KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(publica)) } catch (_: GeneralSecurityException) { throw Fallo("No es una llave RSA válida") }
    val bits get() = (rsa as RSAPublicKey).modulus.bitLength()
    val corta get() = hexa(huella.copyOf(10), true)
    val conClave get() = sellada?.firstOrNull() == 1.toByte()

    fun privada(pw: String): PrivateKey {
        val s = sellada ?: throw Fallo("De «$nombre» solo tienes la llave pública")
        if (conClave && pw.isEmpty()) throw Fallo("Escribe la contraseña de tu llave «$nombre»")
        val b = try { abrirSello(s, pw, emptyList()).first } catch (_: Fallo) { throw Fallo("Contraseña de la llave «$nombre» incorrecta") }
        try { return deBlob(b) } finally { b.fill(0) }
    }

    fun texto(conPrivada: Boolean): String = "Nombre: $nombre\r\nCreada: ${ahora()}\r\nPrograma: Explorador - $CREDITO\r\n\r\n" + pem(publica, "PUBLIC KEY") +
        if (conPrivada && sellada != null) "\r\n" + pem(sellada, "TIO PRIVATE KEY") else ""

    companion object {
        fun crear(nombre: String, bits: Int, pw: String): Llave {
            val p = KeyPairGenerator.getInstance("RSA").apply { initialize(bits) }.generateKeyPair()
            val b = aBlob(p.private as RSAPrivateCrtKey)
            try { return Llave(nombre, p.public.encoded, sellar(b, if (pw.isEmpty()) Prot.Nada else Prot.Clave(pw))) } finally { b.fill(0) }
        }
        fun deTexto(t: String, porDefecto: String = "contacto", f: File? = null): Llave {
            val pub = dePem(t, "PUBLIC KEY") ?: throw Fallo("No hay ningún bloque «BEGIN PUBLIC KEY»")
            return Llave(valor(t, "Nombre:").ifEmpty { porDefecto }, pub, dePem(t, "TIO PRIVATE KEY"), f)
        }
    }
}

// BCRYPT_RSAFULLPRIVATE_BLOB: así guarda Windows la privada, y así se puede llevar de un lado a otro
private fun aBlob(k: RSAPrivateCrtKey): ByteArray {
    fun n(b: BigInteger, tam: Int): ByteArray { val x = b.toByteArray(); return if (x.size >= tam) x.copyOfRange(x.size - tam, x.size) else ByteArray(tam - x.size) + x }
    val cn = (k.modulus.bitLength() + 7) / 8; val ce = (k.publicExponent.bitLength() + 7) / 8
    val cp = (k.primeP.bitLength() + 7) / 8; val cq = (k.primeQ.bitLength() + 7) / 8
    return ByteBuffer.allocate(24 + ce + 2 * cn + 3 * cp + 2 * cq).order(ByteOrder.LITTLE_ENDIAN)
        .putInt(0x33415352).putInt(k.modulus.bitLength()).putInt(ce).putInt(cn).putInt(cp).putInt(cq)
        .put(n(k.publicExponent, ce)).put(n(k.modulus, cn)).put(n(k.primeP, cp)).put(n(k.primeQ, cq))
        .put(n(k.primeExponentP, cp)).put(n(k.primeExponentQ, cq)).put(n(k.crtCoefficient, cp)).put(n(k.privateExponent, cn)).array()
}
private fun deBlob(b: ByteArray): PrivateKey = try {
    val x = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
    if (x.int != 0x33415352) throw Fallo("Llave dañada")
    x.int
    val ce = x.int; val cn = x.int; val cp = x.int; val cq = x.int
    if (listOf(ce, cn, cp, cq).any { it !in 1..2048 }) throw Fallo("Llave dañada")
    fun n(t: Int) = BigInteger(1, ByteArray(t).also { x.get(it) })
    val e = n(ce); val m = n(cn); val p = n(cp); val q = n(cq); val dp = n(cp); val dq = n(cq); val qi = n(cp); val d = n(cn)
    KeyFactory.getInstance("RSA").generatePrivate(RSAPrivateCrtKeySpec(m, e, d, p, q, dp, dq, qi))
} catch (_: java.nio.BufferUnderflowException) { throw Fallo("Llave dañada") }

fun pem(b: ByteArray, t: String) = "-----BEGIN $t-----\r\n" + Base64.getMimeEncoder(64, "\r\n".toByteArray()).encodeToString(b) + "\r\n-----END $t-----\r\n"
fun dePem(t: String, tag: String): ByteArray? {
    val a = t.indexOf("-----BEGIN $tag-----"); if (a < 0) return null
    val i = a + "-----BEGIN $tag-----".length; val f = t.indexOf("-----END $tag-----", i); if (f < 0) return null
    return try { Base64.getMimeDecoder().decode(t.substring(i, f)) } catch (_: IllegalArgumentException) { null }
}
private fun valor(t: String, k: String) = t.lineSequence().firstOrNull { it.startsWith(k) }?.substring(k.length)?.trim().orEmpty()
private fun ahora(): String = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss"))
fun nombreLimpio(n: String) = n.map { if (it in "\\/:*?\"<>|" || it < ' ') '_' else it }.joinToString("").trim().take(120).let { if (it.isEmpty() || it == "." || it == "..") "archivo" else it }

class Llavero(private val dir: File) {
    fun lista(): List<Llave> = dir.listFiles().orEmpty().mapNotNull { f -> try { Llave.deTexto(f.readText(), f.nameWithoutExtension, f) } catch (_: IOException) { null } }
        .sortedWith(compareBy<Llave> { !it.mia }.thenBy { it.nombre.lowercase() })
    fun guardar(k: Llave) {
        val ya = lista().firstOrNull { it.huella.contentEquals(k.huella) }
        if (ya != null && (ya.mia || !k.mia)) throw Fallo("Esa llave ya está guardada como «${ya.nombre}»")
        dir.mkdirs()
        libre(dir, nombreLimpio(k.nombre).take(60) + if (k.mia) ".tiokey" else ".pem").writeText(k.texto(true))
        ya?.archivo?.delete()
    }
}

// --------------------------------------------------------------------- sellar un bloque en memoria
//   [0][datos]   [1][sal 16][vueltas 4][nonce 12][tag 16][cifrado]   [2][huella 8][len 2][envuelta][nonce 12][tag 16][cifrado]
fun sellar(d: ByteArray, p: Prot): ByteArray {
    if (p is Prot.Nada) return byteArrayOf(0) + d
    val (cab, k) = cabecera(p, byteArrayOf())
    val nonce = azarosos(12)
    val c = gcm(Cipher.ENCRYPT_MODE, k, nonce, cab).doFinal(d)
    val o = ByteArray(cab.size + 12 + c.size)
    cab.copyInto(o); nonce.copyInto(o, cab.size)
    c.copyInto(o, cab.size + 12, d.size, c.size); c.copyInto(o, cab.size + 28, 0, d.size)
    return o
}

private fun cabecera(p: Prot, antes: ByteArray): Pair<ByteArray, SecretKeySpec> {
    val o = ByteArrayOutputStream(); val s = DataOutputStream(o); s.write(antes)
    val k: ByteArray
    if (p is Prot.Clave) {
        val sal = azarosos(16); k = pbkdf(p.pw, sal, VUELTAS)
        s.writeByte(1); s.write(sal); s.writeInt(VUELTAS)
    } else {
        k = azarosos(32); val l = (p as Prot.Para).llave
        val w = oaep(Cipher.ENCRYPT_MODE, l.rsa).doFinal(k)
        s.writeByte(2); s.write(l.huella, 0, 8); s.writeShort(w.size); s.write(w)
    }
    return o.toByteArray() to aes(k)
}

private fun desenvolver(huella: ByteArray, w: ByteArray, pw: String, llaves: List<Llave>): Pair<SecretKeySpec, String> {
    val l = llaves.firstOrNull { it.mia && it.huella.copyOf(8).contentEquals(huella) } ?: throw Fallo("Está cifrado para la llave ${hexa(huella, true)} y esa llave privada no la tienes")
    val pr = l.privada(pw)
    val k = try { oaep(Cipher.DECRYPT_MODE, pr).doFinal(w) } catch (_: GeneralSecurityException) { throw Fallo("Tu llave privada no abre estos datos") }
    if (k.size != 32) throw Fallo("Tu llave privada no abre estos datos")
    return aes(k) to "RSA-${l.bits} (llave «${l.nombre}») + AES-256-GCM"
}

fun abrirSello(b: ByteArray, pw: String, llaves: List<Llave>): Pair<ByteArray, String> {
    try {
        val x = ByteBuffer.wrap(b)
        fun n(t: Int) = ByteArray(t).also { x.get(it) }
        val (k, como) = when (x.get().toInt()) {
            0 -> return b.copyOfRange(1, b.size) to "sin cifrar"
            1 -> { val sal = n(16); aes(pbkdf(pw, sal, x.int)) to "AES-256-GCM con contraseña" }
            2 -> { val h = n(8); desenvolver(h, n(x.short.toInt() and 0xFFFF), pw, llaves) }
            else -> throw Fallo("Formato desconocido")
        }
        val aad = b.copyOf(x.position())
        val nonce = n(12); val tag = n(16)
        val c = ByteArray(x.remaining() + 16); val m = x.remaining()
        x.get(c, 0, m); tag.copyInto(c, m)
        return gcm(Cipher.DECRYPT_MODE, k, nonce, aad).doFinal(c) to como
    } catch (_: java.nio.BufferUnderflowException) { throw Fallo("Datos dañados") }
    catch (_: GeneralSecurityException) { throw Fallo("Contraseña incorrecta (o los datos fueron modificados)") }
}

// --------------------------------------------------------------------- archivos .tio (por bloques, cualquier tamaño)
fun esTio(f: File) = try { f.inputStream().use { s -> val b = ByteArray(8); DataInputStream(s).readFully(b); b.contentEquals(MARCA) } } catch (_: IOException) { false }
/** true si pide contraseña; false si va con llave. */
fun tioConClave(f: File) = f.inputStream().use { it.skip(8); it.read() == 1 }

private class Bloques(cab: ByteArray, private val k: SecretKeySpec, private val base: ByteArray) {
    private val hh = sha256(cab)
    fun cifra(modo: Int, i: Long, ultimo: Boolean): Cipher {
        val n = base.copyOf(); for (j in 0..7) n[4 + j] = (n[4 + j].toInt() xor (i ushr (56 - 8 * j)).toInt()).toByte()
        return gcm(modo, k, n, ByteBuffer.allocate(41).put(hh).putLong(i).put(if (ultimo) 1 else 0).array())
    }
}

fun cifrarArchivo(f: File, salida: File, p: Prot, t: Tarea, nombre: String = f.name) {
    val (c0, k) = cabecera(p, MARCA)
    val base = azarosos(12)
    val cab = ByteBuffer.allocate(c0.size + 16).put(c0).putInt(BLOQUE).put(base).array()
    val q = Bloques(cab, k, base)
    val total = f.length()
    seguro(salida) { tmp ->
        DataOutputStream(tmp.outputStream().buffered(1 shl 16)).use { s ->
            s.write(cab)
            fun bloque(i: Long, b: ByteArray, n: Int, ultimo: Boolean) { s.writeInt(n or if (ultimo) Int.MIN_VALUE else 0); s.write(q.cifra(Cipher.ENCRYPT_MODE, i, ultimo).doFinal(b, 0, n)) }
            val nb = nombre.toByteArray()
            val m = ByteBuffer.allocate(18 + nb.size).putShort(nb.size.toShort()).put(nb).putLong(total).putLong(f.lastModified() * 10_000 + 116_444_736_000_000_000L).array()
            bloque(0, m, m.size, false)
            f.inputStream().use { e ->
                val b = ByteArray(BLOQUE); var hecho = 0L; var i = 1L
                while (true) {
                    var n = 0
                    while (n < BLOQUE) { val r = e.read(b, n, BLOQUE - n); if (r < 0) break; n += r }
                    hecho += n
                    if (hecho > total || (n < BLOQUE && hecho < total)) throw Fallo("${f.name} cambió mientras se cifraba")
                    val ultimo = hecho >= total
                    bloque(i++, b, n, ultimo); t.paso(hecho, total, f.name)
                    if (ultimo) break
                }
                b.fill(0)
            }
        }
    }
}

/** Devuelve el archivo descifrado, con su nombre original. No deja nada a medias. */
fun descifrarArchivo(f: File, destino: File, pw: String, llaves: List<Llave>, t: Tarea): File {
    try {
        DataInputStream(f.inputStream().buffered(1 shl 16)).use { e ->
            val cab = ByteArrayOutputStream(); val c = DataOutputStream(cab)
            fun n(t: Int) = ByteArray(t).also { e.readFully(it); c.write(it) }
            if (!n(8).contentEquals(MARCA)) throw Fallo("No es un archivo .tio")
            val k = when (n(1)[0].toInt()) {
                1 -> { val sal = n(16); aes(pbkdf(pw, sal, ByteBuffer.wrap(n(4)).int)) }
                2 -> { val h = n(8); val l = ByteBuffer.wrap(n(2)).short.toInt() and 0xFFFF; if (l > 2048) throw Fallo("Archivo dañado"); desenvolver(h, n(l), pw, llaves).first }
                else -> throw Fallo("Archivo dañado")
            }
            val tam = ByteBuffer.wrap(n(4)).int
            if (tam !in 1..(64 shl 20)) throw Fallo("Archivo dañado")
            val q = Bloques(cab.toByteArray() + ByteArray(12).also { e.readFully(it); cab.write(it) }, k, cab.toByteArray().let { it.copyOfRange(it.size - 12, it.size) })
            var ultimo = false
            fun bloque(i: Long, tope: Int): ByteArray {
                val l = e.readInt(); ultimo = l < 0
                val m = l and Int.MAX_VALUE
                if (m > tope) throw Fallo("Archivo dañado")
                val b = ByteArray(m + 16); e.readFully(b)
                try { return q.cifra(Cipher.DECRYPT_MODE, i, ultimo).doFinal(b) }
                catch (_: GeneralSecurityException) { throw Fallo(if (i == 0L) "Contraseña incorrecta" else "El archivo fue modificado o está dañado (bloque $i)") }
            }
            val m = ByteBuffer.wrap(bloque(0, 1 shl 16))
            val nb = ByteArray(m.short.toInt() and 0xFFFF).also { m.get(it) }
            val total = m.long; val fecha = m.long
            if (ultimo || total < 0) throw Fallo("Archivo dañado")
            if (total > destino.usableSpace) throw Fallo("No hay espacio: hacen falta ${bytes(total)}")
            val nombre = nombreLimpio(String(nb))
            var o = File(destino, nombre)
            if (o.exists()) { val x = o.extension; o = libre(destino, o.nameWithoutExtension + " (descifrado)" + if (x.isEmpty()) "" else ".$x") }
            seguro(o) { tmp ->
                var hecho = 0L; var i = 1L
                tmp.outputStream().use { s -> do { val b = bloque(i++, tam); s.write(b); hecho += b.size; b.fill(0); t.paso(hecho, total, nombre) } while (!ultimo) }
                if (hecho != total) throw Fallo("El tamaño no coincide: archivo dañado")
            }
            o.setLastModified((fecha - 116_444_736_000_000_000L) / 10_000)
            return o
        }
    } catch (_: EOFException) { throw Fallo("El archivo está cortado (incompleto)") }
    catch (_: java.nio.BufferUnderflowException) { throw Fallo("Archivo dañado") }
}

/** Escribe en un temporal al lado y solo al final le pone su nombre: nunca queda un archivo a medias. */
fun seguro(salida: File, f: (File) -> Unit) {
    val tmp = libre(salida.parentFile!!, salida.name + ".parcial")
    try { f(tmp); if (salida.exists() || !tmp.renameTo(salida)) throw Fallo("No se pudo guardar ${salida.name}") } finally { tmp.delete() }
}

// --------------------------------------------------------------------- firmas y huellas
fun firmar(f: File, k: Llave, pw: String, t: Tarea): File {
    val s = pss().apply { initSign(k.privada(pw)) }; val h = MessageDigest.getInstance("SHA-256")
    leer(f, t) { b, n -> s.update(b, 0, n); h.update(b, 0, n) }
    val o = libre(f.parentFile!!, f.name + ".sig")
    o.writeText("Archivo: ${f.name}\r\nFirmante: ${k.nombre}\r\nHuella: ${hexa(k.huella)}\r\nSHA-256: ${hexa(h.digest())}\r\nFecha: ${ahora()}\r\n\r\n" + pem(s.sign(), "TIO SIGNATURE") + "\r\n" + pem(k.publica, "PUBLIC KEY"))
    return o
}

fun verificar(f: File, sig: File, llaves: List<Llave>, t: Tarea): Pair<Boolean, String> {
    val x = sig.readText(); val b = dePem(x, "TIO SIGNATURE") ?: throw Fallo("No es un archivo de firma válido")
    val k = Llave.deTexto(x)
    val s = pss().apply { initVerify(k.rsa) }
    leer(f, t) { d, n -> s.update(d, 0, n) }
    val ok = try { s.verify(b) } catch (_: GeneralSecurityException) { false }
    val yo = llaves.firstOrNull { it.huella.contentEquals(k.huella) }
    return ok to when {
        !ok -> "✖ FIRMA INVÁLIDA\n\nEl archivo fue modificado después de firmarse, o la firma es de otro archivo."
        yo != null -> "✔ FIRMA VÁLIDA de «${yo.nombre}»\n\nEl archivo no fue modificado."
        else -> "⚠ La firma es correcta, pero no conoces esa llave (dice ser «${valor(x, "Firmante:")}»).\n\nComprueba esta huella con esa persona por otro medio:\n${k.corta}"
    }
}

fun huellas(f: File, t: Tarea): List<Pair<String, String>> {
    val l = listOf("MD5", "SHA-1", "SHA-256", "SHA-512").map { it to MessageDigest.getInstance(it) }; val c = CRC32()
    leer(f, t) { b, n -> l.parallelStream().forEach { it.second.update(b, 0, n) }; c.update(b, 0, n) }
    return listOf("CRC32" to fmt("%08x", c.value)) + l.map { (n, d) -> n to hexa(d.digest()).lowercase() }
}

private fun leer(f: File, t: Tarea, usa: (ByteArray, Int) -> Unit) {
    val total = f.length(); var h = 0L
    f.inputStream().use { s -> val b = ByteArray(BLOQUE); while (true) { val n = s.read(b); if (n < 0) break; usa(b, n); h += n; t.paso(h, total, f.name) } }
}
