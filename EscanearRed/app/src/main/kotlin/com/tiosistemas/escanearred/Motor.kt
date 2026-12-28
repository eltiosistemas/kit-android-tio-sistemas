// Motor TCP tipo nmap con un solo hilo (Selector): ventana y espera propias para cada equipo, y reintentos. No usa nada de Android.
package com.tiosistemas.escanearred

import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Socket
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel
import kotlin.math.abs

fun direccion(ip: Int): InetAddress = InetAddress.getByAddress(byteArrayOf((ip ushr 24).toByte(), (ip ushr 16).toByte(), (ip ushr 8).toByte(), ip.toByte()))

class Motor(private val ata: (Socket) -> Unit, private val para: () -> Boolean, private val sonda: () -> Unit) {
    @Volatile var enviadas = 0L; @Volatile var reintentadas = 0L; @Volatile var perdidas = 0L

    private class Cola(val ip: Int, val puertos: IntArray, var ventana: Double, var espera: Int, var maximo: Int) {
        val dir = direccion(ip); var sig = 0; val otra = ArrayDeque<Int>(); var vuelo = 0; var umbral = 1e9; var media = 0.0; var varia = 0.0; var muestras = 0; var corte = 0L // «otra»: puerto + intento * 65536
        val quedan get() = sig < puertos.size || otra.isNotEmpty()
        fun saca() = if (sig < puertos.size) puertos[sig++] else otra.removeFirst()
    }
    private class Vuelo(val c: Cola, val puerto: Int, val intento: Int, val ini: Long, val tope: Long)

    /** [avisa] recibe (ip, puerto, estado, ms). [pista] es lo que tardó el ping. */
    fun corre(ips: List<Int>, puertos: (Int) -> IntArray, v: Velocidad, pista: (Int) -> Int = { -1 }, reintentos: Int = v.reintentos, fija: Int = 0, ventana: Int = v.inicio, avisa: (Int, Int, Estado, Int) -> Unit) {
        val tope = if (fija > 0) fija else v.espera
        val colas = ips.map { ip -> Cola(ip, puertos(ip), ventana.toDouble(), if (fija > 0) fija else pista(ip).let { if (it >= 0) (it * 6 + 150).coerceIn(v.minimo, maxOf(tope, v.minimo)) else tope }, minOf(1, reintentos)) }
        var faltan = colas.sumOf { it.puertos.size.toLong() }; var turno = 0; var ultimo = 0L
        fun ahora() = System.nanoTime() / 1_000_000
        val sel = Selector.open(); val mano = ArrayList<SelectionKey>()
        fun cierra(c: SocketChannel) { try { c.close() } catch (_: IOException) {} }
        fun fin(x: Cola, p: Int, e: Estado, ms: Int) { faltan--; avisa(x.ip, p, e, ms) }
        fun callo(f: Vuelo) {
            val x = f.c
            if (fija == 0) x.ventana = minOf(v.tope.toDouble(), x.ventana + if (x.ventana < x.umbral) .5 else .5 / x.ventana)
            if (f.intento < x.maximo) x.otra += f.puerto + (f.intento + 1) * 65536 else fin(x, f.puerto, Estado.FILTRADO, -1)
        }
        fun contesto(f: Vuelo, e: Estado) {
            val x = f.c; val ms = (ahora() - f.ini).toInt()
            if (f.intento > 0) {
                // Un ABIERTO que solo sale al repetir es señal de que íbamos demasiado deprisa
                if (e == Estado.ABIERTO) { perdidas++; x.maximo = minOf(reintentos, maxOf(x.maximo, f.intento + 1)); if (ahora() - x.corte > maxOf(400, x.espera * 2)) { x.corte = ahora(); x.umbral = maxOf(1.0, x.ventana / 2); x.ventana = x.umbral } }
            } else if (fija == 0) {
                x.ventana = minOf(v.tope.toDouble(), x.ventana + if (x.ventana < x.umbral) 1.0 else 1 / x.ventana)
                if (x.muestras++ == 0) { x.media = ms.toDouble(); x.varia = ms / 2.0 } else { x.varia = .75 * x.varia + .25 * abs(x.media - ms); x.media = .875 * x.media + .125 * ms }
                if (x.muestras >= 3) x.espera = (x.media + 4 * x.varia + 100).toInt().coerceIn(v.minimo, maxOf(tope, v.minimo))
            }
            fin(x, f.puerto, e, ms)
        }
        try {
            while (faltan > 0 && !para()) {
                var ocio = 0; var lanzados = 0
                while (sel.keys().size < EN_VUELO && lanzados < 64 && ocio < colas.size) {
                    if (v.pausa > 0 && ahora() - ultimo < v.pausa) break
                    val x = colas[turno++ % colas.size]
                    if (!x.quedan || x.vuelo >= x.ventana.toInt().coerceAtLeast(1)) { ocio++; continue }
                    ocio = 0; val n = x.saca(); val p = n and 65535; val i = n ushr 16
                    val ch = try { SocketChannel.open() } catch (_: IOException) { x.otra.addFirst(n); Thread.sleep(20); break }
                    val t = ahora(); ultimo = t; lanzados++; enviadas++; if (i > 0) reintentadas++; sonda()
                    val f = Vuelo(x, p, i, t, t + (x.espera.toLong() shl minOf(i, 2)))
                    try {
                        ch.configureBlocking(false); ata(ch.socket())
                        if (ch.connect(InetSocketAddress(x.dir, p))) { cierra(ch); contesto(f, Estado.ABIERTO) } else { ch.register(sel, SelectionKey.OP_CONNECT, f); x.vuelo++ }
                    } catch (e: IOException) { cierra(ch); fin(x, p, clase(e), -1) }
                }
                sel.select(if (lanzados == 64) 1L else 12L)
                val t = ahora(); mano.clear(); mano.addAll(sel.keys())
                for (k in mano) {
                    if (!k.isValid) continue
                    val f = k.attachment() as Vuelo; val ch = k.channel() as SocketChannel
                    if (k.isConnectable) {
                        val e = try { if (!ch.finishConnect()) continue; Estado.ABIERTO } catch (e: IOException) { clase(e) }
                        cierra(ch); f.c.vuelo--
                        if (e == Estado.FILTRADO) callo(f) else contesto(f, e)
                    } else if (t >= f.tope) { cierra(ch); f.c.vuelo--; callo(f) }
                }
                sel.selectedKeys().clear()
            }
        } finally { sel.keys().toList().forEach { cierra(it.channel() as SocketChannel) }; try { sel.close() } catch (_: IOException) {} }
    }
    companion object {
        const val EN_VUELO = 400
        fun clase(e: IOException): Estado { val m = e.message.orEmpty(); return if (e is NoRouteToHostException || "EHOSTUNREACH" in m) Estado.SIN_RUTA else if (e is java.net.ConnectException && ("refused" in m || "ECONNREFUSED" in m)) Estado.CERRADO else Estado.FILTRADO }
    }
}
