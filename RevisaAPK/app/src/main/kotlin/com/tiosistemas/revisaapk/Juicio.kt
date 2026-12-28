// Qué significa lo que se ha encontrado. Nunca dice «es segura»: solo lo que se ve desde fuera.
package com.tiosistemas.revisaapk

private const val P = "android.permission."
/** Lo delicado que puede pedir una app. Nivel: 3 muy delicado, 2 delicado, 1 poco. */
enum class Poder(val titulo: String, val nivel: Int, val explica: String, vararg p: String) {
    ACCESIBILIDAD("Accesibilidad", 3, "Podría leer toda la pantalla y tocar por ti. Es lo que más usan las apps que roban cuentas."),
    ADMIN("Administrador del móvil", 3, "Podría bloquear o borrar el móvil, y cuesta más desinstalarla."),
    AVISOS("Leer tus notificaciones", 3, "Vería tus mensajes y los códigos del banco que salen en los avisos."),
    SMS("SMS", 3, "Podría leer o mandar SMS, también los códigos para entrar en tus cuentas.", "READ_SMS", "RECEIVE_SMS", "SEND_SMS", "RECEIVE_MMS"),
    ENCIMA("Dibujar encima de otras apps", 2, "Podría poner una ventana falsa encima del banco.", "SYSTEM_ALERT_WINDOW"),
    INSTALA("Instalar otras apps", 2, "Podría pedirte que instales más cosas.", "REQUEST_INSTALL_PACKAGES"),
    ARCHIVOS("Todos los archivos", 2, "Leería y borraría cualquier archivo de tu memoria.", "MANAGE_EXTERNAL_STORAGE"),
    UBICACION("Ubicación", 2, "Sabría dónde estás.", "ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION", "ACCESS_BACKGROUND_LOCATION"),
    MICROFONO("Micrófono", 2, "Podría grabar sonido.", "RECORD_AUDIO"), CAMARA("Cámara", 2, "Podría hacer fotos y vídeos.", "CAMERA"),
    CONTACTOS("Contactos", 2, "Vería los nombres y teléfonos de tu gente.", "READ_CONTACTS", "WRITE_CONTACTS"),
    LLAMADAS("Registro de llamadas", 2, "Vería con quién hablas y cuándo.", "READ_CALL_LOG", "WRITE_CALL_LOG", "PROCESS_OUTGOING_CALLS"),
    TECLADO("Teclado", 2, "Si lo eliges como teclado, todo lo que escribes pasa por ella."), VPN("Hacer de VPN", 2, "Todo tu internet podría pasar por ella."),
    USO("Ver qué apps usas", 2, "Sabría qué apps abres y cuánto rato.", "PACKAGE_USAGE_STATS"),
    APPS("Ver tus apps instaladas", 1, "Sabría qué apps tienes, por ejemplo tu banco.", "QUERY_ALL_PACKAGES"),
    TELEFONO("Teléfono", 1, "Podría llamar o ver tu número.", "READ_PHONE_STATE", "READ_PHONE_NUMBERS", "CALL_PHONE", "ANSWER_PHONE_CALLS"),
    CALENDARIO("Calendario", 1, "Vería tus citas.", "READ_CALENDAR", "WRITE_CALENDAR"),
    FOTOS("Fotos, vídeos y música", 1, "Vería lo que guardas en la galería.", "READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO", "READ_MEDIA_AUDIO", "READ_EXTERNAL_STORAGE", "WRITE_EXTERNAL_STORAGE"),
    CERCANOS("Bluetooth y aparatos cercanos", 1, "Buscaría aparatos a tu alrededor.", "BLUETOOTH_SCAN", "BLUETOOTH_CONNECT", "NEARBY_WIFI_DEVICES"),
    ARRANQUE("Arrancar con el móvil", 1, "Se pondría en marcha sola al encenderlo.", "RECEIVE_BOOT_COMPLETED"),
    INTERNET("Internet", 0, "Puede conectarse. Casi todas lo piden.", "INTERNET");
    val permisos = p.map { P + it }
}
class Paquete(val nombre: String, val paquete: String, val version: String, val codigo: Long, val minSdk: Int, val sdk: Int, val permisos: Set<String>, val guardas: Set<String> = emptySet(), val depurable: Boolean = false, val soloPruebas: Boolean = false, val sinCifrar: Boolean = false) {
    /** [guardas]: los permisos que protegen sus piezas; delatan si trae accesibilidad, teclado, VPN... */
    val poderes: List<Poder> = Poder.entries.filter { c -> c.permisos.any { it in permisos } || when (c) { Poder.ACCESIBILIDAD -> "BIND_ACCESSIBILITY_SERVICE"; Poder.ADMIN -> "BIND_DEVICE_ADMIN"; Poder.AVISOS -> "BIND_NOTIFICATION_LISTENER_SERVICE"; Poder.TECLADO -> "BIND_INPUT_METHOD"; Poder.VPN -> "BIND_VPN_SERVICE"; else -> null }?.let { P + it in guardas } == true }
}
class Puesta(val nombre: String, val paquete: String, val version: String, val codigo: Long, val huellas: Set<String>, val permisos: Set<String>)
/** Nivel: 3 rojo, 2 amarillo, 1 dato, 0 bueno. */
class Aviso(val nivel: Int, val titulo: String, val explica: String)

