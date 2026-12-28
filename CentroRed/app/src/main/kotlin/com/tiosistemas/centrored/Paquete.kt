// Leer y armar paquetes IP / TCP / UDP / ICMP, y sacar nombres de DNS, TLS y HTTP.
// Sin dependencias de Android (se prueba en app/src/test)
package com.tiosistemas.centrored

const val TCP = 6
const val UDP = 17
const val F_FIN = 1
const val F_SYN = 2
const val F_RST = 4
const val F_PSH = 8
const val F_ACK = 16

fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xFF
fun u16(b: ByteArray, i: Int) = (u8(b, i) shl 8) or u8(b, i + 1)
fun u32(b: ByteArray, i: Int) = (u16(b, i) shl 16) or u16(b, i + 2)
fun p16(b: ByteArray, i: Int, v: Int) { b[i] = (v shr 8).toByte(); b[i + 1] = v.toByte() }
fun p32(b: ByteArray, i: Int, v: Int) { p16(b, i, v ushr 16); p16(b, i + 2, v) }

/** Cabeceras ya leídas de un paquete IP. `datos` y `fin` marcan la carga útil dentro de `b`. */
class Paquete(val b: ByteArray, val ver: Int, val proto: Int, val src: ByteArray, val dst: ByteArray, val l4: Int, val fin: Int) {
    var sp = 0; var dp = 0; var seq = 0; var ack = 0; var flags = 0; var vent = 0; var datos = l4
    val largo get() = fin - datos

    /** Opciones del SYN: MSS y escala de ventana (-1 si no la pide). */
    fun opciones(): Pair<Int, Int> {
        var mss = 536; var esc = -1; var i = l4 + 20
        while (i < datos) {
            val k = u8(b, i)
            if (k == 0) break
            if (k == 1) { i++; continue }
            if (i + 1 >= datos) break
            val n = u8(b, i + 1)
            if (n < 2 || i + n > datos) break
            if (k == 2 && n == 4) mss = u16(b, i + 2)
            if (k == 3 && n == 3) esc = u8(b, i + 2).coerceAtMost(14)
            i += n
        }
        return mss to esc
    }
}

/** null si está roto, es un fragmento o no es TCP, UDP ni ping. */
fun leerPaquete(b: ByteArray, n: Int): Paquete? {
    if (n < 20) return null
    val ver = u8(b, 0) shr 4
    var proto: Int; var l4: Int; val fin: Int; val src: ByteArray; val dst: ByteArray
    if (ver == 4) {
        l4 = (u8(b, 0) and 15) * 4
        fin = u16(b, 2)
        if (l4 < 20 || fin > n || u16(b, 6) and 0x3FFF != 0) return null   // fragmentos: no
        proto = u8(b, 9)
        src = b.copyOfRange(12, 16); dst = b.copyOfRange(16, 20)
    } else if (ver == 6 && n >= 40) {
        fin = 40 + u16(b, 4)
        if (fin > n) return null
        proto = u8(b, 6); l4 = 40
        src = b.copyOfRange(8, 24); dst = b.copyOfRange(24, 40)
        while (proto == 0 || proto == 43 || proto == 60) {   // cabeceras de extensión
            if (l4 + 8 > fin) return null
            proto = u8(b, l4); l4 += 8 + u8(b, l4 + 1) * 8
        }
    } else return null
    val p = Paquete(b, ver, proto, src, dst, l4, fin)
    when (proto) {
        TCP -> {
            if (l4 + 20 > fin) return null
            p.sp = u16(b, l4); p.dp = u16(b, l4 + 2); p.seq = u32(b, l4 + 4); p.ack = u32(b, l4 + 8)
            p.datos = l4 + (u8(b, l4 + 12) shr 4) * 4
            p.flags = u8(b, l4 + 13); p.vent = u16(b, l4 + 14)
            if (p.datos < l4 + 20 || p.datos > fin) return null
        }
        UDP -> {
            if (l4 + 8 > fin) return null
            p.sp = u16(b, l4); p.dp = u16(b, l4 + 2); p.datos = l4 + 8
        }
        1, 58 -> if (l4 + 8 > fin) return null
        else -> return null
    }
    return p
}

private fun suma(b: ByteArray, de: Int, n: Int, ini: Long): Long {
    var s = ini; var i = de; val f = de + n
    while (i + 1 < f) { s += u16(b, i); i += 2 }
    if (i < f) s += u8(b, i) shl 8
    return s
}
private fun cierra(s0: Long): Int { var s = s0; while (s shr 16 != 0L) s = (s and 0xFFFF) + (s shr 16); return s.toInt().inv() and 0xFFFF }

