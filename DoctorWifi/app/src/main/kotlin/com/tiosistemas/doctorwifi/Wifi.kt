// Lo que se lee de Android: la señal, las redes vecinas y las pruebas de red, siempre por la Wi‑Fi (no por datos ni VPN)
package com.tiosistemas.doctorwifi

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.SystemClock
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import kotlin.math.abs

class Lectura(val dbm: Int, val mhz: Int, val enlace: Int, val nombre: String?, val antena: String?, val wpa: String = "")
class Vecina(val nombre: String, val dbm: Int, val mhz: Int, val ancho: Int, val abierta: Boolean, val mia: Boolean)

@Suppress("DEPRECATION")
class Wifi(private val c: Context) {
    private val wm = c.applicationContext.getSystemService(WifiManager::class.java)
    private val cm = c.getSystemService(ConnectivityManager::class.java)
    @Volatile var red: Network? = null; private set
    private val oye = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(n: Network) { red = n }
        override fun onLost(n: Network) { if (red == n) red = null }
    }
    // Lo normal en un pedido es «que no sea VPN»: se mide la Wi‑Fi de verdad aunque haya una VPN puesta
    fun empieza() = cm.registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), oye)
    fun para() { try { cm.unregisterNetworkCallback(oye) } catch (_: IllegalArgumentException) {}; red = null }

    fun conPermiso() = c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    fun ubicacionEncendida() = c.getSystemService(LocationManager::class.java).let { if (android.os.Build.VERSION.SDK_INT >= 28) it.isLocationEnabled else it.isProviderEnabled(LocationManager.GPS_PROVIDER) || it.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }

    fun lee(): Lectura? {
        if (red == null) return null
        val i = wm.connectionInfo ?: return null
        if (i.rssi !in -120..-1 || i.networkId == -1 && i.linkSpeed <= 0) return null
        val n = i.ssid?.trim('"')?.takeIf { it.isNotEmpty() && it != "<unknown ssid>" }
        return Lectura(i.rssi, i.frequency, i.linkSpeed, n, i.bssid?.takeIf { it != "02:00:00:00:00:00" }, if (android.os.Build.VERSION.SDK_INT >= 31) when (i.currentSecurityType) { 0 -> "Abierta"; 1 -> "WEP"; 2, 3 -> "WPA2"; 4, 5, 9 -> "WPA3"; 6 -> "OWE"; else -> "" } else "")
    }

    // ------------------------------------------------------------- redes vecinas
    private val turnos = Turnos(); private var leidos = emptyMap<String, Punto>()
    /** Segundos que faltan para poder escanear otra vez; 0 si se pudo empezar ahora. */
    fun busca(): Int {
        if (!conPermiso()) return 0
        val t = SystemClock.elapsedRealtime(); val f = turnos.falta(t); if (f > 0) return (f / 1000).toInt() + 1
        return try { if (wm.startScan()) { turnos.usa(t); 0 } else 30 } catch (_: SecurityException) { 0 }
    }
    fun encendida() = wm.isWifiEnabled
    /** Todo lo que anuncia cada punto de acceso, o null si falta permiso o ubicación. */
    fun puntos(): List<Punto>? {
        if (!conPermiso() || !ubicacionEncendida()) return null
        return try { wm.scanResults } catch (_: SecurityException) { return null }.filter { it.BSSID != null }.map { s ->
            leidos[s.BSSID]?.takeIf { it.visto == s.timestamp / 1000 && it.dbm == s.level }?.let { return@map it } // sin novedad: no se lee otra vez
            val nuevo = android.os.Build.VERSION.SDK_INT >= 30
            val l = if (nuevo) s.informationElements.map { e -> Trozo(e.id, e.idExt, e.bytes.let { b -> ByteArray(b.remaining()).also { x -> b.get(x) } }) } else emptyList()
            Punto(s.BSSID.uppercase(), s.SSID.orEmpty().filter { it.code >= 32 }, s.level, s.frequency, when (s.channelWidth) { 1 -> 40; 2 -> 80; 3, 4 -> 160; 5 -> 320; else -> 20 },
                Anuncio.lee(l, s.capabilities.orEmpty(), if (nuevo) s.wifiStandard.let { if (it == 8) 7 else it } else 0), s.timestamp / 1000, buildList {
                    if (s.centerFreq0 > 0 && s.channelWidth != 0) add("Centro del canal" to "${s.centerFreq0} MHz" + if (s.centerFreq1 > 0) " y ${s.centerFreq1} MHz" else "")
                    if (s.is80211mcResponder) add("Mide distancia (RTT)" to "sí"); if (s.isPasspointNetwork) add("Passpoint" to "sí")
                    s.operatorFriendlyName?.toString()?.takeIf { it.isNotEmpty() }?.let { add("Operador" to it) }; s.venueName?.toString()?.takeIf { it.isNotEmpty() }?.let { add("Lugar" to it) }
                    add("Resumen de Android" to s.capabilities.orEmpty())
                })
        }.also { l -> leidos = l.associateBy { it.mac.lowercase() } }
    }
    fun vecinas(): List<Vecina>? {
        if (!conPermiso() || !ubicacionEncendida()) return null
        val yo = lee()
        return try { wm.scanResults } catch (_: SecurityException) { return null }.map {
            Vecina(it.SSID.orEmpty(), it.level, it.frequency, when (it.channelWidth) { 1 -> 40; 2, 3, 4 -> 80; 5 -> 320; else -> 20 }, listOf("WPA", "WEP", "SAE", "OWE", "EAP").none { k -> k in it.capabilities }, it.BSSID == yo?.antena)
        }.sortedByDescending { it.dbm }
    }

    // ------------------------------------------------------------- pruebas (en otro hilo)
    private fun router(n: Network): InetAddress? = (cm.getLinkProperties(n) as LinkProperties?)?.routes?.filter { it.isDefaultRoute }?.mapNotNull { it.gateway }?.sortedBy { it !is Inet4Address }?.firstOrNull { !it.isAnyLocalAddress }

    /** Milisegundos hasta que contesta. Que rechace la conexión también es contestar. */
    private fun toca(n: Network, a: InetAddress, puerto: Int, tope: Int): Float? {
        val t = SystemClock.elapsedRealtimeNanos()
        fun ya() = (SystemClock.elapsedRealtimeNanos() - t) / 1e6f
        return try { Socket().use { n.bindSocket(it); it.connect(InetSocketAddress(a, puerto), tope) }; ya() } catch (e: ConnectException) {
            if (e.message?.contains("ECONNREFUSED") == true) ya() else null
        } catch (_: IOException) { null }
    }
    /** Con una VPN puesta, Android puede prohibir usar la Wi‑Fi por debajo de ella. */
    private fun tapada(n: Network): Boolean = try { Socket().use { n.bindSocket(it) }; false } catch (_: IOException) { true }
    /** A través de una VPN, conectar puede contestarlo la propia VPN: se mide un pedido web completo. */
    private fun porWeb(): Tanda {
        val r = List(9) {
            val t = SystemClock.elapsedRealtimeNanos()
            try {
                val h = URL("https://speed.cloudflare.com/__down?bytes=0").openConnection() as HttpURLConnection; h.connectTimeout = 3000; h.readTimeout = 3000; h.useCaches = false
                if (h.responseCode == 200) { h.inputStream.use { e -> while (e.read() >= 0) { /* vaciar deja la conexión abierta para la siguiente */ } }; (SystemClock.elapsedRealtimeNanos() - t) / 1e6f } else null
            } catch (_: IOException) { null }
        }.drop(1) // el primero abre la conexión
        val b = r.filterNotNull()
        return Tanda(b.sorted().getOrNull(b.size / 2), if (b.size > 1) b.zipWithNext { x, y -> abs(x - y) }.average().toFloat() else 0f, 1f - b.size / r.size.toFloat())
    }
    private class Tanda(val ms: Float?, val varia: Float, val fallos: Float)
    private fun tanda(n: Network, a: InetAddress, puerto: Int, veces: Int): Tanda {
        val r = List(veces) { toca(n, a, puerto, 1000).also { SystemClock.sleep(60) } }; val b = r.filterNotNull()
        return Tanda(b.sorted().getOrNull(b.size / 2), if (b.size > 1) b.zipWithNext { x, y -> abs(x - y) }.average().toFloat() else 0f, 1f - b.size / veces.toFloat())
    }

    /** [al] recibe lo que se va haciendo; [sigue] permite cancelar. */
    fun revisa(velocidad: Boolean, libre: () -> Int?, al: (String) -> Unit, sigue: () -> Boolean): Medidas? {
        val n = red ?: return null; val yo = lee() ?: return null
        al("Hablando con el router…")
        val vpn = tapada(n)
        val gw = if (vpn) null else router(n)
        // Cada router tiene abiertos unos puertos: se usa el primero que conteste. Si no contesta ninguno, no se le culpa.
        val pt = gw?.let { g -> listOf(53, 80, 443, 7).firstOrNull { toca(n, g, it, 700) != null } }
        val r = if (gw != null && pt != null) tanda(n, gw, pt, 12) else null
        if (!sigue()) return null
        al("Saliendo a internet…")
        val i = if (vpn) porWeb() else listOf("1.1.1.1", "8.8.8.8").map { InetAddress.getByName(it) }.firstOrNull { toca(n, it, 443, 1500) != null }?.let { tanda(n, it, 443, 12) }
        if (!sigue()) return null
        al("Buscando páginas…")
        val dns = listOf("www.wikipedia.org", "www.youtube.com", "www.google.com").mapNotNull { h -> val t = SystemClock.elapsedRealtimeNanos(); try { if (vpn) InetAddress.getAllByName(h) else n.getAllByName(h); (SystemClock.elapsedRealtimeNanos() - t) / 1e6f } catch (_: IOException) { null } }.sorted().let { it.getOrNull(it.size / 2) }
        var b: Float? = null; var s: Float? = null
        if (velocidad && i != null && sigue()) { al("Midiendo la bajada…"); b = caudal(if (vpn) null else n, false, sigue) { al("Bajando a ${Dictamen.mb(it)} Mb/s") } }
        if (b != null && sigue()) { al("Midiendo la subida…"); s = caudal(if (vpn) null else n, true, sigue) { al("Subiendo a ${Dictamen.mb(it)} Mb/s") } }
        if (!sigue()) return null
        val v = vecinas(); val mia = v?.firstOrNull { it.mia }; val fin = lee() ?: yo
        return Medidas(yo.dbm, fin.mhz, fin.enlace, r?.ms, r?.fallos ?: 0f, i?.ms, i?.varia ?: 0f, i?.fallos ?: 0f, dns, b, s,
            cm.getNetworkCapabilities(n)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) == true,
            v?.count { !it.mia && it.nombre != yo.nombre && pisa(it.mhz, yo.mhz) && it.dbm > -85 }, mia?.abierta == true,
            yo.nombre != null && v?.any { it.nombre == yo.nombre && it.mhz >= 5000 && it.dbm > -72 } == true, vpn, libre())
    }
    /** En 2,4 GHz los canales a menos de cinco puestos se estorban. */
    private fun pisa(a: Int, b: Int) = if (a < 3000 && b < 3000) abs(a - b) < 20 else a == b

    /** Mb/s de verdad con el servidor de pruebas de Cloudflare: 6 s y 60 MB como mucho por sentido. */
    private fun caudal(n: Network?, sube: Boolean, sigue: () -> Boolean, al: (Float) -> Unit): Float? {
        val total = AtomicLong(); val t0 = SystemClock.elapsedRealtime(); val fin = t0 + 6000
        val vivo = { SystemClock.elapsedRealtime() < fin && total.get() < 60_000_000 && sigue() }
        val abiertos = java.util.Collections.synchronizedList(ArrayList<HttpURLConnection>())
        val hilos = List(4) { thread {
            val buf = ByteArray(32 * 1024)
            try { while (vivo()) {
                val u = URL("https://speed.cloudflare.com/" + if (sube) "__up" else "__down?bytes=20000000"); val h = (if (n == null) u.openConnection() else n.openConnection(u)) as HttpURLConnection
                abiertos += h; h.connectTimeout = 4000; h.readTimeout = 4000
                try {
                    if (sube) {
                        h.requestMethod = "POST"; h.doOutput = true; h.setRequestProperty("Content-Type", "application/octet-stream"); h.setFixedLengthStreamingMode(4_000_000)
                        val o = h.outputStream; var falta = 4_000_000; while (falta > 0 && vivo()) { val k = minOf(falta, buf.size); o.write(buf, 0, k); falta -= k; total.addAndGet(k.toLong()) }
                        if (falta > 0) break; h.responseCode
                    } else { if (h.responseCode != 200) break; h.inputStream.use { e -> while (vivo()) { val k = e.read(buf); if (k < 0) break; total.addAndGet(k.toLong()) } } }
                } finally { h.disconnect() }
            } } catch (_: IOException) {} catch (_: RuntimeException) {}
        } }
        // El primer segundo es de arranque: no cuenta
        var bIni = 0L; var tIni = t0; var v = 0f
        while (vivo() && hilos.any { it.isAlive }) {
            SystemClock.sleep(200); val t = SystemClock.elapsedRealtime(); val b = total.get()
            if (tIni == t0 && t - t0 >= 1000) { tIni = t; bIni = b }
            if (t > tIni) { v = (b - bIni) * 8f / 1000f / (t - tIni); if (t - tIni >= 400) al(v) }
        }
        abiertos.toList().forEach { try { it.disconnect() } catch (_: RuntimeException) {} }
        hilos.forEach { it.join(500) }
        return v.takeIf { total.get() > 0 && it > 0 }
    }
}
