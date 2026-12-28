// Vistas propias: barra, gráfica de 2 minutos, tarjeta y filas de las listas
package com.tiosistemas.monitorsistema

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

const val LLENO = ViewGroup.LayoutParams.MATCH_PARENT
const val JUSTO = ViewGroup.LayoutParams.WRAP_CONTENT

fun Context.dp(v: Number) = (v.toFloat() * resources.displayMetrics.density + 0.5f).toInt()

fun Context.texto(t: String, sp: Float, color: Int, negrita: Boolean = false) = TextView(this).apply {
    text = t; textSize = sp; setTextColor(color)
    if (negrita) typeface = Typeface.DEFAULT_BOLD
}

fun fondo(color: Int, borde: Int, radio: Float) = GradientDrawable().apply { setColor(color); cornerRadius = radio; setStroke(2, borde) }

fun TextView.pon(t: String, color: Int? = null) {
    if (text.toString() != t) text = t
    if (color != null) setTextColor(color)
}

class Barra(c: Context) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var f = 0.0
    private var col = K_GREEN
    fun pon(frac: Double, color: Int) { f = frac.coerceIn(0.0, 1.0); col = color; invalidate() }
    override fun onDraw(g: Canvas) {
        val r = height / 2f
        p.color = 0xFF242A36.toInt()
        g.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, p)
        if (f > 0) { p.color = col; g.drawRoundRect(0f, 0f, (width * f).toFloat().coerceAtLeast(height.toFloat()), height.toFloat(), r, r, p) }
    }
}

class Grafica(c: Context, private val a: DoubleArray, private val b: DoubleArray?, private val colA: Int, private val colB: Int) : View(c) {
    var tope = 100.0
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val camino = Path()
    override fun onDraw(g: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        p.style = Paint.Style.FILL; p.color = 0xAA06080C.toInt()
        g.drawRect(0f, 0f, w, h, p)
        p.color = 0xFF262E3C.toInt(); p.strokeWidth = 1f
        for (k in 1..3) g.drawLine(0f, h * k / 4, w, h * k / 4, p)
        for (k in 1..5) g.drawLine(w * k / 6, 0f, w * k / 6, h, p)
        serie(g, a, colA, true)
        b?.let { serie(g, it, colB, false) }
    }

    private fun serie(g: Canvas, v: DoubleArray, color: Int, rellena: Boolean) {
        val w = width.toFloat(); val h = height.toFloat()
        camino.rewind()
        for (i in v.indices) {
            val x = w * i / (v.size - 1)
            val y = h - 2 - ((h - 4) * (v[i] / tope).coerceIn(0.0, 1.0)).toFloat()
            if (i == 0) camino.moveTo(x, y) else camino.lineTo(x, y)
        }
        p.style = Paint.Style.STROKE; p.strokeWidth = context.dp(2).toFloat(); p.color = color
        g.drawPath(camino, p)
        if (rellena) {
            camino.lineTo(w, h); camino.lineTo(0f, h); camino.close()
            p.style = Paint.Style.FILL; p.color = color and 0x00FFFFFF or 0x40000000
            g.drawPath(camino, p)
        }
    }
}

/** Tarjeta translúcida con raya de color y título. */
class Tarjeta(c: Context, titulo: String, color: Int) : LinearLayout(c) {
    private val raya = View(c)
    private val tit = c.texto(titulo, 13f, color, true)
    private val cuerpo = LinearLayout(c).apply { orientation = VERTICAL; setPadding(c.dp(12), c.dp(10), c.dp(12), c.dp(12)) }

    init {
        background = fondo(0xD00A0C12.toInt(), 0xFF343C4E.toInt(), 0f)
        raya.setBackgroundColor(color)
        addView(raya, LayoutParams(c.dp(3), LLENO))
        addView(cuerpo, LayoutParams(0, JUSTO, 1f))
        cuerpo.addView(tit)
        layoutParams = LayoutParams(LLENO, JUSTO).apply { bottomMargin = c.dp(10) }
    }

    fun color(c: Int) { raya.setBackgroundColor(c); tit.setTextColor(c) }
    fun texto(sp: Float = 14f, color: Int = K_TEXT2, negrita: Boolean = false) =
        context.texto("", sp, color, negrita).also { cuerpo.addView(it, LayoutParams(LLENO, JUSTO).apply { topMargin = context.dp(4) }) }
    fun <T : View> mete(v: T, alto: Int): T { cuerpo.addView(v, LayoutParams(LLENO, context.dp(alto)).apply { topMargin = context.dp(8) }); return v }
}

class Adaptador(private val c: Context) : BaseAdapter() {
    var filas: List<Fila> = emptyList()
        set(v) { field = v; notifyDataSetChanged() }
    private val iconos = HashMap<String, Drawable?>()

    private class Vista(val ico: ImageView, val tit: TextView, val sub: TextView, val valor: TextView, val barra: Barra)

    override fun getCount() = filas.size
    override fun getItem(i: Int) = filas[i]
    override fun getItemId(i: Int) = i.toLong()

    private fun nueva(): View {
        val ico = ImageView(c)
        val tit = c.texto("", 15f, K_TEXT, true)
        val sub = c.texto("", 12f, K_DIM)
        val valor = c.texto("", 13f, K_TEXT, true).apply { gravity = Gravity.END; maxWidth = c.dp(150) }
        val barra = Barra(c)
        tit.maxLines = 2; tit.ellipsize = TextUtils.TruncateAt.END
        val textos = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; addView(tit); addView(sub) }
        val linea = LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(ico, LinearLayout.LayoutParams(c.dp(36), c.dp(36)).apply { marginEnd = c.dp(12) })
            addView(textos, LinearLayout.LayoutParams(0, JUSTO, 1f))
            addView(valor, LinearLayout.LayoutParams(JUSTO, JUSTO).apply { marginStart = c.dp(8) })
        }
        return LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(c.dp(12), c.dp(10), c.dp(12), c.dp(10))
            setBackgroundColor(0xB80A0C12.toInt())
            addView(linea)
            addView(barra, LinearLayout.LayoutParams(LLENO, c.dp(4)).apply { topMargin = c.dp(7) })
            tag = Vista(ico, tit, sub, valor, barra)
        }
    }

    override fun getView(i: Int, vieja: View?, padre: ViewGroup?): View {
        val v = vieja ?: nueva()
        val h = v.tag as Vista
        val f = filas[i]
        h.tit.pon(f.titulo, f.colorTitulo)
        h.sub.pon(f.sub)
        h.sub.visibility = if (f.sub.isEmpty()) View.GONE else View.VISIBLE
        h.valor.pon(f.valor, f.color)
        h.barra.visibility = if (f.barra < 0) View.GONE else View.VISIBLE
        if (f.barra >= 0) h.barra.pon(f.barra, f.color)
        h.ico.visibility = if (f.pkg == null) View.GONE else View.VISIBLE
        f.pkg?.let { p ->
            h.ico.setImageDrawable(iconos.getOrPut(p) { try { c.packageManager.getApplicationIcon(p) } catch (_: Exception) { null } })
        }
        return v
    }
}
