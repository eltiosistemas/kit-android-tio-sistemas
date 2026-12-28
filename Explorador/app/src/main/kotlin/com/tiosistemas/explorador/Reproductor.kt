// Reproductor de vídeo y audio con el motor de VLC: MKV, AVI, FLV, subtítulos, pistas, velocidad, ecualizador...
package com.tiosistemas.explorador

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IMedia
import org.videolan.libvlc.util.VLCVideoLayout
import kotlin.math.abs

@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class Reproductor(private val a: Activity, private val e: Elem, private val video: Boolean, foto: Bitmap?, titulo: String,
                  private val barras: (Boolean) -> Unit, private val acabo: () -> Unit, private val avisar: (String) -> Unit) : FrameLayout(a) {
    companion object {
        private var vlc: LibVLC? = null
        private fun motor(c: Context) = vlc ?: LibVLC(c.applicationContext, arrayListOf("--audio-time-stretch", "--no-stats")).also { vlc = it }
    }

    private val ui = Handler(Looper.getMainLooper())
    private val mp = MediaPlayer(motor(a))
    private val prefs = a.getSharedPreferences("reproductor", Context.MODE_PRIVATE)
    private val audio = a.getSystemService(AudioManager::class.java)
    private val barra = SeekBar(a); private val hora = a.texto("0:00", 12f, K_TEXT)
    private val mandos = LinearLayout(a); private val aviso = a.texto("", 18f, K_TEXT, true)
    private lateinit var play: ImageView
    private var total = 0L; private var fin = false; private var seguir = 0L; private var velocidad = 1f; private var escala = MediaPlayer.ScaleType.SURFACE_BEST_FIT
    private var ecual = -1; private var arrastra = false; private var cerrado = false; private var vistas = false
    private val brilloAntes = a.window.attributes.screenBrightness
    private val giroAntes = a.requestedOrientation

    private val foco = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(if (video) AudioAttributes.CONTENT_TYPE_MOVIE else AudioAttributes.CONTENT_TYPE_MUSIC).build())
        .setOnAudioFocusChangeListener({ if (it == AudioManager.AUDIOFOCUS_LOSS || it == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) pausar() }, ui).build()
    private val cascos = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) = pausar() }
    private val esconde = Runnable { if (mp.isPlaying && video) verMandos(false) }

    private var visto = false

    init {
        setBackgroundColor(0xFF000000.toInt())
        if (video) {
            val l = VLCVideoLayout(a); addView(l, LayoutParams(LLENO, LLENO)); mp.attachViews(l, null, true, false); vistas = true
        } else addView(LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(a.dp(28), 0, a.dp(28), a.dp(120))
            addView(ImageView(a).apply { if (foto != null) setImageBitmap(foto) else setImageDrawable(IconoTipo(e)) }, LinearLayout.LayoutParams(a.dp(230), a.dp(230)))
            addView(a.texto(titulo, 17f).apply { gravity = Gravity.CENTER; maxLines = 4; setPadding(0, a.dp(20), 0, 0) })
        }, LayoutParams(LLENO, LLENO))
        addView(View(a).apply { val g = gestos(); setOnTouchListener { _, m -> g(m); true } }, LayoutParams(LLENO, LLENO))
        aviso.apply { gravity = Gravity.CENTER; background = a.caja(0xC0101216.toInt(), 0, 14); setPadding(a.dp(18), a.dp(10), a.dp(18), a.dp(10)); visibility = GONE }
        addView(aviso, LayoutParams(JUSTO, JUSTO, Gravity.CENTER_HORIZONTAL or Gravity.TOP).apply { topMargin = a.dp(40) })

        mandos.apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xB0101216.toInt()); setPadding(a.dp(8), a.dp(4), a.dp(8), a.dp(4)) }
        mandos.addView(LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; addView(barra, LinearLayout.LayoutParams(0, a.dp(40), 1f)); addView(hora) })
        val f = LinearLayout(a).apply { gravity = Gravity.CENTER }
        fun b(v: View) = f.addView(v, LinearLayout.LayoutParams(0, a.dp(46), 1f))
        fun t(s: String, d: String, x: () -> Unit) = b(a.texto(s, if (s.length > 1) 14f else 24f, K_TEXT, true).apply { gravity = Gravity.CENTER; contentDescription = d; setOnClickListener { x(); toca() } })
        t("−10", "Atrás 10 segundos") { saltar(-10_000) }
        play = a.icono(R.drawable.i_play, "Reproducir o pausar", K_AQUA) { if (mp.isPlaying) pausar() else reproducir(); toca() }; b(play)
        t("+10", "Adelante 10 segundos") { saltar(10_000) }
        t("1x", "Velocidad") { menuVelocidad(f.getChildAt(3) as TextView) }
        if (video) t("⤢", "Tamaño de la imagen") { siguienteEscala() }
        if (video) t("⟳", "Girar la pantalla") { a.requestedOrientation = if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE }
        t("⋮", "Pistas, subtítulos y ecualizador") { menu() }
        mandos.addView(f)
        addView(mandos, LayoutParams(LLENO, JUSTO, Gravity.BOTTOM))

        barra.max = 1000
        barra.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, mio: Boolean) { if (mio) hora.text = tiempo(total * p / 1000) }
            override fun onStartTrackingTouch(s: SeekBar) { arrastra = true; ui.removeCallbacks(esconde) }
            override fun onStopTrackingTouch(s: SeekBar) { arrastra = false; ir(total * s.progress / 1000); toca() }
        })
        // Los avisos de VLC llegan en este mismo hilo
        mp.setEventListener { x -> if (!cerrado) when (x.type) {
            MediaPlayer.Event.Playing -> {
                a.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); pinta()
                if (seguir > 0) { mp.time = seguir; avisa("Sigue en ${duracion(seguir)}"); seguir = 0 }
            }
            MediaPlayer.Event.Paused, MediaPlayer.Event.Stopped -> { a.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); pinta() }
            MediaPlayer.Event.LengthChanged -> total = x.lengthChanged
            MediaPlayer.Event.TimeChanged -> { if (!visto) { visto = true; aviso.visibility = GONE }; if (!arrastra && total > 0) { barra.progress = (x.timeChanged * 1000 / total).toInt(); hora.text = tiempo(x.timeChanged) } }
            MediaPlayer.Event.EndReached -> { fin = true; olvidar(); a.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); verMandos(true); pinta(); ui.post { if (!cerrado) acabo() } }
            MediaPlayer.Event.EncounteredError -> { fin = true; pinta(); avisar("VLC no pudo reproducir este archivo") }
        } }
        val filtro = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        if (Build.VERSION.SDK_INT >= 33) a.registerReceiver(cascos, filtro, Context.RECEIVER_NOT_EXPORTED) else @SuppressLint("UnspecifiedRegisterReceiverFlag") a.registerReceiver(cascos, filtro)
        seguir = if (video) prefs.getLong(e.ruta, 0) else 0
        cargar(); reproducir(); toca()
        // La primera vez VLC prepara sus fuentes y tarda; sin aviso parecería roto
        if (video) ui.postDelayed({ if (!visto && !fin) { aviso.text = "Preparando... la primera vez tarda un poco"; aviso.visibility = VISIBLE } }, 1500)
    }

    private fun cargar() { val m = Media(motor(a), e.ruta); m.setHWDecoderEnabled(true, false); mp.media = m; m.release(); fin = false }
    private fun reproducir() {
        if (audio.requestAudioFocus(foco) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) { avisar("Otra app está usando el sonido"); return }
        if (fin) cargar()
        mp.play(); if (velocidad != 1f) mp.rate = velocidad
    }
    fun pausar() { if (!cerrado && mp.isPlaying) { mp.pause(); guardar() } }

    fun cerrar() {
        if (cerrado) return
        guardar(); cerrado = true
        ui.removeCallbacksAndMessages(null); a.unregisterReceiver(cascos); audio.abandonAudioFocusRequest(foco)
        mp.setEventListener(null); mp.stop(); if (vistas) mp.detachViews(); mp.release()
        a.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        a.window.attributes = a.window.attributes.apply { screenBrightness = brilloAntes }
        a.requestedOrientation = giroAntes; pantalla(false)
    }

    private fun olvidar() { prefs.edit().remove(e.ruta).apply() }
    private fun guardar() { if (!video || fin) return; val t = mp.time; if (t > 15_000 && t < total - 15_000) prefs.edit().apply { if (prefs.all.size > 200) clear() }.putLong(e.ruta, t).apply() else olvidar() }
    private fun tiempo(t: Long) = "${duracion(t)} / ${duracion(total)}"
    private fun ir(t: Long) { if (fin) { cargar(); reproducir() }; mp.time = t.coerceIn(0, maxOf(0, total - 500)) }
    private fun saltar(d: Long) { ir(mp.time + d); avisa((if (d > 0) "+" else "−") + "${abs(d) / 1000} s") }
    private fun pinta() { play.setImageResource(if (mp.isPlaying) R.drawable.i_pausa else R.drawable.i_play) }

    private val quitaAviso = Runnable { aviso.visibility = GONE }
    private fun avisa(t: String) { aviso.text = t; aviso.visibility = VISIBLE; ui.removeCallbacks(quitaAviso); ui.postDelayed(quitaAviso, 900) }
    private fun toca() { ui.removeCallbacks(esconde); ui.postDelayed(esconde, 3500) }
    private fun verMandos(si: Boolean) { mandos.visibility = if (si) VISIBLE else GONE; barras(si); pantalla(!si); if (si) toca() }

    @Suppress("DEPRECATION")
    private fun pantalla(llena: Boolean) {
        if (Build.VERSION.SDK_INT >= 30) a.window.insetsController?.let { if (llena) it.hide(WindowInsets.Type.systemBars()) else it.show(WindowInsets.Type.systemBars()) }
        else a.window.decorView.systemUiVisibility = if (llena) SYSTEM_UI_FLAG_FULLSCREEN or SYSTEM_UI_FLAG_HIDE_NAVIGATION or SYSTEM_UI_FLAG_IMMERSIVE_STICKY else 0
    }

    /** Toque: mandos. Doble toque: ±10 s o pausa. Arrastrar: posición, brillo (izquierda) y volumen (derecha). */
    private fun gestos(): (MotionEvent) -> Unit {
        var modo = 0; var v0 = 0f; var t0 = 0L; var destino = -1L
        val g = GestureDetector(a, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(m: MotionEvent): Boolean { modo = 0; destino = -1; return true }
            override fun onSingleTapConfirmed(m: MotionEvent): Boolean { if (video) verMandos(mandos.visibility != VISIBLE); return true }
            override fun onDoubleTap(m: MotionEvent): Boolean { if (m.x < width / 3f) saltar(-10_000) else if (m.x > width * 2 / 3f) saltar(10_000) else if (mp.isPlaying) pausar() else reproducir(); return true }
            override fun onScroll(p: MotionEvent?, m: MotionEvent, dx: Float, dy: Float): Boolean {
                if (p == null) return true
                val x = m.x - p.x; val y = p.y - m.y
                if (modo == 0) {
                    if (abs(x) < a.dp(12) && abs(y) < a.dp(12)) return true
                    modo = if (abs(x) > abs(y)) 1 else if (!video || p.x > width / 2) 2 else 3
                    t0 = mp.time
                    v0 = if (modo == 2) audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC) else a.window.attributes.screenBrightness.let { if (it < 0) 0.5f else it }
                }
                val k = (v0 + y / (height * 0.7f)).coerceIn(0f, 1f)
                when (modo) {
                    1 -> { destino = (t0 + (x / width * 90_000).toLong()).coerceIn(0, maxOf(0, total)); avisa(tiempo(destino)) }
                    2 -> { val mx = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC); audio.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(k * mx), 0); avisa("Volumen ${(k * 100).toInt()} %") }
                    3 -> { a.window.attributes = a.window.attributes.apply { screenBrightness = maxOf(0.01f, k) }; avisa("Brillo ${(k * 100).toInt()} %") }
                }
                return true
            }
        })
        return { m -> g.onTouchEvent(m); if (m.actionMasked == MotionEvent.ACTION_UP && modo == 1 && destino >= 0) ir(destino) }
    }

    private fun lista(t: String, l: List<String>, cual: Int, f: (Int) -> Unit) { AlertDialog.Builder(a).setTitle(t).setSingleChoiceItems(l.toTypedArray(), cual) { d, i -> d.dismiss(); if (!cerrado) f(i) }.show() }
    private fun menuVelocidad(t: TextView) { val v = listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 3f); lista("Velocidad", v.map { "${it}x" }, v.indexOf(velocidad)) { velocidad = v[it]; mp.rate = velocidad; t.text = "${velocidad}x".replace(".0x", "x") } }
    private fun siguienteEscala() {
        val l = listOf(MediaPlayer.ScaleType.SURFACE_BEST_FIT to "Ajustar", MediaPlayer.ScaleType.SURFACE_FIT_SCREEN to "Llenar (recorta)", MediaPlayer.ScaleType.SURFACE_FILL to "Estirar", MediaPlayer.ScaleType.SURFACE_16_9 to "16:9", MediaPlayer.ScaleType.SURFACE_4_3 to "4:3", MediaPlayer.ScaleType.SURFACE_ORIGINAL to "Original")
        val (s, n) = l[(l.indexOfFirst { it.first == escala } + 1) % l.size]; escala = s; mp.videoScale = s; avisa(n)
    }
    private fun pistas(t: String, l: Array<MediaPlayer.TrackDescription>?, cual: Int, f: (Int) -> Unit) { if (l.isNullOrEmpty()) avisar("No hay") else lista(t, l.map { if (it.id == -1) "Ninguna" else it.name }, l.indexOfFirst { it.id == cual }) { f(l[it].id) } }
    private fun menu() {
        val o = arrayListOf<Pair<String, () -> Unit>>("Pista de audio" to { pistas("Pista de audio", mp.audioTracks, mp.audioTrack) { mp.setAudioTrack(it) } })
        if (video) {
            o.add("Subtítulos" to { pistas("Subtítulos", mp.spuTracks, mp.spuTrack) { mp.setSpuTrack(it) } })
            o.add("Cargar subtítulos de esta carpeta" to {
                val s = e.archivo.parentFile?.listFiles().orEmpty().filter { extDe(it.name) in setOf("srt", "ass", "ssa", "vtt", "sub") }.sortedWith { x, y -> natural(x.name, y.name) }
                if (s.isEmpty()) avisar("No hay archivos .srt, .ass ni .vtt junto al vídeo") else lista("Subtítulos", s.map { it.name }, -1) { mp.addSlave(IMedia.Slave.Type.Subtitle, Uri.fromFile(s[it]), true); avisa("Subtítulos cargados") }
            })
            o.add("Retrasar subtítulos 0,5 s" to { mp.setSpuDelay(mp.spuDelay + 500_000); avisa("Subtítulos ${mp.spuDelay / 1000} ms") })
            o.add("Adelantar subtítulos 0,5 s" to { mp.setSpuDelay(mp.spuDelay - 500_000); avisa("Subtítulos ${mp.spuDelay / 1000} ms") })
        }
        o.add("Ecualizador" to { val n = MediaPlayer.Equalizer.getPresetCount(); lista("Ecualizador", listOf("Apagado") + (0 until n).map { MediaPlayer.Equalizer.getPresetName(it) }, ecual + 1) { ecual = it - 1; mp.setEqualizer(if (ecual < 0) null else MediaPlayer.Equalizer.createFromPreset(ecual)) } })
        AlertDialog.Builder(a).setTitle("VLC ${LibVLC.version()}").setItems(o.map { it.first }.toTypedArray()) { _, i -> if (!cerrado) o[i].second() }.show()
    }
}
