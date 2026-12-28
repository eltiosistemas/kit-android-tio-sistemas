// Lectura de datos del teléfono (equivale a sistema.h, procesos.h, discos.h y red.h)
package com.tiosistemas.monitorsistema

import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.app.usage.StorageStatsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.os.StatFs
import android.os.SystemClock
import android.os.storage.StorageManager
import java.io.File
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Calendar
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class Historial {
    val v = DoubleArray(HIST_N)
    fun mete(x: Double) { System.arraycopy(v, 1, v, 0, HIST_N - 1); v[HIST_N - 1] = x }
    val ultimo get() = v[HIST_N - 1]
}

class Bateria(
    val pct: Int, val cargando: Boolean, val fuente: String, val temp: Double, val volt: Double,
    val salud: String, val saludMala: Boolean, val tecnologia: String, val mA: Double?, val ciclos: Int,
)

class Unidad(val nombre: String, val total: Long, val libre: Long) {
    val pct get() = if (total > 0) (total - libre) * 100.0 / total else 0.0
}

/** Muestreo de cada segundo. tomar() se llama desde un hilo; la interfaz solo lee. */
class Sistema(private val c: Context) {
    val nucleos = Runtime.getRuntime().availableProcessors()
    var cpu = -1.0; private set          // -1 = no se puede leer
    var cpuReal = false; private set     // true = uso real; false = estimado por frecuencia
    var frecuencias = ""; private set
    var ramTotal = 0L; private set
    var ramLibre = 0L; private set
    var ramBaja = false; private set
    var bajada = 0.0; private set
    var subida = 0.0; private set
    var totBajada = 0L; private set
    var totSubida = 0L; private set
    @Volatile var bateria: Bateria? = null; private set
    @Volatile var unidades: List<Unidad> = emptyList(); private set
    val hCpu = Historial(); val hRam = Historial(); val hBaja = Historial(); val hSube = Historial()

    private var antRx = -1L; private var antTx = -1L; private var antT = 0L
    private var antOcio = -1L; private var antTot = 0L
    private var n = 0

    val ramPct get() = if (ramTotal > 0) (ramTotal - ramLibre) * 100.0 / ramTotal else 0.0

    fun tomar() {
        leerCpu()
        val mi = ActivityManager.MemoryInfo()
        (c.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mi)
        ramTotal = mi.totalMem; ramLibre = mi.availMem; ramBaja = mi.lowMemory
        hRam.mete(ramPct)

        val rx = TrafficStats.getTotalRxBytes(); val tx = TrafficStats.getTotalTxBytes()
        val t = SystemClock.elapsedRealtime()
        if (antRx >= 0 && rx >= antRx && tx >= antTx) {
            val s = ((t - antT) / 1000.0).coerceAtLeast(0.05)
            bajada = (rx - antRx) / s; subida = (tx - antTx) / s
            totBajada += rx - antRx; totSubida += tx - antTx
            hBaja.mete(bajada); hSube.mete(subida)
        }
        antRx = rx; antTx = tx; antT = t
        if (n++ % 5 == 0) { bateria = leerBateria(c); unidades = leerUnidades(c) }
    }

    private fun num(f: String) = try { File(f).readText().trim().toLong() } catch (_: Exception) { -1L }

    private fun leerCpu() {
        // Uso real: solo Android 7 o anterior deja leer /proc/stat
        try {
            val v = File("/proc/stat").useLines { it.first() }.split(' ').filter { it.isNotEmpty() }.drop(1).take(8).map { it.toLong() }
            val ocio = v[3] + v[4]; val tot = v.sum()
            if (antOcio >= 0 && tot > antTot) {
                cpu = (100.0 * (1 - (ocio - antOcio).toDouble() / (tot - antTot))).coerceIn(0.0, 100.0)
                cpuReal = true
                hCpu.mete(cpu)
            }
            antOcio = ocio; antTot = tot
            return
        } catch (_: Exception) { }
        // Después: a qué velocidad van los núcleos (0 % = al mínimo, 100 % = al máximo)
        var suma = 0.0; var cuantos = 0
        val grupos = LinkedHashMap<String, Int>()
        for (i in 0 until nucleos) {
            val d = "/sys/devices/system/cpu/cpu$i/cpufreq/"
            val act = num(d + "scaling_cur_freq"); val max = num(d + "cpuinfo_max_freq"); val min = num(d + "cpuinfo_min_freq")
            if (act < 0 || max <= 0) continue
            val m = min.coerceAtLeast(0)
            suma += if (max > m) ((act - m) * 100.0 / (max - m)).coerceIn(0.0, 100.0) else 100.0
            cuantos++
            val k = fmt("%.2f GHz", act / 1e6)
            grupos[k] = (grupos[k] ?: 0) + 1
        }
        if (cuantos > 0) {
            cpu = suma / cuantos
            frecuencias = grupos.entries.joinToString("  ·  ") { "${it.value}× ${it.key}" }
            hCpu.mete(cpu)
        } else cpu = -1.0
    }
}

