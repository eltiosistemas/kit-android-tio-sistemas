// El radar de redes, adaptado de EscanearWifi: qué anuncia cada punto de acceso, cuáles son nuevas y cuáles se fueron. Sin Android.
package com.tiosistemas.doctorwifi

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/** Una lectura de un punto de acceso; [visto] en ms desde que arrancó el móvil. */
class Punto(val mac: String, val nombre: String, val dbm: Int, val mhz: Int, val ancho: Int, val a: Anuncio, val visto: Long, val mas: List<Pair<String, String>> = emptyList()) {
    /** La segunda cifra de la MAC dice si es de fábrica o inventada por el router para otra red suya. */
    val virtual get() = mac.getOrNull(1)?.digitToIntOrNull(16)?.let { it and 2 != 0 } == true
}

class Red(var p: Punto, val primera: Long, val hora: Long, val inicial: Boolean) { var presente = true; var mejor = p.dbm
    val calidad get() = (2 * (p.dbm + 100)).coerceIn(0, 100)
    val nombre get() = p.nombre.ifEmpty { "(red oculta)" }
    val banda get() = Senal.banda(p.mhz)
}

enum class Orden(val texto: String) { SENAL("Señal"), NOMBRE("Nombre"), CANAL("Canal"), SEGURIDAD("Seguridad"), ESTANDAR("Estándar"), PRIMERA("Primera vez") }

class Radar(private val hora: () -> Long = System::currentTimeMillis) {
    val redes = LinkedHashMap<String, Red>()
    private var inicio = -1L
    val registro = ArrayDeque<String>()
    private fun apunta(t: String) { registro.addFirst("[${reloj(hora())}] $t"); while (registro.size > 300) registro.removeLast() }
    private fun corto(p: Punto) = "${p.nombre.ifEmpty { "(oculta)" }} ${p.mac} canal ${Senal.canal(p.mhz)} ${p.a.x.wpa} ${p.dbm} dBm"

    fun entra(l: List<Punto>, ahora: Long) {
        if (l.isEmpty() && redes.isEmpty()) return
        if (inicio < 0) inicio = ahora
        val ultimo = l.maxOfOrNull { it.visto } ?: ahora; val estan = HashSet<String>()
        for (p in l) {
            // Android guarda un rato las que ya no oye: si las demás son bastante más recientes, se fue
            val r = redes[p.mac]; if (ultimo - p.visto < FUERA) estan += p.mac else if (r == null) continue
            if (r == null) { redes[p.mac] = Red(p, ahora, hora(), ahora - inicio < 8000); apunta("+ " + corto(p)); continue }
            if (r.p.mhz != p.mhz) apunta("~ ${r.nombre} pasó del canal ${Senal.canal(r.p.mhz)} al ${Senal.canal(p.mhz)}")
            if (r.p.a.nivel != p.a.nivel) apunta("! ${r.nombre} cambió de ${r.p.a.seguridad} a ${p.a.seguridad}")
            r.p = p; r.mejor = maxOf(r.mejor, p.dbm)
        }
        for ((k, r) in redes) { val si = k in estan; if (si != r.presente) apunta((if (si) "+ volvió " else "- se fue ") + corto(r.p)); r.presente = si }
    }
    fun borra() { redes.clear(); registro.clear(); inicio = -1 }
    /** Los avisos de la red y, si otra con el mismo nombre va sin clave, el de posible copia. */
    fun avisos(r: Red): List<String> = if (r.p.nombre.isNotEmpty() && r.p.a.nivel > 0 && redes.values.any { it !== r && it.presente && it.p.nombre == r.p.nombre && it.p.a.nivel == 0 }) listOf("Hay otra red con este nombre y sin clave: podría ser una copia falsa.") + r.p.a.avisos else r.p.a.avisos

    fun nueva(r: Red, ahora: Long) = r.presente && !r.inicial && ahora - r.primera < 45_000
    fun estado(r: Red, ahora: Long, mia: String?) = when { r.presente && r.p.mac == mia -> "Conectada"; !r.presente -> "Se fue " + hace(ahora - r.p.visto); nueva(r, ahora) -> "Nueva"; else -> "" }

