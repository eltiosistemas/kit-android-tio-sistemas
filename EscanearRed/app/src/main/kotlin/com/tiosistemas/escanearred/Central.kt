// Dirige los escaneos y el recon en vivo, y guarda lo encontrado: equipos, ticker e historial. Vive fuera de la pantalla.
package com.tiosistemas.escanearred

import android.content.Context
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentSkipListMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

class Linea(val hora: String, val tag: String, val texto: String)
class Visto(val clave: String, var ip: String, var mac: String, var marca: String, var nombre: String, val primera: Long, var ultima: Long, var veces: Int)

fun cuando(t: Long, f: String = "HH:mm:ss"): String = SimpleDateFormat(f, Locale.US).format(Date(t))
fun hace(t: Long): String { val s = (System.currentTimeMillis() - t) / 1000; return when { s < 60 -> "hace ${maxOf(0, s)} s"; s < 3600 -> "hace ${s / 60} min"; s < 86400 -> "hace ${s / 3600} h"; else -> "hace ${s / 86400} días" } }

object Central {
    val hosts = ConcurrentSkipListMap<Int, Host>(compareBy { it.toUInt() })
    val vistos = LinkedHashMap<String, Visto>()
    private val lineas = ArrayDeque<Linea>()
    val sondas = AtomicLong()
    @Volatile var version = 0; private set
    @Volatile var red: Red? = null
    @Volatile var fase = "Listo"; @Volatile var hecho = 0L; @Volatile var total = 0L
    @Volatile var escaneando = false; private set
    @Volatile var recon = false; private set
    @Volatile var nuevos = 0; @Volatile var idos = 0
    @Volatile var ultimo: Pedido? = null; @Volatile private var ini = 0L; @Volatile private var duro = 0L
    @Volatile private var para = false; @Volatile private var paraRecon = true; @Volatile private var vuelta = 0
    /** Redes donde el kernel avisó alguna vez de «aquí no hay nadie»: ahí el silencio sí significa algo. */
    private val calibradas = ConcurrentHashMap.newKeySet<String>()
    val tiempo get() = if (escaneando) SystemClock.elapsedRealtime() - ini else duro

    fun toca() { version++ }
    fun di(tag: String, t: String) { synchronized(lineas) { lineas.addLast(Linea(cuando(System.currentTimeMillis()), tag, t)); while (lineas.size > 3000) lineas.removeFirst() }; toca() }
    fun ticker(): List<Linea> = synchronized(lineas) { lineas.toList() }
    fun limpia() { hosts.clear(); synchronized(lineas) { lineas.clear() }; ultimo = null; duro = 0; sondas.set(0); nuevos = 0; idos = 0; fase = "Listo"; toca() }
    private val suma = { sondas.incrementAndGet(); Unit }
    private fun host(ip: Int) = hosts[ip] ?: synchronized(hosts) { hosts.getOrPut(ip) { Host(ip).also { h -> red?.let { if (it.ip == ip) { h.yo = true; h.mdns = android.os.Build.MODEL }; if (it.router == ip) h.router = true } } } }

    // ------------------------------------------------------------------ historial
    private fun nota(h: Host, r: Red) {
        if (h.yo || !r.dentro(h.ip)) return
        val t = System.currentTimeMillis()
        synchronized(vistos) {
            val k = r.clave + "|" + h.texto // sin MAC no hay otra forma fiable de reconocerlo
            val v = vistos[k]
            if (v == null) vistos[k] = Visto(k, h.texto, h.mac, h.marca, h.nombre, t, t, 1)
            else { if (t - v.ultima > 120_000) v.veces++; v.ultima = t; if (h.mac.isNotEmpty()) { v.mac = h.mac; v.marca = h.marca }; if (h.nombre.isNotEmpty()) v.nombre = h.nombre }
        }
    }
    fun carga(c: Context) {
        if (vistos.isNotEmpty()) return
        try { val a = JSONArray(File(c.filesDir, "vistos.json").readText()); synchronized(vistos) { for (i in 0 until a.length()) a.getJSONObject(i).let { vistos[it.getString("k")] = Visto(it.getString("k"), it.getString("ip"), it.optString("mac"), it.optString("marca"), it.optString("nombre"), it.getLong("a"), it.getLong("z"), it.getInt("n")) } } } catch (_: IOException) {} catch (_: JSONException) {}
    }
    fun guarda(c: Context) {
        val a = JSONArray(); synchronized(vistos) { for (v in vistos.values) a.put(JSONObject().put("k", v.clave).put("ip", v.ip).put("mac", v.mac).put("marca", v.marca).put("nombre", v.nombre).put("a", v.primera).put("z", v.ultima).put("n", v.veces)) }
        try { val f = File(c.filesDir, "vistos.tmp"); f.writeText(a.toString()); f.renameTo(File(c.filesDir, "vistos.json")) } catch (_: IOException) {}
    }

