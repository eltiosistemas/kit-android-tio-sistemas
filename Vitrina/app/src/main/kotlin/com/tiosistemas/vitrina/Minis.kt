// Miniaturas para la web: fotos, vídeos, carátulas y la primera página de los PDF
package com.tiosistemas.vitrina

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.media.ThumbnailUtils
import android.os.ParcelFileDescriptor
import android.util.Size
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.Semaphore

class Minis(private val dir: File) {
    private val turno = Semaphore(3)
    private var hechas = 0

    fun de(f: File, grande: Boolean): ByteArray? {
        if (!f.isFile) return null
        val t = Tipo.de(f.name)
        if (t != Tipo.IMAGEN && t != Tipo.VIDEO && t != Tipo.AUDIO && t != Tipo.PDF) return null
        val k = MessageDigest.getInstance("SHA-256").digest("${f.path}|${f.length()}|${f.lastModified()}|$grande".toByteArray()).joinToString("") { "%02x".format(it) }.take(40)
        val g = File(dir, k)
        if (g.isFile) return g.readBytes().ifEmpty { null }
        turno.acquire()
        try {
            val b = try { pinta(f, t, if (grande) 2000 else 420) } catch (_: IOException) { null } catch (_: RuntimeException) { null } catch (_: OutOfMemoryError) { null }
            val d = b?.let { ByteArrayOutputStream().also { o -> it.compress(Bitmap.CompressFormat.JPEG, 82, o); it.recycle() }.toByteArray() } ?: ByteArray(0)
            try {
                dir.mkdirs(); val tmp = File(dir, "$k.${Thread.currentThread().id}"); tmp.writeBytes(d); tmp.renameTo(g); limpia()
            } catch (_: IOException) {} // sin sitio: se sirve igual, sin guardarla
            return d.ifEmpty { null }
        } finally { turno.release() }
    }
    private fun ByteArray.ifEmpty(x: () -> ByteArray?) = if (isEmpty()) x() else this

    private fun pinta(f: File, t: Tipo, lado: Int): Bitmap? = when (t) {
        Tipo.IMAGEN -> ImageDecoder.decodeBitmap(ImageDecoder.createSource(f)) { d, i, _ ->
            val e = minOf(1.0, lado.toDouble() / minOf(i.size.width, i.size.height), 4.0 * lado / maxOf(i.size.width, i.size.height))
            d.setTargetSize((i.size.width * e).toInt().coerceAtLeast(1), (i.size.height * e).toInt().coerceAtLeast(1))
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }.let { b -> if (!b.hasAlpha()) b else enBlanco(b) }
        Tipo.VIDEO -> ThumbnailUtils.createVideoThumbnail(f, Size(lado, lado), null)
        Tipo.AUDIO -> ThumbnailUtils.createAudioThumbnail(f, Size(lado, lado), null)
        else -> ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { p -> PdfRenderer(p).use { r -> r.openPage(0).use { h ->
            Bitmap.createBitmap(lado, (lado.toLong() * h.height / h.width).toInt().coerceIn(1, lado * 3), Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.WHITE); h.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
        } } }
    }
    /** El JPEG no tiene transparencia: sin esto los iconos salen sobre negro. */
    private fun enBlanco(b: Bitmap) = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888).also { android.graphics.Canvas(it).apply { drawColor(0xFFE6EEEC.toInt()); drawBitmap(b, 0f, 0f, null) }; b.recycle() }

    @Synchronized private fun limpia() {
        if (hechas++ % 200 != 0) return
        val fs = dir.listFiles()?.sortedBy { it.lastModified() } ?: return
        var s = fs.sumOf { it.length() }
        for (f in fs) { if (s < 150_000_000) break; s -= f.length(); f.delete() }
    }
}