/** Suma de verificación de TCP/UDP/ICMPv6 (con la seudocabecera). Da 0 si el paquete está bien. */
fun sumaL4(ver: Int, proto: Int, src: ByteArray, dst: ByteArray, b: ByteArray, l4: Int, n: Int): Int {
    var s = 0L
    if (proto != 1) { s = suma(src, 0, src.size, s); s = suma(dst, 0, dst.size, s); s += proto + n }
    return cierra(suma(b, l4, n, s))
}

private var cuenta = 1

private fun sobre(ver: Int, proto: Int, src: ByteArray, dst: ByteArray, n: Int): ByteArray {
    val h = if (ver == 4) 20 else 40
    val b = ByteArray(h + n)
    if (ver == 4) {
        b[0] = 0x45; p16(b, 2, b.size); p16(b, 4, cuenta++); b[6] = 0x40; b[8] = 64; b[9] = proto.toByte()
        src.copyInto(b, 12); dst.copyInto(b, 16)
        p16(b, 10, cierra(suma(b, 0, 20, 0)))
    } else {
        b[0] = 0x60; p16(b, 4, n); b[6] = proto.toByte(); b[7] = 64
        src.copyInto(b, 8); dst.copyInto(b, 24)
    }
    return b
}

fun armarTcp(
    ver: Int, src: ByteArray, dst: ByteArray, sp: Int, dp: Int, seq: Int, ack: Int, flags: Int, vent: Int,
    opc: ByteArray = NADA, d: ByteArray = NADA, de: Int = 0, n: Int = d.size,
): ByteArray {
    val cab = 20 + opc.size
    val b = sobre(ver, TCP, src, dst, cab + n)
    val o = b.size - cab - n
    p16(b, o, sp); p16(b, o + 2, dp); p32(b, o + 4, seq); p32(b, o + 8, ack)
    b[o + 12] = (cab / 4 shl 4).toByte(); b[o + 13] = flags.toByte(); p16(b, o + 14, vent)
    opc.copyInto(b, o + 20); d.copyInto(b, o + cab, de, de + n)
    p16(b, o + 16, sumaL4(ver, TCP, src, dst, b, o, cab + n))
    return b
}

fun armarUdp(ver: Int, src: ByteArray, dst: ByteArray, sp: Int, dp: Int, d: ByteArray, n: Int): ByteArray {
    val b = sobre(ver, UDP, src, dst, 8 + n)
    val o = b.size - 8 - n
    p16(b, o, sp); p16(b, o + 2, dp); p16(b, o + 4, 8 + n)
    d.copyInto(b, o + 8, 0, n)
    val s = sumaL4(ver, UDP, src, dst, b, o, 8 + n)
    p16(b, o + 6, if (s == 0) 0xFFFF else s)
    return b
}

fun esPing(p: Paquete) = p.proto == 1 && u8(p.b, p.l4) == 8 || p.proto == 58 && u8(p.b, p.l4) == 128

/** Respuesta a un ping: el mismo contenido de vuelta. */
fun armarPong(p: Paquete): ByteArray {
    val n = p.fin - p.l4
    val b = sobre(p.ver, p.proto, p.dst, p.src, n)
    val o = b.size - n
    p.b.copyInto(b, o, p.l4, p.fin)
    b[o] = if (p.ver == 4) 0 else 129.toByte()
    p16(b, o + 2, 0); p16(b, o + 2, sumaL4(p.ver, p.proto, p.dst, p.src, b, o, n))
    return b
}

val NADA = ByteArray(0)

// ---------------------------------------------------------------------
//  DNS (también mDNS)
// ---------------------------------------------------------------------
class RegistroDns(val nombre: String, val tipo: Int, val b: ByteArray, val de: Int, val n: Int) {
    /** Nombre al que apunta un PTR, CNAME o SRV. */
    fun destino() = nombreDns(b, if (tipo == 33) de + 6 else de).first
    fun ip(): ByteArray = b.copyOfRange(de, de + n)
    fun textos(): List<String> {
        val l = ArrayList<String>(); var i = de
        while (i < de + n) { val k = u8(b, i); if (i + 1 + k > de + n) break; l.add(String(b, i + 1, k)); i += 1 + k }
        return l
    }
}

