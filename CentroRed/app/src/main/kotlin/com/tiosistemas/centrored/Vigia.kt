// Servicio que vigila: captura (VPN local, sin servidor), barridos de la red, puertos,
// apps nuevas y avisos. Con la pantalla apagada solo sigue la captura.
package com.tiosistemas.centrored

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import android.util.Log
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

class Vigia : VpnService(), Oyente {
    private lateinit var central: Central
    private lateinit var nm: NotificationManager
    private lateinit var cm: ConnectivityManager
    private val hilo = HandlerThread("vigia")
    private lateinit var h: Handler
    private val tareas = Executors.newSingleThreadExecutor()
    private var tun: ParcelFileDescriptor? = null
    private var motor: Motor? = null
    private var firma = ""
    private var trampas: Trampas? = null
    private val nombres = ConcurrentHashMap<Int, Pair<String, String>>()
    private val fw = Cortafuegos()
    private var ultBarrido = 0L; private var ultPuertos = 0L; private var ultTic = 0L
    private val pendientes = ArrayList<Alerta>()
    private var viva = true

    // ----------------------------------------------------------------- vida del servicio
    override fun onCreate() {
        super.onCreate()
        nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        nm.createNotificationChannels(listOf(
            NotificationChannel("barra", getString(R.string.canal_barra), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
            NotificationChannel("alertas", getString(R.string.canal_alertas), NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel("altas", getString(R.string.canal_altas), NotificationManager.IMPORTANCE_HIGH)))
        central = central(this)
        startForeground(1, barra())
        hilo.start(); h = Handler(hilo.looper)
        central.alAvisar = { a -> h.post { if (Ajustes.notificar(this) && a.nivel >= Ajustes.nivel(this)) {
            pendientes.add(a)
            // Las graves, al momento (también con la pantalla apagada); las demás esperan un poco para juntarse
            h.removeCallbacks(avisa); if (a.nivel == ALTA) avisa.run() else h.postDelayed(avisa, 1500)
        } } }
        cm.registerNetworkCallback(NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), redes, h)
        registerReceiver(instaladas, IntentFilter(Intent.ACTION_PACKAGE_ADDED).apply { addAction(Intent.ACTION_PACKAGE_REMOVED); addDataScheme("package") }, null, h)
        registerReceiver(pantalla, IntentFilter(Intent.ACTION_SCREEN_ON), null, h)
        activo = this
        h.post(tic)
    }

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        if (i?.action == PANICO || i?.action == SEGUIR) { panico(this, i.action == PANICO); return START_STICKY }
        if (i?.action == DETENER && !Ajustes.panico(this)) { Ajustes.poner(this, "vigilar", false); stopSelf(); return START_NOT_STICKY }
        // Android la arranca así si el usuario la pone como VPN «siempre activa»
        if (i?.action == SERVICE_INTERFACE) { Ajustes.poner(this, "vigilar", true); Ajustes.poner(this, "captura", true) }
        h.post { ajustar() }
        return START_STICKY
    }

    override fun onDestroy() {
        activo = null
        central.alAvisar = null
        cm.unregisterNetworkCallback(redes)
        unregisterReceiver(instaladas); unregisterReceiver(pantalla)
        h.removeCallbacksAndMessages(null)
        h.post { viva = false; cerrarTunel(); trampas?.interrupt(); hilo.quitSafely() }
        tareas.shutdownNow()
        nm.cancel(1)
        super.onDestroy()
    }

    /** El usuario (u otra VPN) nos quitó el túnel: se sigue vigilando sin captura. */
    override fun onRevoke() { h.post { sinProteccion("Otra VPN o los ajustes de Android quitaron la de CentroRed."); Ajustes.poner(this, "captura", false); ajustar() } }

    /** La VPN se fue: si el pánico o el firewall contaban con ella, hay que decirlo. */
    private fun sinProteccion(por: String) {
        val p = Ajustes.panico(this)
        Ajustes.poner(this, "panico", false); fw.panico = false; BotonPanico.repintar(this)
        if (p) central.avisar(ALTA, "Firewall", "¡El pánico ya NO corta internet!", "$por Tus apps vuelven a tener conexión. Si lo necesitas, pon el modo avión.", "panico:sin", repetir = 0)
        else if (Ajustes.conReglas(this)) central.avisar(MEDIA, "Firewall", "El firewall dejó de funcionar", "$por Vuelve a iniciar la captura en Resumen para que corte otra vez.", "firewall:sin", repetir = 60)
    }

