// Mapa de la red: el router en el centro y los equipos alrededor, con el color de lo que son. Al tocar uno se abre su ficha.
package com.tiosistemas.escanearred

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

class Mapa(c: Context, private val abre: (Host) -> Unit) : View(c) {
    var hosts = listOf<Host>(); set(v) { field = v; contentDescription = "Mapa con ${v.size} equipos"; invalidate() }
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val sitios = ArrayList<Triple<Float, Float, Host>>()
    override fun onDraw(k: Canvas) {
        sitios.clear(); val cx = width / 2f; val cy = height / 2f; val centro = hosts.firstOrNull { it.router }; val resto = hosts.filter { it !== centro }
        p.typeface = Piel.hoy.letra
        val anillos = ArrayList<List<Host>>(); var i = 0
        while (i < resto.size) { val n = 8 + anillos.size * 6; anillos += resto.subList(i, min(i + n, resto.size)); i += n }
        val rx = cx - 44 * d; val ry = cy - 40 * d
        anillos.forEachIndexed { a, l -> val f = if (anillos.size == 1) .85f else .45f + .55f * a / (anillos.size - 1)
            l.forEachIndexed { j, h -> val g = 2 * PI * j / l.size - PI / 2 + a * .3; sitios += Triple(cx + rx * f * cos(g).toFloat(), cy + ry * f * sin(g).toFloat(), h) } }
        for ((x, y, h) in sitios) { p.color = if (h.perdido) color("rojo") else Piel.hoy.linea; p.strokeWidth = d * if (h.abiertos.isEmpty()) 1f else 2f; k.drawLine(cx, cy, x, y, p) }
        if (centro != null) sitios += Triple(cx, cy, centro) else if (hosts.isNotEmpty()) { p.color = Piel.hoy.linea; k.drawCircle(cx, cy, 6 * d, p) }
        for ((x, y, h) in sitios) {
            val r = (if (h.router) 22 else 15) * d
            p.color = Piel.hoy.carta or 0xFF000000.toInt(); k.drawCircle(x, y, r, p); p.style = Paint.Style.STROKE; p.strokeWidth = 2.5f * d; p.color = tono(h); k.drawCircle(x, y, r, p); p.style = Paint.Style.FILL
            p.textSize = 12 * d; k.drawText("${h.ip and 255}", x, y + 4.5f * d, p)
            p.textSize = 11 * d; p.color = Piel.hoy.sobreFondo; k.drawText(h.nombre.ifEmpty { sistema(h) }.let { if (it.length > 13) it.take(12) + "…" else it }, x, y + r + 13 * d, p)
        }
    }
    @SuppressLint("ClickableViewAccessibility") // la lista ofrece lo mismo a quien usa lector de pantalla
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_UP) sitios.minByOrNull { hypot(it.first - e.x, it.second - e.y) }?.let { if (hypot(it.first - e.x, it.second - e.y) < 36 * d) abre(it.third) }
        return true
    }
}