    private fun arriba(ip: Int, metodo: String, r: Red, ms: Int = -1, ttl: Int = 0) {
        val h = host(ip); val nuevo = !h.vivo; val volvio = h.perdido
        h.vivo = true; h.perdido = false; h.visto = SystemClock.elapsedRealtime(); h.metodos += metodo
        if (ms >= 0) h.ms = ms; if (ttl > 0) h.ttl = ttl
        if (nuevo) { if (recon && !escaneando && vuelta > 1) { nuevos++; di("endpoint.new", "${h.texto} apareció en la red ($metodo)") } else di("host.up", "${h.texto}${if (h.yo) " (este móvil)" else if (h.router) " (router)" else ""} por $metodo${if (ms >= 0) "  $ms ms" else ""}${if (ttl > 0) "  ttl $ttl" else ""}") }
        else if (volvio) { nuevos++; di("endpoint.back", "${h.texto} ${h.nombre} volvió") }
        nota(h, r); toca()
    }

    /** ARP indirecto: al conectar, Android pregunta por ARP. Si nadie tiene esa IP avisa a los 3 s; si solo hay silencio, el equipo existe y calla. */
    private fun toque(r: Red, ips: List<Int>, corta: () -> Boolean, progresa: () -> Unit = {}): Set<Int> {
        val mudos = ArrayList<Int>(); val vivos = HashSet<Int>(); var nadie = 0
        fun ronda(l: List<Int>, puerto: Int, cuenta: Boolean) { val q = intArrayOf(puerto); Motor(r::ata, corta, suma).corre(l, { q }, Velocidad.T5, reintentos = 0, fija = 4300) { ip, _, e, _ ->
            when (e) { Estado.ABIERTO, Estado.CERRADO -> { vivos += ip; arriba(ip, "TCP", r) }; Estado.SIN_RUTA -> nadie++; else -> mudos += ip }; if (cuenta) progresa() } }
        ronda(ips, 80, true)
        if (nadie > 0) calibradas += r.clave
        if (escaneando && !corta()) di("scan.arp", "$nadie IP sin dueño, ${vivos.size} contestan, ${mudos.size} calladas${if (mudos.isEmpty()) "" else ": las compruebo otra vez"}")
        // El silencio se comprueba dos veces, y solo vale si esta red avisa de las IP vacías
        if (mudos.isNotEmpty() && !corta() && r.clave in calibradas && (mudos.size <= nadie || ips.size < 8)) {
            val l = mudos.toList(); mudos.clear(); ronda(l, 443, false)
            if (!corta()) mudos.forEach { vivos += it; arriba(it, "ARP", r) }
        }
        return vivos
    }

