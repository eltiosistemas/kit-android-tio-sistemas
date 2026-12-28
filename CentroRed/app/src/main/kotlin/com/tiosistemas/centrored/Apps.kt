// Apps instaladas: cuántos datos gastan y qué tienen de raro (equivale a «Procesos»).
// Solo informa: no borra ni cambia nada.
package com.tiosistemas.centrored

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.AppOpsManager
import android.app.admin.DevicePolicyManager
import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.Build
import android.os.Process
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import java.security.MessageDigest
import java.util.Calendar

class DatosApp(
    val pkg: String, val nombre: String, val deTienda: Boolean, val accesibilidad: Boolean = false, val admin: Boolean = false,
    val leeNotificaciones: Boolean = false, val leeSms: Boolean = false, val permisosEspia: List<String> = emptyList(),
    val sinIcono: Boolean = false, val depurable: Boolean = false, val targetSdk: Int = 36, val firmaGoogle: Boolean = false,
)

private val TIENDAS = setOf(
    "com.android.vending", "com.google.android.feedback", "com.amazon.venezia", "com.sec.android.app.samsungapps",
    "com.huawei.appmarket", "com.xiaomi.mipicks", "com.xiaomi.market", "com.oppo.market", "com.heytap.market",
    "com.bbk.appstore", "com.vivo.appstore", "org.fdroid.fdroid", "app.grapheneos.apps", "app.accrescent.client",
)

private val NOMBRES_SISTEMA = setOf(
    "google play store", "play store", "google play services", "servicios de google play", "google play protect", "play protect",
    "android system", "sistema android", "system ui", "ajustes", "configuración", "settings", "system update",
    "actualización del sistema", "android system webview",
)

/** Motivos de sospecha de una app que NO venía con el teléfono: nivel y explicación. */
fun evaluarApp(a: DatosApp): List<Pair<Int, String>> {
    val s = ArrayList<Pair<Int, String>>()
    // Firmada por Google = auténtica, venga de donde venga (p. ej. Google Play en GrapheneOS)
    val fuera = !a.deTienda && !a.firmaGoogle
    if (fuera && (a.nombre.trim().lowercase() in NOMBRES_SISTEMA || a.pkg.startsWith("com.android.") || a.pkg.startsWith("com.google.android.")))
        s.add(ALTA to "Usa un nombre propio de Android o Google, pero no viene de una tienda")
    if (a.accesibilidad) s.add((if (fuera) ALTA else MEDIA) to "Tiene accesibilidad activa: puede ver la pantalla y tocar por ti")
    if (a.admin) s.add((if (fuera) ALTA else MEDIA) to "Es administradora del dispositivo: puede bloquearlo o impedir que la desinstales")
    if (a.leeNotificaciones) s.add((if (fuera) ALTA else BAJA) to "Puede leer todas tus notificaciones (incluidos códigos de verificación)")
    if (a.leeSms) s.add((if (fuera) ALTA else BAJA) to "Tiene permiso para leer tus SMS")
    if (fuera && a.permisosEspia.size >= 2) s.add(MEDIA to "Permisos sensibles concedidos: " + a.permisosEspia.joinToString(", "))
    if (fuera && a.sinIcono) s.add(MEDIA to "No tiene icono para abrirla (puede ser un complemento o estar escondida)")
    if (a.targetSdk < 23) s.add(MEDIA to "Hecha para un Android muy antiguo: recibe permisos sin preguntarte")
    if (a.depurable) s.add(BAJA to "Es una versión de prueba (depurable)")
    if (fuera) s.add(BAJA to "Instalada fuera de una tienda conocida")
    return s.sortedByDescending { it.first }
}

class AppVista(val pkg: String, val nombre: String, val uid: Int, val sistema: Boolean, val internet: Boolean, val motivos: List<Pair<Int, String>>, val entra: Long, val sale: Long, val movil: Long) {
    val nivel get() = motivos.firstOrNull()?.first ?: -1
}

fun deSistema(a: ApplicationInfo) = a.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0

private class Entorno(c: Context) {
    val acc = (c.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager)
        .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).mapNotNull { it.resolveInfo?.serviceInfo?.packageName }.toSet()
    val admins = (c.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager).activeAdmins.orEmpty().map { it.packageName }.toSet()
    val notif = try {
        Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners").orEmpty().split(':').map { it.substringBefore('/') }.toSet()
    } catch (_: Exception) { emptySet() }
}