fun leerBateria(c: Context): Bateria? {
    val i = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
    fun e(k: String) = i.getIntExtra(k, -1)
    val estado = e(BatteryManager.EXTRA_STATUS)
    val s = e(BatteryManager.EXTRA_HEALTH)
    val salud = when (s) {
        BatteryManager.BATTERY_HEALTH_GOOD -> "BUENA"
        BatteryManager.BATTERY_HEALTH_OVERHEAT -> "SOBRECALENTADA"
        BatteryManager.BATTERY_HEALTH_DEAD -> "AGOTADA"
        BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "SOBREVOLTAJE"
        BatteryManager.BATTERY_HEALTH_COLD -> "MUY FRÍA"
        BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "CON FALLO"
        else -> "Desconocida"
    }
    val ua = (c.getSystemService(Context.BATTERY_SERVICE) as BatteryManager).getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
    return Bateria(
        pct = e(BatteryManager.EXTRA_LEVEL) * 100 / e(BatteryManager.EXTRA_SCALE).coerceAtLeast(1),
        cargando = estado == BatteryManager.BATTERY_STATUS_CHARGING || estado == BatteryManager.BATTERY_STATUS_FULL,
        fuente = when (e(BatteryManager.EXTRA_PLUGGED)) {
            BatteryManager.BATTERY_PLUGGED_AC -> "cargador"; BatteryManager.BATTERY_PLUGGED_USB -> "USB"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "inalámbrica"; else -> "batería"
        },
        temp = e(BatteryManager.EXTRA_TEMPERATURE) / 10.0,
        volt = e(BatteryManager.EXTRA_VOLTAGE) / 1000.0,
        salud = salud,
        saludMala = s != BatteryManager.BATTERY_HEALTH_GOOD && salud != "Desconocida",
        tecnologia = i.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY).orEmpty(),
        mA = if (ua == Int.MIN_VALUE || ua == 0) null else ua / 1000.0,
        ciclos = if (Build.VERSION.SDK_INT >= 34) e(BatteryManager.EXTRA_CYCLE_COUNT) else -1,
    )
}

fun leerUnidades(c: Context): List<Unidad> {
    val l = ArrayList<Unidad>()
    try {
        if (Build.VERSION.SDK_INT >= 26) {
            val m = c.getSystemService(Context.STORAGE_STATS_SERVICE) as StorageStatsManager
            l.add(Unidad("Memoria interna", m.getTotalBytes(StorageManager.UUID_DEFAULT), m.getFreeBytes(StorageManager.UUID_DEFAULT)))
        }
    } catch (_: Exception) { }
    if (l.isEmpty()) StatFs(c.filesDir.path).let { l.add(Unidad("Memoria interna", it.totalBytes, it.availableBytes)) }
    c.getExternalFilesDirs(null).drop(1).filterNotNull().forEachIndexed { i, f ->
        try { StatFs(f.path).let { l.add(Unidad("Tarjeta SD / USB ${i + 1}", it.totalBytes, it.availableBytes)) } } catch (_: Exception) { }
    }
    return l
}

/** Estado térmico según Android: texto y si conviene avisar. */
fun estadoTermico(c: Context): Pair<String, Boolean>? {
    if (Build.VERSION.SDK_INT < 29) return null
    return when ((c.getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus) {
        PowerManager.THERMAL_STATUS_NONE -> "Normal" to false
        PowerManager.THERMAL_STATUS_LIGHT -> "Algo tibio" to false
        PowerManager.THERMAL_STATUS_MODERATE -> "Caliente: Android ya baja el rendimiento" to true
        else -> "MUY CALIENTE" to true
    }
}

@Suppress("DEPRECATION")
fun tieneAccesoUso(c: Context): Boolean {
    val m = c.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
    val r = if (Build.VERSION.SDK_INT >= 29) m.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName)
            else m.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName)
    return r == AppOpsManager.MODE_ALLOWED
}

