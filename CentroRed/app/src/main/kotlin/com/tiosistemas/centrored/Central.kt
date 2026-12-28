// Centro de mando: quién me habla, equipos de la red, puertos y alertas, con las mismas
// reglas que vigia.h. Sin dependencias de Android (se prueba en app/src/test)
package com.tiosistemas.centrored

import java.io.File
import java.util.TreeSet
import java.util.concurrent.ConcurrentHashMap

const val INFO = 0
const val BAJA = 1
const val MEDIA = 2
const val ALTA = 3
val NIVEL = listOf("Info", "Baja", "Media", "ALTA")
fun colorNivel(n: Int) = when (n) { ALTA -> K_RED; MEDIA -> K_ORANGE; BAJA -> K_YELLOW; else -> K_BLUE }

class Alerta(
    val primera: Long, @Volatile var t: Long, @Volatile var nivel: Int, val tipo: String, val titulo: String,
    val detalle: String, val clave: String, val ip: String = "", val pkg: String = "", @Volatile var veces: Int = 1,
)

/** Una IP con la que hablan las apps. */
class Par(val ip: String, val lan: Boolean) {
    @Volatile var nombre = ""
    @Volatile var entra = 0L
    @Volatile var sale = 0L
    @Volatile var paquetes = 0L
    @Volatile var velEntra = 0.0
    @Volatile var velSale = 0.0
    @Volatile var activas = 0
    var antesE = 0L; var antesS = 0L; var caliente = 0
    val primera = System.currentTimeMillis()
    @Volatile var ultima = primera
    val apps: MutableMap<String, String> = ConcurrentHashMap()          // nombre -> paquete
    val nombres: MutableSet<String> = ConcurrentHashMap.newKeySet()
    val puertos: MutableSet<String> = ConcurrentHashMap.newKeySet()
    fun etiqueta() = if (nombre.isEmpty()) ip else "$nombre ($ip)"
}

class Equipo(val ip: String) {
    @Volatile var nombre = ""
    @Volatile var mac = ""
    @Volatile var marca = ""
    @Volatile var tipo = ""
    @Volatile var enLinea = true
    @Volatile var nuevo = false
    var fallos = 0
    var primera = 0L
    @Volatile var ultima = 0L
    val servicios: MutableSet<String> = ConcurrentHashMap.newKeySet()
    @Volatile var router = false
    @Volatile var yo = false
    @Volatile var puertos: List<Int>? = null
    fun etiqueta() = ip + (nombre.ifEmpty { marca }.let { if (it.isEmpty()) "" else " ($it)" })
}

/** Lo que encontró un barrido de la red. */
class Hallado(val ip: String, var nombre: String = "", var mac: String = "", var marca: String = "", var tipo: String = "", val servicios: MutableSet<String> = HashSet())

class Puerto(val num: Int, val red: Boolean, val desde: Long, val nuevo: Boolean, val app: String)

class Central(private val dir: File) {
    // ----------------------------------------------------------------- alertas
    private val _alertas = ArrayList<Alerta>()
    private val porClave = HashMap<String, Alerta>()
    private val ignorados = TreeSet<String>()
    @Volatile var alAvisar: ((Alerta) -> Unit)? = null
    @Volatile var sinVer = 0
    private val fAlertas = File(dir, "alertas.log")
    private val fIgnorados = File(dir, "ignorados.txt")
    private val fConocidos = File(dir, "dispositivos.txt")

    init {
        dir.mkdirs()
        lineas(fIgnorados).forEach { ignorados.add(it) }
        lineas(fAlertas).takeLast(500).forEach { l ->
            val c = l.split('\t')
            if (c.size == 8) _alertas.add(Alerta(c[0].toLongOrNull() ?: return@forEach, c[0].toLong(), c[1].toIntOrNull()?.coerceIn(0, 3) ?: 0,
                c[2], c[3], c[4].replace("\\n", "\n"), c[5], c[6], c[7]))
        }
    }

    private fun lineas(f: File) = try { f.readLines().filter { it.isNotBlank() } } catch (_: java.io.IOException) { emptyList() }
    private fun guarda(f: File, t: String) = try { f.writeText(t) } catch (_: java.io.IOException) { }

    fun alertas(): List<Alerta> = synchronized(_alertas) { _alertas.sortedByDescending { it.t } }
    fun borrarAlertas() { synchronized(_alertas) { _alertas.clear(); porClave.clear(); sinVer = 0; guarda(fAlertas, "") } }

