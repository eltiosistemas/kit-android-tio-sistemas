// Convierte las medidas en un diagnóstico en cristiano. Sin Android.
package com.tiosistemas.doctorwifi

import kotlin.math.roundToInt

class Hallazgo(val nivel: Int, val titulo: String, val consejo: String) // 0 bien, 1 regular, 2 mal

class Medidas(
    val dbm: Int, val mhz: Int, val enlace: Int,
    val routerMs: Float? = null, val routerFallos: Float = 0f,
    val redMs: Float? = null, val redVaria: Float = 0f, val redFallos: Float = 0f,
    val dnsMs: Float? = null, val baja: Float? = null, val sube: Float? = null,
    val portal: Boolean = false, val vecinas: Int? = null, val abierta: Boolean = false, val hay5: Boolean = false, val vpn: Boolean = false, val libre: Int? = null,
)

class Cuarto(val nombre: String, val dbm: Int, val enlace: Int, val mhz: Int)

object Dictamen {
    fun mb(v: Float) = if (v < 10) String.format(java.util.Locale("es"), "%.1f", v) else v.roundToInt().toString()

    fun saca(m: Medidas): List<Hallazgo> {
        val l = ArrayList<Hallazgo>()
        val senalMala = m.dbm <= -75
        l += when {
            m.dbm > -60 -> Hallazgo(0, "Buena señal", "Aquí llega fuerte (${m.dbm} dBm).")
            m.dbm > -70 -> Hallazgo(0, "Señal suficiente", "Vale para casi todo (${m.dbm} dBm). Más cerca del router irá mejor.")
            m.dbm > -75 -> Hallazgo(1, "Señal justa", "Llega floja (${m.dbm} dBm). Quita obstáculos o acércate al router.")
            else -> Hallazgo(2, "Señal débil", "Estás lejos o hay paredes gruesas (${m.dbm} dBm). Mueve el router o pon un repetidor a mitad de camino.")
        }
        if (m.portal) l += Hallazgo(2, "Falta iniciar sesión", "Esta red pide entrar en una página antes de dar internet. Ábrela en el navegador.")
        val rm = m.routerMs
        if (rm != null) {
            val mal = m.routerFallos >= .2f || rm > 60
            if (mal) l += Hallazgo(2, "El fallo está en tu Wi‑Fi", "Tu móvil y el router se entienden mal (${rm.roundToInt()} ms, ${(m.routerFallos * 100).roundToInt()} % perdido). " + if (senalMala) "La causa más probable es la distancia." else "Reinicia el router y mira si hay interferencias.")
            else if (rm > 20) l += Hallazgo(1, "El router tarda en responder", "Tarda ${rm.roundToInt()} ms; lo normal es menos de 10. Puede estar saturado por otro aparato descargando.")
            else l += Hallazgo(0, "El router responde bien", "En ${maxOf(1, rm.roundToInt())} ms.")
        }
        if (m.vpn) l += Hallazgo(1, "Tienes una VPN encendida", "Todo se mide a través de ella, y no puedo comprobar el router. Para un resultado exacto, apágala un momento y repite.")
        val routerBien = rm != null && rm <= 20 && m.routerFallos < .2f
        when {
            m.portal -> {}
            m.redMs == null && m.dnsMs != null -> l += Hallazgo(1, "Internet no respondió a la prueba", "Los nombres de páginas sí funcionan. Puede ser un cortafuegos o un corte breve: repite la revisión.")
            m.redMs == null -> l += Hallazgo(2, "No hay internet", if (routerBien) "Tu Wi‑Fi funciona, pero el router no tiene salida. Reinícialo; si sigue igual, llama a tu compañía." else "No se pudo salir a internet. Reinicia el router.")
            m.redFallos >= .2f || m.redMs > 150 -> l += Hallazgo(2, "Internet va a tirones", "${m.redMs.roundToInt()} ms y ${(m.redFallos * 100).roundToInt()} % perdido. " + if (routerBien) "Tu Wi‑Fi está bien: el problema viene de la línea o de la compañía." else "Prueba junto al router para saber si es la Wi‑Fi o la línea.")
            m.redMs > 70 || m.redVaria > 30 -> l += Hallazgo(1, "Internet algo lento en responder", "${m.redMs.roundToInt()} ms, con saltos de ${m.redVaria.roundToInt()} ms. Se nota en juegos y videollamadas.")
            else -> l += Hallazgo(0, "Internet responde rápido", "${m.redMs.roundToInt()} ms. Bien para juegos y videollamadas.")
        }
        if (m.redMs != null) {
            if (m.dnsMs == null) l += Hallazgo(2, "No se encuentran las páginas", "Falla el DNS. Pon 1.1.1.1 u 8.8.8.8 en los ajustes del router.")
            else if (m.dnsMs > 200) l += Hallazgo(1, "Las páginas tardan en empezar", "El DNS tarda ${m.dnsMs.roundToInt()} ms. Prueba con 1.1.1.1 en el router.")
        }
        m.baja?.let { b ->
            val sube = m.sube?.let { " y sube ${mb(it)}" }.orEmpty()
            l += when {
                b < 5 -> Hallazgo(2, "Velocidad muy baja", "Baja ${mb(b)} Mb/s$sube. Justo para navegar; el vídeo se parará.")
                b < 25 -> Hallazgo(1, "Velocidad normalita", "Baja ${mb(b)} Mb/s$sube. Vídeo en HD sí, varios a la vez cuesta.")
                else -> Hallazgo(0, "Buena velocidad", "Baja ${mb(b)} Mb/s$sube. ${if (b >= 100) "Sobra para toda la casa." else "Bien para vídeo en 4K."}")
            }
            if (m.enlace in 1..9999 && b > 5 && b > m.enlace * .45f && m.mhz in 1..2999) l += Hallazgo(1, "La Wi‑Fi es el tope", "El enlace con el router es de ${m.enlace} Mb/s y ya lo estás llenando. En 5 GHz iría más rápido.")
        }
        if (m.mhz in 1..2999 && m.hay5 && m.dbm > -70) l += Hallazgo(1, "Usa la red de 5 GHz", "Estás en 2,4 GHz y tu red también tiene 5 GHz: es más rápida cuando estás cerca.")
        m.vecinas?.let { v -> if (v >= 5) l += Hallazgo(1, "Canal muy lleno", "$v redes vecinas usan tu mismo canal (${Senal.canal(m.mhz)}). Cambia el canal en el router" + if (m.mhz < 3000) " al ${m.libre ?: "1, 6 u 11, el que esté más libre"}." else ".") }
        if (m.abierta) l += Hallazgo(2, "Red sin clave", "Cualquiera puede conectarse y espiar lo que no vaya cifrado. No entres en el banco desde aquí.")
        return l.sortedByDescending { it.nivel }
    }
    fun resumen(l: List<Hallazgo>) = when { l.any { it.nivel == 2 } -> "Hay algo que arreglar"; l.any { it.nivel == 1 } -> "Funciona, pero puede mejorar"; else -> "Tu Wi‑Fi está sana" }

    /** Qué hacer con el router según lo medido en cada cuarto. */
    fun cuartos(l: List<Cuarto>): String {
        if (l.size < 2) return "Mide dos cuartos o más y te diré dónde conviene poner el router."
        val b = l.maxBy { it.dbm }; val p = l.minBy { it.dbm }
        return when {
            p.dbm > -67 -> "Llega bien a todos los cuartos. No hace falta mover nada."
            b.dbm - p.dbm < 8 && p.dbm <= -67 -> "Llega flojo a todas partes: el router está lejos o tapado. Ponlo en alto, a la vista y en el centro de la casa."
            p.dbm > -75 -> "El punto flojo es «${p.nombre}». Acerca el router desde «${b.nombre}» hacia ese lado, en alto y sin tapar."
            else -> "A «${p.nombre}» casi no llega. Pon un repetidor o un nodo de malla a mitad de camino entre «${b.nombre}» y «${p.nombre}», donde aún salga Tibio."
        }
    }
}
