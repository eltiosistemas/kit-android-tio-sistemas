// Todo lo que un router cuenta de sí mismo en su anuncio: versión de WPA, cifrados, WPS, clientes, antenas… Sin Android.
package com.tiosistemas.doctorwifi

/** Un trozo del anuncio del router. En los de tipo 255, [ext] dice cuál es y no va dentro de [d]. */
class Trozo(val id: Int, val ext: Int, val d: ByteArray)

/** Lo que no todos anuncian; null o vacío es «no lo dice». */
class Extra(
    val wpa: String = "", val claves: List<String> = emptyList(), val cifrados: List<String> = emptyList(), val grupo: String = "", val rsn: Int = 0, val pmf: String? = null, val h2e: Boolean = false,
    val wps: String? = null, val wpsCerrado: Boolean = false, val wpsAbierto: Boolean = false, val wpsModos: List<String> = emptyList(), val aparato: String = "", val serie: String = "",
    val clientes: Int? = null, val carga: Int? = null, val pais: String = "", val antenas: Int = 0, val dtim: Int? = null, val basica: Float = 0f,
    val funciones: List<String> = emptyList(), val chips: List<String> = emptyList(), val trozos: List<Trozo> = emptyList(),
)

/** Lo que se lee del anuncio. Nivel: 0 abierta, 1 WEP, 2 WPA, 3 WPA2, 4 WPA2/3, 5 WPA3. */
class Anuncio(val seguridad: String, val nivel: Int, val estandar: Int, val router: String, val x: Extra = Extra()) {
    /** Puntos débiles, dichos para el dueño de la red. */
    val avisos: List<String> by lazy { buildList {
        if (nivel == 0) add("Sin clave: quien esté cerca puede ver lo que no vaya cifrado.")
        if (nivel == 1) add("WEP se rompe en minutos. Cambia a WPA2 o WPA3.")
        if (nivel == 2) add("WPA (versión 1) está retirado. Cambia a WPA2 o WPA3.")
        if (x.wpa == "WPA/WPA2") add("Todavía acepta WPA versión 1. Déjalo solo en WPA2 o WPA3.")
        if (nivel >= 2 && "TKIP" in x.cifrados) add("Acepta TKIP, un cifrado retirado. Usa solo AES.")
        if (x.wps != null && !x.wpsCerrado) add("WPS encendido: su PIN es un punto débil. Apágalo si no lo usas.")
        if (x.pmf == "no" && nivel >= 2) add("Sin PMF: alguien cerca podría desconectar tus aparatos.")
    } }