    private val redes = object : ConnectivityManager.NetworkCallback() {
        override fun onLinkPropertiesChanged(n: Network, lp: LinkProperties) = cambio()
        override fun onLost(n: Network) = cambio()
        private fun cambio() { h.removeCallbacks(alCambiar); h.postDelayed(alCambiar, 1200) }
    }
    private val alCambiar = Runnable { ultBarrido = 0; ajustar() }

    private val pantalla = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { h.removeCallbacks(tic); h.post(tic) }
    }

    private val instaladas = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val p = i.data?.schemeSpecificPart ?: return
            nombres.clear(); reglas()
            if (i.action != Intent.ACTION_PACKAGE_ADDED || i.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
            val m = motivosDe(c, p)
            val n = try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(p, 0)).toString() } catch (_: Exception) { p }
            central.avisar(m.firstOrNull()?.first ?: INFO, "App", "Se instaló una app: $n", p + m.joinToString("") { "\n· ${it.second}" } + if (fw.activo && fw.estricto && p !in Ajustes.permitidas(c)) "\n⛔ El firewall la tiene sin internet hasta que la permitas." else "", "app:$p", pkg = p)
        }
    }

    // ----------------------------------------------------------------- latido
    private val tic = object : Runnable {
        override fun run() {
            if (!viva) return
            val ya = System.currentTimeMillis()
            val despierto = (getSystemService(POWER_SERVICE) as PowerManager).isInteractive
            if (ultTic > 0) central.segundo(((ya - ultTic) / 1000.0).coerceAtLeast(0.5), ya)
            ultTic = ya
            if (despierto && !pausa && !fw.panico) {
                if (ya - ultBarrido > if (visible) 60_000 else 300_000) barrerYa()
                if (ya - ultPuertos > if (visible) 180_000 else 900_000) puertosYa()
            }
            if (despierto) nm.notify(1, barra())
            // Con la pantalla apagada, sin prisa: el tráfico lo lleva otro hilo
            if (despierto || motor != null) h.postDelayed(this, if (visible) 1000 else if (despierto) 3000 else 15_000)
        }
    }

    fun barrerYa() {
        val r = redLocal(this) ?: return
        if (barriendo >= 0 || (tun == null && bloqueadoPorVpn(this))) return
        ultBarrido = System.currentTimeMillis()
        barriendo = 0
        try {
            tareas.execute {
                try {
                    val l = barrer(r) { barriendo = it }
                    if (redLocal(this)?.clave == r.clave) central.barrido(r.clave, l, r.router, r.ip)
                } catch (e: Exception) { Log.e("CentroRed", "barrido", e) }
                barriendo = -1
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) { barriendo = -1 }
    }

    fun puertosYa() {
        ultPuertos = System.currentTimeMillis()
        if (mirandoPuertos >= 0) return
        mirandoPuertos = 0
        try {
            tareas.execute {
                try {
                    val ip = redLocal(this)?.ip
                    val l = misPuertos(ip) { mirandoPuertos = it }
                    val apps = if (tun == null) emptyMap() else l.keys.mapNotNull { p -> duenioPuerto(p, ip)?.let { p to it } }.toMap()
                    central.puertosVistos(l, apps, trampas?.puestos.orEmpty())
                } catch (e: Exception) { Log.e("CentroRed", "puertos", e) }
                mirandoPuertos = -1
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) { mirandoPuertos = -1 }
    }

    /** Con la captura puesta, Android dice qué app escucha en un puerto. */
    private fun duenioPuerto(p: Int, ip: String?): String? {
        for (l in listOfNotNull(ip, "127.0.0.1", "::1", "::")) {
            val a = InetAddress.getByName(l)
            val u = duenio(TCP, a, p, if (a is Inet4Address) InetAddress.getByName("192.0.2.1") else InetAddress.getByName("2001:db8::1"), 9)
            if (u >= 0) return nombreDe(u).first
        }
        return null
    }

    // ----------------------------------------------------------------- captura
    /** Deja la captura y las trampas como dicen los ajustes y la red de ahora. */
    private fun ajustar() {
        if (!viva) return
        val r = redLocal(this)
        central.redActual(r?.clave.orEmpty(), r?.router.orEmpty(), r?.dns.orEmpty())
        reglas()
        val quiere = Ajustes.trampas(this)
        if (quiere && trampas == null) trampas = Trampas(::tocaron).also { it.start() }
        if (!quiere) { trampas?.interrupt(); trampas = null }

        if (!Ajustes.captura(this)) { cerrarTunel(); problema = ""; return }
        val lp = redDeSalida(this)?.let { cm.getLinkProperties(it) }
        val dns = lp?.dnsServers.orEmpty()
        val v6 = lp?.routes.orEmpty().any { it.isDefaultRoute && it.destination.address.address.size == 16 }
        val f = dns.joinToString { it.hostAddress.orEmpty() } + v6
        if (tun != null && (f == firma || lp == null || fw.panico)) return   // sin red o en pánico: se deja como está
        // Primero el nuevo y luego se cierra el viejo, para que no se escape nada entre medias
        val viejo = tun; val m = motor
        abrirTunel(dns, v6)
        if (tun === viejo) cerrarTunel() else { m?.parar(); try { viejo?.close() } catch (_: IOException) { }; firma = f }
        nm.notify(1, barra())
    }

    private fun abrirTunel(dns: List<InetAddress>, v6: Boolean) {
        val b = Builder().setSession("CentroRed").setMtu(1500).setBlocking(true).setMetered(false)
            .addAddress("10.111.222.1", 32).addRoute("0.0.0.0", 0)
            .addDisallowedApplication(packageName)   // nuestras conexiones salen por la red de verdad
            .setConfigureIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        if (v6) b.addAddress("fd00:111:222::1", 128).addRoute("::", 0)
        dns.filter { v6 || it is Inet4Address }.forEach { try { b.addDnsServer(it) } catch (_: IllegalArgumentException) { } }
        if (Build.VERSION.SDK_INT >= 33) {   // la difusión (Chromecast, impresoras) sigue por el Wi-Fi
            b.excludeRoute(android.net.IpPrefix(InetAddress.getByName("224.0.0.0"), 4))
            b.excludeRoute(android.net.IpPrefix(InetAddress.getByName("255.255.255.255"), 32))
            if (v6) b.excludeRoute(android.net.IpPrefix(InetAddress.getByName("ff00::"), 8))
        }
        val fd = try { b.establish() } catch (e: Exception) { Log.e("CentroRed", "tunel", e); null }
        if (fd == null) {
            problema = "Android no dejó iniciar la captura. Casi siempre es porque otra VPN está puesta como «siempre activa»."
            sinProteccion("Android no dejó poner la VPN: abre CentroRed e inicia la captura.")
            Ajustes.poner(this, "captura", false)
            return
        }
        problema = ""
        val sale = FileOutputStream(fd.fileDescriptor)
        val m = Motor({ p -> try { sale.write(p) } catch (_: IOException) { } }, this)
        tun = fd; motor = m; capturando = true
        Thread({
            try { m.run() } catch (e: Throwable) { Log.e("CentroRed", "motor", e); h.post { if (motor === m) { cerrarTunel(); ajustar() } } }
        }, "motor").start()
        Thread({
            val entra = FileInputStream(fd.fileDescriptor); val buf = ByteArray(32768)
            val poll = StructPollfd().apply { this.fd = fd.fileDescriptor; events = OsConstants.POLLIN.toShort() }
            try {
                while (motor === m) {
                    if (Os.poll(arrayOf(poll), 1000) <= 0) continue
                    if (poll.revents.toInt() and OsConstants.POLLIN == 0) break
                    val n = entra.read(buf)
                    if (n > 0) m.meter(buf.copyOf(n))
                }
            } catch (_: IOException) { } catch (_: ErrnoException) { }
            m.parar()
        }, "tunel").start()
    }

    private fun cerrarTunel() {
        motor?.parar(); motor = null
        try { tun?.close() } catch (_: IOException) { }
        tun = null; capturando = false; firma = ""
    }

    /** Pasa los ajustes al firewall y corta lo que ya no puede seguir. */
    private fun reglas() {
        fun uids(l: Set<String>) = l.mapNotNull { try { packageManager.getPackageUid(it, 0) } catch (_: Exception) { null } }.toSet()
        fw.cortadas = uids(Ajustes.cortadas(this)); fw.soloWifi = uids(Ajustes.soloWifi(this))
        fw.estricto = Ajustes.estricto(this)
        if (fw.estricto) fw.permitidas = uids(Ajustes.permitidas(this)) + packageManager.getInstalledApplications(0).filter(::deSistema).map { it.uid }
        fw.sitios = Ajustes.sitios(this); fw.malos = Ajustes.malos(this)
        fw.enWifi = redDeSalida(this)?.let { cm.getNetworkCapabilities(it) }?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) != true
        fw.activo = Ajustes.firewall(this); fw.panico = Ajustes.panico(this)
        motor?.revisar()
    }

    private fun duenio(proto: Int, l: InetAddress, lp: Int, r: InetAddress, rp: Int) =
        try { cm.getConnectionOwnerUid(proto, InetSocketAddress(l, lp), InetSocketAddress(r, rp)) } catch (_: Exception) { -1 }

    private fun nombreDe(uid: Int): Pair<String, String> = nombres.getOrPut(uid) {
        val pm = packageManager
        when (uid) {
            -1 -> "Desconocida" to ""
            0 -> "Núcleo del sistema (root)" to ""
            1000 -> "Sistema Android" to ""
            1051 -> "DNS del sistema" to ""
            2000 -> "Depuración (ADB)" to ""
            else -> {
                val l = pm.getPackagesForUid(uid).orEmpty()
                val p = l.firstOrNull { pm.getLaunchIntentForPackage(it) != null } ?: l.firstOrNull()
                if (p == null) "Sistema (usuario $uid)" to ""
                else (try { pm.getApplicationLabel(pm.getApplicationInfo(p, 0)).toString() } catch (_: Exception) { p }) to p
            }
        }
    }

    // Llegan desde el hilo del motor
    override fun nuevo(f: Flujo): Boolean {
        if (f.lp != 0) f.uid = duenio(f.proto, InetAddress.getByAddress(f.local), f.lp, InetAddress.getByAddress(f.remoto), f.rp)
        val (n, p) = if (f.lp == 0) "Ping" to "" else nombreDe(f.uid)
        f.app = n
        if (esMulti(f.remoto)) return false
        central.flujoNuevo(f, p)
        return permitido(f, p.ifEmpty { n })
    }
    private fun permitido(f: Flujo, app: String): Boolean {
        f.motivo = fw.motivo(f.uid, f.proto, f.ip, f.rp) ?: return true
        central.bloqueado(if (f.motivo == "sitio bloqueado") f.ip else app)
        return false
    }
    override fun sigue(f: Flujo): Boolean {
        if (f.nombre.isNotEmpty() && fw.sitio(f.nombre) != null) { f.motivo = "sitio bloqueado"; return false }
        return permitido(f, f.app)
    }
    override fun pregunta(sitio: String): Boolean {
        if (fw.panico) return true   // de cortarlo ya se encarga nuevo()
        central.bloqueado(fw.sitio(sitio) ?: return true)
        return false
    }
    override fun reintentar(f: Flujo): Boolean {
        if (++f.intentos > 5) return true
        val u = duenio(f.proto, InetAddress.getByAddress(f.local), f.lp, InetAddress.getByAddress(f.remoto), f.rp)
        if (u < 0) return true
        val (n, p) = nombreDe(u)
        f.uid = u; f.app = n; central.cambioApp(f, p)
        return permitido(f, p.ifEmpty { n })
    }
    override fun trafico(f: Flujo, entra: Boolean, n: Int) = central.trafico(f, entra, n)
    override fun dns(respuesta: ByteArray) = try { central.dns(respuesta) } catch (_: IndexOutOfBoundsException) { }
    override fun nombre(f: Flujo, sitio: String): Boolean {
        central.ponerNombre(f, sitio)
        central.bloqueado(fw.sitio(sitio) ?: return true)
        f.motivo = "sitio bloqueado"
        return false
    }
    override fun cerrado(f: Flujo) = central.flujoCerrado(f)

    private fun tocaron(a: InetAddress, puerto: Int) {
        val ip = a.hostAddress.orEmpty().substringBefore('%').removePrefix("::ffff:")
        if (a.isLoopbackAddress || ip == redLocal(this)?.ip || (java.net.NetworkInterface.getByInetAddress(a) != null)) return
        central.toque(ip, puerto, esLan(a.address))
    }

    // ----------------------------------------------------------------- notificaciones
    private fun abrir(alertas: Boolean) = PendingIntent.getActivity(this, if (alertas) 2 else 1,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra("alertas", alertas),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun barra(): Notification {
        val n = central.equipos.values.count { it.enLinea }
        val p = central.pares.values
        val t = listOfNotNull(
            if (capturando) "▼ ${velocidad(p.sumOf { it.velEntra })}  ▲ ${velocidad(p.sumOf { it.velSale })}" else null,
            if (n > 0) "$n en la red" else null,
            if (central.sinVer > 0) "${central.sinVer} alertas sin ver" else "todo tranquilo").joinToString("  ·  ")
        fun accion(n: Int, a: String) = Notification.Action.Builder(null, getString(n), PendingIntent.getService(this, 0, Intent(this, Vigia::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE))
        if (Ajustes.panico(this)) return Notification.Builder(this, "barra").setSmallIcon(R.drawable.ic_barra).setColor(K_RED).setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
            .setContentTitle(if (capturando) "🛑 PÁNICO: internet cortado" else "Cortando internet…").setContentText("Ninguna app puede conectarse")
            .setContentIntent(abrir(false)).addAction(accion(R.string.seguir, SEGUIR).also { if (Build.VERSION.SDK_INT >= 31) it.setAuthenticationRequired(true) }.build()).build()
        return Notification.Builder(this, "barra").setSmallIcon(R.drawable.ic_barra).setColor(K_ACCENT).setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
            .setContentTitle(if (pausa) "CentroRed en pausa" else if (capturando) "CentroRed vigila y captura" else "CentroRed vigila tu red").setContentText(t)
            .setContentIntent(abrir(central.sinVer > 0))
            .addAction(accion(R.string.panico, PANICO).build()).addAction(accion(R.string.detener, DETENER).build()).build()
    }

    private val avisa = Runnable { if (viva && pendientes.isNotEmpty()) notificar() }

    /** Una sola notificación con la más grave; las demás se cuentan. */
    private fun notificar() {
        val a = pendientes.maxByOrNull { it.nivel }!!
        val mas = pendientes.size - 1
        pendientes.clear()
        nm.notify(if (a.nivel == ALTA) 3 else 2, aviso(a, mas))
    }
    private fun aviso(a: Alerta, mas: Int): Notification {
        val t = a.detalle + if (mas > 0) "\n(+$mas alertas más)" else ""
        return Notification.Builder(this, if (a.nivel == ALTA) "altas" else "alertas").setSmallIcon(R.drawable.ic_barra).setColor(colorNivel(a.nivel))
            .setContentTitle((if (a.nivel == ALTA) "⚠ " else "") + a.titulo).setContentText(t).setStyle(Notification.BigTextStyle().bigText(t))
            .setAutoCancel(true).setContentIntent(abrir(true)).build()
    }
    fun probar() = nm.notify(2, aviso(Alerta(0, 0, MEDIA, "Prueba", "CentroRed: prueba", "Así se verán las alertas. Toca aquí para abrir la pestaña Alertas.", ""), 0))

    companion object {
        const val DETENER = "com.tiosistemas.centrored.DETENER"
        const val PANICO = "com.tiosistemas.centrored.PANICO"
        const val SEGUIR = "com.tiosistemas.centrored.SEGUIR"

        /** Corta internet a todas las apps, o lo devuelve dejando la captura como estaba. */
        fun panico(c: Context, si: Boolean) {
            if (si == Ajustes.panico(c)) return
            if (si) { Ajustes.poner(c, "capturaAntes", Ajustes.captura(c)); Ajustes.poner(c, "captura", true); Ajustes.poner(c, "vigilar", true) }
            else Ajustes.poner(c, "captura", Ajustes.capturaAntes(c))
            Ajustes.poner(c, "panico", si)
            activo?.let { it.fw.panico = si; it.motor?.revisar() }   // ya mismo
            poner(c)
            BotonPanico.repintar(c)
        }
        @Volatile var activo: Vigia? = null
        @Volatile var capturando = false
        @Volatile var problema = ""
        @Volatile var visible = false
        @Volatile var pausa = false
        @Volatile var barriendo = -1
        @Volatile var mirandoPuertos = -1
        @Volatile private var unica: Central? = null

        fun central(c: Context): Central = unica ?: synchronized(this) { unica ?: Central(File(c.applicationContext.filesDir, "centro")).also { unica = it } }

        fun poner(c: Context) {
            val i = Intent(c, Vigia::class.java)
            if (Ajustes.vigilar(c)) c.startForegroundService(i) else c.stopService(i)
        }

        @Suppress("DEPRECATION")
        private fun fisicas(cm: ConnectivityManager) = cm.allNetworks.filter {
            cm.getNetworkCapabilities(it)?.run { !hasTransport(NetworkCapabilities.TRANSPORT_VPN) && hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) } == true }

        fun redDeSalida(c: Context): Network? {
            val cm = c.getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
            val l = fisicas(cm)
            return cm.activeNetwork?.takeIf { it in l } ?: l.firstOrNull { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true } ?: l.firstOrNull()
        }

        fun redLocal(c: Context): RedLocal? {
            val cm = c.getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
            for (n in fisicas(cm)) {
                val cap = cm.getNetworkCapabilities(n) ?: continue
                val tipo = if (cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) "Wi-Fi" else if (cap.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) "Cable" else continue
                val lp = cm.getLinkProperties(n) ?: continue
                val a = lp.linkAddresses.firstOrNull { it.address is Inet4Address } ?: continue
                val gw = lp.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address && it.gateway?.isAnyLocalAddress == false }?.gateway?.hostAddress.orEmpty()
                return RedLocal(n, tipo, a.address.hostAddress.orEmpty(), a.prefixLength, gw, lp.dnsServers.mapNotNull { it.hostAddress },
                    lp.routes.any { it.isDefaultRoute && it.destination.address.address.size == 16 })
            }
            return null
        }

        /** Hay Wi-Fi o datos, pero Android no deja salir a esta app: otra VPN «siempre activa» lo bloquea. */
        fun bloqueadoPorVpn(c: Context): Boolean {
            val cm = c.getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
            return cm.activeNetwork == null && fisicas(cm).any { cm.getNetworkCapabilities(it)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true }
        }
    }
}

