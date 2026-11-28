package de.irondrax.officedrax

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Shader
import android.graphics.drawable.Drawable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Hintergrund aus Grundfarbe + Struktur (Körnung, Linien …). Die Muster entsprechen denen in der
 * Kopfzeile des Editors (inject.js, textureTile) – helle Linien/Punkte mit geringer Deckkraft.
 *
 * [strength] skaliert die Deckkraft (1 = Leiste, kleiner = dezent, z. B. für Flächen).
 */
class TextureDrawable(
    color: Int,
    private val texture: Design.Texture,
    private val density: Float,
    private val strength: Float = 1f,
    /** Muster dunkel statt hell (für helle Flächen). */
    private val dark: Boolean = false,
) : Drawable() {

    private val base = Paint().apply { this.color = color }
    private val pattern: Paint? = tile()?.let { bmp ->
        Paint(Paint.FILTER_BITMAP_FLAG).apply { shader = BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT) }
    }

    var color: Int
        get() = base.color
        set(value) {
            base.color = value
            invalidateSelf()
        }

    override fun draw(canvas: Canvas) {
        canvas.drawRect(bounds, base)
        pattern?.let { canvas.drawRect(bounds, it) }
    }

    override fun setAlpha(alpha: Int) {
        base.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        base.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.OPAQUE

    private fun alpha(a: Float): Int = (a * 255 * strength).roundToInt().coerceIn(0, 255)
    private fun ink(a: Float): Int = if (dark) Color.argb(alpha(a), 0, 0, 0) else Color.argb(alpha(a), 255, 255, 255)

    /** Musterkachel in Bildschirmpixeln (Kachelgröße in dp wie im Editor in CSS-Pixeln). */
    private fun tile(): Bitmap? {
        val d = density
        fun px(v: Float) = (v * d).roundToInt().coerceAtLeast(1)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = d
        }
        return when (texture) {
            Design.Texture.NONE -> null
            Design.Texture.GRAIN -> {
                // Körnung: zufällige helle und dunkle Pixel (fest, damit sie nicht flimmert)
                val s = 96
                val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
                val px = IntArray(s * s)
                var seed = 7L
                for (i in px.indices) {
                    seed = seed * 16807 % 2147483647
                    val r = seed / 2147483647f
                    val a = (abs(r - 0.5f) * 2 * 34 * strength).roundToInt().coerceIn(0, 255)
                    px[i] = if (r > 0.5f) Color.argb(a, 255, 255, 255) else Color.argb(a, 0, 0, 0)
                }
                bmp.setPixels(px, 0, s, 0, 0, s, s)
                // Körner etwas vergrößern, damit sie auf dichten Displays sichtbar bleiben
                Bitmap.createScaledBitmap(bmp, px(48f), px(48f), false)
            }
            Design.Texture.LINES -> make(px(12f), px(12f)) { c, w, h ->
                paint.color = ink(0.13f)
                c.drawLine(-1f, h + 1f, w + 1f, -1f, paint)
                c.drawLine(-1f, 1f, 1f, -1f, paint)
                c.drawLine(w - 1f, h + 1f, w + 1f, h - 1f, paint)
            }
            Design.Texture.PINSTRIPE -> make(px(6f), px(6f)) { c, _, h ->
                paint.style = Paint.Style.FILL
                paint.color = ink(0.09f)
                c.drawRect(0f, 0f, d, h.toFloat(), paint)
            }
            Design.Texture.DOTS -> make(px(10f), px(10f)) { c, w, h ->
                paint.style = Paint.Style.FILL
                paint.color = ink(0.16f)
                c.drawCircle(w / 2f, h / 2f, 1.2f * d, paint)
            }
            Design.Texture.GRID -> make(px(16f), px(16f)) { c, w, h ->
                paint.style = Paint.Style.FILL
                paint.color = ink(0.09f)
                c.drawRect(0f, 0f, w.toFloat(), d, paint)
                c.drawRect(0f, 0f, d, h.toFloat(), paint)
            }
            Design.Texture.WAVES -> make(px(24f), px(12f)) { c, w, h ->
                paint.color = ink(0.13f)
                val path = Path()
                for (x in 0..w) {
                    val y = h / 2f + h / 4f * sin(x.toFloat() / w * 2 * PI).toFloat()
                    if (x == 0) path.moveTo(0f, y) else path.lineTo(x.toFloat(), y)
                }
                c.drawPath(path, paint)
            }
            Design.Texture.CHECKS -> make(px(12f), px(12f)) { c, w, h ->
                paint.style = Paint.Style.FILL
                paint.color = ink(0.07f)
                c.drawRect(0f, 0f, w / 2f, h / 2f, paint)
                c.drawRect(w / 2f, h / 2f, w.toFloat(), h.toFloat(), paint)
            }
        }
    }

    private fun make(w: Int, h: Int, draw: (Canvas, Int, Int) -> Unit): Bitmap =
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { draw(Canvas(it), w, h) }
}
