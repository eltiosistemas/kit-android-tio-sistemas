// Búsqueda BÁSICA de sospechas. NO borra ni modifica nada: solo informa.
package com.tiosistemas.monitorsistema

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.KeyguardManager
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale

const val ALTO = 0
const val MEDIO = 1
const val BAJO = 2

class Sospecha(val nivel: Int, val elemento: String, val motivo: String, val pkg: String? = null)

class DatosApp(
    val pkg: String,
    val nombre: String,
    val deTienda: Boolean,
    val instalador: String?,
    val accesibilidad: Boolean = false,
    val admin: Boolean = false,
    val leeNotificaciones: Boolean = false,
    val leeSms: Boolean = false,
    val permisosEspia: List<String> = emptyList(),
    val sinIcono: Boolean = false,
    val depurable: Boolean = false,
    val targetSdk: Int = 36,
    val firmaGoogle: Boolean = false,
)

private val TIENDAS = setOf(
    "com.android.vending", "com.google.android.feedback", "com.amazon.venezia", "com.sec.android.app.samsungapps",
    "com.huawei.appmarket", "com.xiaomi.mipicks", "com.xiaomi.market", "com.oppo.market", "com.heytap.market",
    "com.bbk.appstore", "com.vivo.appstore", "org.fdroid.fdroid", "app.grapheneos.apps", "app.accrescent.client",
)

fun esTienda(instalador: String?) = instalador in TIENDAS

private val NOMBRES_SISTEMA = setOf(
    "google play store", "play store", "google play services", "servicios de google play", "google play protect", "play protect",
    "android system", "sistema android", "system ui", "ajustes", "configuración", "settings", "system update",
    "actualización del sistema", "android system webview",
)

/** Reglas para una app que NO venía con el teléfono. */
fun evaluarApp(a: DatosApp): List<Sospecha> {
    val s = ArrayList<Sospecha>()
    fun add(n: Int, m: String) { s.add(Sospecha(n, a.nombre, m, a.pkg)) }
    // Firmada por Google = auténtica, venga de donde venga (p. ej. Google Play en GrapheneOS)
    val fuera = !a.deTienda && !a.firmaGoogle
    if (fuera && (a.nombre.trim().lowercase() in NOMBRES_SISTEMA ||
                a.pkg.startsWith("com.android.") || a.pkg.startsWith("com.google.android.")))
        add(ALTO, "Usa un nombre propio de Android o Google, pero no viene de una tienda")
    if (a.accesibilidad) add(if (fuera) ALTO else MEDIO, "Tiene accesibilidad activa: puede ver la pantalla y tocar por ti")
    if (a.admin) add(if (fuera) ALTO else MEDIO, "Es administradora del dispositivo: puede bloquearlo o impedir que la desinstales")
    if (a.leeNotificaciones) add(if (fuera) ALTO else BAJO, "Puede leer todas tus notificaciones (incluidos códigos de verificación)")
    if (a.leeSms) add(if (fuera) ALTO else BAJO, "Tiene permiso para leer tus SMS")
    if (fuera && a.permisosEspia.size >= 2) add(MEDIO, "Permisos sensibles concedidos: " + a.permisosEspia.joinToString(", "))
    if (fuera && a.sinIcono) add(MEDIO, "No tiene icono para abrirla (puede ser un complemento o estar escondida)")
    if (a.targetSdk < 23) add(MEDIO, "Hecha para un Android muy antiguo: recibe permisos sin preguntarte")
    if (a.depurable) add(BAJO, "Es una versión de prueba (depurable)")
    if (fuera) add(BAJO, "Instalada fuera de una tienda conocida" + (a.instalador?.takeIf { !it.endsWith(".packageinstaller") }?.let { " (por $it)" } ?: " (con un archivo APK)"))
    return s
}

class Resultado(val sospechas: List<Sospecha>, val revisadas: Int) {
    fun cuenta(n: Int) = sospechas.count { it.nivel == n }
}

@Suppress("DEPRECATION")
fun instaladorDe(pm: PackageManager, pkg: String): String? = try {
    if (Build.VERSION.SDK_INT >= 30) pm.getInstallSourceInfo(pkg).installingPackageName else pm.getInstallerPackageName(pkg)
} catch (_: Exception) { null }

fun deSistema(a: ApplicationInfo) = a.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0

