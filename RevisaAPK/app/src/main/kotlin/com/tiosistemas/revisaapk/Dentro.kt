// Lo que lleva dentro un APK: procesadores, programas escondidos, rastreadores y direcciones de internet.
package com.tiosistemas.revisaapk

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

class Dentro(val abis: Set<String>, val dex: Int, val escondidos: List<String>, val rastreadores: Map<String, String>, val sitios: Set<String>, val archivos: Int)

private val RASTREA = listOf("Google Analytics (Firebase)" to "Lcom/google/firebase/analytics/", "Anuncios de Google" to "Lcom/google/android/gms/ads/", "Crashlytics (fallos)" to "Lcom/google/firebase/crashlytics/", "Facebook" to "Lcom/facebook/appevents/", "Anuncios de Facebook" to "Lcom/facebook/ads/", "AppsFlyer" to "Lcom/appsflyer/", "Adjust" to "Lcom/adjust/sdk/", "Branch" to "Lio/branch/", "Unity Ads" to "Lcom/unity3d/ads/", "AppLovin" to "Lcom/applovin/", "ironSource" to "Lcom/ironsource/", "Vungle" to "Lcom/vungle/", "TikTok / Pangle" to "Lcom/bytedance/sdk/", "InMobi" to "Lcom/inmobi/", "Mintegral" to "Lcom/mbridge/", "StartApp" to "Lcom/startapp/", "Chartboost" to "Lcom/chartboost/", "Mixpanel" to "Lcom/mixpanel/", "Amplitude" to "Lcom/amplitude/", "Flurry" to "Lcom/flurry/", "OneSignal (avisos)" to "Lcom/onesignal/", "Yandex" to "Lcom/yandex/metrica/", "Yandex AppMetrica" to "Lio/appmetrica/", "Umeng" to "Lcom/umeng/", "Segment" to "Lcom/segment/analytics/", "Sentry (fallos)" to "Lio/sentry/", "Kochava" to "Lcom/kochava/", "Singular" to "Lcom/singular/sdk/", "CleverTap" to "Lcom/clevertap/", "Braze" to "Lcom/braze/", "Taboola" to "Lcom/taboola/", "Hotjar" to "Lcom/hotjar/", "Microsoft Clarity" to "Lcom/microsoft/clarity/")
/** Direcciones que salen en casi todas las apps y no dicen nada. */
private val RUIDO = listOf("schemas.android.com", "w3.org", "xmlpull.org", "ns.adobe.com", "apache.org", "example.com", "example.org", "github.com", "developer.android.com", "developers.google.com", "goo.gle", "issuetracker.google.com", "json.org", "localhost", "xml.org", "youtrack.jetbrains.com", "kotlinlang.org", "java.sun.com", "schemas.microsoft.com", "goo.gl", "firebase.google.com", "console.firebase.google.com", "support.google.com", "stackoverflow.com", "slf4j.org", "ietf.org")

/** Los textos de un .dex están ordenados: se busca por mitades, sin leerlos todos. */
class Textos(private val b: ByteBuffer) { val n: Int; private val off: Int
    init { b.order(ByteOrder.LITTLE_ENDIAN); if (b.limit() < 0x70 || b.get(0) != 'd'.code.toByte() || b.get(1) != 'e'.code.toByte() || b.get(2) != 'x'.code.toByte()) throw IOException("no es dex"); n = b.getInt(0x38); off = b.getInt(0x3C); if (n < 0 || off < 0 || off + n * 4L > b.limit()) throw IOException("dex roto") }
    fun en(i: Int, max: Int = 200): String { var p = b.getInt(off + i * 4); while (b.get(p++) < 0) Unit; val s = StringBuilder(); while (s.length < max) { val c = b.get(p++).toInt() and 0xFF; if (c == 0) break; if (c < 0x80) s.append(c.toChar()) else if (c shr 5 == 6) s.append(((c and 31) shl 6 or (b.get(p++).toInt() and 63)).toChar()) else { val d = b.get(p++).toInt() and 63; s.append(((c and 15) shl 12 or (d shl 6) or (b.get(p++).toInt() and 63)).toChar()) } }; return s.toString() }
    private fun desde(t: String): Int { var a = 0; var z = n; while (a < z) { val m = (a + z) ushr 1; if (en(m) < t) a = m + 1 else z = m }; return a }
    fun hay(prefijo: String): Boolean { val i = desde(prefijo); return i < n && en(i).startsWith(prefijo) }
    fun empiezan(prefijo: String): Sequence<String> = generateSequence(desde(prefijo)) { it + 1 }.takeWhile { it < n }.map { en(it) }.takeWhile { it.startsWith(prefijo) }
}
fun sitio(url: String): String? { val h = url.substringAfter("://", "").takeWhile { it.isLetterOrDigit() || it == '.' || it == '-' || it == '_' }.lowercase().trim('.'); return h.takeIf { '.' in it && it.length in 4..100 && '%' !in url.substringBefore('/', "") && RUIDO.none { r -> h == r || h.endsWith(".$r") } && (it.substringAfterLast('.').let { t -> t.length >= 2 && t.all { c -> c.isLetter() } } || ip(it)) } }
fun ip(h: String) = Regex("\\d{1,3}(\\.\\d{1,3}){3}").matches(h) && h.split('.').all { it.toInt() < 256 }
/** Una IP de fuera de casa. */
fun ipDeFuera(h: String) = ip(h) && h.split('.').map { it.toInt() }.let { (a, b) -> !(a == 0 || a == 10 || a == 127 || a >= 224 || a == 192 && b == 168 || a == 172 && b in 16..31 || a == 169 && b == 254 || a == 1 && b == 2) }

