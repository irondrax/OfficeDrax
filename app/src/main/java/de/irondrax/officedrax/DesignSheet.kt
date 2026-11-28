package de.irondrax.officedrax

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.MaterialColors
import com.google.android.material.radiobutton.MaterialRadioButton

/**
 * Auswahl „Design“: Farbe (Kreise), Struktur (Muster) und Erscheinungsbild (Liste).
 * [onAccentChanged] wird nach einer Farbänderung aufgerufen (Activity neu aufbauen).
 */
class DesignSheet(
    private val activity: AppCompatActivity,
    private val prefs: Prefs,
    private val onAccentChanged: () -> Unit,
) {
    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), activity.resources.displayMetrics).toInt()

    @SuppressLint("SetTextI18n")
    fun show(): BottomSheetDialog {
        val dialog = BottomSheetDialog(activity)
        val ctx = dialog.context
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(24))
        }
        root.addView(text(ctx, R.string.design_title, com.google.android.material.R.attr.textAppearanceTitleLarge, top = 8))

        // ---- Farbe
        root.addView(text(ctx, R.string.design_color, com.google.android.material.R.attr.textAppearanceTitleSmall, top = 20))
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val current = Design.accent(prefs)
        for (accent in Design.availableAccents()) {
            val item = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(4), dp(8), dp(4), dp(4))
                isClickable = true
                isFocusable = true
                contentDescription = ctx.getString(accent.label)
                val bg = TypedValue()
                ctx.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, bg, true)
                setBackgroundResource(bg.resourceId)
            }
            item.addView(SwatchView(ctx, swatchColors(accent), accent == current), LinearLayout.LayoutParams(dp(48), dp(48)))
            item.addView(TextView(ctx).apply {
                setText(accent.label)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                gravity = Gravity.CENTER
                setPadding(0, dp(6), 0, 0)
            }, LinearLayout.LayoutParams(dp(76), LinearLayout.LayoutParams.WRAP_CONTENT))
            item.setOnClickListener {
                if (accent != Design.accent(prefs)) {
                    prefs.accent = accent.name
                    dialog.dismiss()
                    onAccentChanged()
                }
            }
            row.addView(item)
        }
        root.addView(HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        })

        // ---- Struktur (Muster über der Farbe)
        root.addView(text(ctx, R.string.design_texture, com.google.android.material.R.attr.textAppearanceTitleSmall, top = 12))
        val texRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val barColor = Design.barColor(activity, prefs, null)
        val currentTexture = Design.texture(prefs)
        for (texture in Design.selectableTextures()) {
            val item = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(4), dp(8), dp(4), dp(4))
                isClickable = true
                isFocusable = true
                contentDescription = ctx.getString(texture.label)
                val bg = TypedValue()
                ctx.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, bg, true)
                setBackgroundResource(bg.resourceId)
            }
            val tile = View(ctx).apply {
                background = TextureDrawable(barColor, texture, resources.displayMetrics.density, strength = 1.6f)
                clipToOutline = true
                outlineProvider = object : android.view.ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: android.graphics.Outline) {
                        outline.setRoundRect(0, 0, view.width, view.height, dp(12).toFloat())
                    }
                }
                foreground = if (texture == currentTexture) {
                    android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = dp(12).toFloat()
                        setStroke(dp(3), MaterialColors.getColor(ctx, androidx.appcompat.R.attr.colorPrimary, Color.BLACK))
                    }
                } else {
                    null
                }
            }
            item.addView(tile, LinearLayout.LayoutParams(dp(56), dp(40)))
            item.addView(TextView(ctx).apply {
                setText(texture.label)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                gravity = Gravity.CENTER
                setPadding(0, dp(6), 0, 0)
            }, LinearLayout.LayoutParams(dp(76), LinearLayout.LayoutParams.WRAP_CONTENT))
            item.setOnClickListener {
                if (texture != Design.texture(prefs)) {
                    prefs.texture = texture.name
                    dialog.dismiss()
                    onAccentChanged()
                }
            }
            texRow.addView(item)
        }
        root.addView(HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            addView(texRow)
        })

        // ---- Erscheinungsbild
        root.addView(text(ctx, R.string.design_appearance, com.google.android.material.R.attr.textAppearanceTitleSmall, top = 16))
        val group = RadioGroup(ctx)
        val selected = Design.appearance(prefs)
        for (appearance in Design.Appearance.values()) {
            val button = MaterialRadioButton(ctx).apply {
                id = View.generateViewId()
                setText(appearance.label)
                isChecked = appearance == selected
                minHeight = dp(48)
            }
            button.setOnCheckedChangeListener { _, checked ->
                if (checked && Design.appearance(prefs) != appearance) {
                    prefs.appearance = appearance.name
                    // Wechselt der Nachtmodus, baut Android die Activity neu auf (der Dialog öffnet sich wieder).
                    Design.applyNightMode(prefs)
                }
            }
            group.addView(button)
        }
        root.addView(group)
        root.addView(TextView(ctx).apply {
            setText(R.string.design_hint)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant))
            setPadding(0, dp(12), 0, 0)
        })

        dialog.setContentView(root)
        dialog.show()
        return dialog
    }

    private fun text(ctx: Context, res: Int, appearanceAttr: Int, top: Int): TextView = TextView(ctx).apply {
        setText(res)
        val tv = TypedValue()
        if (ctx.theme.resolveAttribute(appearanceAttr, tv, true)) setTextAppearance(tv.resourceId)
        setPadding(0, dp(top), 0, dp(4))
    }

    /** Farben für den Kreis: Office = drei Dateiarten, Material You = Farben des Hintergrundbilds. */
    private fun swatchColors(accent: Design.Accent): IntArray = when (accent) {
        Design.Accent.OFFICE -> intArrayOf(
            ContextCompat.getColor(activity, R.color.kind_word),
            ContextCompat.getColor(activity, R.color.kind_cell),
            ContextCompat.getColor(activity, R.color.kind_slide),
        )
        Design.Accent.DYNAMIC -> {
            val dyn = DynamicColors.wrapContextIfAvailable(activity)
            intArrayOf(
                MaterialColors.getColor(dyn, androidx.appcompat.R.attr.colorPrimary, Color.GRAY),
                MaterialColors.getColor(dyn, com.google.android.material.R.attr.colorSecondary, Color.GRAY),
                MaterialColors.getColor(dyn, com.google.android.material.R.attr.colorTertiary, Color.GRAY),
            )
        }
        else -> intArrayOf(ContextCompat.getColor(activity, accent.bar))
    }

    /** Runder Farbkreis (1 Farbe oder 3 Segmente), ausgewählt mit Ring und Haken. */
    private class SwatchView(context: Context, private val colors: IntArray, private val selected: Boolean) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val oval = RectF()

        override fun onDraw(canvas: Canvas) {
            val d = resources.displayMetrics.density
            val inset = if (selected) 5 * d else 2 * d
            oval.set(inset, inset, width - inset, height - inset)
            paint.style = Paint.Style.FILL
            if (colors.size == 1) {
                paint.color = colors[0]
                canvas.drawOval(oval, paint)
            } else {
                val sweep = 360f / colors.size
                colors.forEachIndexed { i, c ->
                    paint.color = c
                    canvas.drawArc(oval, -90f + i * sweep, sweep, true, paint)
                }
            }
            if (selected) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2.5f * d
                paint.color = MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary)
                canvas.drawOval(RectF(1.5f * d, 1.5f * d, width - 1.5f * d, height - 1.5f * d), paint)
                // Haken
                paint.color = Color.WHITE
                paint.strokeWidth = 3 * d
                paint.strokeCap = Paint.Cap.ROUND
                val cx = width / 2f
                val cy = height / 2f
                canvas.drawLine(cx - 7 * d, cy, cx - 2 * d, cy + 5 * d, paint)
                canvas.drawLine(cx - 2 * d, cy + 5 * d, cx + 8 * d, cy - 6 * d, paint)
            }
        }
    }
}