    fun lista(texto: String, banda: Int, idas: Boolean, orden: Orden, alReves: Boolean, ahora: Long, mia: String?): List<Red> {
        val palabras = llano(texto).replace(Regex("(^|\\s)(-?)(2[.,]4|5|6) ?ghz"), "$1$2|$3_ghz") // «5 ghz» es la banda, no un 5 suelto
            .split(' ', '\t').filter { it.isNotEmpty() && it != "-" }.map { it.replace("_ghz", " ghz") }
        val c: Comparator<Red> = when (orden) {
            Orden.SENAL -> compareByDescending { it.p.dbm }; Orden.NOMBRE -> compareBy { llano(it.nombre) }; Orden.CANAL -> compareBy({ it.p.mhz }, { -it.p.dbm })
            Orden.SEGURIDAD -> compareBy { it.p.a.nivel }; Orden.ESTANDAR -> compareByDescending { it.p.a.estandar }; Orden.PRIMERA -> compareByDescending { it.primera }
        }
        return redes.values.filter { r -> (idas || r.presente) && (banda == 0 || r.banda.startsWith(if (banda == 2) "2" else "$banda")) }
            .filter { r -> val t = llano(fila(r, ahora, mia).joinToString("|")).let { it + "|" + it.replace(',', '.') }; palabras.all { if (it[0] == '-') it.substring(1) !in t else it in t } }
            .sortedWith(compareBy<Red> { !it.presente }.then(if (alReves) c.reversed() else c).thenByDescending { it.p.dbm }.thenBy { it.p.mac })
    }

    fun resumen(): String {
        val v = redes.values.filter { it.presente }; if (v.isEmpty()) return "Buscando redes…"
        val seis = v.count { it.p.mhz >= 5925 }; val flojas = v.count { it.p.a.nivel <= 1 }
        return "${v.size} a la vista: ${v.count { it.p.mhz < 3000 }} en 2,4 GHz, ${v.count { it.p.mhz in 3000..5924 }} en 5 GHz" + (if (seis > 0) ", $seis en 6 GHz" else "") + "." +
            (if (flojas > 0) " $flojas sin clave o con WEP." else "") + " " + v.filter { it.p.a.x.wpa.startsWith("WPA") }.groupingBy { it.p.a.x.wpa }.eachCount().toList().sortedByDescending { it.first }.joinToString(", ") { "${it.first}: ${it.second}" }.let { if (it.isEmpty()) "" else "$it." } + (libre()?.let { " Canal de 2,4 GHz más libre: $it." } ?: "")
    }
    /** El mejor entre 1, 6 y 11, los únicos que no se pisan. */
    fun libre(): Int? {
        val v = redes.values.filter { it.presente && it.p.mhz < 3000 }; if (v.isEmpty()) return null
        return listOf(1, 6, 11).minBy { c -> v.sumOf { val d = abs(Senal.canal(it.p.mhz) - c); if (d < 5) (5 - d) * (it.calidad + 10) else 0 } }
    }

