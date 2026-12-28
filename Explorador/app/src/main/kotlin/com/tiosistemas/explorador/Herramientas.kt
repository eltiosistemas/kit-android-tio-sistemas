// Menús de las herramientas: comprimir, cifrar, llaves, firmas, esteganografía y huellas
package com.tiosistemas.explorador

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.provider.OpenableColumns
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import java.io.File

/** Píxeles exactos, sin premultiplicar, para esconder datos. */
fun pixeles(f: File): Imagen? {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(f.path, o)
    if (o.outWidth.toLong() * o.outHeight > 50_000_000) throw Fallo("Imagen demasiado grande (más de 50 megapíxeles)")
    val b = try {
        if (Build.VERSION.SDK_INT >= 28) ImageDecoder.decodeBitmap(ImageDecoder.createSource(f)) { d, _, _ -> d.isUnpremultipliedRequired = true; d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; d.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB)) }
        else BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inPremultiplied = false; inPreferredConfig = Bitmap.Config.ARGB_8888 })
    } catch (_: Exception) { null } ?: return null
    return Imagen(IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }, b.width, b.height).also { b.recycle() }
}

class Herramientas(private val a: MainActivity) {
    private val ui = Handler(Looper.getMainLooper())
    private val llavero = Llavero(File(a.filesDir, "llaves"))

    // ------------------------------------------------------------- piezas de formulario
    private fun campo(pista: String, ini: String = "", clave: Boolean = false, lineas: Int = 1) = EditText(a).apply {
        hint = pista; setText(ini); setTextColor(K_TEXT); setHintTextColor(K_DIM); textSize = 15f
        inputType = if (clave) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_CLASS_TEXT or if (lineas > 1) InputType.TYPE_TEXT_FLAG_MULTI_LINE else InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        maxLines = lineas; if (clave) importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
    }
    private fun nota(t: String, c: Int = K_DIM) = a.texto(t, 12f, c).apply { setPadding(a.dp(4), a.dp(6), 0, a.dp(4)) }
    private fun lista(l: List<String>, cambia: (Int) -> Unit = {}) = Spinner(a).apply {
        adapter = ArrayAdapter(a, android.R.layout.simple_spinner_dropdown_item, l)
        onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener { override fun onItemSelected(p: android.widget.AdapterView<*>?, v: View?, i: Int, id: Long) = cambia(i); override fun onNothingSelected(p: android.widget.AdapterView<*>?) {} }
        minimumHeight = a.dp(46)
    }
    private fun ver(vararg c: EditText) = CheckBox(a).apply { text = "Ver la contraseña"; setTextColor(K_DIM); textSize = 13f; setOnCheckedChangeListener { _, si -> c.forEach { it.inputType = InputType.TYPE_CLASS_TEXT or if (si) InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD else InputType.TYPE_TEXT_VARIATION_PASSWORD; it.setSelection(it.text.length) } } }

