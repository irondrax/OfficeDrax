package de.irondrax.officedrax

import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.color.MaterialColors
import com.google.android.material.radiobutton.MaterialRadioButton

/**
 * Auswahl „Design“: Erscheinungsbild (Hell, Dunkel, AMOLED, System) und Struktur des
 * Hintergrunds. Die Farben sind immer die Office-Farben.
 * [onChanged] wird nach einer Änderung der Struktur aufgerufen (Activity neu aufbauen).
 */
class DesignSheet(
    private val activity: AppCompatActivity,
    private val prefs: Prefs,
    private val onChanged: () -> Unit,
) {
    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), activity.resources.displayMetrics).toInt()

    fun show(): BottomSheetDialog {
        val dialog = BottomSheetDialog(activity)
        val ctx = dialog.context
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(24))
        }
        root.addView(text(ctx, R.string.design_title, com.google.android.material.R.attr.textAppearanceTitleLarge, top = 8))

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
                    val wasAmoled = Design.appearance(prefs) == Design.Appearance.AMOLED
                    prefs.appearance = appearance.name
                    val mode = appearance.nightMode
                    if (androidx.appcompat.app.AppCompatDelegate.getDefaultNightMode() != mode) {
                        // Wechselt der Nachtmodus, baut Android die Activity selbst neu auf.
                        Design.applyNightMode(prefs)
                    } else if (wasAmoled || appearance == Design.Appearance.AMOLED) {
                        // Dunkel ⇄ AMOLED: gleicher Nachtmodus, andere Flächen
                        dialog.dismiss()
                        onChanged()
                    }
                }
            }
            group.addView(button)
        }
        root.addView(group)

        // ---- Struktur des Hintergrunds
        root.addView(text(ctx, R.string.design_texture, com.google.android.material.R.attr.textAppearanceTitleSmall, top = 16))
        val texRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val surface = MaterialColors.getColor(ctx, android.R.attr.colorBackground, Color.WHITE)
        val outlineColor = MaterialColors.getColor(ctx, com.google.android.material.R.attr.colorOutlineVariant, Color.GRAY)
        val primary = MaterialColors.getColor(ctx, androidx.appcompat.R.attr.colorPrimary, Color.BLACK)
        val currentTexture = Design.texture(prefs)
        val density = activity.resources.displayMetrics.density
        for (texture in Design.Texture.values()) {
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
                background = TextureDrawable(surface, texture, density, !Design.isNight(ctx))
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) {
                        outline.setRoundRect(0, 0, view.width, view.height, dp(14).toFloat())
                    }
                }
                foreground = GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    if (texture == currentTexture) setStroke(dp(3), primary) else setStroke(dp(1), outlineColor)
                }
            }
            item.addView(tile, LinearLayout.LayoutParams(dp(64), dp(64)))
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
                    onChanged()
                }
            }
            texRow.addView(item)
        }
        root.addView(HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            addView(texRow)
        })
        root.addView(TextView(ctx).apply {
            setText(R.string.design_hint)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant))
            setPadding(0, dp(12), 0, 0)
        })

        dialog.setContentView(androidx.core.widget.NestedScrollView(ctx).apply { addView(root) })
        dialog.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        dialog.show()
        return dialog
    }

    private fun text(ctx: Context, res: Int, appearanceAttr: Int, top: Int): TextView = TextView(ctx).apply {
        setText(res)
        val tv = TypedValue()
        if (ctx.theme.resolveAttribute(appearanceAttr, tv, true)) setTextAppearance(tv.resourceId)
        setPadding(0, dp(top), 0, dp(4))
    }
}