    private fun anuncios(r: Red, dentro: Set<Int>, ms: Int, corta: () -> Boolean) {
        val urls = ConcurrentHashMap<Int, String>()
        val a = thread { r.pregunta(List(2) { Triple(BUSCA_UPNP, InetAddress.getByName("239.255.255.250"), 1900) }, ms, corta) { ip, b -> if (ip in dentro) { arriba(ip, "UPnP", r); cabecera(String(b), "location").let { if (it.isNotEmpty()) urls.putIfAbsent(ip, it) } } } }
        val q = preguntaDns(TIPOS_MDNS.map { it.first + "._tcp.local" } + "_services._dns-sd._udp.local", unicast = true)
        r.pregunta(List(2) { Triple(q, InetAddress.getByName("224.0.0.251"), 5353) }, ms, corta) { ip, b -> if (ip in dentro) { arriba(ip, "mDNS", r); leerMdns(b, host(ip)); toca() } }
        a.join(); urls.map { (ip, u) -> thread { r.ficha(host(ip), u) } }.forEach { it.join() }; toca()
    }
    private fun nombres(r: Red, l: List<Host>, ms: Int, corta: () -> Boolean) {
        if (l.isEmpty()) return
        val por = l.associateBy { it.ip }; val hilos = ArrayList<Thread>()
        r.dns.firstOrNull()?.let { d -> hilos += thread { r.pregunta(l.mapIndexed { i, h -> Triple(preguntaDns(listOf(inversa(h.ip)), id = i, recursiva = true), d, 53) }, ms, corta) { _, b -> if (b.size > 12) l.getOrNull(u16(b, 0))?.let { h -> leerDns(b).firstOrNull { it.tipo == 12 && it.nombre.equals(inversa(h.ip), true) }?.let { h.dns = limpia(it.destino(), 80) } } } } }
        val locales = l.filter { r.dentro(it.ip) && !it.yo }
        hilos += thread { r.pregunta(locales.map { Triple(NETBIOS, direccion(it.ip), 137) }, ms, corta) { ip, b -> por[ip]?.let { if (leerNetbios(b, it)) di("name", "${it.texto} es ${it.nb}${if (it.mac.isEmpty()) "" else "  ${it.mac} ${it.marca}"}") } } }
        hilos += thread { r.pregunta(locales.map { Triple(preguntaDns(listOf(inversa(it.ip)), unicast = true), InetAddress.getByName("224.0.0.251"), 5353) }, ms, corta) { ip, b -> por[ip]?.let { leerMdns(b, it) } } }
        hilos.forEach { it.join() }; l.forEach { nota(it, r) }; toca()
    }

    private fun descubre(r: Red, ips: List<Int>, tipo: Tipo, corta: () -> Boolean, progresa: (Int) -> Unit) {
        val dentro = ips.toSet(); val vio = ConcurrentHashMap.newKeySet<Int>()
        if (r.ip in dentro) { arriba(r.ip, "propio", r); vio += r.ip }
        val otros = ips.filter { it != r.ip }; val locales = otros.filter { r.dentro(it) }
        val voces = if (tipo != Tipo.ARP && tipo != Tipo.PING && locales.isNotEmpty()) thread { anuncios(r, locales.toSet(), 2500, corta) } else null
        if (tipo != Tipo.ARP) r.ping(otros, 2, corta, suma) { ip, ms, ttl -> if (vio.add(ip)) { arriba(ip, "ICMP", r, ms, ttl); progresa(1) } }
        if (tipo != Tipo.PING) {
            val faltan = otros.filter { it !in vio }
            val cerca = faltan.filter { r.dentro(it) }; val lejos = faltan.filter { !r.dentro(it) }
            if (cerca.isNotEmpty() && !corta()) toque(r, cerca, corta) { progresa(1) }
            if (lejos.isNotEmpty() && !corta()) Motor(r::ata, corta, suma).corre(lejos, { DE_PING }, Velocidad.T4, reintentos = 1) { ip, _, e, _ -> if ((e == Estado.ABIERTO || e == Estado.CERRADO) && vio.add(ip)) arriba(ip, "TCP", r) }
        }
        voces?.join()
    }

