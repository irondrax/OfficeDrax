package de.irondrax.officedrax

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Auswahl „Unterschrift einfügen“: gespeicherte Unterschriften, neu zeichnen, Bild importieren.
 */
class SignatureSheet(
    private val activity: AppCompatActivity,
    private val store: SignatureStore,
    private val onPick: (File) -> Unit,
    private val onImport: () -> Unit,
) {
    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), activity.resources.displayMetrics).toInt()

    fun show() {
        val dialog = BottomSheetDialog(activity)
        val ctx = dialog.context
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(24))
        }
        root.addView(TextView(ctx).apply {
            setText(R.string.signature_title)
            val tv = TypedValue()
            if (ctx.theme.resolveAttribute(com.google.android.material.R.attr.textAppearanceTitleLarge, tv, true)) {
                setTextAppearance(tv.resourceId)
            }
            setPadding(0, dp(8), 0, dp(12))
        })

        val files = store.list()
        if (files.isEmpty()) {
            root.addView(TextView(ctx).apply {
                setText(R.string.signature_empty)
                setPadding(0, dp(4), 0, dp(12))
            })
        } else {
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            for (file in files) {
                val card = MaterialCardView(ctx).apply {
                    radius = dp(12).toFloat()
                    setCardBackgroundColor(Color.WHITE) // Unterschrift wie auf Papier zeigen
                    strokeWidth = dp(1)
                    strokeColor = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOutlineVariant)
                    isClickable = true
                    isFocusable = true
                    contentDescription = activity.getString(R.string.signature_title)
                }
                val image = ImageView(ctx).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    setImageBitmap(thumbnail(file))
                }
                card.addView(image, LinearLayout.LayoutParams(dp(168), dp(84)))
                card.setOnClickListener {
                    dialog.dismiss()
                    onPick(file)
                }
                card.setOnLongClickListener {
                    MaterialAlertDialogBuilder(activity)
                        .setTitle(R.string.signature_delete_title)
                        .setPositiveButton(R.string.signature_delete) { _, _ ->
                            store.delete(file)
                            dialog.dismiss()
                            show()
                        }
                        .setNegativeButton(R.string.cancel, null)
                        .show()
                    true
                }
                row.addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(10)
                })
            }
            root.addView(HorizontalScrollView(ctx).apply {
                isHorizontalScrollBarEnabled = false
                clipToPadding = false
                addView(row)
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(16)
            })
        }

        val buttons = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val draw = MaterialButton(ctx).apply {
            setText(R.string.signature_draw)
            setIconResource(R.drawable.ic_signature)
            setOnClickListener {
                dialog.dismiss()
                showPad()
            }
        }
        val importButton = MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            setText(R.string.signature_import)
            setOnClickListener {
                dialog.dismiss()
                onImport()
            }
        }
        buttons.addView(draw, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        buttons.addView(importButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(buttons)
        root.addView(TextView(ctx).apply {
            setText(R.string.signature_hint)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant))
            setPadding(0, dp(14), 0, 0)
        })
        dialog.setContentView(root)
        dialog.show()
    }

    private fun thumbnail(file: File): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var sample = 1
        while (bounds.outWidth / sample > dp(168) * 2) sample *= 2
        return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    /** Unterschrift mit dem Finger zeichnen. */
    private fun showPad() {
        val ctx = activity
        val pad = SignaturePadView(ctx)
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val colors = MaterialButtonToggleGroup(ctx).apply {
            isSingleSelection = true
            isSelectionRequired = true
        }
        val black = MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            id = View.generateViewId()
            setText(R.string.signature_color_black)
        }
        val blue = MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            id = View.generateViewId()
            setText(R.string.signature_color_blue)
        }
        colors.addView(black)
        colors.addView(blue)
        colors.check(blue.id)
        colors.addOnButtonCheckedListener { _, id, checked ->
            if (checked) pad.inkColor = if (id == black.id) SignaturePadView.BLACK else SignaturePadView.BLUE
        }
        box.addView(colors, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(8)
        })
        box.addView(pad, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(220)))
        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.signature_pad_title)
            .setView(box)
            .setPositiveButton(R.string.signature_save, null)
            .setNegativeButton(R.string.cancel, null)
            .setNeutralButton(R.string.signature_clear, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener { pad.clear() }
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val bitmap = pad.export()?.let { SignatureStore.prepare(it, removeBackground = false) }
                if (bitmap == null) {
                    android.widget.Toast.makeText(ctx, R.string.signature_empty_drawing, android.widget.Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val file = store.save(bitmap)
                dialog.dismiss()
                onPick(file)
            }
        }
        dialog.show()
    }
}

