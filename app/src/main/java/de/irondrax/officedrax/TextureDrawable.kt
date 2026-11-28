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
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Hintergrund der Startseite: Grundfarbe + dezente Struktur. Das Muster ist eine kleine Kachel,
 * die wiederholt wird (wenig Speicher, schnell). [darkInk] = dunkles Muster auf heller Fläche.
 */
class TextureDrawable(
    private val base: Int,
    texture: Design.Texture,
    density: Float,
    darkInk: Boolean,
) : Drawable() {

    private val paint: Paint? = tile(texture, density, darkInk)?.let {
        Paint().apply { shader = BitmapShader(it, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT) }
    }

    override fun draw(canvas: Canvas) {
        canvas.drawColor(base)
        paint?.let { canvas.drawRect(bounds, it) }
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.OPAQUE

    companion object {
        /** Musterkachel (durchsichtig, nur Linien/Punkte) oder null für „Keine“. */
        fun tile(texture: Design.Texture, d: Float, darkInk: Boolean): Bitmap? {
            // helle Tinte auf dunklem Grund wirkt schwächer – etwas kräftiger
            fun ink(alpha: Float): Int {
                val a = ((if (darkInk) alpha else alpha * 1.3f).coerceIn(0f, 1f) * 255).roundToInt()
                return if (darkInk) Color.argb(a, 20, 32, 56) else Color.argb(a, 255, 255, 255)
            }
            fun px(v: Float) = max(2, (v * d).roundToInt())
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

            return when (texture) {
                Design.Texture.NONE -> null

                // Papier: feines, unregelmäßiges Korn
                Design.Texture.PAPER -> {
                    val s = px(96f)
                    val pixels = IntArray(s * s)
                    var seed = 0x2545F491
                    val strong = ink(0.11f)
                    val weak = ink(0.055f)
                    for (i in pixels.indices) {
                        seed = seed xor (seed shl 13)
                        seed = seed xor (seed ushr 17)
                        seed = seed xor (seed shl 5)
                        val r = ((seed ushr 8) and 0xFFFF) / 65535f
                        pixels[i] = when {
                            r < 0.09f -> strong
                            r < 0.22f -> weak
                            else -> Color.TRANSPARENT
                        }
                    }
                    Bitmap.createBitmap(pixels, s, s, Bitmap.Config.ARGB_8888)
                }

                // Leinen: feines Gewebe aus waagerechten und senkrechten Fäden
                Design.Texture.LINEN -> {
                    val step = max(2f, 3f * d)
                    val s = (step * 12).roundToInt()
                    val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
                    val c = Canvas(bmp)
                    p.strokeWidth = 0.6f * d
                    for (i in 0 until 12) {
                        val v = step * i + step / 2
                        p.color = ink(if (i % 3 == 0) 0.08f else 0.04f)
                        c.drawLine(0f, v, s.toFloat(), v, p)
                        p.color = ink(if (i % 4 == 1) 0.07f else 0.035f)
                        c.drawLine(v, 0f, v, s.toFloat(), p)
                    }
                    bmp
                }

                // Punktraster
                Design.Texture.DOTGRID -> {
                    val s = px(18f)
                    val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
                    p.style = Paint.Style.FILL
                    p.color = ink(0.17f)
                    Canvas(bmp).drawCircle(s / 2f, s / 2f, 1.1f * d, p)
                    bmp
                }

                // Diagonale Linien
                Design.Texture.DIAGONAL -> {
                    val s = px(14f)
                    val f = s.toFloat()
                    val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
                    val c = Canvas(bmp)
                    p.color = ink(0.075f)
                    p.strokeWidth = 0.9f * d
                    // eine Diagonale über die Kachel; die Ecken ergänzen sie nahtlos
                    c.drawLine(-1f, f + 1f, f + 1f, -1f, p)
                    c.drawLine(-1f, 1f, 1f, -1f, p)
                    c.drawLine(f - 1f, f + 1f, f + 1f, f - 1f, p)
                    bmp
                }

                // Sanfte Wellen
                Design.Texture.SOFTWAVES -> {
                    val w = px(120f)
                    val h = px(26f)
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    val c = Canvas(bmp)
                    p.color = ink(0.09f)
                    p.strokeWidth = 1.1f * d
                    val amp = 4.5f * d
                    for (offset in intArrayOf(-h, 0, h)) {
                        val path = Path()
                        var x = 0
                        while (x <= w) {
                            val y = h / 2f + offset + amp * sin(2 * PI * x / w).toFloat()
                            if (x == 0) path.moveTo(0f, y) else path.lineTo(x.toFloat(), y)
                            x += 2
                        }
                        c.drawPath(path, p)
                    }
                    bmp
                }

                // Millimeterpapier: feines Raster, jede fünfte Linie kräftiger
                Design.Texture.MILLIMETER -> {
                    val s = px(30f)
                    val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
                    val c = Canvas(bmp)
                    p.strokeWidth = 0.6f * d
                    p.color = ink(0.05f)
                    for (k in 1 until 5) {
                        val v = k * s / 5f
                        c.drawLine(v, 0f, v, s.toFloat(), p)
                        c.drawLine(0f, v, s.toFloat(), v, p)
                    }
                    p.strokeWidth = 1f * d
                    p.color = ink(0.10f)
                    c.drawLine(0.5f * d, 0f, 0.5f * d, s.toFloat(), p)
                    c.drawLine(0f, 0.5f * d, s.toFloat(), 0.5f * d, p)
                    bmp
                }
            }
        }
    }
}
