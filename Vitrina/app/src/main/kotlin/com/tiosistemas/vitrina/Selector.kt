// Elegir archivos y carpetas del teléfono (o escribir la ruta), y el dibujo de cada tipo
package com.tiosistemas.vitrina

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.BaseAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.IOException

class Dibujo(c: Context, private var dir: Boolean, private var tipo: Tipo) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val camino = Path()
    fun pon(d: Boolean, t: Tipo) { dir = d; tipo = t; invalidate() }
    override fun onDraw(g: Canvas) {
        g.scale(width / 48f, height / 48f)
        if (dir) {
            p.color = 0xFF8F7336.toInt(); g.drawRoundRect(4f, 8f, 24f, 24f, 4f, 4f, p); g.drawRoundRect(4f, 13f, 44f, 34f, 4f, 4f, p)
            p.color = LUZ; g.drawRoundRect(4f, 18f, 44f, 41f, 4f, 4f, p)
        } else {
            p.color = when (tipo) {
                Tipo.IMAGEN -> 0xFF6FD3E8; Tipo.VIDEO -> 0xFFFF8A65; Tipo.AUDIO -> 0xFFC9A0F0; Tipo.PDF -> 0xFFFF7285; Tipo.TEXTO -> 0xFFA5D86E
                Tipo.COMPRIMIDO -> 0xFFE0B062; Tipo.APP -> 0xFF63D3A6; Tipo.DOCUMENTO -> 0xFF86AEF7; Tipo.OTRO -> 0xFF9FB4B4
            }.toInt()
            camino.rewind(); camino.moveTo(10f, 4f); camino.lineTo(29f, 4f); camino.lineTo(39f, 14f); camino.lineTo(39f, 44f); camino.lineTo(10f, 44f); camino.close(); g.drawPath(camino, p)
            p.color = 0x73FFFFFF; camino.rewind(); camino.moveTo(29f, 4f); camino.lineTo(39f, 14f); camino.lineTo(29f, 14f); camino.close(); g.drawPath(camino, p)
        }
    }
}

class Selector(private val a: Activity, private val al: (List<File>) -> Unit) {
    companion object {
        private val INTERNA: File = Environment.getExternalStorageDirectory()
        fun nombre(c: Context, f: File) = if (f == INTERNA) "Memoria interna" else discos(c).firstOrNull { it.second == f }?.first ?: f.name
        fun discos(c: Context): List<Pair<String, File>> {
            val r = mutableListOf("Memoria interna" to INTERNA)
            if (Build.VERSION.SDK_INT >= 30) c.getSystemService(StorageManager::class.java).storageVolumes.forEach { v -> val d = v.directory; if (d != null && d != INTERNA) r += v.getDescription(c) to d }
            return r
        }
    }

    private val d = Dialog(a, android.R.style.Theme_Material_NoActionBar)
    private var aqui: File? = null
    private var filas: List<File> = emptyList()
    private val elegidos = LinkedHashSet<File>()
    private lateinit var titulo: TextView
    private lateinit var ruta: TextView
    private lateinit var listo: TextView
    private lateinit var vacio: TextView
    private lateinit var lista: ListView
    private val sitios = HashMap<String, Int>()