    companion object {
        private fun b(d: ByteArray, i: Int) = d[i].toInt() and 255
        private fun dos(d: ByteArray, i: Int) = b(d, i) or (b(d, i + 1) shl 8)
        private fun limpio(d: ByteArray, o: Int, n: Int) = String(CharArray(n) { b(d, o + it).toChar() }).filter { it.code in 32..126 }.trim()
        private fun cifra(k: Int) = when (k) { 1, 5 -> "WEP"; 2 -> "TKIP"; 4 -> "AES-CCMP"; 8 -> "AES-GCMP"; 9 -> "AES-GCMP-256"; 10 -> "AES-CCMP-256"; else -> "" }
        private val AKM = mapOf(1 to "802.1X", 2 to "PSK", 3 to "FT-802.1X", 4 to "FT-PSK", 5 to "802.1X-SHA256", 6 to "PSK-SHA256", 8 to "SAE", 9 to "FT-SAE", 11 to "Suite B", 12 to "Suite B-192", 13 to "FT-Suite B-192", 18 to "OWE", 24 to "SAE-EXT", 25 to "FT-SAE-EXT")
        private val CHIPS = mapOf(0x001018 to "Broadcom", 0x00904C to "Broadcom", 0x00037F to "Qualcomm Atheros", 0x8CFDF0 to "Qualcomm", 0x000CE7 to "MediaTek", 0x000C43 to "MediaTek/Ralink", 0x00E04C to "Realtek", 0x0017F2 to "Apple", 0x004096 to "Cisco", 0x000B86 to "Aruba", 0x00156D to "Ubiquiti", 0x000C42 to "MikroTik", 0x001A11 to "Google", 0xF4F5E8 to "Google", 0x005043 to "Marvell", 0x001392 to "Ruckus")
        private val NOMBRES = mapOf(0 to "Nombre", 1 to "Velocidades", 3 to "Canal", 5 to "TIM", 7 to "País", 11 to "Carga", 32 to "Potencia", 35 to "Informe de potencia", 42 to "ERP", 45 to "HT", 48 to "RSN", 50 to "Más velocidades", 54 to "802.11r", 59 to "Clases", 61 to "HT en uso", 67 to "Canales", 70 to "802.11k", 71 to "Varias redes", 74 to "Solape", 107 to "Interworking", 127 to "Capacidades", 191 to "VHT", 192 to "VHT en uso", 195 to "Potencia VHT", 201 to "Vecinos", 221 to "Fabricante", 244 to "RSNX")
        fun trozo(t: Trozo) = if (t.id == 255) when (t.ext) { 35 -> "HE"; 36 -> "HE en uso"; 38 -> "MU EDCA"; 39 -> "Reúso espacial"; 106 -> "EHT en uso"; 107 -> "Multienlace"; 108 -> "EHT"; else -> "Extensión ${t.ext}" } else NOMBRES[t.id] ?: "Tipo ${t.id}"

        fun lee(l: List<Trozo>, capacidades: String, sabido: Int = 0): Anuncio {
            var rsn = false; var v1 = false; var std = sabido; var ver = 0; var grupo = ""; var pmf: String? = null; var h2e = false
            val akm = sortedSetOf<Int>(); val cif = linkedSetOf<String>(); val fun_ = linkedSetOf<String>(); val chips = linkedSetOf<String>()
            var fab = ""; var mod = ""; var num = ""; var ap = ""; var serie = ""; var wps: String? = null; var cerrado = false; var abierto = false; var modos = emptyList<String>()
            var clientes: Int? = null; var carga: Int? = null; var pais = ""; var antenas = 0; var dtim: Int? = null; var basica = 0f
            fun mapaMcs(d: ByteArray, o: Int) { if (o + 2 <= d.size) { val m = dos(d, o); for (k in 0..7) if (m shr (2 * k) and 3 != 3) antenas = maxOf(antenas, k + 1) } }
            for (t in l) { val d = t.d; when (t.id) {
                1, 50 -> for (k in d) basica = maxOf(basica, (k.toInt() and 127).let { if (it >= 120) 0 else it } / 2f) // los valores altos no son velocidades
                5 -> if (d.size >= 2) dtim = b(d, 1)
                7 -> if (d.size >= 2) pais = limpio(d, 0, 2)
                11 -> if (d.size >= 3) { clientes = dos(d, 0); carga = (b(d, 2) * 100 + 127) / 255 }
                48 -> if (d.size >= 2) { // RSN: WPA2 y WPA3
                    rsn = true; ver = dos(d, 0); if (d.size >= 6) grupo = cifra(b(d, 5)); var o = 6
                    if (o + 2 <= d.size) { val n = dos(d, o); o += 2; var k = 0; while (k++ < n && o + 4 <= d.size) { cif += cifra(b(d, o + 3)); o += 4 } }
                    if (o + 2 <= d.size) { val n = dos(d, o); o += 2; var k = 0; while (k++ < n && o + 4 <= d.size) { if (b(d, o) == 0 && b(d, o + 1) == 0x0F && b(d, o + 2) == 0xAC) akm += b(d, o + 3); o += 4 } }
                    pmf = if (o + 2 <= d.size) dos(d, o).let { if (it and 64 != 0) "obligatorio" else if (it and 128 != 0) "opcional" else "no" } else "no"
                }
                244 -> h2e = d.isNotEmpty() && b(d, 0) and 32 != 0
                221 -> if (d.size >= 4) { val oui = b(d, 0) shl 16 or (b(d, 1) shl 8) or b(d, 2); CHIPS[oui]?.let { chips += it }
                    if (oui == 0x0050F2) when (b(d, 3)) {
                        1 -> { v1 = true; if (d.size >= 16) { cif += cifra(b(d, 15)); if (grupo.isEmpty()) grupo = cifra(b(d, 9)) } }
                        2 -> fun_ += "WMM (prioridad)"
                        4 -> { var o = 4; wps = "1.0" // WPS: el router dice su marca, modelo y cómo se puede entrar
                            while (o + 4 <= d.size) { val k = (b(d, o) shl 8) or b(d, o + 1); val n = (b(d, o + 2) shl 8) or b(d, o + 3); o += 4; if (o + n > d.size) break
                                when (k) {
                                    0x1021 -> fab = limpio(d, o, n); 0x1023 -> mod = limpio(d, o, n); 0x1024 -> num = limpio(d, o, n); 0x1011 -> ap = limpio(d, o, n); 0x1042 -> serie = limpio(d, o, n)
                                    0x1057 -> cerrado = n > 0 && b(d, o) == 1; 0x1041 -> abierto = n > 0 && b(d, o) == 1
                                    0x1008, 0x1053 -> if (n >= 2) { val m = (b(d, o) shl 8) or b(d, o + 1); modos = buildList { if (m and 0x0080 != 0) add("botón"); if (m and 0x010C != 0) add("PIN"); if (m and 0x0070 != 0) add("NFC") } }
                                    0x1049 -> if (n >= 6 && b(d, o) == 0 && b(d, o + 1) == 0x37 && b(d, o + 2) == 0x2A) { var q = o + 3; while (q + 2 <= o + n) { val s = b(d, q + 1); if (b(d, q) == 0 && s == 1 && q + 2 < o + n) wps = b(d, q + 2).let { "${it shr 4}.${it and 15}" }; q += 2 + s } }
                                }; o += n } }
                    } else if (oui == 0x506F9A) when (b(d, 3)) { 9 -> fun_ += "Wi‑Fi Direct"; 16 -> fun_ += "Passpoint"; 28 -> fun_ += "OWE de transición" }
                }
                45 -> { std = maxOf(std, 4); for (k in 0..3) if (3 + k < d.size && b(d, 3 + k) != 0) antenas = maxOf(antenas, k + 1) }
                54 -> fun_ += "802.11r (cambio rápido)"; 70 -> fun_ += "802.11k (vecinos)"; 71 -> fun_ += "Varias redes por antena"
                107 -> fun_ += "Interworking"
                127 -> if (d.size >= 3 && b(d, 2) and 8 != 0) fun_ += "802.11v (guiado)"
                191 -> { std = maxOf(std, 5); mapaMcs(d, 4); if (d.size >= 4) { if (b(d, 1) and 8 != 0) fun_ += "Beamforming"; if (b(d, 2) and 8 != 0) fun_ += "MU-MIMO" } }
                255 -> when (t.ext) { 35 -> { std = maxOf(std, 6); mapaMcs(d, 17) }; 107 -> fun_ += "MLO (multienlace)"; 108 -> std = maxOf(std, 7) }
            } }
            cif -= ""
            if (!rsn && !v1) { // Android antiguo no da los trozos: se usa su resumen
                val c = capacidades.uppercase(); rsn = "RSN" in c || "WPA2" in c || "WPA3" in c || "SAE" in c || "OWE" in c; v1 = "[WPA-" in c
                if ("SAE" in c) akm += 8; if ("OWE" in c) akm += 18; if ("SUITE_B" in c) akm += 12 else if ("EAP" in c) akm += 1; if ("PSK" in c) akm += 2
                if ("CCMP" in c) cif += "AES-CCMP"; if ("TKIP" in c) cif += "TKIP"; if ("GCMP" in c) cif += "AES-GCMP"; if (wps == null && "WPS" in c) wps = "sí"
                if (rsn && ("MFPR" in c || "MFPC" in c)) pmf = if ("MFPR" in c) "obligatorio" else "opcional"
            }
            fun hay(vararg k: Int) = k.any { it in akm }
            val sae = hay(8, 9, 24, 25); val psk = hay(2, 4, 6); val b192 = hay(12, 13); val ent = b192 || hay(1, 3, 5, 11)
            val ent3 = ent && (b192 || !hay(1, 3, 11) && pmf == "obligatorio") // WPA3-Enterprise: solo SHA-256 y PMF obligatorio
            val viejo = if (v1) "WPA/WPA2" else "WPA2"
            val (s, n, w) = when {
                rsn && sae && psk -> Triple("WPA2/WPA3-Personal", 4, "WPA2/WPA3"); rsn && sae -> Triple("WPA3-Personal", 5, "WPA3")
                rsn && ent -> if (ent3) Triple("WPA3-Enterprise", 5, "WPA3") else Triple("$viejo-Enterprise", 4, viejo)
                rsn && hay(18) -> Triple("Abierta, pero cifrada (OWE)", 3, "OWE"); rsn -> Triple("$viejo-Personal", 3, viejo)
                v1 -> Triple("WPA (vieja)", 2, "WPA"); "WEP" in capacidades -> Triple("WEP (insegura)", 1, "WEP"); else -> Triple("Abierta (sin clave)", 0, "Abierta")
            }
            val corto = cif.map { it.substringBefore('-') }.distinct().sorted().joinToString(" y ")
            val m = listOf(mod, num).filter { it.isNotEmpty() }.distinct().joinToString(" ")
            return Anuncio(s + if (corto.isEmpty()) "" else ", $corto", n, std, listOf(fab, m).filter { it.isNotEmpty() }.distinct().joinToString(" ").ifEmpty { ap },
                Extra(w, akm.mapNotNull { AKM[it] }, cif.toList(), grupo, ver, pmf, h2e, wps, cerrado, abierto, modos, ap, serie, clientes, carga, pais, antenas, dtim, basica, fun_.toList(), chips.toList(), l))
        }
        fun nombre(std: Int, mhz: Int) = when (std) { 7 -> "Wi‑Fi 7"; 6 -> if (mhz >= 5925) "Wi‑Fi 6E" else "Wi‑Fi 6"; 5 -> "Wi‑Fi 5"; 4 -> "Wi‑Fi 4"; else -> if (mhz < 3000) "802.11b/g" else "802.11a" }
        fun norma(std: Int, mhz: Int) = when (std) { 7 -> "802.11be"; 6 -> "802.11ax"; 5 -> "802.11ac"; 4 -> "802.11n"; else -> if (mhz < 3000) "802.11b/g" else "802.11a" }
        /** Tope teórico en Mb/s; 0 si no se sabe. */
        fun tope(a: Anuncio, ancho: Int): Int {
            if (a.x.antenas == 0) return a.x.basica.toInt()
            val i = when { ancho >= 320 -> 4; ancho >= 160 -> 3; ancho >= 80 -> 2; ancho >= 40 -> 1; else -> 0 }
            val f = when (a.estandar) { 7 -> floatArrayOf(172.1f, 344.1f, 720.6f, 1441.2f, 2882.4f); 6 -> floatArrayOf(143.4f, 286.8f, 600.5f, 1201f, 1201f); 5 -> floatArrayOf(86.7f, 200f, 433.3f, 866.7f, 866.7f); else -> floatArrayOf(72.2f, 150f, 150f, 150f, 150f) }
            return (f[i] * a.x.antenas).toInt()
        }
    }
}
