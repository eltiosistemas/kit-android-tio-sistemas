// Los temas: cuatro de terminal y el claro de siempre. El color de la señal es el mismo código en todos: frío azul, caliente rojo.
package com.tiosistemas.doctorwifi

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.view.View
import kotlin.random.Random

enum class Piel(val titulo: String, val oscura: Boolean, val tinta: Int, val gris: Int, val carta: Int, val claro: Int, val linea: Int, val nivel: IntArray, val dialogo: Int, val menu: Int) {
    MATRIX("Matrix", true, 0xFF6CFF8E.toInt(), 0xFF58B070.toInt(), 0xFF030D07.toInt(), 0xFF0C2816.toInt(), 0xFF1F6B3A.toInt(), NEON, R.style.DialogoMatrix, R.style.MenuMatrix),
    AMBAR("Ámbar retro", true, 0xFFFFC24A.toInt(), 0xFFC2903C.toInt(), 0xFF0D0802.toInt(), 0xFF2B1D06.toInt(), 0xFF7A5514.toInt(), NEON, R.style.DialogoAmbar, R.style.MenuAmbar),
    CYBER("Cyberpunk", true, 0xFF6FF3FF.toInt(), 0xFF82A2D6.toInt(), 0xFF070816.toInt(), 0xFF1B1640.toInt(), 0xFFD6249F.toInt(), NEON, R.style.DialogoCyber, R.style.MenuCyber),
    ROJO("Alerta roja", true, 0xFFFF8579.toInt(), 0xFFC4716B.toInt(), 0xFF0E0303.toInt(), 0xFF300C0C.toInt(), 0xFF8A2424.toInt(), NEON, R.style.DialogoRojo, R.style.MenuRojo),
    CLARO("Claro", false, 0xFF14212B.toInt(), 0xFF4C5963.toInt(), -1, 0xFFE4E9ED.toInt(), 0xFFD3DAE0.toInt(), intArrayOf(0xFF17693A.toInt(), 0xFF8A5A00.toInt(), 0xFFB01226.toInt()), R.style.DialogoClaro, R.style.MenuClaro);

    /** Texto fuera de las tarjetas. */
    val sobre get() = if (oscura) tinta else -1
    val letra: Typeface get() = if (oscura) Typeface.MONOSPACE else Typeface.DEFAULT
    val fuerte: Typeface get() = if (oscura) Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) else Typeface.create("sans-serif-medium", Typeface.BOLD)
    companion object { var hoy = MATRIX }
}
private val NEON = intArrayOf(0xFF4DFF88.toInt(), 0xFFFFD02E.toInt(), 0xFFFF5A4D.toInt())

/** Lluvia de código detrás de todo: cae más deprisa cuanto más cerca estás del router. */
class Lluvia(c: Context) : View(c) {
    var calor = 0f; var tinta = Piel.hoy.tinta
    /** Lo que tapan las tarjetas, para no pintar ahí. */
    var tapa: () -> android.graphics.Rect? = { null }
    private val quieta = !android.animation.ValueAnimator.areAnimatorsEnabled()
    private val paso = 15 * resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = paso * .85f; typeface = Typeface.MONOSPACE; textAlign = Paint.Align.CENTER }
    private var y = FloatArray(0); private var v = FloatArray(0); private var letras = CharArray(0); private var filas = 0
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    override fun onSizeChanged(w: Int, h: Int, a: Int, b: Int) {
        val n = (w / paso).toInt() + 1; filas = (h / paso).toInt() + 1
        y = FloatArray(n) { Random.nextFloat() * (filas + LARGO) }; v = FloatArray(n) { .5f + Random.nextFloat() }; letras = CharArray(n * filas) { SIGNOS.random() }
    }
    override fun onDraw(k: Canvas) {
        val t = tapa(); val x0 = t?.let { it.left / paso } ?: 0f; val x1 = t?.let { it.right / paso - 1 } ?: -1f; val y0 = t?.let { it.top / paso } ?: 0f; val y1 = t?.let { it.bottom / paso - 1 } ?: -1f
        for (i in y.indices) {
            val f = y[i].toInt()
            for (j in 0 until LARGO) { val r = f - j; if (r !in 0 until filas || i > x0 && i < x1 && r > y0 && r < y1) continue
                p.color = tinta and 0xFFFFFF or ((if (j == 0) 130 else 75 * (LARGO - j) / LARGO) shl 24); k.drawText(letras, i * filas + r, 1, (i + .5f) * paso, (r + 1) * paso, p) }
            y[i] += v[i] * (.35f + 1.3f * calor); if (y[i] > filas + LARGO) { y[i] = -Random.nextFloat() * 8; v[i] = .5f + Random.nextFloat() }
        }
        if (letras.isNotEmpty()) repeat(6) { letras[Random.nextInt(letras.size)] = SIGNOS.random() }
        if (!quieta) postInvalidateDelayed(if (tapa() == null) 260 else 120) // solo sigue mientras se vea
    }
    private companion object { const val LARGO = 11; const val SIGNOS = "0123456789ABCDEFｱｲｳｴｵｶｷｸｹｺｻｼｽｾｿﾀﾁﾂﾃﾄ<>*+=:" }
}