    fun ignorados(): List<String> = synchronized(ignorados) { ignorados.toList() }
    fun ignorar(que: String) = synchronized(ignorados) { ignorados.add(que); guarda(fIgnorados, ignorados.joinToString("\n")) }
    fun olvidarIgnorados() = synchronized(ignorados) { ignorados.clear(); guarda(fIgnorados, "") }
    private fun ignorada(clave: String, ip: String, pkg: String) = synchronized(ignorados) {
        clave in ignorados || (ip.isNotEmpty() && "ip:$ip" in ignorados) || (pkg.isNotEmpty() && "app:$pkg" in ignorados) || "tipo:" + clave.substringBefore(':') in ignorados
    }

    fun avisar(nivel: Int, tipo: String, titulo: String, detalle: String, clave: String, ip: String = "", pkg: String = "", repetir: Int = 600, ya: Long = System.currentTimeMillis()) {
        if (ignorada(clave, ip, pkg)) return
        val a = synchronized(_alertas) {
            porClave[clave]?.let { if (ya - it.t < repetir * 1000L) { it.veces++; it.t = ya; if (nivel > it.nivel) it.nivel = nivel; return } }
            val a = Alerta(ya, ya, nivel, tipo, titulo, detalle, clave, ip, pkg)
            _alertas.add(a); porClave[clave] = a; sinVer++
            if (_alertas.size > 2000) {
                _alertas.subList(0, 500).clear()
                guarda(fAlertas, _alertas.joinToString("") { linea(it) })
            } else try { fAlertas.appendText(linea(a)) } catch (_: java.io.IOException) { }
            a
        }
        alAvisar?.invoke(a)
    }
    private fun linea(a: Alerta) = listOf(a.primera, a.nivel, a.tipo, a.titulo, a.detalle.replace("\n", "\\n"), a.clave, a.ip, a.pkg)
        .joinToString("\t") { it.toString().replace('\t', ' ').replace('\n', ' ') } + "\n"

    // ----------------------------------------------------------------- quién me habla
    val pares = ConcurrentHashMap<String, Par>()
    val flujos: MutableSet<Flujo> = ConcurrentHashMap.newKeySet()
    private val cerrados = java.util.ArrayDeque<Flujo>()
    private val nombres = object : LinkedHashMap<String, String>(256, 0.75f, true) { override fun removeEldestEntry(e: Map.Entry<String, String>) = size > 4096 }
    @Volatile var totalEntra = 0L
    @Volatile var totalSale = 0L

    fun flujoNuevo(f: Flujo, pkg: String) {
        if (pares.size > 3000) pares.values.sortedBy { it.ultima }.take(1000).forEach { pares.remove(it.ip) }
        val p = pares.getOrPut(f.ip) { Par(f.ip, esLan(f.remoto)) }
        f.par = p
        if (p.nombre.isEmpty()) p.nombre = synchronized(nombres) { nombres[f.ip] } ?: equipos[f.ip]?.let { it.nombre.ifEmpty { if (it.router) "router" else it.marca } }.orEmpty()
        f.nombre = p.nombre
        if (f.app.isNotEmpty() && p.apps.size < 12) p.apps[f.app] = pkg
        if (p.puertos.size < 40 && f.rp != 0) p.puertos.add(if (f.proto == UDP) "${f.rp}/udp" else "${f.rp}")
        flujos.add(f)
        if (f.proto == TCP && f.rp in PUERTOS_MALOS)
            avisar(ALTA, "Salida", "${f.app.ifEmpty { "Una app" }} se conecta a ${p.etiqueta()} puerto ${f.rp} (sospechoso)",
                "El puerto ${f.rp} lo usan mucho los troyanos y programas de control remoto (Metasploit, IRC, Tor…).", "salida:${f.app}:${f.rp}", f.ip, pkg, 1800)
    }

    fun cambioApp(f: Flujo, pkg: String) { f.par?.let { it.apps.remove("Desconocida"); if (it.apps.size < 12) it.apps[f.app] = pkg } }

    fun trafico(f: Flujo, entra: Boolean, n: Int) {
        val p = f.par
        if (entra) { f.entra += n; totalEntra += n; if (p != null) p.entra += n } else { f.sale += n; totalSale += n; if (p != null) p.sale += n }
        val ya = System.currentTimeMillis()
        f.ultimo = ya
        if (p != null) { p.paquetes++; p.ultima = ya }
    }

    /** Lo que paró el firewall desde que se abrió: app (o sitio) -> veces. */
    val bloqueos = ConcurrentHashMap<String, Int>()
    fun bloqueado(que: String) { bloqueos.merge(que, 1, Int::plus) }

    /** Las conexiones cerradas se siguen viendo un minuto. */
    fun flujoCerrado(f: Flujo) = synchronized(cerrados) { cerrados.add(f); while (cerrados.size > 400) flujos.remove(cerrados.poll()) }

