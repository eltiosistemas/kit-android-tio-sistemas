// Utilidades sin dependencias de Android
package com.tiosistemas.centrored

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

// Misma paleta que ui_oscuro.h
const val K_BG = 0xFF0F1116.toInt()
const val K_INPUT = 0xFF1C2029.toInt()
const val K_BORDER = 0xFF303642.toInt()
const val K_TEXT = 0xFFE2E7EF.toInt()
const val K_TEXT2 = 0xFFAAB4C3.toInt()
const val K_DIM = 0xFF8D97A6.toInt()
const val K_ACCENT = 0xFFBE6EFF.toInt()
const val K_CYAN = 0xFF5AD7FF.toInt()
const val K_BLUE = 0xFF73A5FF.toInt()
const val K_GREEN = 0xFF50E68C.toInt()
const val K_YELLOW = 0xFFFFCD5A.toInt()
const val K_ORANGE = 0xFFFF9646.toInt()
const val K_RED = 0xFFFF5F5F.toInt()

const val CREDITO = "Created by @tio.sistemas (TikTok)"
const val HIST_N = 120

fun fmt(f: String, vararg a: Any?): String = String.format(Locale.US, f, *a)

fun bytes(b: Double): String {
    val u = arrayOf("B", "KB", "MB", "GB", "TB")
    var v = b; var i = 0
    while (v >= 1024 && i < u.size - 1) { v /= 1024; i++ }
    return if (i == 0) fmt("%.0f B", v) else fmt("%.1f %s", v, u[i])
}
fun bytes(b: Long) = bytes(b.toDouble())
fun velocidad(b: Double) = bytes(b) + "/s"

fun cuando(t: Long, fecha: Boolean = false): String = SimpleDateFormat(if (fecha) "dd/MM HH:mm:ss" else "HH:mm:ss", Locale.US).format(Date(t))
fun hace(t: Long, ya: Long = System.currentTimeMillis()): String {
    val s = (ya - t) / 1000
    return when {
        s < 5 -> "ahora"
        s < 60 -> "hace $s s"
        s < 3600 -> "hace ${s / 60} min"
        s < 86400 -> "hace ${s / 3600} h"
        else -> "hace ${s / 86400} d"
    }
}

/** Tope redondo para la escala de la gráfica. */
fun topeRedondo(v: Double): Double {
    if (v <= 1) return 1.0
    var unidad = 1.0
    while (v / unidad >= 1024) unidad *= 1024
    val m = v / unidad
    val p = 10.0.pow(floor(log10(m)))
    val r = m / p
    val n = (if (r <= 1) 1 else if (r <= 2) 2 else if (r <= 5) 5 else 10) * p
    return if (n >= 1024) unidad * 1024 else n * unidad
}

/** Buscador: deben estar TODAS las palabras; con - delante, excluye. */
class Filtro(texto: String) {
    private val palabras = texto.lowercase().split(' ', '\t').filter { it.isNotEmpty() && it != "-" }
    fun pasa(contenido: String): Boolean {
        val c = contenido.lowercase()
        return palabras.all { if (it.startsWith("-")) !c.contains(it.substring(1)) else c.contains(it) }
    }
}

class Fila(
    val titulo: String,
    val sub: String = "",
    val valor: String = "",
    val color: Int = K_TEXT,
    val barra: Double = -1.0,
    val pkg: String? = null,
    val colorTitulo: Int = K_TEXT,
    val detalle: String = "",
    val ip: String = "",
    val dato: Any? = null,
) {
    val buscable get() = "$titulo $sub $valor $detalle ${pkg ?: ""}"
    fun texto() = listOf(titulo, valor, detalle.ifEmpty { sub }).filter { it.isNotEmpty() }.joinToString("  |  ").replace("\n", "  ")
}

/** Puertos típicos de troyanos y control remoto (los mismos que en Windows). */
val PUERTOS_MALOS = setOf(4444, 1337, 31337, 6666, 6667, 6697, 5555, 12345, 54321, 2323, 9001, 9030, 4782, 7777, 1604, 3460)

fun servicio(p: Int, udp: Boolean = false): String = if (udp) when (p) {
    53 -> "DNS"; 67, 68 -> "DHCP"; 123 -> "Hora (NTP)"; 137, 138 -> "NetBIOS"; 161 -> "SNMP"; 443 -> "HTTPS rápido (QUIC)"
    500, 4500 -> "IPsec"; 1900 -> "SSDP/UPnP"; 3478 -> "Llamadas (STUN)"; 5353 -> "mDNS"
    else -> ""
} else when (p) {
    21 -> "FTP"; 22 -> "SSH"; 23 -> "Telnet"; 25 -> "SMTP"; 53 -> "DNS"; 80 -> "HTTP (sin cifrar)"; 139 -> "NetBIOS (compartir)"
    443 -> "HTTPS"; 445 -> "SMB (carpetas compartidas)"; 554 -> "Cámara (RTSP)"; 631 -> "Impresora (IPP)"; 853 -> "DNS cifrado"
    993 -> "Correo (IMAP)"; 1080 -> "Proxy SOCKS"; 1433 -> "SQL Server"; 1883 -> "MQTT (IoT)"; 3306 -> "MySQL"
    3389 -> "Escritorio remoto (RDP)"; 5000 -> "UPnP / AirPlay"; 5222, 5228 -> "Mensajes y avisos"; 5432 -> "PostgreSQL"; 5555 -> "ADB por red / troyano"
    5900 -> "VNC"; 6379 -> "Redis"; 7000 -> "AirPlay"; 8008, 8009 -> "Chromecast"; 8022 -> "SSH de Termux"; 8080 -> "HTTP alterno"
    8443 -> "HTTPS alterno"; 9050 -> "Tor"; 9100 -> "Impresora"; 27017 -> "MongoDB"; 32400 -> "Plex"; 62078 -> "iPhone / iPad"
    4444 -> "¡Metasploit / troyano!"; 1337, 31337 -> "¡puerta trasera típica!"; 6667 -> "IRC (bots)"
    else -> ""
}

fun ip4(n: Int) = "${n ushr 24}.${n ushr 16 and 255}.${n ushr 8 and 255}.${n and 255}"
fun nIp4(s: String): Int? {
    val p = s.split('.').map { it.toIntOrNull() ?: return null }
    return if (p.size == 4 && p.all { it in 0..255 }) (p[0] shl 24) or (p[1] shl 16) or (p[2] shl 8) or p[3] else null
}

fun esLan(a: ByteArray): Boolean {
    val x = u8(a, 0); val y = u8(a, 1)
    return if (a.size == 4) x == 10 || (x == 172 && y in 16..31) || (x == 192 && y == 168) || (x == 169 && y == 254)
    else (x == 0xFE && y and 0xC0 == 0x80) || x and 0xFE == 0xFC
}
fun esMulti(a: ByteArray): Boolean = if (a.size == 4) u8(a, 0) >= 224 || a.all { it.toInt() == -1 } else u8(a, 0) == 0xFF