    // ------------------------------------------------------------------ escaneo
    fun escanea(c: Context, r: Red, p: Pedido) {
        if (escaneando) return
        escaneando = true; para = false; ultimo = p; ini = SystemClock.elapsedRealtime(); hecho = 0; total = 0; val app = c.applicationContext
        thread(name = "escaneo") {
            try { trabaja(r, p) } catch (e: Exception) { di("error", "El escaneo se cortó: ${e.message}") }
            duro = SystemClock.elapsedRealtime() - ini; val mios = p.ips.toSet(); val l = hosts.values.filter { it.ip in mios }
            fase = if (para) "Detenido" else "Terminado"; di(if (para) "scan.stop" else "scan.done", fmt("%d IP, %d activos, %d puertos abiertos en %.1f s", p.ips.size, l.count { it.vivo && !it.perdido }, l.sumOf { it.abiertos.size }, duro / 1000.0))
            escaneando = false; guarda(app); toca()
        }
    }
    fun detiene() { if (escaneando) { para = true; fase = "Deteniendo…"; toca() } }

    private fun trabaja(r: Red, p: Pedido) {
        val corta = { para }
        fun paso(t: String, n: Long) { fase = t; hecho = 0; total = n; di("scan.phase", t) }
        di("scan.start", comando(p.tipo, p.vel, p.puertosTxt, p.sinPing, p.texto))
        if (p.tipo == Tipo.LISTA) { paso("Buscando nombres", 0); val l = p.ips.map { host(it) }; l.chunked(256).forEach { nombresDns(r, it, corta) }; return }
        // Se vuelve a mirar de cero lo que se va a escanear
        for (ip in p.ips) hosts[ip]?.let { it.vivo = false; it.perdido = false; it.metodos.clear() }
        if (p.sinPing && !p.tipo.soloHosts) { p.ips.forEach { if (it == r.ip) arriba(it, "propio", r) } } else { paso("Buscando equipos", p.ips.size.toLong()); descubre(r, p.ips, p.tipo, corta) { hecho += it } }
        if (!para) p.ips.forEach { ip -> hosts[ip]?.let { if (!it.vivo && it.visto > 0) it.perdido = true } }
        val vivos = if (p.sinPing) p.ips else p.ips.filter { hosts[it]?.vivo == true }
        if (p.puertos.isNotEmpty() && vivos.isNotEmpty() && !para) {
            if (p.tipo == Tipo.UDP) udp(r, p, vivos, corta) { paso(it, vivos.size.toLong() * p.puertos.size) } else tcp(r, p, vivos, corta, ::paso)
        }
        val l = p.ips.mapNotNull { hosts[it] }.filter { it.vivo }
        if (!para && l.isNotEmpty() && p.tipo != Tipo.PING && p.tipo != Tipo.ARP) { paso("Buscando nombres", 0); l.chunked(256).forEach { nombres(r, it, 1200, corta) } }
        if (p.tipo.conVersiones && !para) {
            val t = l.flatMap { h -> h.abiertos.filter { !it.udp }.map { h to it } }; paso("Averiguando servicios", t.size.toLong()); val pool = Executors.newFixedThreadPool(8); val n = AtomicInteger()
            t.map { (h, x) -> pool.submit { if (!para) { r.averigua(h.ip, x, h); if (x.version.isNotEmpty()) di("svc.found", "${h.texto}:${x.num} ${x.servicio}  ${x.version}") }; hecho = n.incrementAndGet().toLong() } }.forEach { it.get() }; pool.shutdown()
        }
    }
    private fun nombresDns(r: Red, l: List<Host>, corta: () -> Boolean) { val d = r.dns.firstOrNull() ?: return; r.pregunta(l.mapIndexed { i, h -> Triple(preguntaDns(listOf(inversa(h.ip)), id = i, recursiva = true), d, 53) }, 2000, corta) { _, b -> if (b.size > 12) l.getOrNull(u16(b, 0))?.let { h -> leerDns(b).firstOrNull { it.tipo == 12 }?.let { h.dns = limpia(it.destino(), 80); di("name", "${h.texto} es ${h.dns}") } } } }

