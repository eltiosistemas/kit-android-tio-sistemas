// Lluvia interactiva y reloj con interferencias
package com.tiosistemas.launchermatrix

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random

/** Cada columna cae a su ritmo. El dedo ilumina y acelera lo que tiene cerca y lanza ondas. */
class Lluvia(c: Context) : View(c) {
    private class Onda(val x: Float, val y: Float, val t: Long, val fuerza: Float)

    var tema = Tema.MATRIX; set(v) { field = v; colores(); invalidate() }
    var velocidad = 1f; set(v) { field = v; seguir() }      // 0 = apagada
    var activa = false; set(v) { field = v; if (v) { antes = 0; seguir() } }
    var ahorro = false

    private val d = resources.displayMetrics.density
    private val celda = 15 * d
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE; textSize = celda * 0.92f; textAlign = Paint.Align.CENTER }
    private var cols = 0; private var filas = 0
    private var letras = CharArray(0)
    private var cabeza = FloatArray(0); private var ritmo = FloatArray(0); private var largo = IntArray(0)
    private val tonos = IntArray(NIVELES + 1)
    private val ondas = ArrayList<Onda>()
    private var dedoX = -1f; private var dedoY = -1f
    private var antes = 0L

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO; colores() }

    private fun colores() {
        for (i in 0..NIVELES) {
            val f = i / NIVELES.toFloat()
            tonos[i] = Color.argb((30 + 225 * f).toInt(), (Color.red(tema.color) * (0.25f + 0.75f * f)).toInt(),
                (Color.green(tema.color) * (0.25f + 0.75f * f)).toInt(), (Color.blue(tema.color) * (0.25f + 0.75f * f)).toInt())
        }
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val nc = (w / celda).toInt() + 1; val nf = (h / celda).toInt() + 1
        if (nc == cols && nf == filas) return
        cols = nc; filas = nf
        letras = CharArray(cols * filas) { GLIFOS.random() }
        cabeza = FloatArray(cols) { Random.nextFloat() * filas * 1.5f - filas * 0.5f }
        ritmo = FloatArray(cols) { nuevoRitmo() }
        largo = IntArray(cols) { nuevoLargo() }
    }

    private fun nuevoRitmo() = 5f + Random.nextFloat() * 13f    // celdas por segundo
    private fun nuevoLargo() = 12 + Random.nextInt(28)

    fun onda(x: Float, y: Float, fuerza: Float = 1f) {
        if (ondas.size >= 6) ondas.removeAt(0)
        ondas.add(Onda(x, y, SystemClock.uptimeMillis(), fuerza))
        seguir()
    }

    fun tocar(e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { dedoX = e.x; dedoY = e.y; onda(e.x, e.y) }
            MotionEvent.ACTION_MOVE -> { dedoX = e.x; dedoY = e.y }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dedoX = -1f
        }
    }

    private fun seguir() { if (activa && (velocidad > 0 || ondas.isNotEmpty())) postInvalidateOnAnimation() else invalidate() }

    override fun onDraw(g: Canvas) {
        val t = SystemClock.uptimeMillis()
        val dt = if (antes == 0L) 0f else ((t - antes) / 1000f).coerceAtMost(0.2f)
        antes = t
        ondas.removeAll { t - it.t > DURA }
        val radio = 95 * d
        repeat(cols * filas / 60) { letras[Random.nextInt(letras.size)] = GLIFOS.random() }
        for (c in 0 until cols) {
            val x = c * celda + celda / 2
            val cerca = dedoX >= 0 && abs(x - dedoX) < radio
            if (velocidad > 0) cabeza[c] += ritmo[c] * velocidad * dt * if (cerca) 2.6f else 1f
            if (cabeza[c] - largo[c] > filas) { cabeza[c] = -Random.nextInt(filas / 5 + 1).toFloat(); ritmo[c] = nuevoRitmo(); largo[c] = nuevoLargo() }
            val punta = cabeza[c].toInt()
            for (f in 0 until filas) {
                val y = f * celda + celda / 2
                val lejos = punta - f
                var luz = if (velocidad > 0 && lejos >= 0 && lejos < largo[c]) 0.95f * (1f - lejos / largo[c].toFloat()) else 0f
                var blanco = velocidad > 0 && lejos == 0
                if (cerca) { val r = hypot(x - dedoX, y - dedoY); if (r < radio) luz += 0.8f * (1f - r / radio) }
                for (o in ondas) {
                    val edad = (t - o.t) / DURA.toFloat()
                    val dist = abs(hypot(x - o.x, y - o.y) - edad * 420 * d * o.fuerza)
                    val ancho = 26 * d
                    if (dist < ancho) {
                        val v = (1f - dist / ancho) * (1f - edad)
                        luz += v
                        if (v > 0.6f) blanco = true
                        if (v > 0.3f) letras[f * cols + c] = GLIFOS.random()
                    }
                }
                if (luz <= 0.02f && !blanco) continue
                p.color = if (blanco) tema.claro else tonos[(luz.coerceAtMost(1f) * NIVELES).toInt()]
                g.drawText(letras, f * cols + c, 1, x, y + celda * 0.35f, p)
            }
        }
        if (activa && (velocidad > 0 || ondas.isNotEmpty() || dedoX >= 0)) postInvalidateDelayed(
            if (dedoX >= 0 || ondas.isNotEmpty()) 33 else if (ahorro) 130 else 66)   // fluida solo al tocarla
    }

    private companion object { const val NIVELES = 24; const val DURA = 1300L }
}

