// Lo que se piensa sin tocar Android: qué es cada permiso, cuánto peligro tiene y qué merece un aviso.
package com.tiosistemas.verpermisos

const val VERSION = "1.0"
const val CREDITO = "Hecho por @tio.sistemas"
private const val P = "android.permission."
const val DIA = 86_400_000L

enum class Estado(val titulo: String) { SIEMPRE("encendido siempre"), ENCENDIDO("encendido"), AL_USAR("solo mientras la usas"), APROX("solo tu zona aproximada"), PARTE("solo lo que elegiste"), NO("apagado"); val si get() = this != NO }

/** Cada cosa que una app puede tener encendida. Nivel: 3 muy delicado, 2 delicado, 1 poco, 0 normal. */
enum class Cosa(val titulo: String, val nivel: Int, val explica: String, val quien: String, vararg permisos: String) {
    ACCESIBILIDAD("Accesibilidad", 3, "Puede leer todo lo que sale en pantalla y tocar por ti. Es lo que más buscan las apps que roban cuentas.", "Lectores de pantalla, control del móvil a distancia, alguna alarma o gestor de contraseñas."),
    ADMIN("Administrador del móvil", 3, "Puede bloquear el móvil o borrarlo entero, y cuesta más desinstalarla.", "Apps del trabajo o de encontrar el móvil perdido."),
    LEE_AVISOS("Leer tus notificaciones", 3, "Ve los mensajes que te llegan y los códigos del banco que salen en los avisos.", "Pulseras y relojes, launchers, coche."),
    SMS("SMS", 3, "Puede leer o mandar SMS, también los códigos para entrar en tus cuentas.", "Tu app de mensajes y poco más.", "READ_SMS", "RECEIVE_SMS", "SEND_SMS", "RECEIVE_MMS", "RECEIVE_WAP_PUSH"),
    UBICACION("Ubicación", 2, "Sabe dónde estás. Si está encendida siempre, también con la app cerrada.", "Mapas, transporte, el tiempo.", "ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION", "ACCESS_BACKGROUND_LOCATION"),
    MICROFONO("Micrófono", 2, "Puede grabar sonido. Android enseña un punto verde arriba cuando se usa.", "Llamadas, notas de voz, vídeos.", "RECORD_AUDIO", "RECORD_BACKGROUND_AUDIO"),
    CAMARA("Cámara", 2, "Puede hacer fotos y vídeos. Android enseña un punto verde arriba cuando se usa.", "Cámara, videollamadas, leer QR.", "CAMERA", "BACKGROUND_CAMERA"),
    CONTACTOS("Contactos", 2, "Ve los nombres y teléfonos de tu gente, que no ha dado permiso.", "Teléfono, mensajería, correo.", "READ_CONTACTS", "WRITE_CONTACTS", "GET_ACCOUNTS"),
    LLAMADAS("Registro de llamadas", 2, "Ve con quién hablas, cuándo y cuánto rato.", "Tu app de teléfono.", "READ_CALL_LOG", "WRITE_CALL_LOG", "PROCESS_OUTGOING_CALLS"),
    ENCIMA("Dibujar encima de otras apps", 2, "Puede tapar la pantalla con ventanas falsas, por ejemplo encima del banco.", "Burbujas de chat, alarmas, grabadores de pantalla."),
    INSTALA("Instalar otras apps", 2, "Puede abrir la instalación de otras apps. Android siempre te pregunta antes.", "Tiendas de apps, navegador, gestor de archivos."),
    ARCHIVOS("Todos los archivos", 2, "Lee, cambia y borra cualquier archivo de tu memoria.", "Gestores de archivos y copias de seguridad."),
    USO("Ver qué apps usas", 2, "Sabe qué apps abres y cuánto rato.", "Apps de tiempo de pantalla y monitores del móvil."),
    TECLADO("Teclado", 2, "Todo lo que escribes pasa por ella.", "Solo el teclado que uses tú."),
    VPN("Hacer de VPN", 2, "Todo tu internet puede pasar por ella.", "Tu VPN o tu cortafuegos."),
    SALUD("Salud y pulso", 2, "Ve datos de tu cuerpo: pulso, sueño, ejercicio.", "Apps de deporte o de salud.", "BODY_SENSORS", "BODY_SENSORS_BACKGROUND"),
    TELEFONO("Teléfono", 1, "Puede llamar o ver tu número y si estás en una llamada.", "Teléfono, mensajería, bancos.", "READ_PHONE_STATE", "READ_PHONE_NUMBERS", "CALL_PHONE", "ANSWER_PHONE_CALLS", "ADD_VOICEMAIL", "USE_SIP", "ACCEPT_HANDOVER"),
    CALENDARIO("Calendario", 1, "Ve tus citas y con quién las tienes.", "Calendario y correo.", "READ_CALENDAR", "WRITE_CALENDAR"),
    FOTOS("Fotos, vídeos y música", 1, "Ve las fotos, vídeos o audios guardados en el móvil.", "Galería, editores, redes sociales.", "READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO", "READ_MEDIA_AUDIO", "READ_MEDIA_VISUAL_USER_SELECTED", "READ_EXTERNAL_STORAGE", "WRITE_EXTERNAL_STORAGE"),
    ACTIVIDAD("Actividad física", 1, "Sabe si andas, corres o vas en coche, y cuenta tus pasos.", "Podómetros y apps de deporte.", "ACTIVITY_RECOGNITION"),
    CERCANOS("Aparatos cercanos", 1, "Busca y conecta aparatos por Bluetooth o en tu Wi‑Fi.", "Auriculares, relojes, tele, impresora.", "BLUETOOTH_SCAN", "BLUETOOTH_CONNECT", "BLUETOOTH_ADVERTISE", "NEARBY_WIFI_DEVICES", "UWB_RANGING", "RANGING"),
    AJUSTES("Cambiar ajustes", 1, "Puede cambiar ajustes como el brillo o el tono de llamada.", "Apps de tonos y de brillo."),
    BATERIA("Trabajar siempre por detrás", 1, "Se salta el ahorro de batería. Gasta más y está más tiempo despierta.", "Mensajería, alarmas, VPN."),
    AVISOS("Mandarte notificaciones", 0, "Puede enseñarte avisos. Molesta, pero no es peligroso.", "Casi todas.", "POST_NOTIFICATIONS"),
    RED_CASA("Red de tu casa", 0, "Puede hablar con los aparatos de tu Wi‑Fi. Desde Android 17 se puede quitar; a las apps sin actualizar se lo da solo.", "Tele, impresora, altavoces, escáneres de red.", "ACCESS_LOCAL_NETWORK"),
    INTERNET("Internet", 0, "Puede conectarse. Es normal, pero sin internet una app no puede mandar tus datos por su cuenta.", "Casi todas.", "INTERNET");
    val permisos = permisos.map { P + it }
}