    private fun tcp(r: Red, p: Pedido, vivos: List<Int>, corta: () -> Boolean, paso: (String, Long) -> Unit) {
        paso("Escaneando puertos", vivos.size.toLong() * p.puertos.size)
        for (ip in vivos) hosts[ip]?.let { h -> h.puertos.values.removeAll { !it.udp }; h.cerrados = 0; h.filtrados = 0; h.inferidos = 0 }
        val mudos = HashMap<Int, ArrayList<Int>>(); val m = Motor(r::ata, corta, suma); val t0 = SystemClock.elapsedRealtime()
        fun abre(ip: Int, n: Int) { if (hosts[ip]?.vivo != true) arriba(ip, "TCP", r); val h = host(ip); h.pon(Puerto(n, false, Estado.ABIERTO)); di("port.open", "${h.texto}:$n ${servicio(n)}") }
        m.corre(vivos, { p.puertos }, p.vel, { hosts[it]?.ms ?: -1 }) { ip, n, e, _ ->
            hecho++
            when (e) { Estado.ABIERTO -> abre(ip, n); Estado.CERRADO -> { if (hosts[ip]?.vivo != true) arriba(ip, "TCP", r); host(ip).cerrados++ }; Estado.SIN_RUTA -> {}; else -> { mudos.getOrPut(ip) { ArrayList() } += n; if (hosts[ip] != null || !p.sinPing) host(ip).filtrados++ } }
        }
        // Muchos equipos limitan cuántos «cerrado» mandan por segundo: con una muestra lenta se ve si callan por eso
        for ((ip, l) in mudos) { val h = hosts[ip] ?: continue
            if (para) break
            if (l.size < 24 || h.cerrados == 0) continue
            val muestra = l.shuffled().take(12).toIntArray(); var cerr = 0
            Motor(r::ata, corta, suma).corre(listOf(ip), { muestra }, Velocidad.T2, reintentos = 1, fija = 700, ventana = 2) { _, n, e, _ -> if (e == Estado.CERRADO) cerr++ else if (e == Estado.ABIERTO) { abre(ip, n); h.filtrados-- } }
            if (cerr < 9 || para) continue
            val comunes = l.filter { it in TOP_TCP && it !in muestra }.toIntArray(); var ciertos = 0
            Motor(r::ata, corta, suma).corre(listOf(ip), { comunes }, Velocidad.T2, reintentos = 1, fija = 700, ventana = 4) { _, n, e, _ -> if (e == Estado.ABIERTO) { abre(ip, n); h.filtrados-- } else if (e == Estado.FILTRADO) ciertos++ }
            h.inferidos = h.filtrados - ciertos; h.filtrados = ciertos; di("scan.ratelimit", "${h.texto} limita sus respuestas: ${h.inferidos} puertos callados se cuentan como cerrados")
        }
        val s = maxOf(1, SystemClock.elapsedRealtime() - t0) / 1000.0; di("scan.stats", fmt("%d sondas en %.1f s (%.0f/s), %d reintentos, %d abiertos rescatados", m.enviadas, s, m.enviadas / s, m.reintentadas, m.perdidas))
    }
    private fun udp(r: Red, p: Pedido, vivos: List<Int>, corta: () -> Boolean, paso: (String) -> Unit) {
        paso("Escaneando UDP"); val pool = Executors.newFixedThreadPool(48); val n = AtomicLong()
        for (ip in vivos) hosts[ip]?.let { h -> h.puertos.values.removeAll { it.udp }; h.udpCerrados = 0; h.udpMudos = 0 }
        p.puertos.flatMap { q -> vivos.map { ip -> pool.submit { if (!para) {
            val (e, b) = r.udp(ip, q, 1000, corta, suma); val h = hosts[ip] ?: if (e != Estado.ABIERTO_FILTRADO) host(ip) else null
            if (h != null) { if (e != Estado.ABIERTO_FILTRADO && !h.vivo) arriba(ip, "UDP", r)
                when (e) { Estado.ABIERTO -> { h.pon(Puerto(q, true, e).also { it.version = diceUdp(q, b) }); if (q == 137) leerNetbios(b, h); di("port.open", "${h.texto}:$q/udp ${servicio(q, true)}  ${diceUdp(q, b)}") }; Estado.CERRADO -> synchronized(h) { h.udpCerrados++ }; else -> synchronized(h) { h.udpMudos++ } } }
        }; hecho = n.incrementAndGet() } } }.forEach { it.get() }
        pool.shutdown()
    }

