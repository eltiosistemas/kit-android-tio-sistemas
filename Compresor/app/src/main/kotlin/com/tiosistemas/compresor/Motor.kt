// Comprime de verdad: vídeos con el codificador del móvil y fotos en JPEG. El sonido se copia sin tocarlo.
package com.tiosistemas.compresor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import java.io.FileDescriptor
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer

class Parado : IOException("Parado")
private fun MediaFormat.num(k: String, si: Int = 0) = if (containsKey(k)) try { getInteger(k) } catch (_: ClassCastException) { getFloat(k).toInt() } else si
private fun MediaExtractor.pista(que: String) = (0 until trackCount).firstOrNull { getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith(que) }
private inline fun <T> extractor(c: Context, u: Uri, haz: (MediaExtractor) -> T): T { val x = MediaExtractor(); try { c.contentResolver.openFileDescriptor(u, "r")?.use { x.setDataSource(it.fileDescriptor); return haz(x) } ?: throw IOException("No se pudo abrir") } finally { x.release() } }

fun mideVideo(c: Context, u: Uri, tam: Long): Video = extractor(c, u) { x -> val i = x.pista("video/") ?: throw IOException("No lleva imagen"); val f = x.getTrackFormat(i); val a = x.pista("audio/")?.let { x.getTrackFormat(it) }; val us = if (f.containsKey(MediaFormat.KEY_DURATION)) f.getLong(MediaFormat.KEY_DURATION) else 0
    var fps = f.num(MediaFormat.KEY_FRAME_RATE).toDouble(); if (fps < 1 || fps > 260) fps = 30.0; val tr = f.num(MediaFormat.KEY_COLOR_TRANSFER)
    Video(f.num(MediaFormat.KEY_WIDTH), f.num(MediaFormat.KEY_HEIGHT), f.num(MediaFormat.KEY_ROTATION), fps, us, tam, a?.let { it.num(MediaFormat.KEY_BIT_RATE, 128_000).toLong() } ?: 0, tr == MediaFormat.COLOR_TRANSFER_ST2084 || tr == MediaFormat.COLOR_TRANSFER_HLG, f.getString(MediaFormat.KEY_MIME).orEmpty().removePrefix("video/").uppercase()) }

private fun codificador(p: Plan): MediaCodec { var fallo: Exception? = null
    for (mime in if (p.hevc) listOf(MediaFormat.MIMETYPE_VIDEO_HEVC, MediaFormat.MIMETYPE_VIDEO_AVC) else listOf(MediaFormat.MIMETYPE_VIDEO_AVC)) for (alto in listOf(true, false)) {
        // Si toca caer a H.264, necesita más bits para verse igual que en HEVC
        val bits = if (p.hevc && mime == MediaFormat.MIMETYPE_VIDEO_AVC) p.bits * 4 / 3 else p.bits
        val f = MediaFormat.createVideoFormat(mime, p.ancho, p.alto).apply { setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface); setInteger(MediaFormat.KEY_BIT_RATE, bits); setInteger(MediaFormat.KEY_FRAME_RATE, Math.round(p.fps).toInt()); setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2); setInteger(MediaFormat.KEY_PRIORITY, 1)
            setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709); setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED); setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO); if (alto && mime == MediaFormat.MIMETYPE_VIDEO_AVC) { setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileHigh); setInteger(MediaFormat.KEY_LEVEL, if (p.ancho.toLong() * p.alto * p.fps > 63_000_000) MediaCodecInfo.CodecProfileLevel.AVCLevel51 else MediaCodecInfo.CodecProfileLevel.AVCLevel4) } }
        val n = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull { i -> i.isEncoder && i.supportedTypes.any { it.equals(mime, true) } && try { i.getCapabilitiesForType(mime).videoCapabilities.isSizeSupported(p.ancho, p.alto) } catch (_: IllegalArgumentException) { false } }?.name ?: continue
        val m = MediaCodec.createByCodecName(n); try { m.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); return m } catch (e: Exception) { m.release(); fallo = e } }
    throw IOException("Este móvil no puede crear un vídeo de ${p.ancho} × ${p.alto}", fallo) }