    fun ponerNombre(f: Flujo, sitio: String) {
        f.nombre = sitio
        val p = f.par ?: return
        if (p.nombres.size < 12) p.nombres.add(sitio)
        p.nombre = sitio
    }

    fun dns(b: ByteArray) {
        val (q, l) = leerDns(b) ?: return
        if (q.isEmpty()) return
        for (r in l) if ((r.tipo == 1 && r.n == 4) || (r.tipo == 28 && r.n == 16)) {
            val ip = java.net.InetAddress.getByAddress(r.ip()).hostAddress.orEmpty()
            synchronized(nombres) { nombres[ip] = q }
            pares[ip]?.let { if (it.nombre.isEmpty()) it.nombre = q }
        }
    }

    /** Cada segundo: velocidades y tráfico anormal. */
    fun segundo(seg: Double = 1.0, ya: Long = System.currentTimeMillis()) {
        synchronized(cerrados) { while (cerrados.isNotEmpty() && ya - cerrados.peek()!!.ultimo > 60_000) flujos.remove(cerrados.poll()) }
        val n = HashMap<Par, Int>()
        for (f in flujos) if (!f.cerrado) f.par?.let { n[it] = (n[it] ?: 0) + 1 }
        for (p in pares.values) {
            p.activas = n[p] ?: 0
            p.velEntra = (p.entra - p.antesE) / seg; p.velSale = (p.sale - p.antesS) / seg
            p.antesE = p.entra; p.antesS = p.sale
            if (maxOf(p.velEntra, p.velSale) > MUCHO) {
                if (++p.caliente == 4) avisar(MEDIA, "Tráfico", "Tráfico muy alto con ${p.etiqueta()}",
                    "▼ ${velocidad(p.velEntra)}   ▲ ${velocidad(p.velSale)}" + (if (p.apps.isEmpty()) "" else "  ·  apps: " + p.apps.keys.joinToString()) +
                        if (p.velSale > p.velEntra) "\nEstás ENVIANDO mucho: revisa qué app sube datos." else "", "trafico:${p.ip}", p.ip, p.apps.values.singleOrNull().orEmpty())
            } else p.caliente = 0
        }
    }

    // ----------------------------------------------------------------- equipos de la red
    val equipos = ConcurrentHashMap<String, Equipo>()
    @Volatile private var red = ""
    private val conocidos = HashMap<String, HashSet<String>>()   // red -> identidades
    private val dnsRed = HashMap<String, String>()

    init {
        lineas(fConocidos).forEach { l ->
            val c = l.split('\t')
            if (c.size == 3 && c[0] == "dns") dnsRed[c[1]] = c[2]
            else if (c.size == 3) conocidos.getOrPut(c[1]) { HashSet() }.add(c[2])
        }
    }
    fun conocidos() = synchronized(conocidos) { conocidos[red]?.count { !it.startsWith("vista:") } ?: 0 }
    private fun guardaConocidos() = guarda(fConocidos,
        (dnsRed.map { "dns\t${it.key}\t${it.value}" } + conocidos.flatMap { (r, l) -> l.map { "eq\t$r\t$it" } }).joinToString("\n"))

    /** Se entró en una red (o cambió algo de ella). */
    fun redActual(clave: String, router: String, dns: List<String>) = synchronized(conocidos) {
        if (clave != red) { red = clave; equipos.clear() }
        if (clave.isEmpty()) return@synchronized
        val d = dns.filter { ':' !in it }.sorted().joinToString(", ")   // los de IPv6 cambian solos
        val antes = dnsRed[clave]
        if (d.isNotEmpty() && d != antes) {
            dnsRed[clave] = d; guardaConocidos()
            if (antes != null) avisar(MEDIA, "Red", "Cambiaron los DNS de tu red",
                "El router $router antes daba $antes y ahora da $d. Si no lo cambiaste tú ni estás en otra red, alguien puede haber tocado el router para desviar tus visitas.", "dns:$clave:$d", router)
        }
    }