    fun fila(r: Red, ahora: Long, mia: String?): List<String> { val p = r.p; val x = p.a.x; return listOf(r.nombre, p.mac, "${r.calidad} %", "${p.dbm}", "${Senal.canal(p.mhz)}", r.banda, "${p.ancho} MHz", x.wpa.ifEmpty { "—" }, p.a.seguridad, x.claves.joinToString(" ").ifEmpty { "—" }, x.pmf?.let { "PMF $it" } ?: "—", x.wps?.let { "WPS $it" } ?: "—",
        Anuncio.nombre(p.a.estandar, p.mhz), Anuncio.tope(p.a, p.ancho).let { if (it > 0) "$it Mb/s" else "—" }, x.clientes?.toString() ?: "—", x.carga?.let { "$it %" } ?: "—", x.pais.ifEmpty { "—" }, p.a.router.ifEmpty { "—" }, reloj(r.hora), estado(r, ahora, mia).ifEmpty { "A la vista" }) }
    fun tabla(l: List<Red>, ahora: Long, mia: String?): String {
        val f = listOf(COLUMNAS) + l.map { fila(it, ahora, mia) }; val an = COLUMNAS.indices.map { c -> f.maxOf { it[c].length } }
        return "Doctor Wi‑Fi: redes cercanas (${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(hora()))})\nCreated by @tio.sistemas (TikTok)\n${resumen()}\n\n" + f.joinToString("\n") { x -> x.mapIndexed { i, t -> t.padEnd(an[i]) }.joinToString("  ").trimEnd() } + "\n"
    }
    /** Todo lo que se sabe de una red, por apartados. */
    fun informe(r: Red, ahora: Long, mia: String?): List<Pair<String, List<Pair<String, String>>>> { val p = r.p; val x = p.a.x; val n = "no lo dice"
        fun si(b: Boolean) = if (b) "sí" else "no"
        return listOf(
            "SEGURIDAD" to buildList {
                add("Versión" to if (p.a.nivel == 0) "ninguna, red abierta" else x.wpa); add("Tipo" to p.a.seguridad)
                if (x.claves.isNotEmpty()) add("Claves (AKM)" to x.claves.joinToString(", ")); if (x.cifrados.isNotEmpty()) add("Cifrado" to x.cifrados.joinToString(", ")); if (x.grupo.isNotEmpty()) add("Cifrado de grupo" to x.grupo)
                if (x.rsn > 0) add("Protocolo RSN" to "versión ${x.rsn}"); if (p.a.nivel >= 2) add("PMF (802.11w)" to (x.pmf ?: n)); if (x.h2e) add("SAE H2E" to "sí")
                add("WPS" to when { x.wps == null -> "no"; x.wps == "sí" -> "sí"; else -> "versión ${x.wps}" }); if (x.wps != null && x.wps != "sí") { add("WPS bloqueado" to si(x.wpsCerrado)); if (x.wpsModos.isNotEmpty()) add("WPS admite" to x.wpsModos.joinToString(", ")); if (x.wpsAbierto) add("WPS ahora" to "esperando un aparato") }
            },
            "AVISOS" to avisos(r).ifEmpty { listOf("Nada que señalar.") }.map { "" to it },
            "RADIO" to buildList {
                add("Señal" to "${r.calidad} %, ${p.dbm} dBm"); add("Mejor señal vista" to "${r.mejor} dBm"); add("Distancia" to Senal.metrosTexto(p.dbm.toFloat(), p.mhz)); add("Canal" to "${Senal.canal(p.mhz)} (${p.mhz} MHz)"); add("Banda" to r.banda); add("Ancho" to "${p.ancho} MHz")
                add("Estándar" to "${Anuncio.nombre(p.a.estandar, p.mhz)} (${Anuncio.norma(p.a.estandar, p.mhz)})"); if (x.antenas > 0) add("Flujos (MIMO)" to "${x.antenas}"); Anuncio.tope(p.a, p.ancho).let { if (it > 0) add("Tope teórico" to "$it Mb/s") }
                add("Aparatos conectados" to (x.clientes?.toString() ?: n)); add("Canal ocupado" to (x.carga?.let { "$it %" } ?: n)); x.dtim?.let { add("DTIM" to "$it") }; if (x.funciones.isNotEmpty()) add("Funciones" to x.funciones.joinToString(", "))
            },
            "ROUTER" to buildList {
                add("MAC (BSSID)" to p.mac); add("Tipo de MAC" to if (p.virtual) "virtual, creada por el router" else "de fábrica"); add("Modelo" to p.a.router.ifEmpty { n }); if (x.aparato.isNotEmpty() && x.aparato != p.a.router) add("Nombre propio" to x.aparato); if (x.serie.isNotEmpty()) add("Número de serie" to x.serie)
                if (x.chips.isNotEmpty()) add("Marcas en el anuncio" to x.chips.joinToString(", ")); add("País" to x.pais.ifEmpty { n }); addAll(p.mas)
            },
            "SEGUIMIENTO" to listOf("Primera vez" to reloj(r.hora), "Último dato" to hace(ahora - p.visto), "Estado" to estado(r, ahora, mia).ifEmpty { "A la vista" }),
            "ANUNCIO EN CRUDO" to x.trozos.map { t -> "${Anuncio.trozo(t)} [${t.id}${if (t.id == 255) ".${t.ext}" else ""}]" to "${t.d.size} B  " + t.d.take(24).joinToString(" ") { "%02X".format(it) } + if (t.d.size > 24) " …" else "" },
        ).filter { it.second.isNotEmpty() }
    }
    companion object {
        const val FUERA = 45_000L
        val COLUMNAS = listOf("Red", "MAC del router", "Señal", "dBm", "Canal", "Banda", "Ancho", "WPA", "Seguridad", "Claves", "PMF", "WPS", "Estándar", "Tope", "Aparatos", "Ocupado", "País", "Router", "Primera vez", "Estado")
        private fun reloj(t: Long) = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(t))
        fun hace(ms: Long): String { val s = maxOf(0, ms) / 1000; return when { s < 60 -> "hace $s s"; s < 3600 -> "hace ${s / 60} min"; else -> "hace ${s / 3600} h" } }
        fun llano(t: String) = java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").replace('‑', '-').lowercase()
    }
}

/** Android deja 4 escaneos cada 2 minutos: aquí se lleva la cuenta para no gastarlos. */
class Turnos { private val t = ArrayDeque<Long>()
    fun falta(ahora: Long): Long { while (t.isNotEmpty() && ahora - t.first() >= 121_000) t.removeFirst(); return if (t.size < 4) 0 else 121_000 - (ahora - t.first()) }
    fun usa(ahora: Long) { t += ahora }
}