fun inicioDia(diasAtras: Int): Long = Calendar.getInstance().apply {
    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    add(Calendar.DAY_OF_YEAR, -diasAtras)
}.timeInMillis

@Suppress("DEPRECATION")
private fun usoHoy(c: Context): Map<String, Long> {
    val desde = inicioDia(0); val hasta = System.currentTimeMillis()
    val q = (c.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager).queryEvents(desde, hasta) ?: return emptyMap()
    val l = ArrayList<EventoUso>()
    while (q.hasNextEvent()) {
        val e = UsageEvents.Event()
        q.getNextEvent(e)
        when (e.eventType) {
            UsageEvents.Event.MOVE_TO_FOREGROUND -> l.add(EventoUso(e.packageName, e.className.orEmpty(), true, e.timeStamp))
            UsageEvents.Event.MOVE_TO_BACKGROUND -> l.add(EventoUso(e.packageName, e.className.orEmpty(), false, e.timeStamp))
            16, 26 -> l.add(EventoUso("", "", false, e.timeStamp))   // SCREEN_NON_INTERACTIVE, DEVICE_SHUTDOWN
        }
    }
    return tiempoEnUso(l, desde, hasta)
}

/** Bytes (bajada, subida) por UID desde una fecha. Vacío si no hay acceso. */
@Suppress("DEPRECATION")
private fun datosPorUid(c: Context, desde: Long): Map<Int, LongArray> {
    val r = HashMap<Int, LongArray>()
    if (Build.VERSION.SDK_INT < 23) return r
    val m = c.getSystemService(Context.NETWORK_STATS_SERVICE) as NetworkStatsManager
    for ((i, tipo) in intArrayOf(ConnectivityManager.TYPE_WIFI, ConnectivityManager.TYPE_MOBILE).withIndex()) {
        try {
            val s = m.querySummary(tipo, null, desde, System.currentTimeMillis()) ?: continue
            val b = NetworkStats.Bucket()
            while (s.hasNextBucket()) {
                s.getNextBucket(b)
                val a = r.getOrPut(b.uid) { LongArray(4) }   // wifi ↓↑, móvil ↓↑
                a[i * 2] += b.rxBytes; a[i * 2 + 1] += b.txBytes
            }
            s.close()
        } catch (_: Exception) { }
    }
    return r
}

@Suppress("DEPRECATION")
private fun instaladas(c: Context): List<ApplicationInfo> = c.packageManager.getInstalledApplications(0)

fun filasApps(c: Context, conSistema: Boolean): List<Fila> {
    val pm = c.packageManager
    val acceso = tieneAccesoUso(c)
    val uso = if (acceso) usoHoy(c) else emptyMap()
    val ssm = if (acceso && Build.VERSION.SDK_INT >= 26) c.getSystemService(Context.STORAGE_STATS_SERVICE) as StorageStatsManager else null
    class A(val i: ApplicationInfo, val nombre: String, val ms: Long, val tam: Long, val det: String)
    val l = instaladas(c).filter { conSistema || !deSistema(it) || (uso[it.packageName] ?: 0) > 0 }.map { a ->
        var tam = try { File(a.sourceDir).length() } catch (_: Exception) { 0L }
        var det = ""
        if (ssm != null && Build.VERSION.SDK_INT >= 26) try {
            val s = ssm.queryStatsForPackage(a.storageUuid, a.packageName, Process.myUserHandle())
            tam = s.appBytes + s.dataBytes
            det = "App ${bytes(s.appBytes)}  ·  datos ${bytes(s.dataBytes)} (caché ${bytes(s.cacheBytes)})"
        } catch (_: Exception) { }
        A(a, pm.getApplicationLabel(a).toString(), uso[a.packageName] ?: 0, tam, det)
    }
    val maxMs = l.maxOfOrNull { it.ms }?.coerceAtLeast(1) ?: 1
    val maxTam = l.maxOfOrNull { it.tam }?.coerceAtLeast(1) ?: 1
    return l.map {
        val sis = if (deSistema(it.i)) "sistema  ·  " else ""
        Fila(
            titulo = it.nombre,
            sub = sis + bytes(it.tam) + "  ·  " + it.i.packageName,
            valor = if (!acceso) bytes(it.tam) else if (it.ms > 0) duracion(it.ms) else "",
            color = if (it.ms >= 3_600_000) K_ORANGE else if (it.ms > 0) K_GREEN else K_BLUE,
            barra = if (acceso) it.ms.toDouble() / maxMs else it.tam.toDouble() / maxTam,
            pkg = it.i.packageName,
            orden = doubleArrayOf((if (acceso) it.ms else it.tam).toDouble(), it.tam.toDouble()),
            detalle = it.det,
        )
    }
}

