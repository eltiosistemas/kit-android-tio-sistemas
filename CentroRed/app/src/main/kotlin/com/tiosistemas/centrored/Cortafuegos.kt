// Reglas del firewall y del botón de pánico. Sin dependencias de Android (se prueba en app/src/test)
package com.tiosistemas.centrored

const val PERMITIR = 0
const val SOLO_WIFI = 1
const val BLOQUEAR = 2

class Cortafuegos {
    @Volatile var panico = false
    @Volatile var activo = true
    @Volatile var estricto = false             // lo que no está permitido, no pasa
    @Volatile var malos = false                // puertos típicos de troyanos
    @Volatile var enWifi = true
    @Volatile var cortadas = emptySet<Int>()
    @Volatile var soloWifi = emptySet<Int>()
    @Volatile var permitidas = emptySet<Int>()
    @Volatile var sitios = emptySet<String>()

    /** Por qué no pasa una conexión; null = pasa. Un uid de -1 es «no se sabe qué app es». */
    fun motivo(uid: Int, proto: Int, ip: String, rp: Int): String? = when {
        panico -> "pánico"
        !activo -> null
        ip in sitios -> "sitio bloqueado"
        malos && proto == TCP && rp in PUERTOS_MALOS -> "puerto peligroso"
        uid in cortadas -> "app bloqueada"
        uid in soloWifi && !enWifi -> "app solo con Wi-Fi"
        estricto && (proto == TCP || proto == UDP) && (uid < 0 || uid >= 10_000) && uid !in permitidas -> "app no permitida"
        else -> null
    }

    /** El sitio o cualquiera de los dominios de los que cuelga: anuncios.com también corta x.anuncios.com */
    fun sitio(nombre: String): String? {
        if (!activo || sitios.isEmpty()) return null
        var n = nombre.lowercase().trimEnd('.')
        while (n.isNotEmpty()) { if (n in sitios) return n; n = n.substringAfter('.', "") }
        return null
    }
}

/** Lo que escribe el usuario -> dominio o IP; null si no vale. */
fun limpiarSitio(t: String): String? {
    var s = t.trim().lowercase().substringAfter("://").substringBefore('/').substringBefore('?')
    if (s.count { it == ':' } > 1) {   // IPv6
        s = s.removePrefix("[").substringBefore(']')
        if (!s.all { it in "0123456789abcdef:." }) return null
        return try { java.net.InetAddress.getByName(s).hostAddress } catch (_: java.net.UnknownHostException) { null }
    }
    s = s.substringBefore(':').removePrefix("www.").trimEnd('.')
    if (s.all { it.isDigit() || it == '.' }) return nIp4(s)?.let(::ip4)
    return s.takeIf { Regex("([a-z0-9_]([a-z0-9_-]*[a-z0-9])?\\.)+[a-z][a-z0-9-]*[a-z0-9]").matches(it) }
}