/** Zeichenfläche für die Unterschrift: weiß wie Papier, Linie als Orientierung, glatte Striche. */
class SignaturePadView(context: Context) : View(context) {

    companion object {
        const val BLACK = 0xFF1A1A1A.toInt()
        const val BLUE = 0xFF0D2C8C.toInt()
    }

    private data class Stroke(val path: Path, val color: Int)

    private val strokes = mutableListOf<Stroke>()
    private var current: Path? = null
    private var lastX = 0f
    private var lastY = 0f
    private val density = resources.displayMetrics.density
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 3.2f * density
    }
    private val guide = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF9AA0A6.toInt()
        strokeWidth = 1.2f * density
        pathEffect = DashPathEffect(floatArrayOf(6 * density, 5 * density), 0f)
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF9AA0A6.toInt()
        textSize = 13 * density
        textAlign = Paint.Align.CENTER
    }
    var inkColor = BLUE

    init {
        setBackgroundColor(Color.WHITE)
        contentDescription = context.getString(R.string.signature_pad_hint)
    }

    fun clear() {
        strokes.clear()
        current = null
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val baseY = height * 0.72f
        canvas.drawLine(16 * density, baseY, width - 16 * density, baseY, guide)
        if (strokes.isEmpty() && current == null) {
            canvas.drawText(context.getString(R.string.signature_pad_hint), width / 2f, baseY + 22 * density, hintPaint)
        }
        for (s in strokes) {
            ink.color = s.color
            canvas.drawPath(s.path, ink)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.x
        val y = event.y
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val p = Path().apply { moveTo(x, y) }
                current = p
                strokes.add(Stroke(p, inkColor))
                lastX = x
                lastY = y
            }
            MotionEvent.ACTION_MOVE -> {
                val p = current ?: return true
                // Zwischenpunkte (hohe Abtastrate) mitnehmen, geglättet über Mittelpunkte.
                for (i in 0 until event.historySize) {
                    val hx = event.getHistoricalX(i)
                    val hy = event.getHistoricalY(i)
                    p.quadTo(lastX, lastY, (hx + lastX) / 2, (hy + lastY) / 2)
                    lastX = hx
                    lastY = hy
                }
                p.quadTo(lastX, lastY, (x + lastX) / 2, (y + lastY) / 2)
                lastX = x
                lastY = y
            }
            MotionEvent.ACTION_UP -> {
                current?.let { p ->
                    p.lineTo(x, y)
                    // Einzelner Tipp: kleiner Punkt
                    p.lineTo(x + 0.1f, y + 0.1f)
                }
                current = null
            }
            MotionEvent.ACTION_CANCEL -> current = null
        }
        invalidate()
        return true
    }

    /** Striche in doppelter Auflösung auf transparentem Grund. */
    fun export(): Bitmap? {
        if (strokes.isEmpty() || width == 0 || height == 0) return null
        val scale = 2f
        val bmp = Bitmap.createBitmap((width * scale).roundToInt(), max(1, (height * scale).roundToInt()), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.scale(scale, scale)
        for (s in strokes) {
            ink.color = s.color
            c.drawPath(s.path, ink)
        }
        return bmp
    }
}