private fun nombreDns(b: ByteArray, ini: Int): Pair<String, Int> {
    val s = StringBuilder(); var i = ini; var sigue = -1; var saltos = 0
    while (i < b.size) {
        val k = u8(b, i)
        if (k == 0) { i++; break }
        if (k >= 0xC0) {
            if (i + 1 >= b.size || ++saltos > 20) break
            if (sigue < 0) sigue = i + 2
            i = u16(b, i) and 0x3FFF
            continue
        }
        if (i + 1 + k > b.size) return s.toString() to b.size
        if (s.isNotEmpty()) s.append('.')
        s.append(String(b, i + 1, k)); i += 1 + k
        if (s.length > 1024) break
    }
    return s.toString() to if (sigue >= 0) sigue else i
}

/** Pregunta y registros de una respuesta DNS; null si no es una respuesta. */
fun leerDns(b: ByteArray): Pair<String, List<RegistroDns>>? {
    if (b.size < 12 || u8(b, 2) and 0x80 == 0) return null
    var i = 12; var pregunta = ""
    repeat(u16(b, 4)) { val (q, s) = nombreDns(b, i); if (pregunta.isEmpty()) pregunta = q; i = s + 4 }
    val l = ArrayList<RegistroDns>()
    repeat(minOf(u16(b, 6) + u16(b, 8) + u16(b, 10), 200)) {
        val (q, s) = nombreDns(b, i)
        if (s + 10 > b.size) return pregunta to l
        val n = u16(b, s + 8)
        if (s + 10 + n > b.size) return pregunta to l
        l.add(RegistroDns(q, u16(b, s), b, s + 10, n))
        i = s + 10 + n
    }
    return pregunta to l
}

/** Nombre por el que pregunta una consulta DNS; vacío si no es una consulta. */
fun nombrePreguntado(b: ByteArray): String = if (b.size < 17 || u8(b, 2) and 0x80 != 0 || u16(b, 4) != 1) "" else nombreDns(b, 12).first

/** Contesta a una consulta «ese nombre no existe». */
fun negarDns(q: ByteArray): ByteArray {
    val r = q.copyOf(minOf(nombreDns(q, 12).second + 4, q.size))
    r[2] = (u8(q, 2) and 0x01 or 0x80).toByte(); r[3] = 0x83.toByte()
    for (i in 6..11) r[i] = 0
    return r
}

fun preguntaDns(nombres: List<String>, tipo: Int = 12, unicast: Boolean = false): ByteArray {
    val o = java.io.ByteArrayOutputStream()
    o.write(byteArrayOf(0, 0, 0, 0, 0, nombres.size.toByte(), 0, 0, 0, 0, 0, 0))
    for (n in nombres) {
        n.split('.').forEach { val t = it.toByteArray(); o.write(t.size); o.write(t) }
        o.write(byteArrayOf(0, 0, tipo.toByte(), if (unicast) 0x80.toByte() else 0, 1))
    }
    return o.toByteArray()
}

// ---------------------------------------------------------------------
//  A qué sitio se conecta: nombre dentro del saludo TLS o de la cabecera HTTP
// ---------------------------------------------------------------------
/** null = faltan datos; "" = no se sabe. */
fun nombreDeSitio(b: ByteArray, n: Int): String? {
    if (n == 0) return null
    if (u8(b, 0) != 22) {
        val t = String(b, 0, n, Charsets.ISO_8859_1)
        if (!Regex("^(GET|POST|HEAD|PUT|OPTIONS|CONNECT) ").containsMatchIn(t)) return ""
        return Regex("(?i)\r\nHost: *([^\r\n:]+)").find(t)?.groupValues?.get(1) ?: if ("\r\n\r\n" in t) "" else null
    }
    // Registro TLS (5) + tipo y largo (4) + versión y azar (34) + sesión + cifrados + compresión + extensiones
    if (n < 6) return null
    if (u8(b, 5) != 1) return ""
    var i = 43
    if (i >= n) return null
    i += 1 + u8(b, i); if (i + 2 > n) return null
    i += 2 + u16(b, i); if (i + 1 > n) return null
    i += 1 + u8(b, i); if (i + 2 > n) return null
    val fin = i + 2 + u16(b, i); i += 2
    while (i + 4 <= fin) {
        if (i + 4 > n) return null
        val tipo = u16(b, i); val k = u16(b, i + 2)
        if (tipo == 0) {
            if (i + 4 + k > n) return null
            val m = if (k >= 5) u16(b, i + 7) else 0
            return if (m > 0 && 5 + m <= k) String(b, i + 9, m) else ""
        }
        i += 4 + k
    }
    return ""
}