    /**
     * Resultado de un barrido. Android no deja ver la MAC de los demás, así que un equipo se reconoce
     * por su MAC si la dice él mismo, si no por su nombre y, si no da ninguno, por su IP.
     */
    fun barrido(clave: String, l: List<Hallado>, router: String, yo: String, ya: Long = System.currentTimeMillis()) = synchronized(conocidos) {
        if (clave != red || clave.isEmpty()) return@synchronized
        val con = conocidos.getOrPut(clave) { HashSet() }
        // Un barrido que solo encontró este teléfono no cuenta como «ya conozco esta red»
        val primeraVez = con.all { it == "nombre:Este teléfono" || it == "vista:$yo" }
        val inicio = equipos.isEmpty()
        val nuevos = ArrayList<Equipo>()
        for (h in l) {
            var volvio = false
            val seguia = equipos[h.ip]?.enLinea == true   // mismo equipo que en el barrido anterior
            val e = equipos[h.ip] ?: Equipo(h.ip).also { it.primera = ya; equipos[h.ip] = it }
            if (!e.enLinea) volvio = ya - e.ultima > 600_000
            if (h.mac.isNotEmpty() && e.mac.isNotEmpty() && h.mac != e.mac)
                avisar(if (h.ip == router) ALTA else MEDIA, "Dispositivo", if (h.ip == router) "¡La MAC del router cambió! Posible ataque (hombre en el medio)" else "Un equipo cambió de MAC: ${h.ip}",
                    "${h.ip} antes era ${e.mac} y ahora responde ${h.mac} (${fabricante(h.mac)}). Si no cambiaste ese equipo, alguien puede estar haciéndose pasar por él.", "mac:${h.ip}:${h.mac}", h.ip, repetir = 3600)
            e.enLinea = true; e.fallos = 0; e.ultima = ya
            e.router = h.ip == router; e.yo = h.ip == yo
            if (h.nombre.isNotEmpty()) e.nombre = h.nombre
            if (h.mac.isNotEmpty()) e.mac = h.mac
            if (h.marca.isNotEmpty()) e.marca = h.marca
            if (h.tipo.isNotEmpty()) e.tipo = h.tipo
            e.servicios.addAll(h.servicios)
            // ¿Lo conocíamos?
            val id = listOfNotNull(h.mac.ifEmpty { null }?.let { "mac:$it" }, h.nombre.ifEmpty { null }?.let { "nombre:$it" })
            val sabido = if (id.isEmpty()) "ip:${h.ip}" in con || "vista:${h.ip}" in con else id.any { it in con } || "ip:${h.ip}" in con
            if (id.isEmpty()) { if ("vista:${h.ip}" !in con) con.add("ip:${h.ip}") } else { con.addAll(id); con.remove("ip:${h.ip}"); con.add("vista:${h.ip}") }
            if (!sabido && !seguia && !primeraVez && !e.yo) { e.nuevo = true; nuevos.add(e) }
            else if (volvio) avisar(INFO, "Dispositivo", "Volvió a conectarse: ${e.etiqueta()}", "", "volvio:${h.ip}", h.ip, repetir = 1800, ya = ya)
        }
        val vistos = l.map { it.ip }.toSet()
        for (e in equipos.values) if (e.ip !in vistos && ++e.fallos >= 2) e.enLinea = false
        guardaConocidos()
        if (primeraVez && l.all { it.ip == yo }) return@synchronized
        if (primeraVez) avisar(INFO, "Dispositivo", "Primera vez en esta red: dispositivos registrados como conocidos: ${l.size}", "Desde ahora se avisa de los que no estaban.", "primera:$clave", ya = ya)
        else if (inicio && nuevos.size > 4) avisar(INFO, "Dispositivo", "${nuevos.size} dispositivos que no conocía en esta red", nuevos.joinToString("\n") { it.etiqueta() } +
            "\nSi es otra red con las mismas direcciones (por ejemplo, la de un café), es normal.", "varios:$clave", ya = ya)
        else for (e in nuevos) avisar(MEDIA, "Dispositivo", "Dispositivo NUEVO en tu red: ${e.etiqueta()}",
            "Nunca antes visto." + (if (e.mac.isEmpty()) "" else " MAC ${e.mac}") + (if (e.marca.isEmpty()) "" else "  ·  ${e.marca}") + " Si no es tuyo, alguien se conectó a tu Wi-Fi.",
            "nuevo:" + e.mac.ifEmpty { e.nombre.ifEmpty { e.ip } }, e.ip, repetir = 86400, ya = ya)
    }

    // ----------------------------------------------------------------- puertos de este teléfono
    @Volatile var puertos: List<Puerto>? = null
        private set

