// Puertos TCP que escuchan en este mismo teléfono y puertos trampa
package com.tiosistemas.centrored

import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.ServerSocketChannel
import java.util.TreeMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

private fun abierto(ip: InetAddress, puerto: Int): Boolean {
    repeat(3) {
        try {
            Socket().use { s ->
                s.connect(InetSocketAddress(ip, puerto), 300)
                if (s.localPort != puerto) return true   // un socket puede conectarse consigo mismo por azar
            }
        } catch (_: IOException) { return false }
    }
    return false
}

/** Si Android deja reservar el puerto, nadie lo usa: descarta rápido casi todos. */
private fun libre(puerto: Int): Boolean = try {
    Socket().use { it.reuseAddress = false; it.bind(InetSocketAddress(puerto)) }
    true
} catch (_: IOException) { false }

/** Prueba los 65535 puertos TCP de este teléfono. Puerto -> si se llega desde la red. */
fun misPuertos(ip: String?, progreso: (Int) -> Unit): Map<Int, Boolean> {
    val local = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
    val local6 = InetAddress.getByName("::1")
    val red = ip?.let { InetAddress.getByName(it) } as? Inet4Address
    val pool = Executors.newFixedThreadPool(6)
    val r = TreeMap<Int, Boolean>()
    val hechos = AtomicInteger()
    for (ini in 1..65535 step 512) pool.execute {
        for (p in ini..minOf(ini + 511, 65535)) {
            if (libre(p)) continue
            val fuera = red != null && abierto(red, p)
            if (fuera || abierto(local, p) || abierto(local6, p)) synchronized(r) { r[p] = fuera }
        }
        progreso(hechos.incrementAndGet() * 100 / 128)
    }
    pool.shutdown()
    pool.awaitTermination(3, TimeUnit.MINUTES)
    pool.shutdownNow()
    return synchronized(r) { TreeMap(r) }
}

/** Puertos trampa: nadie debería tocarlos. Se acepta y se corta sin leer ni contestar nada. */
class Trampas(private val alTocar: (InetAddress, Int) -> Unit) : Thread("trampas") {
    private val sel = Selector.open()
    val puestos = HashSet<Int>()

    init {
        isDaemon = true
        for (p in intArrayOf(1433, 2323, 3306, 3389, 5432, 5900, 8080, 8443, 8888, 27017)) {
            var ch: ServerSocketChannel? = null
            try {
                ch = ServerSocketChannel.open()
                ch.configureBlocking(false); ch.bind(InetSocketAddress(p)); ch.register(sel, SelectionKey.OP_ACCEPT, p)
                puestos.add(p)
            } catch (_: IOException) { try { ch?.close() } catch (_: IOException) { } }   // ocupado por otra app
        }
    }

    override fun run() {
        try {
            while (!isInterrupted) {
                sel.select()
                val it = sel.selectedKeys().iterator()
                while (it.hasNext()) {
                    val k = it.next(); it.remove()
                    try {
                        (k.channel() as ServerSocketChannel).accept()?.use { s -> (s.remoteAddress as? InetSocketAddress)?.address?.let { a -> alTocar(a, k.attachment() as Int) } }
                    } catch (_: IOException) { }
                }
            }
        } finally {
            sel.keys().toList().forEach { try { it.channel().close() } catch (_: IOException) { } }
            sel.close()
        }
    }
}