object Ajustes {
    private fun p(c: Context) = c.getSharedPreferences("ajustes", Context.MODE_PRIVATE)
    fun vigilar(c: Context) = p(c).getBoolean("vigilar", true)
    fun captura(c: Context) = p(c).getBoolean("captura", false)
    fun trampas(c: Context) = p(c).getBoolean("trampas", false)
    fun notificar(c: Context) = p(c).getBoolean("notificar", true)
    fun nivel(c: Context) = p(c).getInt("nivel", BAJA)
    fun panico(c: Context) = p(c).getBoolean("panico", false)
    fun capturaAntes(c: Context) = p(c).getBoolean("capturaAntes", false)
    fun firewall(c: Context) = p(c).getBoolean("firewall", true)
    fun estricto(c: Context) = p(c).getBoolean("estricto", false)
    fun malos(c: Context) = p(c).getBoolean("malos", false)
    private fun lista(c: Context, k: String): Set<String> = p(c).getStringSet(k, null).orEmpty()
    fun cortadas(c: Context) = lista(c, "cortadas")
    fun soloWifi(c: Context) = lista(c, "soloWifi")
    fun permitidas(c: Context) = lista(c, "permitidas")
    fun sitios(c: Context) = lista(c, "sitios")
    fun conReglas(c: Context) = firewall(c) && (estricto(c) || malos(c) || cortadas(c).isNotEmpty() || soloWifi(c).isNotEmpty() || sitios(c).isNotEmpty())
    fun regla(c: Context, pkg: String) = if (pkg in cortadas(c)) BLOQUEAR else if (pkg in soloWifi(c)) SOLO_WIFI else PERMITIR
    fun ponerRegla(c: Context, pkg: String, r: Int) = p(c).edit()
        .putStringSet("cortadas", if (r == BLOQUEAR) cortadas(c) + pkg else cortadas(c) - pkg)
        .putStringSet("soloWifi", if (r == SOLO_WIFI) soloWifi(c) + pkg else soloWifi(c) - pkg)
        .putStringSet("permitidas", if (r != BLOQUEAR) permitidas(c) + pkg else permitidas(c) - pkg).apply()
    fun ponerPermitidas(c: Context, l: Set<String>) = p(c).edit().putStringSet("permitidas", l).apply()
    fun ponerSitio(c: Context, s: String, si: Boolean) = p(c).edit().putStringSet("sitios", if (si) sitios(c) + s else sitios(c) - s).apply()
    /** Cuándo dio señales el detector de ping por última vez. */
    fun sensor(c: Context) = p(c).getLong("sensor", 0)
    fun ponerSensor(c: Context) = p(c).edit().putLong("sensor", System.currentTimeMillis()).apply()
    fun poner(c: Context, k: String, v: Boolean) = p(c).edit().putBoolean(k, v).apply()
    fun ponerNivel(c: Context, n: Int) = p(c).edit().putInt("nivel", n).apply()
    fun unaVez(c: Context, k: String): Boolean = !p(c).getBoolean("visto_$k", false).also { p(c).edit().putBoolean("visto_$k", true).apply() }
}