/** [puesta]: la misma app si ya la tienes. [gemelas]: otras instaladas que se llaman igual. [esLaPuesta]: se está mirando la propia app instalada. [deTienda]: la misma firma ya llegó por una tienda conocida, así que lo delicado pesa menos. */
fun juzga(p: Paquete, f: Firma, d: Dentro, puesta: Puesta?, gemelas: List<Puesta>, movil: Int, abis: List<String>, esLaPuesta: Boolean = false, deTienda: Boolean = false): List<Aviso> = ArrayList<Aviso>().apply {
    val hay = p.poderes.toSet()
    if (!f.vale) add(Aviso(3, "Firma rota", "${f.error}. Android no debería dejarte instalarla. Bájala otra vez de su sitio oficial."))
    else if (f.entera) add(Aviso(0, "No se ha tocado desde que se firmó", "He comprobado el archivo entero contra su firma. Eso no dice que su autor sea de fiar."))
    else add(Aviso(1, "Firma correcta a medias", "La firma vale, pero usa un sistema con el que no puedo repasar todo el contenido."))
    if (f.vale && f.publica) add(Aviso(3, "Firmada con una clave que tiene todo el mundo", "Usa la clave de ejemplo de Android. Cualquiera puede hacer una «actualización» falsa. Es típico de apps modificadas."))
    if (f.vale && f.dePruebas) add(Aviso(2, "Firmada con una clave de pruebas", "No es una versión oficial: la compiló alguien en su ordenador."))
    if (puesta != null && !esLaPuesta && f.vale) { if (f.huellas.none { it in puesta.huellas }) add(Aviso(3, "La firmó otra persona", "Ya tienes «${puesta.nombre}» ${puesta.version}, firmada con otra clave. Esta no viene del mismo sitio. Android no te dejará ponerla encima; no borres la tuya para meter esta sin estar seguro."))
        else { add(Aviso(0, "Misma firma que la que tienes", "Tienes la ${puesta.version} y la firmó la misma clave.")); if (p.codigo < puesta.codigo) add(Aviso(2, "Es más vieja que la tuya", "Tienes la ${puesta.version} y esta es la ${p.version}. Android no deja ir hacia atrás.")) else if (p.codigo == puesta.codigo) add(Aviso(1, "Es la misma versión que ya tienes", "No hace falta instalarla otra vez."))
            val antes = Paquete("", "", "", 0, 0, 0, puesta.permisos).poderes.toSet(); val nuevos = hay.filter { it.nivel > 0 && it.permisos.any { x -> x in p.permisos } && it !in antes }; if (nuevos.isNotEmpty()) add(Aviso(2, "Pide cosas nuevas", "La que tienes no pedía: " + nuevos.joinToString(", ") { it.titulo } + ".")) } }
    for (g in gemelas) if (f.huellas.none { it in g.huellas }) add(Aviso(2, "Se llama igual que otra que tienes", "Ya tienes una «${g.nombre}» (${g.paquete}), pero esta es otra app: ${p.paquete}. Puede ser una imitación."))
    val troyano = Poder.ACCESIBILIDAD in hay && (Poder.ENCIMA in hay || Poder.SMS in hay || Poder.INSTALA in hay); val fuertes = hay.filter { it.nivel == 3 && !(it == Poder.SMS && Poder.INTERNET in hay) }
    if (!troyano && fuertes.isNotEmpty()) add(Aviso(2, "Pide algo muy delicado", fuertes.joinToString(" ") { "${it.titulo}: ${it.explica}" } + " Dáselo solo si entiendes para qué lo quiere."))
    if (troyano) add(Aviso(if (deTienda) 2 else 3, "Junta lo que usan los troyanos del banco", "Accesibilidad con " + hay.filter { it in setOf(Poder.ENCIMA, Poder.SMS, Poder.INSTALA) }.joinToString(" y ") { it.titulo.lowercase() } + ". También lo piden apps buenas, como las de control a distancia: instálala solo si sabes para qué lo quiere."))
    if (Poder.SMS in hay && Poder.INTERNET in hay) add(Aviso(2, "Puede leer SMS y tiene internet", "Podría mandar fuera tus códigos. Solo es normal en una app de mensajes."))
    if (d.escondidos.isNotEmpty()) add(Aviso(2, "Lleva otra app o código dentro", "Escondido en " + d.escondidos.take(3).joinToString(", ") + (if (d.escondidos.size > 3) " y ${d.escondidos.size - 3} más" else "") + ". Las apps malas lo usan para colar la parte peligrosa después; alguna buena también."))
    if (p.sdk < 23) add(Aviso(3, "Se salta las preguntas de permisos", "Está hecha para un Android tan viejo que recibe todos los permisos al instalarla." + if (movil >= 34) " Tu Android la bloquea." else "")) else if (p.sdk < 29) add(Aviso(2, "Hecha para un Android muy viejo", "Apunta a Android ${android(p.sdk)}, así que se libra de protecciones modernas."))
    if (p.depurable) add(Aviso(2, "Es una versión de desarrollo", "Está abierta a que otros la inspeccionen con un cable. Una app acabada no se reparte así."))
    if (p.soloPruebas) add(Aviso(2, "Marcada solo para pruebas", "Android no la instala con un toque normal."))
    val raros = d.sitios.filter { it == "api.telegram.org" || it.endsWith(".ngrok.io") || it.endsWith(".ngrok-free.app") || it.endsWith(".duckdns.org") || it == "pastebin.com" || it.endsWith(".onion") }; if (raros.isNotEmpty()) add(Aviso(2, "Habla con sitios poco habituales", raros.joinToString(", ") + ". Son servicios normales, pero también donde muchos troyanos mandan lo que roban."))
    d.sitios.filter { ipDeFuera(it) }.let { if (it.isNotEmpty()) add(Aviso(2, "Lleva direcciones sin nombre", it.take(4).joinToString(", ") + ". Conectarse a un número en vez de a una web es raro.")) }
    if (p.minSdk > movil) add(Aviso(1, "No funciona en tu Android", "Necesita Android ${android(p.minSdk)} o más nuevo."))
    if (d.abis.isNotEmpty() && d.abis.none { it in abis }) add(Aviso(1, "No es para el procesador de tu móvil", "Trae ${d.abis.joinToString(", ")} y el tuyo es ${abis.firstOrNull()}."))
    if (d.rastreadores.isNotEmpty()) add(Aviso(1, "Lleva ${d.rastreadores.size} rastreador${if (d.rastreadores.size == 1) "" else "es"}", d.rastreadores.keys.joinToString(", ") + ". Miden lo que haces o enseñan anuncios."))
    if (Poder.INTERNET !in hay) add(Aviso(0, "No tiene internet", "No puede mandar tus datos por su cuenta."))
}.sortedByDescending { it.nivel }
fun veredicto(l: List<Aviso>, puesta: Boolean = false) = when (l.maxOfOrNull { it.nivel } ?: 0) { 3 -> if (puesta) "Tiene algo peligroso: revísala" else "Mejor no la instales sin estar muy seguro"; 2 -> "Mírala con cuidado"; else -> "No veo nada raro" }
fun android(sdk: Int) = when (sdk) { in 0..20 -> "4 o anterior"; 21 -> "5"; 22 -> "5.1"; 23 -> "6"; 24 -> "7"; 25 -> "7.1"; 26 -> "8"; 27 -> "8.1"; in 28..31 -> "${sdk - 19}"; 32 -> "12L"; else -> "${sdk - 20}" }
fun tienda(p: String?) = when (p) { "com.android.vending" -> "Google Play"; "org.fdroid.fdroid", "org.fdroid.basic", "com.looker.droidify" -> "F-Droid"; "com.uptodown" -> "Uptodown"; "com.aurora.store" -> "Aurora Store"; "app.accrescent.client" -> "Accrescent"; "app.grapheneos.apps" -> "la tienda de GrapheneOS"; "com.sec.android.app.samsungapps" -> "Galaxy Store"; "com.amazon.venezia" -> "Amazon"; "dev.imranr.obtainium" -> "Obtainium"; null, "com.android.shell", "com.google.android.packageinstaller", "com.android.packageinstaller" -> "un archivo APK o desde el PC"; else -> p }
/** Tiendas que revisan algo lo que publican. Aurora baja de Google Play. */
fun revisa(p: String?) = p in setOf("com.android.vending", "org.fdroid.fdroid", "org.fdroid.basic", "com.looker.droidify", "com.aurora.store", "app.accrescent.client", "app.grapheneos.apps", "com.sec.android.app.samsungapps", "com.amazon.venezia")
