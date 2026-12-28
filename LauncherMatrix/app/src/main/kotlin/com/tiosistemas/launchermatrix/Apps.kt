// Apps instaladas (también del perfil de trabajo) e iconos
package com.tiosistemas.launchermatrix

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.net.Uri
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import android.os.UserHandle
import android.os.UserManager
import android.provider.MediaStore

class App(val nombre: String, val comp: ComponentName, val perfil: UserHandle, val clave: String, val icono: Bitmap) {
    /** Como identifica Avisos a la app. */
    val paquete = comp.packageName + "@" + clave.substringAfterLast('@')
}

fun leerApps(c: Context): List<App> {
    val la = c.getSystemService(LauncherApps::class.java)
    val um = c.getSystemService(UserManager::class.java)
    val lado = (48 * c.resources.displayMetrics.density).toInt()
    return la.profiles.flatMap { u ->
        val n = um.getSerialNumberForUser(u)
        val l = try { la.getActivityList(null, u) } catch (_: Exception) { emptyList() }
        l.filter { it.componentName.packageName != c.packageName }.map { a ->
            val b = Bitmap.createBitmap(lado, lado, Bitmap.Config.ARGB_8888)
            try { a.getBadgedIcon(0)?.run { setBounds(0, 0, lado, lado); draw(Canvas(b)) } } catch (_: Exception) { }
            App(a.label.toString(), a.componentName, u, "${a.componentName.flattenToShortString()}@$n", b)
        }
    }.sortedBy { normal(it.nombre) }
}

/** Teléfono, mensajes, navegador y cámara del usuario, para empezar con algo en el dock. */
fun favoritosDeSerie(c: Context, apps: List<App>): List<String> = listOf(
    Intent(Intent.ACTION_DIAL), Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")),
    Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")), Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA),
).mapNotNull { i ->
    // La predeterminada; si hay varias y ninguna elegida, la primera que sirva
    val pm = c.packageManager
    (listOfNotNull(pm.resolveActivity(i, 0)) + pm.queryIntentActivities(i, 0))
        .firstNotNullOfOrNull { r -> apps.firstOrNull { it.comp.packageName == r.activityInfo.packageName }?.clave }
}.distinct()

/** Pasa el icono a un solo color, el del tema. */
fun tinte(color: Int): ColorMatrixColorFilter {
    fun fila(k: Int): FloatArray { val f = k / 255f * 1.15f; return floatArrayOf(0.30f * f, 0.59f * f, 0.11f * f, 0f, 22f * f) }
    return ColorMatrixColorFilter(ColorMatrix(fila(Color.red(color)) + fila(Color.green(color)) + fila(Color.blue(color)) + floatArrayOf(0f, 0f, 0f, 1f, 0f)))
}

class Estado(val ram: Double, val bateria: Int, val cargando: Boolean, val temp: Double, val disco: Double, val libreGB: Double)

fun leerEstado(c: Context): Estado {
    val mi = ActivityManager.MemoryInfo()
    c.getSystemService(ActivityManager::class.java).getMemoryInfo(mi)
    val b = c.applicationContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val s = StatFs(Environment.getDataDirectory().path)
    val estado = b?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
    return Estado(
        (mi.totalMem - mi.availMem) * 100.0 / mi.totalMem.coerceAtLeast(1),
        (b?.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) ?: 0) * 100 / (b?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100).coerceAtLeast(1),
        estado == BatteryManager.BATTERY_STATUS_CHARGING || estado == BatteryManager.BATTERY_STATUS_FULL,
        (b?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0,
        (s.totalBytes - s.availableBytes) * 100.0 / s.totalBytes.coerceAtLeast(1), s.availableBytes / 1073741824.0,
    )
}