/** Icono de app con el número de avisos en la esquina. */
class Icono(c: Context) : ImageView(c) {
    var avisos = 0; set(v) { if (field != v) { field = v; invalidate() } }
    var tema = Tema.MATRIX
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD); textAlign = Paint.Align.CENTER; textSize = 11 * d }

    override fun onDraw(g: Canvas) {
        super.onDraw(g)
        if (avisos <= 0) return
        val t = if (avisos > 99) "99+" else avisos.toString()
        val alto = 18 * d; val ancho = maxOf(alto, p.measureText(t) + 8 * d)
        val lado = minOf(width, height - paddingTop - paddingBottom)
        val der = minOf(width.toFloat(), (width + lado) / 2f + 5 * d); val arr = maxOf(0f, paddingTop - 4 * d)
        p.color = Color.BLACK; g.drawRoundRect(der - ancho - 1.5f * d, arr, der, arr + alto + 1.5f * d, alto / 2, alto / 2, p)
        p.color = tema.claro; g.drawRoundRect(der - ancho, arr + 1.5f * d, der - 1.5f * d, arr + alto, alto / 2, alto / 2, p)
        p.color = Color.BLACK; g.drawText(t, der - (ancho + 1.5f * d) / 2, arr + alto / 2 + 4.8f * d, p)
    }
}

/** Reloj que de vez en cuando se descompone en colores. */
class Reloj(c: Context) : View(c) {
    var tema = Tema.MATRIX; set(v) { field = v; invalidate() }
    var hora = ""; set(v) { if (field != v) { field = v; contentDescription = v; invalidate() } }
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD); textAlign = Paint.Align.CENTER }
    private var hasta = 0L

    fun interferir(ms: Long = 260) { hasta = SystemClock.uptimeMillis() + ms; invalidate() }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (84 * d).toInt())

    override fun onDraw(g: Canvas) {
        p.textSize = 64 * d
        val ancho = p.measureText(hora.ifEmpty { "00:00" })
        if (ancho > width * 0.9f) p.textSize *= width * 0.9f / ancho
        val x = width / 2f; val y = height / 2f + p.textSize * 0.35f
        val mal = SystemClock.uptimeMillis() < hasta
        if (mal) {
            p.clearShadowLayer()
            p.color = 0xB0FF2BD6.toInt(); g.drawText(hora, x + salto(), y, p)
            p.color = 0xB000E5FF.toInt(); g.drawText(hora, x + salto(), y, p)
        }
        p.setShadowLayer(14 * d, 0f, 0f, tema.color)
        p.color = tema.claro
        if (!mal) g.drawText(hora, x, y, p)
        else repeat(5) {      // en franjas desplazadas
            val a = height / 5f * it
            g.save(); g.clipRect(0f, a, width.toFloat(), a + height / 5f); g.drawText(hora, x + salto() / 2, y, p); g.restore()
        }
        if (mal) postInvalidateDelayed(45)
    }

    private fun salto() = (Random.nextFloat() - 0.5f) * 22 * d
}
