// Las pantallas: los APK que tienes guardados, tus apps instaladas y el examen de cada uno.
package com.tiosistemas.revisaapk

import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.LinearLayout
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.ZipFile
import kotlin.concurrent.thread

private class Examen(val titulo: String, val ruta: String?, val uri: Uri?, val instalada: String?) { @Volatile var fuera = false; var error = ""; var tam = 0L; var sha = ""; var icono: Bitmap? = null; var p: Paquete? = null; var f: Firma? = null; var d: Dentro? = null; var puesta: Puesta? = null; var avisos = listOf<Aviso>(); var paquete = false; var fuente = "" }
private class Instalada(val paquete: String, val nombre: String, val ruta: String, val version: String, val fuente: String)

class MainActivity : Pantalla() {
    override val nombre = "RevisaAPK"; override val version = "1.0"; override val nombres = listOf("Archivos APK", "Instaladas")
    private var apks = listOf<Nodo>(); private var apps = listOf<Instalada>(); private var leido = false; private var leyendo = false; private lateinit var bAbrir: LinearLayout

    override fun onCreate(s: Bundle?) { super.onCreate(s); if (s == null) { File(cacheDir, "apk").deleteRecursively(); recibe(intent) } }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); recibe(i) }
    override fun onResume() { super.onResume(); lee() }
    override fun onRequestPermissionsResult(n: Int, p: Array<String>, r: IntArray) { super.onRequestPermissionsResult(n, p, r); lee() }
    override fun onDestroy() { super.onDestroy(); pila.filterIsInstance<Examen>().forEach { it.fuera = true } }

    private fun lee() { if (leyendo) return; leyendo = true; pinta()
        thread { val a = if (veArchivos()) raices().flatMap { recorre(it).todo() }.filter { !it.dir && !it.oculto && extDe(it.nombre) in EXT }.sortedByDescending { it.fecha } else emptyList()
            val l = packageManager.getInstalledPackages(0).filter { x -> x.applicationInfo!!.flags and ApplicationInfo.FLAG_SYSTEM == 0 }.map { x -> val i = x.applicationInfo!!; Instalada(x.packageName, i.loadLabel(packageManager).toString(), i.sourceDir, x.versionName.orEmpty(), tienda(origen(x.packageName))) }.sortedBy { it.nombre.lowercase() }
            h.post { apks = a; apps = l; leido = true; leyendo = false; pinta() } } }
    @Suppress("DEPRECATION") private fun origen(p: String): String? = try { if (Build.VERSION.SDK_INT >= 30) packageManager.getInstallSourceInfo(p).installingPackageName else packageManager.getInstallerPackageName(p) } catch (_: PackageManager.NameNotFoundException) { null } catch (_: IllegalArgumentException) { null }

    @Suppress("DEPRECATION") private fun recibe(i: Intent?) { val u = when (i?.action) { Intent.ACTION_VIEW -> i.data; Intent.ACTION_SEND -> i.getParcelableExtra(Intent.EXTRA_STREAM); else -> null } ?: return; if (u.scheme != "content") { dice("Ese archivo no se puede abrir así. Usa «Abrir un APK»"); return }; examina(Examen(nombreDe(u), null, u, null)) }
    private fun nombreDe(u: Uri) = try { contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } } catch (_: RuntimeException) { null } ?: "archivo.apk"

    // ------------------------------------------------------------------ examinar
    private fun examina(x: Examen) { entra(x); thread { val tmp = File(cacheDir, "apk/${System.nanoTime()}"); try { mira(x, tmp) } catch (e: Exception) { x.error = (e as? IOException)?.message ?: "No se pudo leer: puede estar roto" } catch (_: OutOfMemoryError) { x.error = "Es demasiado grande para este móvil" } finally { tmp.deleteRecursively() }; h.post { pinta() } } }
    @SuppressLint("PackageManagerGetSignatures") private fun banderas() = PackageManager.GET_PERMISSIONS or PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS or PackageManager.MATCH_DISABLED_COMPONENTS
    private fun mira(x: Examen, tmp: File) { tmp.mkdirs(); var f = if (x.ruta != null) File(x.ruta) else File(tmp, "a.apk").also { o -> contentResolver.openInputStream(x.uri!!)?.use { s -> guarda(s, o, x) } ?: throw IOException("No se pudo abrir") }
        x.tam = f.length(); x.sha = huella(f)
        val dentroDe = try { principal(f) } catch (_: java.util.zip.ZipException) { throw IOException("No es un APK, o se descargó a medias") }; if (dentroDe != null) { x.paquete = true; val b = File(tmp, "base.apk"); ZipFile(f).use { z -> z.getInputStream(z.getEntry(dentroDe)).use { guarda(it, b, x) } }; f = b }
        if (x.fuera) return; val pi = packageManager.getPackageArchiveInfo(f.path, banderas()) ?: throw IOException("Android no entiende este APK: está roto o es para otra versión"); val ai = pi.applicationInfo!!.apply { sourceDir = f.path; publicSourceDir = f.path }
        val p = paquete(pi); x.icono = try { ai.loadIcon(packageManager).mapa(dp(52)) } catch (_: RuntimeException) { null }; x.f = firma(f); if (x.fuera) return; x.d = dentro(f) { !x.fuera }; if (x.fuera) return
        x.puesta = puesta(p.paquete); val mio = x.instalada != null; x.fuente = if (x.puesta != null) tienda(origen(p.paquete)) else ""
        val clave = llano(p.nombre); val gemelas = if (mio) emptyList() else packageManager.getInstalledPackages(0).filter { it.packageName != p.paquete && llano(it.applicationInfo!!.loadLabel(packageManager).toString()) == clave }.mapNotNull { puesta(it.packageName) }
        x.avisos = juzga(p, x.f!!, x.d!!, x.puesta, gemelas, Build.VERSION.SDK_INT, Build.SUPPORTED_ABIS.toList(), mio, x.puesta?.let { q -> revisa(origen(p.paquete)) && x.f!!.huellas.any { it in q.huellas } } == true); x.p = p }
    private fun llano(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
    private fun guarda(s: java.io.InputStream, o: File, x: Examen) = o.outputStream().use { w -> val b = ByteArray(1 shl 18); var t = 0L; while (!x.fuera) { val n = s.read(b); if (n < 0) break; t += n; if (cacheDir.usableSpace < 200_000_000) throw IOException("No queda sitio en el móvil para revisarlo"); w.write(b, 0, n) } }
    @Suppress("DEPRECATION") private fun paquete(i: PackageInfo): Paquete { val a = i.applicationInfo!!; val g = (i.services.orEmpty().mapNotNull { it.permission } + i.receivers.orEmpty().mapNotNull { it.permission }).toSet()
        return Paquete(a.loadLabel(packageManager).toString(), i.packageName, i.versionName.orEmpty(), if (Build.VERSION.SDK_INT >= 28) i.longVersionCode else i.versionCode.toLong(), a.minSdkVersion, a.targetSdkVersion, i.requestedPermissions.orEmpty().toSet(), g, a.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0, a.flags and ApplicationInfo.FLAG_TEST_ONLY != 0, a.flags and ApplicationInfo.FLAG_USES_CLEARTEXT_TRAFFIC != 0) }
    @SuppressLint("PackageManagerGetSignatures") @Suppress("DEPRECATION") private fun puesta(p: String): Puesta? = try { val i = packageManager.getPackageInfo(p, PackageManager.GET_PERMISSIONS or if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES)
        val s = if (Build.VERSION.SDK_INT >= 28) i.signingInfo?.let { it.apkContentsSigners.orEmpty().toList() + (if (it.hasMultipleSigners()) emptyList() else it.signingCertificateHistory.orEmpty().toList()) } else i.signatures?.toList()
        Puesta(i.applicationInfo!!.loadLabel(packageManager).toString(), p, i.versionName.orEmpty(), if (Build.VERSION.SDK_INT >= 28) i.longVersionCode else i.versionCode.toLong(), s.orEmpty().map { hex(MessageDigest.getInstance("SHA-256").digest(it.toByteArray())) }.toSet(), i.requestedPermissions.orEmpty().toSet()) } catch (_: PackageManager.NameNotFoundException) { null }
    private fun Drawable.mapa(px: Int): Bitmap = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888).also { setBounds(0, 0, px, px); draw(Canvas(it)) }

    // ------------------------------------------------------------------ pintar
    override fun ponControles(l: LinearLayout) { bAbrir = LinearLayout(this).apply { addView(boton("Abrir un APK") { try { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 2) } catch (_: android.content.ActivityNotFoundException) { dice("No hay gestor de archivos") } }, LinearLayout.LayoutParams(0, JUSTO, 1f)) }; l.addView(bAbrir) }
    override fun cuidaControles() { bAbrir.ve(pila.isEmpty() && hoja == 0) }
    @Deprecated("La forma nueva exige una librería que aquí no se usa") override fun onActivityResult(q: Int, r: Int, d: Intent?) { @Suppress("DEPRECATION") super.onActivityResult(q, r, d); if (q == 2 && r == RESULT_OK) d?.data?.let { examina(Examen(nombreDe(it), null, it, null)) } }
    override fun cabeza(): Pair<String, String> { val p = pila.lastOrNull(); return if (p is Examen) (p.p?.nombre ?: p.titulo) to (if (p.p != null) veredicto(p.avisos, p.instalada != null) else if (p.error.isNotEmpty()) "No se pudo revisar" else "Revisando…") else nombre to (if (!leido) "Buscando…" else if (hoja == 1) "${cuantos(apps.size, "app")} que has instalado" else if (veArchivos()) "${apks.size} APK en tu móvil" else "Mira qué lleva un APK antes de instalarlo") }
    override fun nada() = if (!leido) "Buscando…" else "No hay nada"
    private fun carpeta(n: Nodo) = n.padre?.ruta.orEmpty().replaceFirst(Regex("^/storage/emulated/\\d+"), "Memoria").replaceFirst(Regex("^/storage/[^/]+"), "Tarjeta SD")
    @Suppress("DEPRECATION") override fun icono(de: Any, px: Int): Bitmap? = when { de is Bitmap -> de; de is String && de.startsWith("app:") -> packageManager.getApplicationIcon(de.substring(4)).mapa(px); de is String -> packageManager.getPackageArchiveInfo(de, 0)?.applicationInfo?.let { it.sourceDir = de; it.publicSourceDir = de; it.loadIcon(packageManager).mapa(px) }; else -> null }

    override fun filas(): List<Fila> { val p = pila.lastOrNull(); val q = Piel.hoy; return when { p is Examen -> examen(p)
        hoja == 1 -> apps.map { a -> Fila(nuevo().mas(a.nombre, q.tinta, true).mas("  ${a.version}", q.gris).mas("\nVino de ${a.fuente}", q.gris), icono = "app:" + a.paquete) { examina(Examen(a.nombre, a.ruta, null, a.paquete)) } }
        else -> (if (!veArchivos()) listOf(Fila(nuevo().mas("Abre un APK con el botón de arriba\n", q.tinta, true).mas("También puedes compartirlo desde tu gestor de archivos o tocarlo y elegir RevisaAPK.\n\nSi quieres que busque yo todos los que tienes, dame acceso a los archivos. Es opcional, y la app no tiene internet.", q.gris)), bot("Buscar los APK de mi móvil") { pideArchivos() }) else emptyList()) + apks.map { n -> Fila(nuevo().mas(n.nombre, q.tinta, true).mas("\n${carpeta(n)}\n${peso(n.tam)} · ${cuando(n.fecha)}", q.gris), icono = if (extDe(n.nombre) == "apk") n.ruta else null) { examina(Examen(n.nombre, n.ruta, null, null)) } } } }

    private fun tono(n: Int) = color(when (n) { 3 -> "rojo"; 2 -> "amarillo"; 1 -> "cian"; else -> "verde" })
    private fun examen(x: Examen): List<Fila> = ArrayList<Fila>().apply { val q = Piel.hoy; val p = x.p
        if (x.error.isNotEmpty()) { add(Fila(nuevo().mas(x.titulo + "\n", q.tinta, true).mas(x.error, color("rojo")))); if (x.sha.isNotEmpty()) add(bot("Buscarlo en VirusTotal") { virus(x) }); if (x.ruta != null && x.instalada == null) add(bot("A la papelera") { tira(x) }); return@apply }
        if (p == null) { add(Fila("Compruebo la firma y miro lo que lleva dentro…")); return@apply }
        val f = x.f!!; val d = x.d!!; val n = x.avisos.maxOfOrNull { it.nivel } ?: 0
        add(Fila(nuevo().mas(p.nombre, q.tinta, true).mas("  ${p.version}\n${p.paquete}\n${peso(x.tam)}", q.gris).mas("\n${veredicto(x.avisos, x.instalada != null)}", tono(if (n == 1) 0 else n), true), icono = x.icono))
        if (n < 2) add(Fila(nuevo().mas("Que no vea nada raro no garantiza que sea segura.${if (x.instalada == null) " Lo mejor es bajarla de su sitio oficial." else ""}", q.gris)))
        if (x.paquete) add(Fila(nuevo().mas("Es un paquete con varias partes. He revisado la principal.", q.gris)))
        add(cab("Lo que he visto")); for (a in x.avisos) add(Fila(nuevo().mas("● ${a.titulo}\n", tono(a.nivel), true).mas(a.explica, q.tinta)))
        val po = p.poderes.filter { it.nivel > 0 }.sortedByDescending { it.nivel }; add(cab("Lo que podría pedirte (${po.size})")); if (po.isEmpty()) add(Fila("Nada delicado.")) else for (c in po) add(Fila(nuevo().mas("${c.titulo}\n", tono(c.nivel), true).mas(c.explica, q.gris)))
        add(cab("Quién la firma")); for (c in f.certs) { val s = hex(MessageDigest.getInstance("SHA-256").digest(c.encoded)); add(Fila(nuevo().mas(quien(c), q.tinta, true).mas("\nEse nombre lo escribe el propio autor, no lo comprueba nadie. Lo que vale es la huella:\n", q.gris).mas(s.chunked(8).joinToString(" "), color("cian")).mas("\nToca para copiarla", q.gris)) { copia(s) }) }
        add(cab("Datos")); add(Fila(nuevo().mas("Hecha para Android ", q.gris).mas(android(p.sdk), q.tinta).mas(" · desde Android ", q.gris).mas(android(p.minSdk), q.tinta).mas("\nFirma ", q.gris).mas(f.esquemas.joinToString(", ").ifEmpty { "ninguna" }, q.tinta).mas("\nProcesadores ", q.gris).mas(d.abis.joinToString(", ").ifEmpty { "cualquiera" }, q.tinta).mas("\nArchivos dentro ", q.gris).mas("${d.archivos}", q.tinta).also { if (x.puesta != null) it.mas("\nLa tienes instalada desde ", q.gris).mas(x.fuente, q.tinta) }))
        add(Fila(nuevo().mas("Huella del archivo (SHA-256)\n", q.gris).mas(x.sha, q.tinta).mas("\nToca para copiarla", q.gris)) { copia(x.sha) })
        if (d.sitios.isNotEmpty()) add(Fila(nuevo().mas("Webs que nombra por dentro (${d.sitios.size})\n", q.gris).mas(d.sitios.take(12).joinToString("\n") + if (d.sitios.size > 12) "\n… toca para verlas todas" else "", q.tinta)) { dialogo().setTitle("Webs que nombra").setItems(d.sitios.toTypedArray(), null).setNegativeButton("Cerrar", null).show() })
        add(Fila(nuevo().mas("Todos sus permisos (${p.permisos.size})", q.tinta)) { dialogo().setTitle("Permisos").setItems(p.permisos.map { it.removePrefix("android.permission.") }.sorted().toTypedArray(), null).setNegativeButton("Cerrar", null).show() })
        add(bot("Buscarlo en VirusTotal") { virus(x) }); add(bot("Compartir el informe") { lanza(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, informe(x)), null)) })
        if (x.puesta != null) add(bot("Ver la instalada en Ajustes") { lanza(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${p.paquete}"))) }); if (x.ruta != null && x.instalada == null) add(bot("A la papelera") { tira(x) }) }
    private fun informe(x: Examen) = buildString { val p = x.p!!; append("${p.nombre} ${p.version} (${p.paquete})\n${veredicto(x.avisos, x.instalada != null)}\n\n"); for (a in x.avisos) append("${arrayOf("[bien]", "[dato]", "[ojo]", "[PELIGRO]")[a.nivel]} ${a.titulo}: ${a.explica}\n"); append("\nPodría pedir: ${p.poderes.joinToString(", ") { it.titulo }.ifEmpty { "nada" }}\nFirmada por: ${x.f!!.certs.joinToString { quien(it) }.ifEmpty { "nadie" }}\nHuella de la firma: ${x.f!!.huellas.joinToString().ifEmpty { "-" }}\nSHA-256: ${x.sha}\n\nRevisado con RevisaAPK, de @tio.sistemas") }
    private fun virus(x: Examen) { dialogo().setTitle("VirusTotal").setMessage("Se abre tu navegador en virustotal.com para ver qué dicen unos 70 antivirus de este mismo archivo.\n\nSolo viaja su huella, no el archivo. Si no lo conocen, no significa que sea bueno.").setPositiveButton("Abrir") { _, _ -> lanza(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.virustotal.com/gui/file/${x.sha}"))) }.setNegativeButton("Cancelar", null).show() }
    private fun tira(x: Examen) { dialogo().setTitle("A la papelera").setMessage("«${x.titulo}», ${peso(x.tam)}.\n\nPuedes recuperarlo desde QueOcupa o Explorador.").setPositiveButton("Mover") { _, _ -> thread { val e = try { Papelera(raices()).tira(File(x.ruta!!)); "" } catch (y: IOException) { y.message ?: "No se pudo" }; h.post { if (e.isEmpty()) pila.remove(x); dice(e.ifEmpty { "En la papelera" }); lee() } } }.setNegativeButton("Cancelar", null).show() }

    private companion object { val EXT = setOf("apk", "apks", "xapk", "apkm") }
    override val limites = """PUEDE:
• Comprobar si un APK se modificó después de firmarlo, y si lo firmó el mismo que la app que ya tienes
• Decirte qué permisos delicados pediría, qué rastreadores lleva y si esconde otra app dentro
• Mirar APK, XAPK, APKS y APKM

NO puede:
• Asegurar que una app sea buena. No es un antivirus: no la ejecuta ni conoce los virus del momento
• Ver lo que una app se descargue después de instalarla, ni el código cifrado
• Demostrar quién es de verdad el autor: el nombre de la firma lo escribe él

RevisaAPK no instala nada y no tiene permiso de internet. VirusTotal se abre en tu navegador, solo si tú lo tocas."""
}
