// Barra fija en las notificaciones: RAM, batería, temperatura, espacio libre y red.
// Solo trabaja con la pantalla encendida.
package com.tiosistemas.monitorsistema

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.widget.RemoteViews

class BarraFija : Service() {
    private lateinit var sis: Sistema
    private lateinit var nm: NotificationManager
    private val hilo = HandlerThread("barra")
    private lateinit var h: Handler
    private val cerrojo = Any()
    private var viva = true

    private val tic = object : Runnable {
        override fun run() {
            sis.tomar()
            val n = aviso(sis)
            synchronized(cerrojo) { if (viva) nm.notify(ID, n) }
            h.removeCallbacks(this)
            h.postDelayed(this, CADA)
        }
    }

    private val pantalla = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            h.removeCallbacks(tic)
            if (i.action == Intent.ACTION_SCREEN_ON) h.post(tic)
        }
    }

    override fun onCreate() {
        super.onCreate()
        nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(
            NotificationChannel(CANAL, getString(R.string.b_canal), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        startForeground(ID, aviso(null))
        sis = Sistema(applicationContext)
        hilo.start()
        h = Handler(hilo.looper)
        registerReceiver(pantalla, IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) })
        if ((getSystemService(POWER_SERVICE) as PowerManager).isInteractive) h.post(tic)
    }

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        if (i?.action != QUITAR) return START_STICKY
        guardar(this, false)
        stopSelf()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        unregisterReceiver(pantalla)
        synchronized(cerrojo) { viva = false }
        h.removeCallbacksAndMessages(null)
        hilo.quit()
        nm.cancel(ID)
        super.onDestroy()
    }

    override fun onBind(i: Intent?): IBinder? = null

    @Suppress("DEPRECATION")
    private fun aviso(s: Sistema?): Notification {
        val fijo = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0
        val quitar = PendingIntent.getService(this, 0, Intent(this, BarraFija::class.java).setAction(QUITAR), fijo)
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CANAL) else Notification.Builder(this).setPriority(Notification.PRIORITY_LOW)
        b.setSmallIcon(R.drawable.ic_barra).setColor(K_ACCENT).setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentTitle(getString(R.string.app_name)).setContentText(if (s == null) "Leyendo datos..." else resumen(s))
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), fijo))
            .setDeleteIntent(quitar)
            .addAction(Notification.Action.Builder(0, getString(R.string.b_quitar), quitar).build())
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        if (s != null && Build.VERSION.SDK_INT >= 24)
            b.setStyle(Notification.DecoratedCustomViewStyle()).setCustomContentView(vista(s)).setCustomBigContentView(vista(s))
        return b.build()
    }

    private fun resumen(s: Sistema) = listOfNotNull(
        fmt("RAM %.0f %%", s.ramPct),
        s.bateria?.let { fmt("Bat. %d %% · %.0f °C", it.pct, it.temp) },
        s.unidades.firstOrNull()?.let { "${bytes(it.libre)} libres" },
    ).joinToString(" · ")

    private fun vista(s: Sistema): RemoteViews {
        val v = RemoteViews(packageName, R.layout.barra)
        fun pon(id: Int, t: String, color: Int) { v.setTextViewText(id, t); v.setTextColor(id, color) }
        pon(R.id.b_ram, fmt("%.0f %%", s.ramPct), nivelColor(s.ramPct, 75.0, 90.0))
        s.bateria?.let {
            pon(R.id.b_bateria, (if (it.cargando) "⚡" else "") + "${it.pct} %", colorCarga(it.pct))
            pon(R.id.b_temp, fmt("%.0f °C", it.temp), colorTemp(it.temp))
        }
        s.unidades.firstOrNull()?.let { pon(R.id.b_espacio, bytes(it.libre), nivelColor(it.pct, 80.0, 90.0)) }
        v.setTextViewText(R.id.b_baja, "▼ " + velocidadCorta(s.bajada))
        v.setTextViewText(R.id.b_sube, "▲ " + velocidadCorta(s.subida))
        return v
    }

    companion object {
        private const val ID = 1
        private const val CANAL = "barra"
        private const val CADA = 3000L
        private const val QUITAR = "com.tiosistemas.monitorsistema.QUITAR_BARRA"

        private fun prefs(c: Context) = c.getSharedPreferences("ajustes", Context.MODE_PRIVATE)
        fun querida(c: Context) = prefs(c).getBoolean("barra", true)
        fun guardar(c: Context, si: Boolean) = prefs(c).edit().putBoolean("barra", si).apply()

        fun permitida(c: Context) =
            (Build.VERSION.SDK_INT < 33 || c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
                (Build.VERSION.SDK_INT < 24 || (c.getSystemService(NOTIFICATION_SERVICE) as NotificationManager).areNotificationsEnabled())

        fun activa(c: Context) = querida(c) && permitida(c)

        /** Deja la barra puesta o quitada según lo elegido y el permiso. */
        fun ajustar(c: Context) {
            val i = Intent(c, BarraFija::class.java)
            if (!activa(c)) c.stopService(i)
            else if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i)
            else c.startService(i)
        }
    }
}

/** Vuelve a poner la barra al encender el teléfono o actualizar la app. */
class Arranque : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action == Intent.ACTION_BOOT_COMPLETED || i.action == Intent.ACTION_MY_PACKAGE_REPLACED) BarraFija.ajustar(c)
    }
}
