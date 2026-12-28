// La pantalla: los dos interruptores, lo que se comparte, la clave y quién ha entrado
package com.tiosistemas.vitrina

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

const val NOCHE = 0xFF0A1719.toInt()
const val PANEL = 0xFF11252A.toInt()
const val PANEL2 = 0xFF18323A.toInt()
const val LINEA = 0xFF28474D.toInt()
const val TEXTO = 0xFFEDF4F1.toInt()
const val SUAVE = 0xFF96B3B0.toInt()
const val LUZ = 0xFFFFC857.toInt()
const val SOBRE_LUZ = 0xFF2A1C00.toInt()
const val MAL = 0xFFFF8A7B.toInt()
const val LLENO = ViewGroup.LayoutParams.MATCH_PARENT
const val JUSTO = ViewGroup.LayoutParams.WRAP_CONTENT

fun Context.dp(v: Number) = (v.toFloat() * resources.displayMetrics.density + 0.5f).toInt()
val ROTULO: Typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
fun Context.texto(t: String, sp: Float, color: Int = TEXTO, rotulo: Boolean = false) = TextView(this).apply { text = t; textSize = sp; setTextColor(color); if (rotulo) typeface = ROTULO }
fun TextView.pon(t: String) { if (text.toString() != t) text = t }
fun Context.fondo(color: Int, borde: Int = LINEA, radio: Int = 10) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radio).toFloat(); setStroke(dp(1), borde) }
fun Context.boton(t: String, luz: Boolean = false, al: () -> Unit) = texto(t, 15f, if (luz) SOBRE_LUZ else TEXTO).apply {
    gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(14), dp(8), dp(14), dp(8)); if (luz) typeface = Typeface.DEFAULT_BOLD
    background = RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), fondo(if (luz) LUZ else PANEL2, if (luz) LUZ else LINEA, 8), null)
    accessibilityDelegate = object : View.AccessibilityDelegate() { override fun onInitializeAccessibilityNodeInfo(v: View, i: android.view.accessibility.AccessibilityNodeInfo) { super.onInitializeAccessibilityNodeInfo(v, i); i.className = "android.widget.Button" } }
    setOnClickListener { al() }
}
fun Context.fila(vararg v: View) = LinearLayout(this).apply { v.forEachIndexed { i, x -> addView(x, LinearLayout.LayoutParams(0, LLENO, 1f).apply { if (i > 0) marginStart = dp(8) }) } }

