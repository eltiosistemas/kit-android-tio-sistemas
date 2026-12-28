// Pregunta a Android qué apps hay y qué tiene encendido cada una. Solo lee: cambiarlo lo haces tú en Ajustes.
package com.tiosistemas.verpermisos

import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.app.admin.DevicePolicyManager
import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import java.io.File
import java.io.IOException
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class Lector(private val c: Context) {
    private val pm = c.packageManager
    private val ops = c.getSystemService(AppOpsManager::class.java)

    @Suppress("DEPRECATION") private fun modo(op: String, uid: Int, p: String): Int = try { if (Build.VERSION.SDK_INT >= 29) ops.unsafeCheckOpRawNoThrow(op, uid, p) else ops.checkOpNoThrow(op, uid, p) } catch (_: RuntimeException) { -1 }
    private fun ajuste(n: String): Set<String> = try { Settings.Secure.getString(c.contentResolver, n).orEmpty().split(':').mapNotNull { ComponentName.unflattenFromString(it)?.packageName }.toSet() } catch (_: SecurityException) { emptySet() }
    @Suppress("DEPRECATION") private fun conServicio(a: String) = pm.queryIntentServices(Intent(a), PackageManager.MATCH_DISABLED_COMPONENTS).mapNotNull { it.serviceInfo?.packageName }.toSet()

    /** ¿Nos dejaste ver el uso de las apps? Sin eso no hay «sin usar». */
    fun veUso(): Boolean { val m = modo(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName); return m == AppOpsManager.MODE_ALLOWED || m == AppOpsManager.MODE_DEFAULT && c.checkSelfPermission("android.permission.PACKAGE_USAGE_STATS") == PackageManager.PERMISSION_GRANTED }

    @Suppress("DEPRECATION") @SuppressLint("QueryPermissionsNeeded")
    fun lee(avance: (Int, Int) -> Unit = { _, _ -> }): List<App> {
        val todas = pm.getInstalledPackages(PackageManager.GET_PERMISSIONS).filter { it.applicationInfo != null }
        val conIcono = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0).map { it.activityInfo.packageName }.toSet()
        // Lo especial: quién lo ofrece y quién lo tiene de verdad encendido
        val especial = mapOf(
            Cosa.ACCESIBILIDAD to (conServicio("android.accessibilityservice.AccessibilityService") to ajuste("enabled_accessibility_services")),
            Cosa.LEE_AVISOS to (conServicio("android.service.notification.NotificationListenerService") to ajuste("enabled_notification_listeners")),
            Cosa.ADMIN to (pm.queryBroadcastReceivers(Intent("android.app.action.DEVICE_ADMIN_ENABLED"), PackageManager.MATCH_DISABLED_COMPONENTS).map { it.activityInfo.packageName }.toSet() to c.getSystemService(DevicePolicyManager::class.java).activeAdmins.orEmpty().map { it.packageName }.toSet()),
            Cosa.TECLADO to (conServicio("android.view.InputMethod") to c.getSystemService(InputMethodManager::class.java).enabledInputMethodList.map { it.packageName }.toSet()))
        val vpn = conServicio("android.net.VpnService"); val pila = c.getSystemService(PowerManager::class.java)
        // Leer el nombre de cada app es lo lento: se reparte entre varios hilos
        val hilos = Executors.newFixedThreadPool(6); val hechas = AtomicInteger()
        try { return todas.map { p -> hilos.submit(Callable { una(p, conIcono, especial, vpn, pila).also { hechas.incrementAndGet().let { n -> if (n % 20 == 0) avance(n, todas.size) } } }) }.map { it.get() } } finally { hilos.shutdown() }
    }

    @Suppress("DEPRECATION")
    private fun una(p: PackageInfo, conIcono: Set<String>, especial: Map<Cosa, Pair<Set<String>, Set<String>>>, vpn: Set<String>, pila: PowerManager): App {
        val a = p.applicationInfo!!; val n = p.packageName; val dados = LinkedHashMap<String, Boolean>()
        p.requestedPermissions?.forEachIndexed { i, x -> dados[x] = p.requestedPermissionsFlags!![i] and PackageInfo.REQUESTED_PERMISSION_GRANTED != 0 }
        // A las apps antiguas Android no les quita el permiso: se lo bloquea por detrás
        val frena = if (a.targetSdkVersion >= 23) emptySet() else dados.keys.filter { x -> dados[x] == true && AppOpsManager.permissionToOp(x)?.let { modo(it, a.uid, n) == AppOpsManager.MODE_IGNORED } == true }.toSet()
        val r = LinkedHashMap<Cosa, Estado>()
        for ((k, v) in especial) if (n in v.second) r[k] = Estado.ENCENDIDO else if (n in v.first) r[k] = Estado.NO
        fun op(k: Cosa, permiso: String, op: String) { val x = "android.permission.$permiso"; if (x in dados) { val m = modo(op, a.uid, n); r[k] = if (m == AppOpsManager.MODE_ALLOWED || m == AppOpsManager.MODE_DEFAULT && dados[x] == true) Estado.ENCENDIDO else Estado.NO } }
        op(Cosa.ENCIMA, "SYSTEM_ALERT_WINDOW", AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW); op(Cosa.INSTALA, "REQUEST_INSTALL_PACKAGES", "android:request_install_packages"); op(Cosa.USO, "PACKAGE_USAGE_STATS", AppOpsManager.OPSTR_GET_USAGE_STATS); op(Cosa.AJUSTES, "WRITE_SETTINGS", AppOpsManager.OPSTR_WRITE_SETTINGS)
        if (Build.VERSION.SDK_INT >= 30) op(Cosa.ARCHIVOS, "MANAGE_EXTERNAL_STORAGE", "android:manage_external_storage")
        if (n in vpn) r[Cosa.VPN] = if (modo("android:activate_vpn", a.uid, n) == AppOpsManager.MODE_ALLOWED) Estado.ENCENDIDO else Estado.NO
        if (pila.isIgnoringBatteryOptimizations(n)) r[Cosa.BATERIA] = Estado.ENCENDIDO else if ("android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS" in dados) r[Cosa.BATERIA] = Estado.NO
        r += estados(dados, Build.VERSION.SDK_INT, a.targetSdkVersion, frena)
        val de = try { if (Build.VERSION.SDK_INT >= 30) pm.getInstallSourceInfo(n).installingPackageName else pm.getInstallerPackageName(n) } catch (_: PackageManager.NameNotFoundException) { null } catch (_: IllegalArgumentException) { null }
        return App(n, a.loadLabel(pm).toString().ifBlank { n }, a.flags and ApplicationInfo.FLAG_SYSTEM != 0, r.toSortedMap(), de, p.firstInstallTime, a.targetSdkVersion, n in conIcono, a.category == ApplicationInfo.CATEGORY_GAME || a.flags and ApplicationInfo.FLAG_IS_GAME != 0, a.enabled, p.versionName.orEmpty(), n == c.packageName)
            .apply { tamano = (listOf(a.publicSourceDir) + a.splitPublicSourceDirs.orEmpty()).filterNotNull().sumOf { File(it).length() } }
    }

    /** Con el permiso de uso: cuándo se abrió cada una y cuánto ocupa con sus datos. */
    fun ponUso(l: List<App>) {
        if (!veUso()) return
        val hoy = System.currentTimeMillis(); val u = c.getSystemService(UsageStatsManager::class.java); val uso = HashMap<String, Long>()
        // Android guarda el detalle pocos días y el resumen hasta dos años: se miran los dos
        for ((tipo, dias) in listOf(UsageStatsManager.INTERVAL_YEARLY to 730, UsageStatsManager.INTERVAL_MONTHLY to 180, UsageStatsManager.INTERVAL_DAILY to 7))
            for (s in u.queryUsageStats(tipo, hoy - dias * DIA, hoy).orEmpty()) if (s.totalTimeInForeground > 0) uso[s.packageName] = maxOf(uso[s.packageName] ?: 0, s.lastTimeUsed)
        val g = c.getSystemService(StorageStatsManager::class.java)
        for (a in l) { a.usada = uso[a.paquete] ?: 0
            if (!a.fabrica) try { g.queryStatsForPackage(android.os.storage.StorageManager.UUID_DEFAULT, a.paquete, Process.myUserHandle()).let { a.tamano = it.appBytes + it.dataBytes } } catch (_: PackageManager.NameNotFoundException) {} catch (_: IOException) {} catch (_: SecurityException) {} }
    }
}