private fun leeTope(s: java.io.InputStream, max: Int): ByteArray? { val o = java.io.ByteArrayOutputStream(); val b = ByteArray(1 shl 16); while (true) { val n = s.read(b); if (n < 0) return o.toByteArray(); if (o.size() + n > max) return null; o.write(b, 0, n) } }
fun dentro(f: File, sigue: () -> Boolean = { true }): Dentro { val abis = sortedSetOf<String>(); var dex = 0; val esc = ArrayList<String>(); val ras = LinkedHashMap<String, String>(); val sit = sortedSetOf<String>(); var n = 0
    ZipFile(f).use { z -> for (e in z.entries()) { if (!sigue()) break; if (e.isDirectory) continue; n++; val nom = e.name
        if (nom.startsWith("lib/") && nom.endsWith(".so")) abis += nom.split('/')[1]
        else if (Regex("classes\\d*\\.dex").matches(nom)) { dex++; try { val b = z.getInputStream(e).use { leeTope(it, 80_000_000) } ?: continue; val t = Textos(ByteBuffer.wrap(b)); for ((q, p) in RASTREA) if (q !in ras && t.hay(p)) ras[q] = p; for (p in listOf("http://", "https://")) for (u in t.empiezan(p)) if (sit.size < 1000) sitio(u)?.let { sit += it } } catch (_: IOException) {} catch (_: IndexOutOfBoundsException) {} }
        else if (e.size != 0L && !nom.startsWith("META-INF/") && !nom.startsWith("lib/")) try { z.getInputStream(e).use { s -> val b = ByteArray(4); var k = 0; while (k < 4) { val x = s.read(b, k, 4 - k); if (x < 0) break; k += x }; val c = String(b, Charsets.ISO_8859_1); if (c == "dex\n") esc += nom else if (c == "PK\u0003\u0004" && (nom.startsWith("assets/") || nom.startsWith("res/raw") || nom.substringAfterLast('.') in setOf("apk", "jar", "zip", "dat", "bin")))
            z.getInputStream(e).use { s2 -> ZipInputStream(s2).use { zi -> var i = 0; while (i++ < 60) { val x = zi.nextEntry ?: break; if (x.name == "AndroidManifest.xml" || x.name == "classes.dex") { esc += nom; break } } } } } } catch (_: IOException) {} catch (_: IllegalArgumentException) {} } }
    return Dentro(abis, dex, esc.filter { "audience_network" !in it }, ras, sit, n) } // los anuncios de Facebook siempre traen su parte aparte

/** XAPK, APKS y APKM son varios APK en un paquete: devuelve el nombre del principal, o null si ya es un APK. */
fun principal(f: File): String? = ZipFile(f).use { z -> if (z.getEntry("AndroidManifest.xml") != null) return null; val l = z.entries().asSequence().filter { it.name.endsWith(".apk", true) && !it.isDirectory }.toList(); (l.firstOrNull { it.name.substringAfterLast('/').equals("base.apk", true) } ?: l.filter { !it.name.substringAfterLast('/').startsWith("config.") && !it.name.contains("split_") }.maxByOrNull { it.size } ?: throw IOException("No es un APK: no lleva ninguna app dentro")).name }
