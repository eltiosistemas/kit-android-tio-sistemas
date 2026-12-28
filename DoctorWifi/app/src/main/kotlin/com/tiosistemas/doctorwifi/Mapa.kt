// El recorrido visto desde arriba: tú siempre miras hacia arriba y el mapa gira contigo
package com.tiosistemas.doctorwifi

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Del azul al rojo. En el tema claro, oscuro para leer blanco encima; en los de terminal, brillante sobre negro. */
object Tono {
    private val noche = intArrayOf(0xFF5B8CFF.toInt(), 0xFF22CFFF.toInt(), 0xFF3DFF7A.toInt(), 0xFFFFCB2E.toInt(), 0xFFFF5238.toInt())
    private val dia = intArrayOf(0xFF1B3F86.toInt(), 0xFF4B3A9C.toInt(), 0xFF8E2C80.toInt(), 0xFFB92A4A.toInt(), 0xFFC24A00.toInt()) // como una cámara térmica
    val SIN get() = if (Piel.hoy.oscura) 0xFF8A949E.toInt() else 0xFF3A414A.toInt()
    /** El fondo de la pantalla para ese color de señal. */
    fun fondo(x: Int): Int {
        if (!Piel.hoy.oscura) return x
        val t = Piel.hoy.tinta // casi negro, del color del tema: aquí la señal la dan la palabra, el mapa y la lluvia
        fun m(s: Int) = (t shr s and 255) * 5 / 100 shl s
        return 0xFF000000.toInt() or m(16) or m(8) or m(0)
    }
    fun de(calor: Float): Int {
        val c = if (Piel.hoy.oscura) noche else dia
        val p = calor.coerceIn(0f, 1f) * (c.size - 1); val i = p.toInt().coerceAtMost(c.size - 2); val f = p - i
        fun m(s: Int) = ((c[i] shr s and 255) * (1 - f) + (c[i + 1] shr s and 255) * f).toInt() shl s
        return 0xFF000000.toInt() or m(16) or m(8) or m(0)
    }
}

class Mapa(c: Context, private val camino: Camino) : View(c) {
    var baliza: Baliza? = null
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val letra = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 12 * resources.displayMetrics.scaledDensity; color = GRIS; typeface = Piel.hoy.letra; textAlign = Paint.Align.CENTER }
    private val flecha = Path()
    private var escala = 0f

    override fun onDraw(k: Canvas) {
        val cx = width / 2f; val cy = height * .58f; val s = sin(camino.rumbo); val co = cos(camino.rumbo)
        fun px(x: Float, y: Float) = cx + ((x - camino.x) * co - (y - camino.y) * s) * escala
        fun py(x: Float, y: Float) = cy - ((x - camino.x) * s + (y - camino.y) * co) * escala
        // Que quepa lo andado (y el router si se sabe), sin saltos bruscos
        var lejos = 4f; for (m in camino.marcas) lejos = maxOf(lejos, hypot(m.x - camino.x, m.y - camino.y)); baliza?.let { lejos = maxOf(lejos, hypot(it.x - camino.x, it.y - camino.y) + 1) }
        val quiere = (minOf(width / 2f, height * .42f) - 14 * d) / lejos.coerceAtMost(30f)
        escala = if (escala == 0f) quiere else escala + (quiere - escala) * .15f

        val anillo = if (lejos > 16) 10 else if (lejos > 7) 5 else 2
        p.style = Paint.Style.STROKE; p.strokeWidth = d; p.color = Piel.hoy.linea; if (Piel.hoy.oscura) { k.drawLine(cx, 0f, cx, height.toFloat(), p); k.drawLine(0f, cy, width.toFloat(), cy, p) }
        for (i in 1..4) { val r = i * anillo * escala; if (r > width) break; k.drawCircle(cx, cy, r, p); if (cy - r > 14 * d) k.drawText("${i * anillo} m", cx, cy - r - 3 * d, letra) }

        p.strokeWidth = 3 * d; p.strokeCap = Paint.Cap.ROUND; p.color = if (Piel.hoy.oscura) GRIS else 0xFFB4BFC8.toInt()
        val l = camino.linea; for (i in 1 until l.size) k.drawLine(px(l[i - 1][0], l[i - 1][1]), py(l[i - 1][0], l[i - 1][1]), px(l[i][0], l[i][1]), py(l[i][0], l[i][1]), p)
        p.style = Paint.Style.FILL
        for (m in camino.marcas) { p.color = Tono.de(Senal.calor(m.dbm)); k.drawCircle(px(m.x, m.y), py(m.x, m.y), 9 * d, p) }

        baliza?.let { b ->
            val x = px(b.x, b.y); val y = py(b.x, b.y)
            p.color = TINTA and 0xFFFFFF or 0x26000000; k.drawCircle(x, y, maxOf(b.duda * escala, 18 * d), p)
            p.color = TINTA; k.drawCircle(x, y, 5 * d, p); p.style = Paint.Style.STROKE; p.strokeWidth = 3 * d
            for (r in listOf(11, 18)) k.drawArc(x - r * d, y - r * d, x + r * d, y + r * d, 225f, 90f, false, p)
            p.style = Paint.Style.FILL; letra.color = TINTA; letra.typeface = Piel.hoy.fuerte; k.drawText("Router", x, y + 21 * d, letra); letra.color = GRIS; letra.typeface = Piel.hoy.letra
        }
        flecha.rewind(); flecha.moveTo(cx, cy - 17 * d); flecha.lineTo(cx + 12 * d, cy + 12 * d); flecha.lineTo(cx, cy + 6 * d); flecha.lineTo(cx - 12 * d, cy + 12 * d); flecha.close()
        p.style = Paint.Style.STROKE; p.strokeWidth = 5 * d; p.strokeJoin = Paint.Join.ROUND; p.color = CARTA; k.drawPath(flecha, p); p.style = Paint.Style.FILL; p.color = TINTA; k.drawPath(flecha, p)
        if (kotlin.math.abs(quiere - escala) > .5f) postInvalidateOnAnimation()
    }
}