    fun puertosVistos(l: Map<Int, Boolean>, apps: Map<Int, String>, trampas: Set<Int>, ya: Long = System.currentTimeMillis()) = synchronized(this) {
        val antes = puertos?.associateBy { it.num }
        val ahora = l.map { (p, enRed) ->
            val v = antes?.get(p)
            val app = if (p in trampas) "CentroRed (puerto trampa)" else apps[p] ?: v?.app.orEmpty()
            if (antes != null && v == null && p !in trampas) {
                val malo = p in PUERTOS_MALOS
                avisar(if (malo) ALTA else if (!enRed) BAJA else if (p >= 32768) INFO else MEDIA, "Puerto",
                    "${app.ifEmpty { "Una app" }} abrió el puerto TCP $p" + if (malo) "  ¡PUERTO DE TROYANO!" else "",
                    (if (enRed) "Accesible desde la red: otros equipos de tu Wi-Fi pueden conectarse." else "Solo escucha dentro de este teléfono: no es accesible desde afuera.") +
                        servicio(p).let { if (it.isEmpty()) "" else "\nServicio típico: $it" }, "puerto:$p", repetir = 3600, ya = ya)
            }
            Puerto(p, enRed, v?.desde ?: ya, v?.nuevo ?: (antes != null), app)
        }
        antes?.values?.forEach { if (it.num !in l && it.red && it.num < 32768 && it.num !in trampas)
            avisar(INFO, "Puerto", "Se cerró el puerto TCP ${it.num}" + if (it.app.isEmpty()) "" else " (${it.app})", "", "cerrado:${it.num}", ya = ya) }
        puertos = ahora
    }

    // ----------------------------------------------------------------- puertos trampa
    private val toques = HashMap<String, ArrayDeque<Pair<Long, Int>>>()

    /** Alguien de fuera se conectó a uno de los puertos trampa. Medio minuto de calma y el siguiente escaneo vuelve a avisar. */
    fun toque(ip: String, puerto: Int, lan: Boolean, ya: Long = System.currentTimeMillis()) {
        val distintos = synchronized(toques) {
            val q = toques.getOrPut(ip) { ArrayDeque() }
            q.addLast(ya to puerto)
            while (ya - q.first().first > 600_000 || q.size > 200) q.removeFirst()
            q.map { it.second }.distinct()
        }
        val quien = equipos[ip]?.etiqueta() ?: ip
        if (distintos.size >= 3) avisar(ALTA, "Escaneo", "¡Te están escaneando los puertos! Desde $quien",
            "${distintos.size} puertos trampa tocados en poco tiempo: ${distintos.sorted().joinToString(" ")}\n" + if (lan) "Viene de un equipo DE TU RED." else "Viene de Internet.", "escaneo:$ip", ip, repetir = 30, ya = ya)
        else avisar(if (lan) BAJA else ALTA, "Entrante", "$quien tocó tu puerto TCP $puerto (trampa)",
            "Nadie debería conectarse ahí. Si se repite con más puertos, es un escaneo.", "entrante:$ip", ip, repetir = 60, ya = ya)
    }

    /**
     * Llegaron pings (lo cuenta el detector por ADB). Android dice cuántos, no de quién: se mira qué equipos
     * de la red estaban hablando con el teléfono. vecinos = salida de «ip neigh», separada por «;».
     */
    fun pings(n: Int, vecinos: String, router: String, ya: Long = System.currentTimeMillis()) {
        class V(val ip: String, val mac: String, val vivo: Boolean)
        val l = vecinos.split(';').mapNotNull { x ->
            val c = x.trim().split(' ').filter { it.isNotEmpty() }
            val m = c.indexOf("lladdr")
            if (m < 1 || m + 1 >= c.size) null else V(c[0], c[m + 1], c.last() in setOf("REACHABLE", "DELAY", "PROBE"))
        }
        val macRouter = l.firstOrNull { it.ip == router }?.mac
        val quien = l.filter { it.vivo && it.mac != macRouter }.map { it.mac }.distinct()
            .map { m -> l.firstOrNull { it.mac == m && nIp4(it.ip) != null }?.ip ?: l.first { it.mac == m }.ip }
        val uno = quien.singleOrNull()
        val nombres = quien.joinToString { equipos[it]?.etiqueta() ?: it }
        avisar(BAJA, "Ping", "Te hicieron ping" + if (uno != null) ": probablemente $nombres" else "",
            (if (n == 1) "Llegó 1 ping. " else "Llegaron $n pings. ") + when {
                uno != null -> "Es el único equipo que hablaba con tu teléfono en ese momento, además del router."
                quien.isEmpty() -> "Ningún otro equipo hablaba con tu teléfono: pudo ser el router o algo de fuera de tu red."
                else -> "Android no dice de quién. Hablaban con tu teléfono en ese momento: $nombres."
            } + "\nUn ping solo comprueba si estás conectado; suele ser lo primero que hace un escaneo.", "ping:${uno.orEmpty()}", uno.orEmpty(), repetir = 30, ya = ya)
    }

    companion object { const val MUCHO = 8.0 * 1024 * 1024 }
}