fun filasRed(c: Context, dias: Int): List<Fila> {
    if (!tieneAccesoUso(c)) return emptyList()
    val pm = c.packageManager
    val porUid = instaladas(c).groupBy { it.uid }
    val datos = datosPorUid(c, inicioDia(dias)).filter { it.value.sum() > 0 }
    val total = datos.values.sumOf { it.sum() }.coerceAtLeast(1)
    return datos.map { (uid, d) ->
        val apps = porUid[uid].orEmpty()
        val nombre = when {
            uid == NetworkStats.Bucket.UID_REMOVED -> "Apps desinstaladas"
            uid == NetworkStats.Bucket.UID_TETHERING -> "Internet compartido (zona Wi-Fi)"
            uid == Process.SYSTEM_UID -> "Sistema Android"
            uid == 0 -> "Núcleo del sistema (root)"
            apps.isEmpty() -> "UID $uid"
            else -> pm.getApplicationLabel(apps.firstOrNull { pm.getLaunchIntentForPackage(it.packageName) != null } ?: apps[0]).toString() +
                    if (apps.size > 1) " (+${apps.size - 1})" else ""
        }
        val sum = d.sum()
        val p = sum * 100.0 / total
        Fila(
            titulo = nombre,
            sub = "▼ ${bytes(d[0] + d[2])}   ▲ ${bytes(d[1] + d[3])}\nWi-Fi ${bytes(d[0] + d[1])}  ·  móvil ${bytes(d[2] + d[3])}",
            valor = bytes(sum) + fmt("\n%.1f %%", p),
            color = if (p >= 30) K_ORANGE else K_GREEN,
            barra = p / 100,
            pkg = if (uid == Process.SYSTEM_UID) null else apps.firstOrNull()?.packageName,
            orden = doubleArrayOf(sum.toDouble(), (d[2] + d[3]).toDouble(), (d[1] + d[3]).toDouble()),
        )
    }
}

fun filasDiscos(c: Context): List<Fila> {
    val l = ArrayList<Fila>()
    for (u in leerUnidades(c)) l.add(Fila(
        titulo = u.nombre,
        sub = "usado ${bytes(u.total - u.libre)} de ${bytes(u.total)}  ·  libre ${bytes(u.libre)}",
        valor = fmt("%.1f %%\n", u.pct) + nivelTexto(u.pct, 80.0, 90.0),
        color = nivelColor(u.pct, 80.0, 90.0), barra = u.pct / 100, colorTitulo = K_CYAN,
    ))
    leerBateria(c)?.let { b ->
        l.add(Fila("Batería", (if (b.cargando) "cargando (${b.fuente})" else "usando la batería") +
            (if (b.tecnologia.isNotEmpty()) "  ·  ${b.tecnologia}" else ""), "${b.pct} %",
            if (b.pct <= 15) K_RED else if (b.pct <= 30) K_ORANGE else K_GREEN, b.pct / 100.0, colorTitulo = K_CYAN))
        l.add(Fila("Salud de la batería", "según Android" + if (b.ciclos > 0) "  ·  ${b.ciclos} ciclos de carga" else "", b.salud,
            if (b.saludMala) K_RED else if (b.salud == "BUENA") K_GREEN else K_DIM))
        l.add(Fila("Temperatura de la batería", "normal < 40 °C  ·  CALIENTE desde 45 °C", fmt("%.1f °C", b.temp), nivelColor(b.temp, 40.0, 45.0)))
        l.add(Fila("Voltaje y corriente", "", fmt("%.2f V", b.volt) + (b.mA?.let { fmt("\n%.0f mA", it) } ?: ""), K_TEXT2))
    }
    estadoTermico(c)?.let { (t, mal) -> l.add(Fila("Temperatura del teléfono", "estado que informa Android", t, if (mal) K_RED else K_GREEN)) }
    l.add(Fila("RAM instalada", "la que ve Android", bytes(ActivityManager.MemoryInfo().also {
        (c.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it) }.totalMem), K_BLUE))
    return l
}