    private val ad = object : BaseAdapter() {
        override fun getCount() = filas.size
        override fun getItem(i: Int) = filas[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, v0: View?, pa: ViewGroup?): View {
            val v = v0 as LinearLayout? ?: LinearLayout(a).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(a.dp(18), a.dp(6), a.dp(8), a.dp(6)); minimumHeight = a.dp(60)
                addView(Dibujo(a, true, Tipo.OTRO), LinearLayout.LayoutParams(a.dp(36), a.dp(36)).apply { marginEnd = a.dp(14) })
                addView(LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; addView(a.texto("", 16f).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.MIDDLE }); addView(a.texto("", 13f, SUAVE)) }, LinearLayout.LayoutParams(0, JUSTO, 1f))
                addView(CheckBox(a).apply { minWidth = a.dp(48); minHeight = a.dp(48); isFocusable = false; buttonTintList = android.content.res.ColorStateList.valueOf(LUZ) })
            }
            val f = filas[i]; val dir = f.isDirectory; val textos = v.getChildAt(1) as LinearLayout
            (v.getChildAt(0) as Dibujo).pon(dir, Tipo.de(f.name))
            (textos.getChildAt(0) as TextView).text = if (aqui == null) nombre(a, f) else f.name
            (textos.getChildAt(1) as TextView).text = if (dir) "Carpeta" else bytes(f.length())
            (v.getChildAt(2) as CheckBox).apply {
                setOnCheckedChangeListener(null); isChecked = f in elegidos; contentDescription = "Compartir ${f.name}"
                setOnCheckedChangeListener { _, si -> if (si) elegidos += f else elegidos -= f; cuenta() }
            }
            return v
        }
    }

    fun abrir() {
        titulo = a.texto("", 24f, TEXTO, true); ruta = a.texto("", 13f, SUAVE).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.START }
        listo = a.boton("", true) { if (elegidos.isEmpty()) Toast.makeText(a, "Marca la casilla de lo que quieras compartir", Toast.LENGTH_SHORT).show() else { d.dismiss(); al(elegidos.toList()) } }
        vacio = a.texto("Carpeta vacía", 16f, SUAVE).apply { gravity = Gravity.CENTER }
        lista = ListView(a).apply {
            adapter = ad; divider = null; isFastScrollEnabled = true
            setOnItemClickListener { _, v, i, _ -> val f = filas[i]; if (f.isDirectory) entra(f) else ((v as LinearLayout).getChildAt(2) as CheckBox).toggle() }
        }
        val raiz = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(NOCHE)
            addView(LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(a.dp(18), a.dp(14), a.dp(18), a.dp(10)); addView(titulo); addView(ruta) })
            addView(FrameLayout(a).apply { addView(lista, LLENO, LLENO); addView(vacio, LLENO, LLENO) }, LinearLayout.LayoutParams(LLENO, 0, 1f))
            addView(a.fila(a.boton("Escribir ruta") { escribe() }, listo).apply { setPadding(a.dp(18), a.dp(10), a.dp(18), a.dp(12)) })
            setOnApplyWindowInsetsListener { v, i ->
                if (Build.VERSION.SDK_INT >= 30) i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()).let { v.setPadding(it.left, it.top, it.right, it.bottom) }
                else @Suppress("DEPRECATION") v.setPadding(0, i.systemWindowInsetTop, 0, i.systemWindowInsetBottom)
                i
            }
        }
        d.window?.apply { statusBarColor = 0; navigationBarColor = 0; if (Build.VERSION.SDK_INT >= 30) setDecorFitsSystemWindows(false) }
        d.setContentView(raiz)
        d.setOnKeyListener { _, k, e -> if (k == android.view.KeyEvent.KEYCODE_BACK && e.action == android.view.KeyEvent.ACTION_UP) { atras(); true } else k == android.view.KeyEvent.KEYCODE_BACK }
        if (Build.VERSION.SDK_INT >= 33) d.onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY) { atras() }
        d.show()
        val uno = discos(a).singleOrNull()
        entra(uno?.second)
    }
    private fun atras() {
        val x = aqui; val ds = discos(a)
        if (x == null || ds.size == 1 && x == ds[0].second) d.dismiss()
        else entra(if (ds.any { it.second == x }) null else x.parentFile)
    }
    private fun entra(f: File?) {
        sitios[aqui?.path.orEmpty()] = lista.firstVisiblePosition
        aqui = f
        filas = if (f == null) discos(a).map { it.second } else f.listFiles().orEmpty().filter { Arbol.visible(it.name) }.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
        titulo.text = if (f == null) "Elige qué compartir" else nombre(a, f); ruta.text = f?.path ?: "Discos del teléfono"
        vacio.visibility = if (filas.isEmpty()) View.VISIBLE else View.GONE
        ad.notifyDataSetChanged(); lista.setSelection(sitios[f?.path.orEmpty()] ?: 0); cuenta()
    }
    private fun cuenta() { listo.text = if (elegidos.isEmpty()) "Compartir" else "Compartir ${elegidos.size}"; listo.alpha = if (elegidos.isEmpty()) 0.6f else 1f }

    private fun escribe() {
        val e = EditText(a).apply { setText(aqui?.path ?: INTERNA.path); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI; setSelection(text.length); setTextColor(TEXTO) }
        AlertDialog.Builder(a).setTitle("Ruta del archivo o carpeta").setView(FrameLayout(a).apply { setPadding(a.dp(22), a.dp(10), a.dp(22), 0); addView(e) })
            .setPositiveButton("Compartir") { _, _ ->
                val f = try { File(e.text.toString().trim()).canonicalFile } catch (_: IOException) { null }
                val mio = a.dataDir.canonicalFile
                when {
                    f == null || !f.exists() -> Toast.makeText(a, "Esa ruta no existe", Toast.LENGTH_LONG).show()
                    // Ahí se guarda la clave
                    Arbol.dentro(mio, f) || Arbol.dentro(f, mio) -> Toast.makeText(a, "Esa carpeta no se puede compartir", Toast.LENGTH_LONG).show()
                    !f.canRead() -> Toast.makeText(a, "Android no deja leer esa ruta", Toast.LENGTH_LONG).show()
                    else -> { d.dismiss(); al(listOf(f)) }
                }
            }.setNegativeButton("Cancelar", null).show()
    }
}