/** Lee, reduce y vuelve a codificar. Todo en el mismo hilo; [van] dice por dónde va, de 0 a 1. */
fun comprime(c: Context, de: Uri, a: FileDescriptor, v: Video, p: Plan, sonido: Boolean, sigue: () -> Boolean, van: (Float) -> Unit) = extractor(c, de) { xv -> extractor(c, de) { xa ->
    val iv = xv.pista("video/") ?: throw IOException("No lleva imagen"); xv.selectTrack(iv); val fv = xv.getTrackFormat(iv); val ia = if (sonido) xa.pista("audio/") else null; val fa = ia?.let { xa.selectTrack(it); xa.getTrackFormat(it) }
    val mimeA = fa?.getString(MediaFormat.KEY_MIME); if (mimeA != null && mimeA !in setOf(MediaFormat.MIMETYPE_AUDIO_AAC, MediaFormat.MIMETYPE_AUDIO_AMR_NB, MediaFormat.MIMETYPE_AUDIO_AMR_WB)) throw IOException("Su sonido (${mimeA.removePrefix("audio/")}) no cabe en un MP4. Prueba con «Sin sonido»")
    val giro = fv.num(MediaFormat.KEY_ROTATION); fv.setInteger(MediaFormat.KEY_ROTATION, 0); if (v.hdr) { if (Build.VERSION.SDK_INT < 31) throw IOException("Es un vídeo HDR y tu Android no sabe pasarlo a normal"); fv.setInteger(MediaFormat.KEY_COLOR_TRANSFER_REQUEST, MediaFormat.COLOR_TRANSFER_SDR_VIDEO) }
    val enc = codificador(p); var lienzo: Lienzo? = null; var dec: MediaCodec? = null; var mux: MediaMuxer? = null; var empezado = false; var supEnc: android.view.Surface? = null
    try { supEnc = enc.createInputSurface(); enc.start(); val l = Lienzo(supEnc, p.ancho, p.alto); lienzo = l
        val d = try { MediaCodec.createDecoderByType(fv.getString(MediaFormat.KEY_MIME)!!) } catch (e: Exception) { throw IOException("Este móvil no sabe leer ese vídeo (${v.codec})", e) }; dec = d; d.configure(fv, l.entrada, null, 0); if (v.hdr && Build.VERSION.SDK_INT >= 31 && d.inputFormat.num(MediaFormat.KEY_COLOR_TRANSFER_REQUEST) != MediaFormat.COLOR_TRANSFER_SDR_VIDEO) throw IOException("Es un vídeo HDR y este móvil no sabe pasarlo a normal"); d.start()
        val m = MediaMuxer(a, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4); mux = m; m.setOrientationHint(giro); var tv = -1; var ta = -1; val info = MediaCodec.BufferInfo(); val ritmo = Ritmo(p.fps, v.fps); var leido = false; var fin = false; var visto = 0L; var ultimo = System.nanoTime(); var n = 0
        val caja = ByteBuffer.allocate(maxOf(1 shl 18, fa?.num(MediaFormat.KEY_MAX_INPUT_SIZE) ?: 0)); val ai = MediaCodec.BufferInfo(); var quedaAudio = fa != null
        fun audio(hasta: Long) { while (quedaAudio && xa.sampleTime in 0..hasta) { caja.clear(); val k = xa.readSampleData(caja, 0); if (k < 0) break; ai.set(0, k, xa.sampleTime, if (xa.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0); m.writeSampleData(ta, caja, ai); if (!xa.advance()) quedaAudio = false } }
        while (!fin) { if (!sigue()) throw Parado(); if (System.nanoTime() - ultimo > 20_000_000_000) throw IOException("El vídeo se quedó atascado")
            if (!leido) { val i = d.dequeueInputBuffer(0); if (i >= 0) { val k = xv.readSampleData(d.getInputBuffer(i)!!, 0); if (k < 0) { d.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); leido = true } else { d.queueInputBuffer(i, 0, k, xv.sampleTime, 0); xv.advance() }; ultimo = System.nanoTime() } }
            while (true) { val o = enc.dequeueOutputBuffer(info, 0); if (o == MediaCodec.INFO_TRY_AGAIN_LATER) break
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { tv = m.addTrack(enc.outputFormat); if (fa != null) ta = m.addTrack(fa); m.start(); empezado = true } else if (o >= 0) { ultimo = System.nanoTime(); if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) { m.writeSampleData(tv, enc.getOutputBuffer(o)!!, info); n++; visto = info.presentationTimeUs; audio(visto); if (v.us > 0) van((visto.toFloat() / v.us).coerceIn(0f, 1f)) }; enc.releaseOutputBuffer(o, false); if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) { fin = true; break } } }
            if (!fin) { val o = d.dequeueOutputBuffer(info, 4000); if (o >= 0) { ultimo = System.nanoTime(); val us = info.presentationTimeUs; val ok = info.size > 0 && ritmo.entra(us); val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0; d.releaseOutputBuffer(o, ok); if (ok) { l.coge(); l.pinta(us) }; if (eos) enc.signalEndOfInputStream() } } }
        if (n == 0) throw IOException("No salió ninguna imagen"); audio(Long.MAX_VALUE); m.stop(); empezado = false
    } catch (e: IllegalStateException) { throw IOException("El codificador del móvil falló con este vídeo", e) } finally { try { dec?.release() } catch (_: Exception) {}; lienzo?.cierra(); try { enc.release() } catch (_: Exception) {}; supEnc?.release(); try { mux?.release() } catch (_: Exception) {} } } }