/** Peligro real según cómo esté encendido: la ubicación permanente pesa más que la aproximada. */
fun nivel(c: Cosa, e: Estado) = when { !e.si -> 0; c == Cosa.UBICACION && e == Estado.SIEMPRE -> 3; e == Estado.APROX || e == Estado.PARTE -> minOf(1, c.nivel); else -> c.nivel }

class App(val paquete: String, val nombre: String, val fabrica: Boolean, val cosas: Map<Cosa, Estado>, val tienda: String? = null, val instalada: Long = 0, val sdk: Int = 36, val icono: Boolean = true, val juego: Boolean = false, val encendida: Boolean = true, val version: String = "", val propia: Boolean = false) {
    var tamano = 0L
    /** Última vez abierta: 0 si Android no guarda registro. */
    var usada = 0L
    val si get() = cosas.filterValues { it.si }
    val grado = cosas.maxOfOrNull { nivel(it.key, it.value) } ?: 0
    val puntos = cosas.entries.sumOf { intArrayOf(0, 1, 3, 8)[nivel(it.key, it.value)] }
    fun tiene(c: Cosa) = cosas[c]?.si == true
    /** Trabaja sin que la abras, así que «no la usas» no quiere decir que sobre. */
    val porDetras get() = !icono || listOf(Cosa.ACCESIBILIDAD, Cosa.ADMIN, Cosa.LEE_AVISOS, Cosa.TECLADO, Cosa.VPN).any { tiene(it) }
}