fun motivosDe(c: Context, pkg: String): List<Pair<Int, String>> = motivosDe(c, pkg, Entorno(c))
@Suppress("DEPRECATION")
private fun motivosDe(c: Context, pkg: String, e: Entorno): List<Pair<Int, String>> {
    val pm = c.packageManager
    val p = try { pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS) } catch (_: Exception) { return emptyList() }
    val a = p.applicationInfo ?: return emptyList()
    val espia = listOf(Manifest.permission.CAMERA to "cámara", Manifest.permission.RECORD_AUDIO to "micrófono", Manifest.permission.ACCESS_FINE_LOCATION to "ubicación",
        Manifest.permission.READ_CONTACTS to "contactos", Manifest.permission.READ_CALL_LOG to "llamadas").filter { concedido(p, it.first) }.map { it.second }
    val tienda = try { if (Build.VERSION.SDK_INT >= 30) pm.getInstallSourceInfo(pkg).installingPackageName else pm.getInstallerPackageName(pkg) } catch (_: Exception) { null }
    return evaluarApp(DatosApp(pkg, pm.getApplicationLabel(a).toString(), tienda in TIENDAS, pkg in e.acc, pkg in e.admins, pkg in e.notif,
        concedido(p, Manifest.permission.READ_SMS) || concedido(p, Manifest.permission.RECEIVE_SMS), espia,
        pm.getLaunchIntentForPackage(pkg) == null, a.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0, a.targetSdkVersion, firmadaPorGoogle(pm, pkg)))
}

@Suppress("DEPRECATION")
fun leerApps(c: Context): List<AppVista> {
    val pm = c.packageManager
    val e = Entorno(c)
    val datos = datosHoy(c)
    return pm.getInstalledApplications(0).filter { it.packageName != c.packageName }.map { a ->
        val d = datos[a.uid] ?: LongArray(3)
        val s = deSistema(a)
        AppVista(a.packageName, pm.getApplicationLabel(a).toString(), a.uid, s,
            pm.checkPermission(Manifest.permission.INTERNET, a.packageName) == PackageManager.PERMISSION_GRANTED,
            if (s) emptyList() else motivosDe(c, a.packageName, e), d[0], d[1], d[2])
    }
}

@Suppress("DEPRECATION")
fun tieneAccesoUso(c: Context): Boolean =
    (c.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager).unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName) == AppOpsManager.MODE_ALLOWED

/** Bytes de hoy por UID: bajada, subida y cuántos fueron por datos móviles. */
@Suppress("DEPRECATION")
private fun datosHoy(c: Context): Map<Int, LongArray> {
    val r = HashMap<Int, LongArray>()
    if (!tieneAccesoUso(c)) return r
    val desde = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0) }.timeInMillis
    val m = c.getSystemService(Context.NETWORK_STATS_SERVICE) as NetworkStatsManager
    for (tipo in intArrayOf(ConnectivityManager.TYPE_WIFI, ConnectivityManager.TYPE_MOBILE)) try {
        val s = m.querySummary(tipo, null, desde, System.currentTimeMillis()) ?: continue
        val b = NetworkStats.Bucket()
        while (s.hasNextBucket()) {
            s.getNextBucket(b)
            val a = r.getOrPut(b.uid) { LongArray(3) }
            a[0] += b.rxBytes; a[1] += b.txBytes
            if (tipo == ConnectivityManager.TYPE_MOBILE) a[2] += b.rxBytes + b.txBytes
        }
        s.close()
    } catch (_: Exception) { }
    return r
}

// SHA-256 de los certificados con los que Google firma Play Store y sus servicios
private val CERT_GOOGLE = setOf(
    "f0fd6c5b410f25cb25c3b53346c8972fae30f8ee7411df910480ad6b2d60db83",
    "7ce83c1b71f3d572fed04c8d40c5cb10ff75e6d87d9df6fbd53f0468c2905053",
)

@Suppress("DEPRECATION")
private fun firmadaPorGoogle(pm: PackageManager, pkg: String): Boolean = try {
    val i = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo
    val firmas = if (i == null || i.hasMultipleSigners()) null else i.signingCertificateHistory
    firmas.orEmpty().any { hex(MessageDigest.getInstance("SHA-256").digest(it.toByteArray())) in CERT_GOOGLE }
} catch (_: Exception) { false }

private fun hex(b: ByteArray) = b.joinToString("") { fmt("%02x", it.toInt() and 0xFF) }

private fun concedido(p: PackageInfo, permiso: String): Boolean {
    val i = p.requestedPermissions?.indexOf(permiso) ?: -1
    val f = p.requestedPermissionsFlags ?: return false
    return i >= 0 && f[i] and PackageInfo.REQUESTED_PERMISSION_GRANTED != 0
}
