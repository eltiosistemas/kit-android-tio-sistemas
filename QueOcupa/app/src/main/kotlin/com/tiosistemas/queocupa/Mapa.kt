// El mapa: cada carpeta es un rectángulo tan grande como lo que ocupa. Al tocar una, entras.
package com.tiosistemas.queocupa

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View

@SuppressLint("ViewConstructor")
class Mapa(c: Context, private val al: (Nodo) -> Unit) : View(c) {
    private var l = listOf<Nodo>(); private var huecos = listOf<Hueco>(); private val p = Paint(); private val r = RectF(); private val t = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 12f * resources.displayMetrics.scaledDensity2() }
    private fun android.util.DisplayMetrics.scaledDensity2() = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 1f, this)
    fun pon(n: Nodo?) { l = n?.hijos.orEmpty().filter { it.tam > 0 }.sortedByDescending { it.tam }.take(60); calcula(); contentDescription = "Mapa de lo que ocupa cada carpeta: " + l.take(5).joinToString(", ") { "${it.nombre} ${peso(it.tam)}" }; invalidate() }
    private fun calcula() { huecos = reparte(l.map { it.tam }, width.toFloat(), height.toFloat()) }
    override fun onSizeChanged(w: Int, h: Int, a: Int, b: Int) { calcula() }
    override fun onDraw(k: Canvas) { val m = context.dp(1).toFloat(); val alto = t.fontMetrics.let { it.descent - it.ascent }; t.typeface = Piel.hoy.fuerte
        for ((i, h) in huecos.withIndex()) { val n = l[i]; val c = tono(domina(n)); r.set(h.x + m, h.y + m, h.x + h.w - m, h.y + h.h - m); if (r.width() <= 0 || r.height() <= 0) continue; p.style = Paint.Style.FILL; p.color = c and 0xFFFFFF or (if (Piel.hoy.oscura) 0x50000000 else 0x30000000); k.drawRect(r, p); p.style = Paint.Style.STROKE; p.strokeWidth = m; p.color = c; k.drawRect(r, p)
            val an = r.width() - m * 8; if (an > context.dp(34) && r.height() > alto * 1.3f) { t.color = Piel.hoy.tinta; k.drawText(TextUtils.ellipsize(n.nombre, t, an, TextUtils.TruncateAt.END).toString(), r.left + m * 4, r.top + m * 2 - t.fontMetrics.ascent, t); if (r.height() > alto * 2.4f) { t.color = c; k.drawText(TextUtils.ellipsize(peso(n.tam), t, an, TextUtils.TruncateAt.END).toString(), r.left + m * 4, r.top + m * 2 + alto - t.fontMetrics.ascent, t) } } } }
    private var tocado: Nodo? = null
    override fun onTouchEvent(e: MotionEvent): Boolean { val i = huecos.indexOfFirst { e.x >= it.x && e.x < it.x + it.w && e.y >= it.y && e.y < it.y + it.h }; when (e.actionMasked) { MotionEvent.ACTION_DOWN -> { tocado = l.getOrNull(i); return tocado != null }; MotionEvent.ACTION_UP -> if (tocado != null && tocado === l.getOrNull(i)) performClick() }; return super.onTouchEvent(e) }
    override fun performClick(): Boolean { super.performClick(); tocado?.let { al(it) }; tocado = null; return true }
}
fun tono(t: Tipo) = color(when (t) { Tipo.FOTO -> "verde"; Tipo.VIDEO -> "naranja"; Tipo.AUDIO -> "morado"; Tipo.DOC -> "cian"; Tipo.APK -> "rojo"; Tipo.ZIP -> "amarillo"; Tipo.OTRO -> "gris" })
/** El tipo de archivo que más pesa dentro de una carpeta: le da el color. */
fun domina(n: Nodo): Tipo { if (!n.dir) return n.tipo; val s = LongArray(Tipo.entries.size); for (x in n.todo()) if (!x.dir) s[x.tipo.ordinal] += x.tam; return Tipo.entries[s.indices.maxBy { s[it] }] }