/** Junta los permisos sueltos de Android en cosas que se entienden. [dados]: pedido -> concedido. [frena]: concedido pero bloqueado por detrás. */
fun estados(dados: Map<String, Boolean>, movil: Int, sdk: Int, frena: Set<String> = emptySet()): Map<Cosa, Estado> {
    fun hay(p: String) = dados[P + p] == true && P + p !in frena
    val r = LinkedHashMap<Cosa, Estado>()
    for (c in Cosa.entries) {
        var pide = c.permisos.filter { it in dados }
        // Desde Android 13 estos dos ya no abren nada a las apps modernas
        if (c == Cosa.FOTOS && movil >= 33 && sdk >= 33) pide = pide.filter { !it.endsWith("_EXTERNAL_STORAGE") }
        if (c == Cosa.SALUD) pide = pide + dados.keys.filter { it.startsWith(P + "health.") }
        if (pide.isEmpty()) continue
        val on = pide.filter { dados[it] == true && it !in frena }.map { it.removePrefix(P) }
        r[c] = when {
            on.isEmpty() -> Estado.NO
            c == Cosa.UBICACION -> when { !hay("ACCESS_FINE_LOCATION") && !hay("ACCESS_COARSE_LOCATION") -> Estado.NO; movil < 29 || hay("ACCESS_BACKGROUND_LOCATION") -> Estado.SIEMPRE; !hay("ACCESS_FINE_LOCATION") -> Estado.APROX; else -> Estado.AL_USAR }
            c == Cosa.CAMARA -> if (!hay("CAMERA")) Estado.NO else if (movil < 30 || hay("BACKGROUND_CAMERA")) Estado.SIEMPRE else Estado.AL_USAR
            c == Cosa.MICROFONO -> if (!hay("RECORD_AUDIO")) Estado.NO else if (movil < 30 || hay("RECORD_BACKGROUND_AUDIO")) Estado.SIEMPRE else Estado.AL_USAR
            c == Cosa.FOTOS && on == listOf("READ_MEDIA_VISUAL_USER_SELECTED") -> Estado.PARTE
            else -> Estado.ENCENDIDO
        }
    }
    return r
}

/** De dónde salió la app, en cristiano. */
fun tienda(p: String?) = when (p) {
    "com.android.vending" -> "Google Play"; "org.fdroid.fdroid", "org.fdroid.basic", "com.looker.droidify" -> "F‑Droid"; "com.uptodown" -> "Uptodown"; "com.aurora.store" -> "Aurora Store"; "app.accrescent.client" -> "Accrescent"
    "app.grapheneos.apps" -> "Tienda de GrapheneOS"; "com.sec.android.app.samsungapps" -> "Galaxy Store"; "com.xiaomi.mipicks", "com.xiaomi.market" -> "GetApps"; "com.huawei.appmarket" -> "AppGallery"; "com.amazon.venezia" -> "Amazon"; "dev.imranr.obtainium", "dev.imranr.obtainium.fdroid" -> "Obtainium"
    null, "com.android.shell", "com.google.android.packageinstaller", "com.android.packageinstaller" -> "un archivo APK o desde el PC"; else -> p
}
private val TIENDAS = setOf("com.android.vending", "org.fdroid.fdroid", "org.fdroid.basic", "com.looker.droidify", "com.aurora.store", "app.accrescent.client", "app.grapheneos.apps", "com.sec.android.app.samsungapps", "com.xiaomi.mipicks", "com.xiaomi.market", "com.huawei.appmarket", "com.amazon.venezia")
fun fueraDeTienda(a: App) = !a.fabrica && a.tienda !in TIENDAS

private val SIMPLES = Regex("\\b(linterna|flashlight|torch|calculadora|calculator|brújula|compass|fondos? de pantalla|wallpapers?|cronómetro|stopwatch|regla|ruler)\\b", RegexOption.IGNORE_CASE)