// ---------------------------------------------------------------------
//  Conexiones: redes activas y puertos TCP abiertos en este teléfono
// ---------------------------------------------------------------------
@Suppress("DEPRECATION")
fun filasRedes(c: Context): List<Fila> {
    val cm = c.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    // Algunos sistemas (GrapheneOS) no dicen cuál es la activa: si solo hay una con internet, es esa
    val activa = (if (Build.VERSION.SDK_INT >= 23) cm.activeNetwork else null)
        ?: cm.allNetworks.singleOrNull { cm.getNetworkCapabilities(it)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true }
    return cm.allNetworks.mapNotNull { n ->
        val cap = cm.getNetworkCapabilities(n) ?: return@mapNotNull null
        val lp = cm.getLinkProperties(n) ?: return@mapNotNull null
        val tipo = when {
            cap.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            cap.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Datos móviles"
            cap.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Cable"
            cap.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) -> "Bluetooth"
            else -> "Red"
        }
        val internet = Build.VERSION.SDK_INT < 23 || cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        val s = StringBuilder("Interfaz ${lp.interfaceName}")
        lp.linkAddresses.forEach { s.append("\nIP  ${it.address.hostAddress}/${it.prefixLength}") }
        lp.routes.filter { it.isDefaultRoute }.mapNotNull { it.gateway }.filter { !it.isAnyLocalAddress }.distinct()
            .forEach { s.append("\nPuerta de enlace  ${it.hostAddress}") }
        if (lp.dnsServers.isNotEmpty()) s.append("\nDNS  " + lp.dnsServers.joinToString(", ") { it.hostAddress.orEmpty() })
        if (Build.VERSION.SDK_INT >= 28 && lp.isPrivateDnsActive) s.append("\nDNS privado activo ${lp.privateDnsServerName.orEmpty()}")
        s.append("\nCapacidad estimada  ▼ ${cap.linkDownstreamBandwidthKbps / 1000} Mbps  ▲ ${cap.linkUpstreamBandwidthKbps / 1000} Mbps")
        Fila(tipo + if (n == activa) "  (en uso)" else "", s.toString(), if (internet) "con internet" else "sin internet",
            if (internet) K_GREEN else K_ORANGE, colorTitulo = K_CYAN)
    }
}

private fun abierto(ip: InetAddress, puerto: Int, espera: Int): Boolean {
    repeat(3) {
        try {
            Socket().use { s ->
                s.connect(InetSocketAddress(ip, puerto), espera)
                // Un socket local puede conectarse consigo mismo por azar: no cuenta
                if (s.localPort != puerto) return true
            }
        } catch (_: Exception) { return false }
    }
    return false
}

@Suppress("DEPRECATION")
fun ipLocal(c: Context): InetAddress? {
    val cm = c.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    return cm.allNetworks.filter { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
        .flatMap { cm.getLinkProperties(it)?.linkAddresses.orEmpty() }.map { it.address }.firstOrNull { it is Inet4Address }
}

/** Si Android deja reservar el puerto, nadie lo usa: descarta rápido casi todos. */
private fun libre(puerto: Int): Boolean = try {
    Socket().use { it.reuseAddress = false; it.bind(InetSocketAddress(puerto)) }
    true
} catch (_: Exception) { false }

/** Prueba los 65535 puertos TCP de este mismo teléfono (no toca otros equipos). */
fun filasPuertos(c: Context, progreso: (Int) -> Unit): List<Fila> {
    val local = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
    val local6 = InetAddress.getByName("::1")
    val wifi = ipLocal(c)
    val pool = Executors.newFixedThreadPool(8)
    val hallados = java.util.TreeMap<Int, Boolean>()
    val hechos = AtomicInteger()
    val bloque = 512
    for (ini in 1..65535 step bloque) pool.execute {
        for (p in ini..minOf(ini + bloque - 1, 65535)) {
            if (libre(p)) continue
            val red = wifi != null && abierto(wifi, p, 300)
            if (red || abierto(local, p, 300) || abierto(local6, p, 300)) synchronized(hallados) { hallados[p] = red }
        }
        progreso(hechos.addAndGet(bloque) * 100 / 65536)
    }
    pool.shutdown()
    pool.awaitTermination(3, TimeUnit.MINUTES)
    pool.shutdownNow()
    return synchronized(hallados) { hallados.map { (p, red) ->
        Fila("Puerto TCP $p", nombrePuerto(p).ifEmpty { "servicio desconocido" },
            if (red) "accesible\ndesde la red" else "solo este\nteléfono", if (red) K_ORANGE else K_GREEN, colorTitulo = K_YELLOW)
    } }
}