    // ------------------------------------------------------------------ recon: vigila la red mientras la app está abierta
    fun recon(si: Boolean, r: Red?) {
        if (si == recon) return
        recon = si; paraRecon = !si; toca()
        if (!si) { di("recon", "Recon apagado"); return }
        if (r == null) { recon = false; return }
        nuevos = 0; idos = 0; vuelta = 0; di("recon", "Vigilando ${r.barrible}: aviso si alguien entra o se va"); val yo = Any(); turno = yo
        thread(name = "recon") {
            val corta = { paraRecon || turno !== yo }; val ips = objetivos(r.barrible) { null }.filter { it != r.ip }; var aviso = SystemClock.elapsedRealtime()
            arriba(r.ip, "propio", r)
            while (!corta()) {
                if (!escaneando) {
                    vuelta++; val vio = ConcurrentHashMap.newKeySet<Int>(); val t = SystemClock.elapsedRealtime(); val antes = hosts.values.filter { it.vivo }.map { it.ip }.toSet()
                    val a = thread { anuncios(r, ips.toSet(), 2000, corta) }
                    r.ping(ips, 2, corta, suma) { ip, ms, ttl -> vio += ip; arriba(ip, "ICMP", r, ms, ttl) }
                    if (!corta() && !escaneando) toque(r, ips.filter { it !in vio }, { corta() || escaneando })
                    a.join()
                    val nuevosHoy = hosts.values.filter { it.vivo && it.ip !in antes && !it.yo }; if (!corta()) nombres(r, nuevosHoy, 1000, corta)
                    if (!corta() && !escaneando) for (h in hosts.values) if (h.vivo && !h.perdido && !h.yo && r.dentro(h.ip) && SystemClock.elapsedRealtime() - h.visto > 75_000) { h.perdido = true; idos++; di("endpoint.lost", "${h.texto} ${h.nombre} ya no responde") }
                    if (vuelta == 1) di("recon", "Primera pasada lista: ${hosts.values.count { it.vivo && !it.perdido }} equipos. Desde ahora aviso de los cambios")
                    if (SystemClock.elapsedRealtime() - aviso > 60_000) { aviso = SystemClock.elapsedRealtime(); di("ticker", "${hosts.values.count { it.vivo && !it.perdido }} en línea, +$nuevos -$idos") }
                    while (!corta() && SystemClock.elapsedRealtime() - t < 25_000) Thread.sleep(200)
                } else Thread.sleep(300)
            }
        }
    }
    @Volatile private var turno: Any? = null

    // ------------------------------------------------------------------ ping y ruta a un equipo, con el ping del sistema
    fun ping(ip: String) = orden("ping", "-c", "5", "-W", "2", "-n", ip) { l -> Regex("time=([0-9.]+)").find(l)?.let { "$ip  ${it.groupValues[1]} ms  ${Regex("ttl=\\d+").find(l)?.value.orEmpty()}" } ?: l.takeIf { "packets" in it || "rtt" in it || it.startsWith("ping:") } }
    fun ruta(ip: String) { thread { di("trace", "Ruta hasta $ip"); for (s in 1..20) { val l = corre("-c", "1", "-W", "1", "-n", "-t", "$s", ip); val de = l.firstNotNullOfOrNull { Regex("[Ff]rom ([0-9.]+)").find(it) }?.groupValues?.get(1)?.trimEnd('.'); di("trace", fmt("%2d  %s", s, de ?: "*")); if (de == ip) return@thread }; di("trace", "Fin: no se llegó en 20 saltos") } }
    private fun orden(tag: String, vararg a: String, pinta: (String) -> String?) { thread { corre(*a) { l -> pinta(l)?.let { di(tag, it) } } } }
    private fun corre(vararg a: String, cada: (String) -> Unit = {}): List<String> = try { val p = ProcessBuilder("/system/bin/ping", *a).redirectErrorStream(true).start(); val r = ArrayList<String>(); p.inputStream.bufferedReader().forEachLine { r += it; cada(it) }; p.waitFor(); r } catch (e: IOException) { listOf("ping: ${e.message}") }
}