    /** Formulario; [f] lanza Fallo para avisar sin cerrar. */
    private fun form(t: String, si: String, vararg v: View, f: () -> Unit) {
        val d = AlertDialog.Builder(a).setTitle(t).setView(ScrollView(a).apply { addView(LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(a.dp(20), a.dp(8), a.dp(20), 0); v.forEach { addView(it, LinearLayout.LayoutParams(LLENO, JUSTO)) } }) })
            .setPositiveButton(si, null).setNegativeButton("Cancelar", null).create()
        d.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)      // las contraseñas no salen en capturas
        d.show()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { try { f(); d.dismiss() } catch (e: Fallo) { a.avisar(e.message!!) } }
    }
    private fun informe(t: String, x: String, boton: String? = null, f: () -> Unit = {}) {
        val b = AlertDialog.Builder(a).setTitle(t).setView(ScrollView(a).apply { addView(a.texto(x, 14f).apply { setTextIsSelectable(true); setPadding(a.dp(22), a.dp(12), a.dp(22), 0) }) }).setPositiveButton("Cerrar", null)
        if (boton != null) b.setNeutralButton(boton) { _, _ -> f() }
        b.show()
    }
    private fun copiar(t: String, secreto: Boolean) {
        val c = ClipData.newPlainText("Explorador", t)
        if (secreto && Build.VERSION.SDK_INT >= 33) c.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        a.getSystemService(ClipboardManager::class.java).setPrimaryClip(c); a.avisar("Copiado")
    }
    private fun portapapeles() = a.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(a)?.toString().orEmpty()

    fun pedirClave(t: String, f: (String) -> Unit) { val c = campo("Contraseña", clave = true); form(t, "Aceptar", c, ver(c)) { if (c.text.isEmpty()) throw Fallo("Escribe la contraseña"); f(c.text.toString()) } }

    /** Contraseña, llave de alguien o nada. */
    private inner class Proteccion(nada: Boolean) {
        val llaves = llavero.lista()
        val c1 = campo("Contraseña", clave = true); val c2 = campo("Repítela", clave = true); val ojo = ver(c1, c2); val aviso = nota("Si la olvidas no hay forma de recuperarlo.", K_YELLOW)
        private val op = listOf("Con contraseña") + llaves.map { (if (it.mia) "Para mí: " else "Para: ") + it.nombre } + if (nada) listOf("Sin cifrar") else emptyList()
        val elige = lista(op) { i -> for (v in listOf(c1, c2, ojo, aviso)) v.visibility = if (i == 0) View.VISIBLE else View.GONE }
        val vistas get() = arrayOf<View>(elige, c1, c2, ojo, aviso)
        fun prot(): Prot { val i = elige.selectedItemPosition
            if (i == 0) { val p = c1.text.toString(); if (p.isEmpty()) throw Fallo("Escribe una contraseña"); if (p != c2.text.toString()) throw Fallo("Las contraseñas no coinciden"); return Prot.Clave(p) }
            return llaves.getOrNull(i - 1)?.let { Prot.Para(it) } ?: Prot.Nada }
    }

    // ------------------------------------------------------------- menú
    fun para(l: List<Elem>): List<Pair<String, () -> Unit>> = buildList {
        val e = l.singleOrNull(); val f = e?.archivo
        if (l.isNotEmpty() && l.all { it.ext == "tio" }) add("🔓 Descifrar" to { descifrar(l.map { it.archivo }) })
        if (e != null && f != null && !e.dir) {
            if (e.tipo == Tipo.IMAGEN && e.ext != "svg") add("🎨 Editar imagen" to { a.editar(e) })
            if (e.ext in Archivador.EXTS) { add("📦 Extraer aquí" to { extraer(f) }); add("🩺 Probar si está sano" to { probar(f) }) }
            if (e.ext == "sig") add("✔ Comprobar la firma" to { verifica(File(f.path.removeSuffix(".sig")), f) })
            if (e.ext == "pem" || e.ext == "tiokey") add("🔑 Guardar en mis llaves" to { importar(try { f.readText() } catch (_: java.io.IOException) { "" }, f.nameWithoutExtension) })
        }
        add("📦 Comprimir" to { comprimir(l.map { it.archivo }) })
        if (l.any { it.ext != "tio" }) add("🔒 Cifrar (.tio)" to { cifrar(l.map { it.archivo }) })
        if (f != null && !e.dir) {
            add("🕵 Esconder algo dentro" to { esconde(f) }); add("🔎 Buscar algo escondido" to { busca(f) }); add("🔬 Analizar si esconde algo" to { analiza(f) })
            add("🧮 Huellas (MD5, SHA…)" to { huella(f) }); add("✍ Firmar" to { firma(f) })
            val s = File(f.path + ".sig"); if (s.exists()) add("✔ Comprobar su firma" to { verifica(f, s) })
        }
    }

    // ------------------------------------------------------------- comprimir
    fun comprimir(l: List<File>) {
        val n = campo("Nombre", if (l.size == 1) l[0].nameWithoutExtension else l[0].parentFile?.name ?: "archivos"); val c = campo("Contraseña (opcional)", clave = true); val ojo = ver(c); val av = nota("Cifrado AES-256: lo abren WinRAR, 7-Zip y tu Compresor. Los nombres de los archivos sí se ven.")
        val fm = lista(Formato.entries.map { it.texto }) { i -> for (v in listOf(c, ojo, av)) v.visibility = if (i == 0) View.VISIBLE else View.GONE }
        val nv = lista(listOf("Compresión normal", "Rápida", "Máxima (más lenta)", "Sin comprimir"))
        form("Comprimir", "Comprimir", n, fm, nv, c, ojo, av) {
            nombreMalo(n.text.toString().trim())?.let { throw Fallo(it) }
            val x = Formato.entries[fm.selectedItemPosition]; val clave = if (x == Formato.ZIP) c.text.toString() else ""; val dir = l[0].parentFile!!
            val base = n.text.toString().trim().removeSuffix("." + x.ext); var i = 2; var o = File(dir, "$base.${x.ext}"); while (o.exists()) o = File(dir, "$base (${i++}).${x.ext}")
            val nivel = intArrayOf(6, 1, 9, 0)[nv.selectedItemPosition]
            a.trabajar("Comprimiendo") { t -> val antes = l.sumOf { tamano(it) }; Archivador.crear(l, o, x, nivel, clave, t); ui.post { a.desmarcar() }; "${o.name}: ${bytes(antes)} → ${bytes(o.length())}" }
        }
    }
    fun extraer(f: File, solo: String? = null, clave: String = "") { a.trabajar("Extrayendo") { t ->
        try { val d = Archivador.extraer(f, f.parentFile!!, clave, t, solo); ui.post { if (solo == null) a.cerrarVista() }; "Extraído: ${d.name}" }
        catch (e: FaltaClave) { ui.post { pedirClave(if (e.mala) "Contraseña incorrecta, prueba otra" else "Tiene contraseña") { extraer(f, solo, it) } }; "" }
    } }
    private fun probar(f: File, clave: String = "") { a.trabajar("Probando") { t ->
        try { val n = Archivador.probar(f, clave, t); ui.post { informe("Está sano", "✔ «${f.name}» se leyó entero sin errores (${cuantos(n, "archivo")}).") }; "" }
        catch (e: FaltaClave) { ui.post { pedirClave(if (e.mala) "Contraseña incorrecta, prueba otra" else "Tiene contraseña") { probar(f, it) } }; "" }
    } }

    // ------------------------------------------------------------- cifrar
    fun cifrar(l: List<File>) {
        val p = Proteccion(false); val quita = CheckBox(a).apply { text = "Mover los originales a la papelera"; setTextColor(K_TEXT) }
        form(if (l.size == 1) "Cifrar «${l[0].name}»" else "Cifrar ${l.size} elementos", "Cifrar", *p.vistas, quita, nota("Se abre también con el Esteganógrafo de tu PC." + if (l.any { it.isDirectory }) " Cada carpeta se guarda como un ZIP cifrado." else "")) {
            val x = p.prot(); val q = quita.isChecked
            a.trabajar("Cifrando") { t ->
                for (f in l) if (f.isDirectory) {
                    val z = libre(a.cacheDir, "${f.name}.zip")
                    try { Archivador.crear(listOf(f), z, Formato.ZIP, 1, "", t); cifrarArchivo(z, libre(f.parentFile!!, "${f.name}.zip.tio"), x, t) } finally { z.delete() }
                } else cifrarArchivo(f, libre(f.parentFile!!, "${f.name}.tio"), x, t)
                if (q) a.aPapelera(l)
                ui.post { a.desmarcar() }; if (l.size == 1) "Cifrado" else "${l.size} cifrados"
            }
        }
    }
    fun descifrar(l: List<File>) {
        val ll = llavero.lista()
        fun ya(pw: String) = a.trabajar("Descifrando") { t -> var u: File? = null; for (f in l) u = descifrarArchivo(f, f.parentFile!!, pw, ll, t); ui.post { a.cerrarVista(); a.desmarcar() }; if (l.size == 1) "Descifrado: ${u?.name}" else "${l.size} descifrados" }
        if (l.none { esTio(it) && tioConClave(it) } && ll.none { it.conClave }) ya("") else pedirClaveOpcional("Descifrar", "Contraseña (o la de tu llave)") { ya(it) }
    }
    private fun pedirClaveOpcional(t: String, pista: String, nota: String = "", f: (String) -> Unit) { val c = campo(pista, clave = true); form(t, "Aceptar", *listOfNotNull(c, ver(c), if (nota.isEmpty()) null else nota(nota)).toTypedArray()) { f(c.text.toString()) } }

    // ------------------------------------------------------------- llaves y firmas
    fun llaves() {
        val l = llavero.lista()
        val b = AlertDialog.Builder(a).setTitle("Llaves de cifrado").setPositiveButton("Crear la mía") { _, _ -> crearLlave() }.setNeutralButton("Importar copiada") { _, _ -> importar(portapapeles(), "contacto") }.setNegativeButton("Cerrar", null)
        if (l.isEmpty()) b.setMessage("Con llaves puedes mandar archivos secretos sin acordar una contraseña.\n\n1. Crea la tuya y pasa tu llave pública a quien quieras.\n2. Copia la llave pública de esa persona y pulsa «Importar copiada».\n3. Al cifrar, elige «Para: su nombre»: solo esa persona podrá abrirlo.\n\nSirven las del Esteganógrafo de tu PC (.pem y .tiokey).")
        else b.setItems(l.map { (if (it.mia) "🔑 " else "👤 ") + it.nombre + "\n     RSA-${it.bits} · ${it.corta.take(24)}" }.toTypedArray()) { _, i -> menuLlave(l[i]) }
        b.show()
    }
    private fun menuLlave(k: Llave) = a.menu(k.nombre, buildList {
        add("Copiar llave pública" to { copiar(k.texto(false), false) })
        add("Ver huella completa" to { informe("Huella de ${k.nombre}", hexa(k.huella, true) + "\n\nCompárala con esa persona por teléfono para estar seguro de que la llave es suya.") })
        if (k.mia) add("Guardar copia de seguridad (.tiokey)" to { a.carpetaActual()?.let { d -> try { val o = libre(d, nombreLimpio(k.nombre) + ".tiokey"); o.writeText(k.texto(true)); a.recargar(); informe("Copia guardada", "${o.path}\n\n" + if (k.conClave) "Va protegida con la contraseña de la llave. No la compartas." else "⚠ Esta llave no tiene contraseña: quien consiga este archivo podrá leer tus secretos.") } catch (_: java.io.IOException) { a.avisar("No se pudo guardar aquí") } } ?: a.avisar("Ve antes a una carpeta"); Unit })
        add("Borrar" to { a.confirmar("¿Borrar la llave «${k.nombre}»?" + if (k.mia) "\n\nSi no tienes copia, no podrás abrir nunca más lo que esté cifrado para ella. No se puede deshacer." else "") { k.archivo?.delete(); a.avisar("Borrada") } })
    })
    private fun crearLlave() {
        val n = campo("Tu nombre"); val b = lista(listOf("RSA 3072 (recomendada)", "RSA 4096 (más lenta)")); val c1 = campo("Contraseña de la llave", clave = true); val c2 = campo("Repítela", clave = true)
        form("Crear mi llave", "Crear", n, b, c1, c2, ver(c1, c2), nota("La contraseña protege tu llave si alguien coge el archivo. Puedes dejarla vacía.")) {
            val x = n.text.toString().trim(); if (x.isEmpty()) throw Fallo("Escribe un nombre"); val p = c1.text.toString(); if (p != c2.text.toString()) throw Fallo("Las contraseñas no coinciden")
            val t = if (b.selectedItemPosition == 0) 3072 else 4096
            a.trabajar("Creando la llave") { llavero.guardar(Llave.crear(x, t, p)); ui.post { llaves() }; "Llave creada: haz una copia de seguridad" }
        }
    }
    private fun importar(t: String, nombre: String) {
        try { val k = Llave.deTexto(t, nombre); val n = campo("Nombre", k.nombre)
            form("Importar llave", "Guardar", n, nota("RSA-${k.bits}" + if (k.mia) " · con tu llave privada" else "", K_TEXT), nota("Huella: ${k.corta}\nCompruébala con esa persona por otro medio.")) { llavero.guardar(Llave(n.text.toString().trim().ifEmpty { "contacto" }, k.publica, k.sellada)); a.avisar("Llave guardada") }
        } catch (e: Fallo) { a.avisar(e.message!!) }
    }
    private fun conMiLlave(f: (Llave, String) -> Unit) {
        val l = llavero.lista().filter { it.mia }
        fun usa(k: Llave) { if (k.conClave) pedirClave("Contraseña de «${k.nombre}»") { f(k, it) } else f(k, "") }
        when (l.size) { 0 -> { a.avisar("Primero crea tu llave"); llaves() }; 1 -> usa(l[0]); else -> a.menu("¿Con qué llave?", l.map { it.nombre to { usa(it) } }) }
    }
    private fun firma(f: File) = conMiLlave { k, p -> a.trabajar("Firmando") { t -> val o = firmar(f, k, p, t); ui.post { a.desmarcar() }; "Firma creada: ${o.name}" } }
    private fun verifica(f: File, s: File) { if (!f.exists()) { a.avisar("Falta el archivo original: ${f.name}"); return }; a.trabajar("Comprobando") { t -> val (_, x) = verificar(f, s, llavero.lista(), t); ui.post { informe("Firma de ${f.name}", x) }; "" } }

    private fun huella(f: File) { a.trabajar("Calculando huellas") { t ->
        val l = huellas(f, t)
        ui.post { informe(f.name, l.joinToString("\n\n") { (n, h) -> "$n\n$h" }, "Comparar con lo copiado") {
            val c = portapapeles().filter { !it.isWhitespace() && it != ':' }.lowercase(); val q = l.firstOrNull { it.second == c }
            informe("Comparación", if (c.isEmpty()) "No has copiado nada." else if (q != null) "✔ COINCIDE con el ${q.first}." else "✖ NO coincide con ninguna huella.\n\nCopiado: ${c.take(140)}") } }; "" } }

    // ------------------------------------------------------------- esteganografía
    private var adjunto: Carga? = null
    private fun esconde(f: File) {
        adjunto = null
        val m = campo("Mensaje secreto", lineas = 6); val p = Proteccion(true); val cab = nota("Calculando cuánto cabe...", K_AQUA); val mt = lista(Metodo.entries.map { it.texto })
        val el = a.texto("📎 O elegir un archivo", 14f, K_ACCENT, true).apply { setPadding(a.dp(4), a.dp(10), 0, a.dp(10)) }
        el.setOnClickListener { a.elegir("*/*") { u -> Thread {
            val r = try { leerUri(u) } catch (e: Exception) { null }
            ui.post { if (r == null) a.avisar("No se pudo leer (máximo 100 MB)") else { adjunto = r; el.text = "📎 ${r.nombre} (${bytes(r.datos.size.toLong())})"; m.visibility = View.GONE } }
        }.start() } }
        form("Esconder dentro de «${f.name}»", "Esconder", cab, m, el, mt, *p.vistas, nota("Se crea una copia que se ve o suena igual. Mándala como documento: WhatsApp y las redes recomprimen las fotos y borran lo escondido.")) {
            val c = adjunto ?: Carga(null, m.text.toString().toByteArray()); if (c.datos.isEmpty()) throw Fallo("Escribe un mensaje o elige un archivo")
            val x = p.prot(); val q = Metodo.entries[mt.selectedItemPosition]
            a.trabajar("Escondiendo") { t -> val o = esconder(f, c, x, q, t, ::pixeles); ui.post { a.desmarcar() }; "Creado: ${o.name}" }
        }
        Thread { val x = try { hueco(f, ::pixeles)?.texto } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null } ?: "Se adjunta al final: el archivo se abre igual."; ui.post { cab.text = x } }.start()
    }
    private fun leerUri(u: Uri): Carga? {
        val n = a.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "archivo"
        return a.contentResolver.openInputStream(u)?.use { s -> val o = java.io.ByteArrayOutputStream(); val b = ByteArray(1 shl 16); while (true) { val k = s.read(b); if (k < 0) break; o.write(b, 0, k); if (o.size() > 100 shl 20) return null }; Carga(n, o.toByteArray()) }
    }
    private fun busca(f: File) = pedirClaveOpcional("Buscar algo escondido", "Contraseña (si tiene)", "Sin la contraseña correcta ni siquiera se nota que hay algo.") { pw ->
        a.trabajar("Buscando") { _ ->
            val r = encontrar(f, pw, llavero.lista(), ::pixeles) ?: throw Fallo("no encontré nada" + if (pw.isEmpty()) " (¿lleva contraseña?)" else " con esa contraseña")
            val (c, d) = r
            if (c.nombre == null) { val x = String(c.datos); ui.post { informe("Mensaje escondido", "$x\n\n—\n$d", "Copiar") { copiar(x, true) } }; "" }
            else { val o = libre(f.parentFile!!, c.nombre); seguro(o) { it.writeBytes(c.datos) }; ui.post { informe("Archivo escondido", "Guardado como «${o.name}» (${bytes(o.length())}).\n\n$d") }; "" }
        }
    }
    private fun analiza(f: File) = pedirClaveOpcional("Analizar «${f.name}»", "Contraseña (opcional)") { pw -> a.trabajar("Analizando") { t -> val x = analizar(f, pw, llavero.lista(), t, ::pixeles); ui.post { informe("Análisis", x) }; "" } }
}