/** Avisos con su motivo. Son pistas para mirar, no una acusación: una app buena puede necesitarlo. */
fun avisos(a: App): List<String> = ArrayList<String>().apply {
    if (a.fabrica || a.propia) return this
    val sale = a.tiene(Cosa.INTERNET); val malos = a.si.filter { nivel(it.key, it.value) >= 2 }.keys
    if (a.tiene(Cosa.ACCESIBILIDAD)) add(if (sale) "Puede leer tu pantalla y tocar por ti, y además tiene internet" else "Puede leer tu pantalla y tocar por ti")
    if (a.tiene(Cosa.ACCESIBILIDAD) && a.tiene(Cosa.ENCIMA)) add("Lee la pantalla y también puede taparla: es la pareja típica de las apps que roban cuentas")
    if (a.tiene(Cosa.ADMIN)) add("Es administradora: puede bloquear o borrar el móvil")
    if (a.tiene(Cosa.LEE_AVISOS)) add("Lee todas tus notificaciones${if (sale) " y tiene internet" else ""}")
    if (a.tiene(Cosa.SMS)) add("Tiene acceso a tus SMS${if (sale) " y a internet: podría sacar los códigos del banco" else ""}")
    if (a.cosas[Cosa.UBICACION] == Estado.SIEMPRE) add("Sabe dónde estás aunque la tengas cerrada")
    val raros = malos.filter { it !in setOf(Cosa.ACCESIBILIDAD, Cosa.ADMIN, Cosa.LEE_AVISOS, Cosa.SMS) }
    if (raros.isNotEmpty() && (a.juego || SIMPLES.containsMatchIn(a.nombre) && !(raros == listOf(Cosa.CAMARA) && Regex("linterna|flashlight|torch", RegexOption.IGNORE_CASE).containsMatchIn(a.nombre)))) add("Raro para ${if (a.juego) "un juego" else "una app tan sencilla"}: ${raros.joinToString(", ") { it.titulo.lowercase() }}")
    if (malos.isNotEmpty() && a.sdk < 23) add("Es tan antigua que recibió sus permisos sin preguntarte")
    if (a.grado == 3 && fueraDeTienda(a)) add("No viene de una tienda conocida: asegúrate de que sabes de dónde la sacaste")
}

/** Las que llevan [dias] sin abrirse, de la más olvidada a la menos. Las recién instaladas no cuentan. */
fun sinUsar(l: List<App>, hoy: Long, dias: Int) = l.filter { !it.fabrica && !it.propia && maxOf(it.usada, it.instalada) < hoy - dias * DIA }.sortedWith(compareBy({ it.usada }, { it.instalada }))

fun orden(l: List<App>) = l.sortedWith(compareByDescending<App> { it.grado }.thenByDescending { it.puntos }.thenBy { it.nombre.lowercase() })
fun busca(l: List<App>, t: String) = t.trim().lowercase().let { b -> l.filter { b in it.nombre.lowercase() || b in it.paquete.lowercase() } }

fun tamano(b: Long) = when { b >= 1_000_000_000 -> String.format(java.util.Locale.ROOT, "%.1f GB", b / 1e9).replace('.', ','); b >= 1_000_000 -> "${(b + 500_000) / 1_000_000} MB"; else -> "${(b + 500) / 1000} kB" }
fun hace(t: Long, hoy: Long): String { val d = ((hoy - t) / DIA).toInt(); return when { d < 1 -> "hoy"; d == 1 -> "hace 1 día"; d < 60 -> "hace $d días"; d < 730 -> "hace ${d / 30} meses"; else -> "hace ${d / 365} años" } }
fun cuantas(n: Int, una: String, varias: String = una + "s") = "$n ${if (n == 1) una else varias}"

fun informe(l: List<App>, fecha: String) = buildString {
    val mias = orden(l.filter { !it.fabrica }); append("VerPermisos $VERSION - $fecha\n${cuantas(mias.size, "app tuya", "apps tuyas")} y ${l.size - mias.size} de fábrica\n")
    for (a in mias) {
        append("\n${"!".repeat(a.grado).ifEmpty { "-" }} ${a.nombre} (${a.paquete})\n")
        for ((c, e) in a.si.entries.sortedByDescending { nivel(it.key, it.value) }) append("    ${c.titulo}: ${e.titulo}\n")
        for (v in avisos(a)) append("    > $v\n")
    }
    append("\n!!! muy delicado, !! delicado, ! poco, - normal\n$CREDITO\n")
}