class MainActivity : Activity() {
    private lateinit var n: Nucleo
    private val h = Handler(Looper.getMainLooper())
    private lateinit var estado: TextView
    private lateinit var permiso: View
    private lateinit var web: Tarjeta
    private lateinit var ftp: Tarjeta
    private lateinit var cosas: LinearLayout
    private lateinit var tClave: TextView
    private lateinit var sClave: Switch
    private lateinit var movimientos: TextView
    private lateinit var error: TextView
    private var pintadas: List<Compartido>? = null

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        n = Nucleo.de(this)
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        setContentView(construir())
        if (!conPermiso() && Ajustes.unaVez(this, "archivos")) pedirArchivos()
    }
    override fun onResume() { super.onResume(); pintadas = null; h.post(tic) }
    override fun onPause() { super.onPause(); h.removeCallbacks(tic) }
    private val tic = object : Runnable { override fun run() { pintar(); h.postDelayed(this, 1000) } }

    // ------------------------------------------------------------------ permisos
    private fun conPermiso() = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager() else checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    private fun pedirArchivos() {
        if (Build.VERSION.SDK_INT < 30) return requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
        AlertDialog.Builder(this).setTitle("Permiso de archivos")
            .setMessage("Para compartir cualquier carpeta, Vitrina necesita el acceso a los archivos. Solo enseña lo que tú añadas a la lista.\n\nEn la pantalla que se abre, activa «Permitir acceso para administrar todos los archivos».")
            .setPositiveButton("Abrir ajustes") { _, _ -> if (!abrir(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))) abrir(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
            .setNegativeButton("Ahora no", null).show()
    }
    private fun abrir(i: Intent) = try { startActivity(i); true } catch (_: ActivityNotFoundException) { false }
    private fun dice(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

    // ------------------------------------------------------------------ tarjeta de cada servidor
    private inner class Tarjeta(val esWeb: Boolean) {
        private var tocando = false; private var brilla = false
        val llave = Switch(this@MainActivity).apply {
            contentDescription = if (esWeb) "Página web" else "Servidor FTP"
            minWidth = dp(56); minHeight = dp(48)
            thumbTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(LUZ, SUAVE))
            trackTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(LUZ, SUAVE))
            setOnCheckedChangeListener { _, si -> if (!tocando) enciende(esWeb, si) }
        }
        private val dir = texto("", 24f, LUZ, true).apply { setPadding(0, dp(6), 0, 0); setOnClickListener { copia(direccion()) } }
        private val sub = texto("", 14f, SUAVE)
        private val botones = fila(boton(if (esWeb) "Ver QR" else "Ayuda", true) { if (esWeb) qr() else ayudaFtp() }, boton("Copiar") { copia(direccion()) }, boton("Enviar") { envia(direccion()) })
        val vista = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(12), dp(14), dp(16)); background = fondo(PANEL)
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL; setOnClickListener { llave.toggle() }
                addView(texto(if (esWeb) "Página web" else "Servidor FTP", 20f, TEXTO, true), LinearLayout.LayoutParams(0, JUSTO, 1f)); addView(llave)
            })
            addView(sub); addView(dir); addView(botones, LinearLayout.LayoutParams(LLENO, JUSTO).apply { topMargin = dp(14) })
        }
        fun puerto() = if (esWeb) n.web?.puerto else n.ftp?.puerto
        fun direccion() = "${if (esWeb) "http" else "ftp"}://${Red.direcciones().firstOrNull().orEmpty()}:${puerto() ?: 0}"
        fun pinta(ips: List<String>) {
            val p = puerto(); val si = p != null
            tocando = true; llave.isChecked = si; tocando = false
            val hay = si && ips.isNotEmpty()
            dir.visibility = if (hay) View.VISIBLE else View.GONE; botones.visibility = dir.visibility
            if (hay) dir.pon(direccion())
            sub.pon(when {
                !si -> if (esWeb) "Apagada. Se abre con cualquier navegador." else "Apagado. Para FileZilla, el Explorador de Windows, VLC…"
                ips.isEmpty() -> "Encendido, pero sin Wi-Fi nadie puede entrar."
                esWeb -> "Ábrelo en un equipo de tu misma Wi-Fi:"
                else -> if (Ajustes.pide(this@MainActivity)) "Usuario: vitrina. La clave es la de abajo." else "Entra cualquiera, sin clave."
            })
            if (si != brilla) { brilla = si; vista.background = fondo(PANEL, if (si) LUZ else LINEA) }
        }
    }

    private fun enciende(esWeb: Boolean, si: Boolean) {
        if (si && !conPermiso()) { pintar(); pedirArchivos(); return }
        if (si && Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED && Ajustes.unaVez(this, "avisos"))
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
        Servicio.poner(this, esWeb, si)
        h.removeCallbacks(tic); h.postDelayed(tic, 700)
    }

    private fun copia(t: String) { getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Vitrina", t)); if (Build.VERSION.SDK_INT < 33) dice("Copiado") }
    private fun envia(t: String) = abrir(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, t), null))

    private fun qr() {
        val d = web.direccion()
        val m = QRCodeWriter().encode(d, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 3))
        val b = Bitmap.createBitmap(m.width, m.height, Bitmap.Config.ARGB_8888)
        for (y in 0 until m.height) for (x in 0 until m.width) b.setPixel(x, y, if (m.get(x, y)) NOCHE else -1)
        val lado = minOf(resources.displayMetrics.widthPixels - dp(120), dp(320))
        val g = Bitmap.createScaledBitmap(b, lado / m.width * m.width, lado / m.width * m.width, false)
        val v = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(20), dp(16), dp(20), 0)
            addView(ImageView(context).apply { setImageBitmap(g); contentDescription = "Código QR de $d" })
            addView(texto(d, 19f, LUZ, true).apply { gravity = Gravity.CENTER; setPadding(0, dp(14), 0, 0) })
            if (Ajustes.pide(context)) addView(texto("Clave: ${Ajustes.clave(context)}", 17f).apply { gravity = Gravity.CENTER })
        }
        AlertDialog.Builder(this).setTitle("Escanéalo con la cámara").setView(v).setPositiveButton("Listo", null).show()
    }
    private fun ayudaFtp() {
        val c = if (Ajustes.pide(this)) "Usuario: vitrina\nClave: ${Ajustes.clave(this)}" else "Sin clave (anónimo)"
        AlertDialog.Builder(this).setTitle("Entrar por FTP").setMessage("$c\n\nEn Windows: abre el Explorador de archivos y escribe esto en la barra de direcciones:\n${ftp.direccion()}\n\nEn FileZilla: servidor ${Red.direcciones().firstOrNull()}, puerto ${ftp.puerto()}, cifrado «FTP simple».").setPositiveButton("Listo", null).show()
    }

    // ------------------------------------------------------------------ lo compartido
    private fun anadir() {
        if (!conPermiso()) return pedirArchivos()
        Selector(this) { elegidos ->
            val l = n.arbol.lista.toMutableList(); var nuevos = 0
            for (f in elegidos) {
                if (l.any { it.archivo.path == f.path }) continue
                l += Compartido(Arbol.nombreLibre(Selector.nombre(this, f), l.map { it.nombre }), f); nuevos++
            }
            n.lista(this, l); pintadas = null; pintar()
            dice(if (nuevos == 0) "Ya estaba en la lista" else if (nuevos == 1) "Añadido" else "$nuevos añadidos")
        }.abrir()
    }
    private fun cambia(c: Compartido, por: Compartido?) { n.lista(this, n.arbol.lista.mapNotNull { if (it === c) por else it }); pintadas = null; pintar() }

    private fun opciones(c: Compartido) {
        val dir = c.archivo.isDirectory
        val o = listOfNotNull(if (dir) "Permisos: ${c.nivel.titulo.lowercase()}" else null, "Cambiar el nombre que se ve", "Dejar de compartir")
        AlertDialog.Builder(this).setTitle(c.nombre).setItems(o.toTypedArray()) { _, i ->
            when (i + if (dir) 0 else 1) {
                0 -> permisos(c)
                1 -> pide("Nombre que se ve", c.nombre, InputType.TYPE_CLASS_TEXT) { t -> cambia(c, Compartido(Arbol.nombreLibre(t, n.arbol.lista.filter { it !== c }.map { it.nombre }), c.archivo, c.nivel)) }
                else -> cambia(c, null)
            }
        }.show()
    }
    private fun permisos(c: Compartido) {
        val t = arrayOf("Solo ver y bajar", "También subir archivos y crear carpetas", "Control total: también borrar, renombrar y reemplazar")
        AlertDialog.Builder(this).setTitle("Qué pueden hacer en ${c.nombre}").setSingleChoiceItems(t, c.nivel.ordinal) { d, i ->
            d.dismiss()
            val pon = { cambia(c, Compartido(c.nombre, c.archivo, Nivel.entries[i])) }
            if (i == 2) AlertDialog.Builder(this).setTitle("¿Dar control total?").setMessage("Quien entre podrá borrar tus archivos de ${c.archivo.path}, y no hay papelera.${if (Ajustes.pide(this)) "" else "\n\nAhora mismo no se pide clave: podría hacerlo cualquiera de tu Wi-Fi."}")
                .setPositiveButton("Dar control total") { _, _ -> pon() }.setNegativeButton("Cancelar", null).show() else pon()
        }.setNegativeButton("Cancelar", null).show()
    }

    private fun pide(titulo: String, valor: String, tipo: Int, al: (String) -> Unit) {
        val e = EditText(this).apply { setText(valor); inputType = tipo; setSingleLine(); setSelection(text.length); setTextColor(TEXTO) }
        AlertDialog.Builder(this).setTitle(titulo).setView(FrameLayout(this).apply { setPadding(dp(22), dp(10), dp(22), 0); addView(e) })
            .setPositiveButton("Guardar") { _, _ -> e.text.toString().trim().let { if (it.isNotEmpty()) al(it) } }.setNegativeButton("Cancelar", null).show()
    }

    // ------------------------------------------------------------------ clave y puertos
    private fun cambiaClave() = pide("Clave (6 letras o números, o más)", Ajustes.clave(this), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD) { t ->
        if (t.length < 6 || ' ' in t) dice("Al menos 6, sin espacios") else { Ajustes.clave(this, t); n.clave(this); pintar(); dice("Clave cambiada: hay que volver a entrar") }
    }
    private fun puertos() = AlertDialog.Builder(this).setTitle("Puertos").setItems(arrayOf("Página web: ${Ajustes.puerto(this, true)}", "Servidor FTP: ${Ajustes.puerto(this, false)}")) { _, i ->
        val w = i == 0
        pide(if (w) "Puerto de la web" else "Puerto del FTP", "${Ajustes.puerto(this, w)}", InputType.TYPE_CLASS_NUMBER) { t ->
            val p = t.toIntOrNull() ?: 0
            if (p !in 1024..65535) dice("Tiene que estar entre 1024 y 65535")
            else { Ajustes.puerto(this, w, p); dice(if ((if (w) n.web else n.ftp) != null) "Apágalo y enciéndelo para usar el puerto nuevo" else "Guardado") }
        }
    }.show()

    // ------------------------------------------------------------------ pantalla
    private fun construir(): View {
        web = Tarjeta(true); ftp = Tarjeta(false)
        estado = texto("", 15f, SUAVE)
        error = texto("", 15f, MAL).apply { visibility = View.GONE }
        permiso = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(16), dp(18), dp(16)); background = fondo(PANEL, MAL)
            addView(texto("Falta el permiso de archivos", 18f, TEXTO, true)); addView(texto("Sin él no se puede elegir ni compartir nada.", 14f, SUAVE))
            addView(boton("Dar permiso", true) { pedirArchivos() }, LinearLayout.LayoutParams(LLENO, JUSTO).apply { topMargin = dp(12) })
        }
        cosas = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        tClave = texto("", 24f, LUZ, true)
        sClave = Switch(this).apply {
            text = getString(R.string.pedir); textSize = 16f; setTextColor(TEXTO); minHeight = dp(48)
            isChecked = Ajustes.pide(context)
            setOnCheckedChangeListener { _, si ->
                val pon = { Ajustes.pide(context, si); n.clave(context); pintar() }
                if (si || !Ajustes.pide(context)) pon() else AlertDialog.Builder(context).setTitle("¿Quitar la clave?").setMessage("Cualquiera de tu Wi-Fi podrá ver lo que compartes y, donde lo permitas, subir o borrar.")
                    .setPositiveButton("Quitar") { _, _ -> pon() }.setNegativeButton("Dejarla") { _, _ -> isChecked = true }.setOnCancelListener { isChecked = true }.show()
            }
        }
        movimientos = texto("", 14f, SUAVE).apply { setLineSpacing(0f, 1.25f) }
        val clave = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(14), dp(16)); background = fondo(PANEL)
            addView(sClave, LLENO, JUSTO); addView(tClave)
            addView(fila(boton("Cambiar") { cambiaClave() }, boton("Copiar") { copia(Ajustes.clave(context)) }, boton("Puertos") { puertos() }), LinearLayout.LayoutParams(LLENO, JUSTO).apply { topMargin = dp(12) })
            addView(texto("La web y el FTP van sin cifrar: úsalos en una Wi-Fi de confianza. Los archivos ocultos nunca se enseñan.", 13f, SUAVE).apply { setPadding(0, dp(12), 0, 0) })
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fun mete(v: View, arriba: Int) = addView(v, LinearLayout.LayoutParams(LLENO, JUSTO).apply { topMargin = dp(arriba) })
            mete(texto("Vitrina", 36f, TEXTO, true), 8); mete(estado, 0); mete(error, 8); mete(permiso, 14)
            mete(web.vista, 18); mete(ftp.vista, 12)
            mete(texto("Lo que comparto", 22f, TEXTO, true), 28); mete(cosas, 8); mete(boton("Añadir archivos o carpetas", true) { anadir() }, 12)
            mete(texto("Clave", 22f, TEXTO, true), 28); mete(clave, 8)
            mete(texto("Actividad", 22f, TEXTO, true), 28); mete(movimientos, 6)
            mete(texto("Created by @tio.sistemas (TikTok)", 13f, SUAVE).apply { gravity = Gravity.CENTER }, 30)
        }
        return ScrollView(this).apply {
            setBackgroundColor(NOCHE); isVerticalScrollBarEnabled = false
            // En tabletas y apaisado, una columna centrada
            addView(object : FrameLayout(context) {
                override fun onMeasure(w: Int, a: Int) { val m = maxOf(0, (MeasureSpec.getSize(w) - dp(640)) / 2); setPadding(m, 0, m, 0); super.onMeasure(w, a) }
            }.apply { addView(col) })
            setOnApplyWindowInsetsListener { v, i ->
                if (Build.VERSION.SDK_INT >= 30) i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()).let { v.setPadding(it.left + dp(18), it.top + dp(8), it.right + dp(18), it.bottom + dp(24)) }
                else @Suppress("DEPRECATION") v.setPadding(dp(18), i.systemWindowInsetTop + dp(8), dp(18), i.systemWindowInsetBottom + dp(24))
                i
            }
        }
    }

    private fun pintar() {
        val ips = Red.direcciones(); val r = n.reg
        permiso.visibility = if (conPermiso()) View.GONE else View.VISIBLE
        error.visibility = if (n.error == null) View.GONE else View.VISIBLE; error.pon(n.error.orEmpty())
        web.pinta(ips); ftp.pinta(ips)
        val marcha = n.web != null || n.ftp != null
        estado.pon(if (!marcha) "Todo apagado: nadie ve tus archivos" else {
            val q = r.conectados()
            (if (q == 0) "Esperando visitas" else if (q == 1) "1 equipo conectado" else "$q equipos conectados") + " · enviado ${bytes(r.enviado.get())}" + (if (r.recibido.get() > 0) " · recibido ${bytes(r.recibido.get())}" else "")
        })
        tClave.pon(if (Ajustes.pide(this)) Ajustes.clave(this) else "Sin clave: entra cualquiera")
        tClave.setTextColor(if (Ajustes.pide(this)) LUZ else MAL)
        val f = SimpleDateFormat("HH:mm", Locale.US)
        movimientos.pon(r.ultimos(12).joinToString("\n") { "${f.format(Date(it.t))}  ${it.ip} ${it.texto}" }.ifEmpty { "Aquí verás quién entra y qué baja." })
        if (pintadas !== n.arbol.lista) { pintadas = n.arbol.lista; pintarCosas() }
    }
    private fun pintarCosas() {
        cosas.removeAllViews()
        if (n.arbol.lista.isEmpty()) cosas.addView(texto("Todavía nada. Añade una carpeta y aparecerá en la web y en el FTP.", 15f, SUAVE))
        for (c in n.arbol.lista) cosas.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(12), dp(14), dp(12))
            background = RippleDrawable(ColorStateList.valueOf(0x30FFFFFF), fondo(PANEL), null)
            val esta = c.archivo.exists()
            addView(Dibujo(context, c.archivo.isDirectory, Tipo.de(c.archivo.name)), LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginEnd = dp(14) })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(texto(c.nombre, 17f, TEXTO, true)); addView(texto(if (esta) c.archivo.path else "Ya no está: ${c.archivo.path}", 13f, if (esta) SUAVE else MAL))
                if (c.nivel != Nivel.VER) addView(texto(c.nivel.titulo, 13f, if (c.nivel == Nivel.TODO) MAL else LUZ))
            }, LinearLayout.LayoutParams(0, JUSTO, 1f))
            setOnClickListener { opciones(c) }
        }, LinearLayout.LayoutParams(LLENO, JUSTO).apply { bottomMargin = dp(8) })
    }
}
