package de.irondrax.officedrax

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.util.Base64
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Unterschriften als PNG-Dateien im privaten App-Speicher (verlassen das Gerät nie).
 */
class SignatureStore(context: Context) {

    private val dir = File(context.filesDir, "signatures").apply { mkdirs() }

    fun list(): List<File> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".png") }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()

    fun save(bitmap: Bitmap): File {
        val file = File(dir, "unterschrift-${System.currentTimeMillis()}.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return file
    }

    fun delete(file: File) {
        if (file.parentFile == dir) file.delete()
    }

    fun dataUrl(file: File): String =
        "data:image/png;base64," + Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)

    companion object {
        private const val MAX_SIDE = 1600
        private const val MAX_WIDTH = 1200

        /** Bild aus einer Datei (PNG, JPG, WebP, HEIC …) lesen, verkleinert auf höchstens 1600 px. */
        fun decode(context: Context, uri: Uri): Bitmap? = runCatching {
            if (Build.VERSION.SDK_INT >= 28) {
                val source = ImageDecoder.createSource(context.contentResolver, uri)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val w = info.size.width
                    val h = info.size.height
                    val scale = min(1f, MAX_SIDE.toFloat() / max(w, h))
                    if (scale < 1f) decoder.setTargetSize((w * scale).roundToInt(), (h * scale).roundToInt())
                }
            } else {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                var sample = 1
                while (max(bounds.outWidth, bounds.outHeight) / sample > MAX_SIDE * 2) sample *= 2
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            }
        }.getOrNull()

        /**
         * Für das Einfügen vorbereiten: Ist das Bild ohne Transparenz (z. B. Foto/Scan einer
         * Unterschrift auf Papier), wird der helle Hintergrund durchsichtig. Danach wird auf die
         * Unterschrift zugeschnitten und auf höchstens 1200 px Breite verkleinert.
         */
        fun prepare(source: Bitmap, removeBackground: Boolean? = null): Bitmap? {
            val w = source.width
            val h = source.height
            if (w <= 0 || h <= 0) return null
            val px = IntArray(w * h)
            source.copy(Bitmap.Config.ARGB_8888, false).getPixels(px, 0, w, 0, 0, w, h)
            val opaque = px.all { (it ushr 24) == 0xFF }
            if (removeBackground ?: opaque) {
                // Hintergrundhelligkeit schätzen (Papier ist selten reinweiß).
                val lum = IntArray(px.size) { luminance(px[it]) }
                val paper = percentile(lum, 0.6f)
                val ink = percentile(lum, 0.02f)
                val hi = max(ink + 40, paper - 25)
                val lo = max(0, min(hi - 30, ink + (paper - ink) / 3))
                for (i in px.indices) {
                    val l = lum[i]
                    val a = when {
                        l >= hi -> 0
                        l <= lo -> 255
                        else -> 255 * (hi - l) / (hi - lo)
                    }
                    // Farbe abdunkeln, damit halbtransparente Ränder nicht grau wirken.
                    px[i] = if (a == 0) 0 else (a shl 24) or (px[i] and 0x00FFFFFF)
                }
            }
            // Auf den sichtbaren Inhalt zuschneiden
            var left = w
            var top = h
            var right = -1
            var bottom = -1
            for (y in 0 until h) {
                val row = y * w
                for (x in 0 until w) {
                    if ((px[row + x] ushr 24) > 24) {
                        if (x < left) left = x
                        if (x > right) right = x
                        if (y < top) top = y
                        if (y > bottom) bottom = y
                    }
                }
            }
            if (right < left || bottom < top) return null
            val pad = max(4, (max(right - left, bottom - top) * 0.03f).roundToInt())
            left = max(0, left - pad)
            top = max(0, top - pad)
            right = min(w - 1, right + pad)
            bottom = min(h - 1, bottom + pad)
            val cw = right - left + 1
            val ch = bottom - top + 1
            val cropped = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
            cropped.setPixels(px, top * w + left, w, 0, 0, cw, ch)
            if (cw <= MAX_WIDTH) return cropped
            val scale = MAX_WIDTH.toFloat() / cw
            val out = Bitmap.createBitmap(MAX_WIDTH, max(1, (ch * scale).roundToInt()), Bitmap.Config.ARGB_8888)
            Canvas(out).drawBitmap(
                cropped,
                null,
                android.graphics.Rect(0, 0, out.width, out.height),
                Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG),
            )
            return out
        }

        private fun luminance(c: Int): Int =
            (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000

        private fun percentile(values: IntArray, q: Float): Int {
            val hist = IntArray(256)
            for (v in values) hist[v.coerceIn(0, 255)]++
            val target = (values.size * q).toInt()
            var acc = 0
            for (i in 0..255) {
                acc += hist[i]
                if (acc > target) return i
            }
            return 255
        }
    }
}
