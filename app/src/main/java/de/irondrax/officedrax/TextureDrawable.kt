package de.irondrax.officedrax

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Hintergrund aus Grundfarbe + Struktur. Zu jeder Struktur gehört ein feiner Lichtverlauf
 * (oben links heller, unten rechts dunkler), der der Fläche Tiefe gibt, ohne abzulenken.
 * Die Muster sind hell auf farbigen Leisten bzw. dunkel auf hellen Flächen ([dark]).
 *
 * Das Bild wird je Größe einmal berechnet und zwischengespeichert. Dieselbe Zeichnung liefert
 * [render] auch für die Kopfzeile des Editors.
 */
class TextureDrawable(
    color: Int,
    private val texture: Design.Texture,
    private val density: Float,
    /** Deckkraft-Faktor (1 = Leiste, kleiner = dezenter, z. B. für die Startseite). */
    private val strength: Float = 1f,
    private val dark: Boolean = false,
    /** Lichtverlauf zeichnen (bei sehr kleinen Vorschaukacheln ggf. aus). */
    private val sheen: Boolean = true,
) : Drawable() {

    private val base = Paint().apply { this.color = color }
    private var cache: Bitmap? = null

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        val c = cache?.takeIf { it.width == b.width() && it.height == b.height() }
            ?: render(base.color, texture, b.width(), b.height(), density, strength, dark, sheen).also { cache = it }
        canvas.drawBitmap(c, b.left.toFloat(), b.top.toFloat(), null)
    }

    override fun onBoundsChange(bounds: Rect) {
        if (cache?.let { it.width != bounds.width() || it.height != bounds.height() } == true) cache = null
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.OPAQUE

    companion object {
        /** Fläche [w]×[h] (Pixel) in Farbe + Struktur zeichnen. */
        fun render(
            color: Int, texture: Design.Texture, w: Int, h: Int, density: Float,
            strength: Float = 1f, dark: Boolean = false, sheen: Boolean = true,
        ): Bitmap {
            val bmp = Bitmap.createBitmap(max(1, w), max(1, h), Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            c.drawColor(color)
            if (texture != Design.Texture.NONE) {
                Painter(c, bmp, texture, density, strength, dark).draw()
                if (sheen) drawSheen(c, w, h, strength)
            }
            return bmp
        }

        private fun drawSheen(c: Canvas, w: Int, h: Int, strength: Float) {
            val p = Paint()
            p.shader = LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat() * 3,
                intArrayOf(
                    Color.argb((26 * strength).roundToInt(), 255, 255, 255),
                    Color.TRANSPARENT,
                    Color.argb((30 * strength).roundToInt(), 0, 0, 0),
                ),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP,
            )
            c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        }
    }

    private class Painter(
        val c: Canvas,
        val bmp: Bitmap,
        val texture: Design.Texture,
        val d: Float,
        val strength: Float,
        val dark: Boolean,
    ) {
        val w = bmp.width.toFloat()
        val h = bmp.height.toFloat()
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = max(1f, 0.9f * d)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        fun ink(a: Float): Int {
            val alpha = (a * 255 * strength).roundToInt().coerceIn(0, 255)
            return if (dark) Color.argb(alpha, 0, 0, 0) else Color.argb(alpha, 255, 255, 255)
        }

        fun draw() {
            when (texture) {
                Design.Texture.NONE -> Unit
                Design.Texture.GRAIN -> grain()
                Design.Texture.LINES -> lines()
                Design.Texture.DOTS -> halftone()
                Design.Texture.GRID -> blueprint()
                Design.Texture.WAVES -> waves()
                Design.Texture.HONEYCOMB -> honeycomb()
                Design.Texture.TOPO -> topo()
                Design.Texture.HERRINGBONE -> herringbone()
                Design.Texture.ARCS -> arcs()
                // ältere Muster (nicht mehr auswählbar) – ähnlich darstellen
                Design.Texture.PINSTRIPE -> lines()
                Design.Texture.CHECKS -> blueprint()
            }
        }

        /** Feines Papierkorn: helle und dunkle Körner, leicht unterschiedlich groß. */
        fun grain() {
            var seed = 7L
            fun rnd(): Float {
                seed = seed * 16807 % 2147483647
                return seed / 2147483647f
            }
            val cell = max(1f, 1.1f * d)
            val n = ((w / cell) * (h / cell) * 0.55f).toInt().coerceAtMost(400_000)
            repeat(n) {
                val x = rnd() * w
                val y = rnd() * h
                val r = rnd()
                fill.color = if (r > 0.5f) ink(0.11f * (r - 0.5f) * 2) else {
                    val a = ((0.10f * (0.5f - r) * 2) * 255 * strength).roundToInt().coerceIn(0, 255)
                    if (dark) Color.argb(a, 255, 255, 255) else Color.argb(a, 0, 0, 0)
                }
                c.drawRect(x, y, x + cell, y + cell, fill)
            }
        }

        /** Feine diagonale Haarlinien. */
        fun lines() {
            stroke.color = ink(0.11f)
            val step = 14 * d
            var x = -h
            while (x < w + h) {
                c.drawLine(x, h, x + h, 0f, stroke)
                x += step
            }
        }

        /** Halbton: Punktraster, das von links nach rechts kräftiger wird. */
        fun halftone() {
            val step = 9 * d
            var y = step / 2
            var row = 0
            while (y < h + step) {
                var x = if (row % 2 == 0) step / 2 else step
                while (x < w + step) {
                    val t = (x / w).coerceIn(0f, 1f)
                    val r = (0.35f + 1.9f * t * t) * d
                    fill.color = ink(0.10f + 0.10f * t)
                    c.drawCircle(x, y, r, fill)
                    x += step
                }
                y += step * 0.866f
                row++
            }
        }

        /** Blaupause: feines Raster, jede vierte Linie kräftiger. */
        fun blueprint() {
            val step = 12 * d
            var i = 0
            var x = 0f
            while (x <= w) {
                stroke.color = ink(if (i % 4 == 0) 0.13f else 0.05f)
                c.drawLine(x, 0f, x, h, stroke)
                x += step
                i++
            }
            i = 0
            var y = 0f
            while (y <= h) {
                stroke.color = ink(if (i % 4 == 0) 0.13f else 0.05f)
                c.drawLine(0f, y, w, y, stroke)
                y += step
                i++
            }
        }

        /** Drei weich fließende Wellenlinien über die ganze Breite. */
        fun waves() {
            val layers = listOf(Triple(0.30f, 0.22f, 1.0f), Triple(0.55f, 0.16f, 1.6f), Triple(0.78f, 0.11f, 0.7f))
            for ((pos, amp, freq) in layers) {
                val path = Path()
                var x = 0f
                while (x <= w + 4) {
                    val y = h * pos + h * amp * sin(x / (110 * d) * freq * 2 * PI + pos * 7).toFloat()
                    if (x == 0f) path.moveTo(x, y) else path.lineTo(x, y)
                    x += 3 * d
                }
                stroke.color = ink(0.13f)
                stroke.strokeWidth = 1.2f * d
                c.drawPath(path, stroke)
            }
        }

        /** Waben: Sechseck-Umrisse. */
        fun honeycomb() {
            stroke.color = ink(0.10f)
            val r = 9 * d
            val dx = r * sqrt(3f)
            val dy = r * 1.5f
            var row = 0
            var cy = 0f
            while (cy < h + r) {
                var cx = if (row % 2 == 0) 0f else dx / 2
                while (cx < w + dx) {
                    val p = Path()
                    for (k in 0..6) {
                        val a = PI / 3 * k + PI / 6
                        val px = cx + r * cos(a).toFloat()
                        val py = cy + r * sin(a).toFloat()
                        if (k == 0) p.moveTo(px, py) else p.lineTo(px, py)
                    }
                    c.drawPath(p, stroke)
                    cx += dx
                }
                cy += dy
                row++
            }
        }

        /** Höhenlinien wie auf einer Landkarte (Wertrauschen, in Stufen geschnitten). */
        fun topo() {
            val scale = 60 * d
            fun hash(ix: Int, iy: Int): Float {
                var n = ix * 374761393 + iy * 668265263
                n = (n xor (n ushr 13)) * 1274126177
                return ((n xor (n ushr 16)) and 0x7fffffff) / 2147483647f
            }
            fun smooth(t: Float) = t * t * (3 - 2 * t)
            fun noise(x: Float, y: Float): Float {
                val ix = floor(x).toInt()
                val iy = floor(y).toInt()
                val fx = smooth(x - ix)
                val fy = smooth(y - iy)
                val a = hash(ix, iy) + (hash(ix + 1, iy) - hash(ix, iy)) * fx
                val b = hash(ix, iy + 1) + (hash(ix + 1, iy + 1) - hash(ix, iy + 1)) * fx
                return a + (b - a) * fy
            }
            val px = IntArray(bmp.width * bmp.height)
            bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
            val levels = 9f
            val line = ink(0.16f)
            val la = Color.alpha(line) / 255f
            val lr = Color.red(line)
            val lg = Color.green(line)
            val lb = Color.blue(line)
            // pro Pixel – die Fläche ist klein (Leiste)
            for (y in 0 until bmp.height) {
                for (x in 0 until bmp.width) {
                    val v = (noise(x / scale, y / scale) * 0.65f + noise(x / scale * 2.3f + 5, y / scale * 2.3f + 9) * 0.35f) * levels
                    val f = v - floor(v)
                    val dist = min(f, 1 - f)
                    if (dist < 0.06f) {
                        val k = (1 - dist / 0.06f) * la
                        val i = y * bmp.width + x
                        val o = px[i]
                        px[i] = Color.rgb(
                            (Color.red(o) * (1 - k) + lr * k).roundToInt(),
                            (Color.green(o) * (1 - k) + lg * k).roundToInt(),
                            (Color.blue(o) * (1 - k) + lb * k).roundToInt(),
                        )
                    }
                }
            }
            bmp.setPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        }

        /** Fischgrät: versetzte kurze Schrägen. */
        fun herringbone() {
            stroke.color = ink(0.10f)
            val s = 8 * d
            var col = 0
            var x = 0f
            while (x < w + s) {
                var y = if (col % 2 == 0) 0f else -s
                while (y < h + s) {
                    if (col % 2 == 0) c.drawLine(x, y, x + s, y + s, stroke) else c.drawLine(x + s, y, x, y + s, stroke)
                    y += s
                }
                x += s
                col++
            }
        }

        /** Bögen: konzentrische Kreise aus der rechten oberen Ecke, nach außen schwächer. */
        fun arcs() {
            val cx = w
            val cy = -h * 0.2f
            val maxR = hypot(w, h) * 1.1f
            var r = 18 * d
            while (r < maxR) {
                val t = 1 - (r / maxR)
                stroke.color = ink(0.05f + 0.12f * t)
                c.drawCircle(cx, cy, r, stroke)
                r += 11 * d
            }
        }
    }
}
