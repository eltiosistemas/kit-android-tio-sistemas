// Lo que mantiene encendidos los servidores con la pantalla apagada, y los ajustes guardados
package com.tiosistemas.vitrina

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

object Ajustes {
    private fun p(c: Context) = c.getSharedPreferences("vitrina", Context.MODE_PRIVATE)
    fun clave(c: Context): String = p(c).getString("clave", null) ?: Guardia.claveNueva().also { clave(c, it) }
    fun clave(c: Context, v: String) = p(c).edit().putString("clave", v).apply()
    fun pide(c: Context) = p(c).getBoolean("pide", true)
    fun pide(c: Context, v: Boolean) = p(c).edit().putBoolean("pide", v).apply()
    fun puerto(c: Context, web: Boolean) = p(c).getInt(if (web) "pweb" else "pftp", if (web) 8090 else 2121)
    fun puerto(c: Context, web: Boolean, v: Int) = p(c).edit().putInt(if (web) "pweb" else "pftp", v).apply()
    fun quiere(c: Context, web: Boolean) = p(c).getBoolean(if (web) "web" else "ftp", false)
    fun quiere(c: Context, web: Boolean, v: Boolean) = p(c).edit().putBoolean(if (web) "web" else "ftp", v).apply()
    fun unaVez(c: Context, k: String) = !p(c).getBoolean("ya_$k", false).also { p(c).edit().putBoolean("ya_$k", true).apply() }

    fun lista(c: Context): List<Compartido> = try {
        val a = JSONArray(p(c).getString("lista", "[]"))
        (0 until a.length()).map { a.getJSONObject(it) }.map { Compartido(it.getString("n"), File(it.getString("r")), Nivel.entries.getOrElse(it.optInt("v")) { Nivel.VER }) }
    } catch (_: org.json.JSONException) { emptyList() }
    fun lista(c: Context, l: List<Compartido>) {
        p(c).edit().putString("lista", JSONArray(l.map { JSONObject().put("n", it.nombre).put("r", it.archivo.path).put("v", it.nivel.ordinal) }).toString()).apply()
    }
}

/** Una sola copia para la pantalla y el servicio. */
class Nucleo private constructor(c: Context) {
    val arbol = Arbol().apply { lista = Ajustes.lista(c) }
    val reg = Registro()
    val guardia = Guardia(if (Ajustes.pide(c)) Ajustes.clave(c) else null)
    val minis = Minis(File(c.cacheDir, "minis"))
    @Volatile var web: Web? = null
    @Volatile var ftp: Ftp? = null
    @Volatile var error: String? = null

    fun lista(c: Context, l: List<Compartido>) { arbol.lista = l; Ajustes.lista(c, l) }
    fun clave(c: Context) = guardia.cambia(if (Ajustes.pide(c)) Ajustes.clave(c) else null)

    companion object {
        @Volatile private var uno: Nucleo? = null
        fun de(c: Context) = uno ?: synchronized(this) { uno ?: Nucleo(c.applicationContext).also { uno = it } }
    }
}

class Servicio : Service() {
    companion object {
        private const val PARAR = "parar"
        fun poner(c: Context, web: Boolean, si: Boolean) {
            Ajustes.quiere(c, web, si)
            val n = Nucleo.de(c); n.error = null
            if (!si && n.web == null && n.ftp == null) return
            c.startForegroundService(Intent(c, Servicio::class.java))
        }
    }

    private lateinit var n: Nucleo
    private val cola = Executors.newSingleThreadExecutor()
    private val h = Handler(Looper.getMainLooper())
    private var despierto: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null
    private val red = object : ConnectivityManager.NetworkCallback() {
        override fun onLinkPropertiesChanged(r: Network, l: LinkProperties) { h.post { avisa() } }
        override fun onLost(r: Network) { h.post { avisa() } }
    }

    override fun onBind(i: Intent?): IBinder? = null
    override fun onCreate() {
        super.onCreate()
        n = Nucleo.de(this)
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("marcha", getString(R.string.canal), NotificationManager.IMPORTANCE_LOW))
        // Sin esto el móvil duerme el Wi-Fi a mitad de una descarga
        despierto = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "vitrina:servir").apply { setReferenceCounted(false) }
        @Suppress("DEPRECATION")
        wifi = getSystemService(WifiManager::class.java).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "vitrina").apply { setReferenceCounted(false) }
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(red)
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, nota(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(1, nota())
        if (i?.action == PARAR) { Ajustes.quiere(this, true, false); Ajustes.quiere(this, false, false) }
        cola.execute { ajusta(); h.post { if (n.web == null && n.ftp == null) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(id) } else avisa() } }
        return START_STICKY
    }

    private fun ajusta() {
        val app = applicationContext
        fun nombre() = Build.MODEL.ifBlank { "teléfono" }
        if (!Ajustes.quiere(this, true)) { n.web?.cierra(); n.web = null }
        else if (n.web == null) enciende(true) {
            Web(n.arbol, n.guardia, n.reg, nombre(), n.minis::de) { r -> try { app.assets.open("web/$r").use { it.readBytes() } } catch (_: IOException) { null } }.also { it.abre(Ajustes.puerto(this, true)); n.web = it }
        }
        if (!Ajustes.quiere(this, false)) { n.ftp?.cierra(); n.ftp = null }
        else if (n.ftp == null) enciende(false) { Ftp(n.arbol, n.guardia, n.reg).also { it.abre(Ajustes.puerto(this, false)); n.ftp = it } }
        if (n.web != null || n.ftp != null) { @Suppress("WakelockTimeout") despierto?.acquire(); wifi?.acquire() }
    }
    private fun enciende(web: Boolean, hazlo: () -> Unit) = try { hazlo() } catch (e: IOException) {
        Ajustes.quiere(this, web, false)
        n.error = "No se pudo encender ${if (web) "la web" else "el FTP"}: prueba otro puerto (${e.message})"
    }

    private fun avisa() { if (n.web != null || n.ftp != null) getSystemService(NotificationManager::class.java).notify(1, nota()) }
    private fun nota(): Notification {
        val ip = Red.direcciones().firstOrNull()
        val t = if (ip == null) "Sin Wi-Fi: nadie puede entrar" else listOfNotNull(n.web?.let { "http://$ip:${it.puerto}" }, n.ftp?.let { "ftp://$ip:${it.puerto}" }).joinToString("   ")
        val abrir = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val parar = PendingIntent.getForegroundService(this, 1, Intent(this, Servicio::class.java).setAction(PARAR), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, "marcha").setSmallIcon(R.drawable.ic_barra).setColor(LUZ).setOngoing(true).setOnlyAlertOnce(true)
            .setContentTitle("Compartiendo en tu red").setContentText(t).setContentIntent(abrir)
            .addAction(Notification.Action.Builder(null, getString(R.string.parar), parar).build()).build()
    }

    override fun onDestroy() {
        try { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(red) } catch (_: IllegalArgumentException) {}
        cola.shutdownNow()
        val w = n.web; val f = n.ftp; n.web = null; n.ftp = null
        Thread { w?.cierra(); f?.cierra() }.start()
        despierto?.release(); wifi?.release()
        super.onDestroy()
    }
}
