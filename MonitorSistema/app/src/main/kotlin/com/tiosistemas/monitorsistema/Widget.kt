// Widget de información rápida: RAM, batería, temperatura y espacio.
// Se actualiza cada ~15 min con la pantalla encendida, al salir de la app y al tocar la hora.
package com.tiosistemas.monitorsistema

import android.app.ActivityManager
import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Build
import android.os.SystemClock
import android.widget.RemoteViews
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class Widget : AppWidgetProvider() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action == REFRESCAR) enSegundoPlano(c) else super.onReceive(c, i)
    }

    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) {
        enSegundoPlano(c)
        // Sin despertar el teléfono: si está dormido, espera a que lo enciendas
        (c.getSystemService(Context.ALARM_SERVICE) as AlarmManager).setInexactRepeating(
            AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + CADA, CADA, refrescar(c))
    }

    private fun enSegundoPlano(c: Context) {
        val fin = goAsync()
        Thread { try { actualizar(c.applicationContext) } finally { fin?.finish() } }.start()
    }

    override fun onDisabled(c: Context) {
        (c.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(refrescar(c))
    }

    companion object {
        private const val REFRESCAR = "com.tiosistemas.monitorsistema.REFRESCAR"
        private const val CADA = AlarmManager.INTERVAL_FIFTEEN_MINUTES
        private val FIJO = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0

        private fun refrescar(c: Context) =
            PendingIntent.getBroadcast(c, 0, Intent(c, Widget::class.java).setAction(REFRESCAR), FIJO)

        fun actualizar(c: Context) {
            val m = AppWidgetManager.getInstance(c) ?: return
            val yo = ComponentName(c, Widget::class.java)
            if (m.getAppWidgetIds(yo).isNotEmpty()) m.updateAppWidget(yo, vista(c))
        }

        fun vista(c: Context): RemoteViews {
            val v = RemoteViews(c.packageName, R.layout.widget)
            fun fila(texto: Int, barra: Int, t: String, pct: Double, color: Int) {
                v.setTextViewText(texto, t)
                v.setTextColor(texto, color)
                v.setProgressBar(barra, 100, pct.toInt().coerceIn(0, 100), false)
                if (Build.VERSION.SDK_INT >= 31) v.setColorStateList(barra, "setProgressTintList", ColorStateList.valueOf(color))
            }
            val mi = ActivityManager.MemoryInfo()
            (c.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mi)
            val ram = if (mi.totalMem > 0) (mi.totalMem - mi.availMem) * 100.0 / mi.totalMem else 0.0
            fila(R.id.w_ram, R.id.w_ram_barra, fmt("%.0f %%", ram), ram, nivelColor(ram, 75.0, 90.0))
            // Dentro de un receptor hace falta el contexto de la aplicación para leer la batería
            leerBateria(c.applicationContext)?.let { b ->
                fila(R.id.w_bateria, R.id.w_bateria_barra, (if (b.cargando) "⚡ " else "") + fmt("%d %% · %.0f °C", b.pct, b.temp), b.pct.toDouble(),
                    if (b.pct <= 15 || b.temp >= 45) K_RED else if (b.pct <= 30 || b.temp >= 40) K_ORANGE else K_GREEN)
            }
            leerUnidades(c).firstOrNull()?.let { u ->
                fila(R.id.w_espacio, R.id.w_espacio_barra, "${bytes(u.libre)} libres", u.pct, nivelColor(u.pct, 80.0, 90.0))
            }
            v.setTextViewText(R.id.w_actualizar, "↻ " + SimpleDateFormat("HH:mm", Locale.US).format(Date()))
            v.setOnClickPendingIntent(R.id.w_actualizar, refrescar(c))
            v.setOnClickPendingIntent(android.R.id.background,
                PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), FIJO))
            return v
        }
    }
}