/** Vuelve a vigilar al encender el teléfono o actualizar la app. */
class Arranque : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action == Intent.ACTION_BOOT_COMPLETED || i.action == Intent.ACTION_MY_PACKAGE_REPLACED) if (Ajustes.vigilar(c)) Vigia.poner(c)
    }
}

/** Avisos del detector de ping (assets/sensor.sh, lanzado por ADB). Solo puede mandarlos quien tenga el permiso DUMP: ADB o el sistema. */
class Sensor : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        Ajustes.ponerSensor(c)
        val n = i.getIntExtra("pings", 0)
        if (n > 0) Vigia.central(c).pings(n, i.getStringExtra("vecinos").orEmpty(), Vigia.redLocal(c)?.router.orEmpty())
    }
    companion object {
        /** Da señales cada 4 minutos mientras funciona; al reiniciar el teléfono se para. */
        fun activo(c: Context): Boolean {
            val s = Ajustes.sensor(c); val ya = System.currentTimeMillis()
            return ya - s < 600_000 && s > ya - android.os.SystemClock.elapsedRealtime()
        }
    }
}

/** Botón de pánico en los ajustes rápidos (la cortina de arriba). */
class BotonPanico : android.service.quicksettings.TileService() {
    override fun onStartListening() {
        qsTile?.apply {
            state = if (Ajustes.panico(this@BotonPanico)) android.service.quicksettings.Tile.STATE_ACTIVE else android.service.quicksettings.Tile.STATE_INACTIVE
            updateTile()
        }
    }
    override fun onClick() {
        // Cortar se puede con el teléfono bloqueado; volver a conectar, no
        if (!Ajustes.panico(this)) Vigia.panico(this, true)
        else if (isLocked) unlockAndRun { Vigia.panico(this, false); onStartListening() } else Vigia.panico(this, false)
        onStartListening()
    }
    companion object {
        fun repintar(c: Context) = try { requestListeningState(c, android.content.ComponentName(c, BotonPanico::class.java)) } catch (_: Exception) { }
    }
}