fun escanear(c: Context, progreso: (String) -> Unit): Resultado {
    val s = ArrayList<Sospecha>()
    progreso("ajustes del teléfono")
    revisarTelefono(c, s)

    val pm = c.packageManager
    val acc = (c.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager)
        .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
        .mapNotNull { it.resolveInfo?.serviceInfo?.packageName }.toSet()
    val admins = (c.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager)
        .activeAdmins.orEmpty().map { it.packageName }.toSet()
    val notif = try {
        Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners").orEmpty()
            .split(':').map { it.substringBefore('/') }.toSet()
    } catch (_: Exception) { emptySet() }

    @Suppress("DEPRECATION")
    val apps = pm.getInstalledApplications(0).filter { !deSistema(it) && it.packageName != c.packageName }
    apps.forEachIndexed { i, a ->
        progreso("apps ${i + 1} de ${apps.size}")
        val p = try {
            @Suppress("DEPRECATION") pm.getPackageInfo(a.packageName, PackageManager.GET_PERMISSIONS)
        } catch (_: Exception) { return@forEachIndexed }
        val espia = ArrayList<String>()
        if (concedido(p, Manifest.permission.CAMERA)) espia.add("cámara")
        if (concedido(p, Manifest.permission.RECORD_AUDIO)) espia.add("micrófono")
        if (concedido(p, Manifest.permission.ACCESS_FINE_LOCATION)) espia.add("ubicación")
        if (concedido(p, Manifest.permission.READ_CONTACTS)) espia.add("contactos")
        if (concedido(p, Manifest.permission.READ_CALL_LOG)) espia.add("llamadas")
        val inst = instaladorDe(pm, a.packageName)
        s += evaluarApp(DatosApp(
            pkg = a.packageName,
            nombre = pm.getApplicationLabel(a).toString(),
            deTienda = esTienda(inst),
            instalador = inst,
            accesibilidad = a.packageName in acc,
            admin = a.packageName in admins,
            leeNotificaciones = a.packageName in notif,
            leeSms = concedido(p, Manifest.permission.READ_SMS) || concedido(p, Manifest.permission.RECEIVE_SMS),
            permisosEspia = espia,
            sinIcono = pm.getLaunchIntentForPackage(a.packageName) == null,
            depurable = a.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0,
            targetSdk = a.targetSdkVersion,
            firmaGoogle = firmadaPorGoogle(pm, a.packageName),
        ))
    }
    return Resultado(s.sortedWith(compareBy({ it.nivel }, { it.elemento.lowercase() })), apps.size)
}

// SHA-256 de los certificados con los que Google firma Play Store y sus servicios
private val CERT_GOOGLE = setOf(
    "f0fd6c5b410f25cb25c3b53346c8972fae30f8ee7411df910480ad6b2d60db83",
    "7ce83c1b71f3d572fed04c8d40c5cb10ff75e6d87d9df6fbd53f0468c2905053",
)

@Suppress("DEPRECATION")
private fun firmadaPorGoogle(pm: PackageManager, pkg: String): Boolean = try {
    val firmas = if (Build.VERSION.SDK_INT >= 28) {
        val i = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo
        if (i == null || i.hasMultipleSigners()) null else i.signingCertificateHistory
    } else @Suppress("PackageManagerGetSignatures") pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES).signatures?.takeIf { it.size == 1 }
    firmas.orEmpty().any { hex(MessageDigest.getInstance("SHA-256").digest(it.toByteArray())) in CERT_GOOGLE }
} catch (_: Exception) { false }

private fun hex(b: ByteArray) = b.joinToString("") { fmt("%02x", it.toInt() and 0xFF) }

private fun concedido(p: PackageInfo, permiso: String): Boolean {
    val i = p.requestedPermissions?.indexOf(permiso) ?: -1
    val f = p.requestedPermissionsFlags ?: return false
    return i >= 0 && f[i] and PackageInfo.REQUESTED_PERMISSION_GRANTED != 0
}

private fun revisarTelefono(c: Context, s: MutableList<Sospecha>) {
    fun global(k: String) = try { Settings.Global.getInt(c.contentResolver, k, 0) } catch (_: Exception) { 0 }
    val kg = c.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
    val conBloqueo = if (Build.VERSION.SDK_INT >= 23) kg.isDeviceSecure else kg.isKeyguardSecure
    if (!conBloqueo) s.add(Sospecha(MEDIO, "Bloqueo de pantalla", "No tienes PIN, patrón ni contraseña"))
    if (global(Settings.Global.ADB_ENABLED) == 1)
        s.add(Sospecha(MEDIO, "Depuración USB", "Está activada: un PC autorizado puede controlar el teléfono. Apágala si no la usas"))
    if (global("adb_wifi_enabled") == 1)
        s.add(Sospecha(MEDIO, "Depuración inalámbrica", "Está activada: apágala si no la usas"))
    if (Build.VERSION.SDK_INT >= 23) {
        try {
            val f = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(Build.VERSION.SECURITY_PATCH)
            val dias = (System.currentTimeMillis() - f!!.time) / 86_400_000
            if (dias > 180) s.add(Sospecha(if (dias > 365) ALTO else MEDIO, "Parche de seguridad",
                "Es de ${Build.VERSION.SECURITY_PATCH} (hace $dias días): busca actualizaciones"))
        } catch (_: Exception) { }
    }
    if (listOf("/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su").any { File(it).exists() })
        s.add(Sospecha(MEDIO, "Root", "Se encontró «su»: el teléfono parece rooteado"))
    if (Build.TAGS?.contains("test-keys") == true)
        s.add(Sospecha(MEDIO, "Sistema", "Android firmado con llaves de prueba (ROM no oficial)"))
    try {
        val ks = KeyStore.getInstance("AndroidCAStore").apply { load(null) }
        val n = ks.aliases().toList().count { it.startsWith("user:") }
        if (n > 0) s.add(Sospecha(MEDIO, "Certificados", "Hay $n certificado(s) raíz añadidos a mano: podrían servir para espiar conexiones"))
    } catch (_: Exception) { }
    System.getProperty("http.proxyHost")?.takeIf { it.isNotEmpty() }?.let {
        s.add(Sospecha(MEDIO, "Proxy", "El tráfico web pasa por $it"))
    }
    val cm = c.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    @Suppress("DEPRECATION")
    if (cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true })
        s.add(Sospecha(BAJO, "VPN", "Hay una VPN activa: todo tu tráfico puede pasar por ella"))
}

fun sha256(ruta: String): String {
    val md = MessageDigest.getInstance("SHA-256")
    File(ruta).inputStream().use { f ->
        val b = ByteArray(1 shl 16)
        while (true) { val n = f.read(b); if (n < 0) break; md.update(b, 0, n) }
    }
    return hex(md.digest())
}