/** Mira la copia antes de darla por buena: que dure lo mismo, que tenga sonido y que se vea el principio y el final. */
fun compruebaVideo(c: Context, u: Uri, v: Video, sonido: Boolean) { val r = MediaMetadataRetriever(); try { r.setDataSource(c, u); val ms = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0; if (Math.abs(ms - v.us / 1000) > maxOf(700L, v.us / 50_000)) throw IOException("La copia salía cortada")
        if (sonido && v.bitsAudio > 0 && r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == null) throw IOException("La copia salía sin sonido"); for (t in listOf(0L, maxOf(0, ms * 1000 - 500_000))) if (r.getFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) == null) throw IOException("La copia no se veía bien") } catch (_: RuntimeException) { throw IOException("La copia no se abría bien") } finally { r.release() } }

// ---------------------------------------------------------------------- fotos
fun leeFoto(c: Context, u: Uri, lado: Int): Bitmap = if (Build.VERSION.SDK_INT >= 28) ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver, u)) { d, i, _ -> d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; val m = maxOf(i.size.width, i.size.height); if (lado in 1 until m) d.setTargetSize(maxOf(1, i.size.width * lado / m), maxOf(1, i.size.height * lado / m)) }
    else { val g = c.contentResolver.openInputStream(u)!!.use { when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) { 3 -> 180f; 6 -> 90f; 8 -> 270f; else -> 0f } }; val b = c.contentResolver.openInputStream(u)!!.use { BitmapFactory.decodeStream(it) } ?: throw IOException("No se pudo leer la foto"); val e = if (lado > 0) minOf(1f, lado.toFloat() / maxOf(b.width, b.height)) else 1f; if (g == 0f && e == 1f) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postScale(e, e); postRotate(g) }, true) }
/** Las que tienen partes transparentes van en WebP; el JPEG las pondría en negro. */
@Suppress("DEPRECATION") fun formatoFoto(b: Bitmap) = if (b.hasAlpha()) (if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP) to "webp" else Bitmap.CompressFormat.JPEG to "jpg"
class Cuenta : OutputStream() { var n = 0L; override fun write(b: Int) { n++ }; override fun write(b: ByteArray, o: Int, l: Int) { n += l } }
