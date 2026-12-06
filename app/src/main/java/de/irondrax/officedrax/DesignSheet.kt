package de.irondrax.officedrax

import android.content.Context
import android.util.TypedValue
import android.view.View
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.color.MaterialColors
import com.google.android.material.radiobutton.MaterialRadioButton

/**
 * Auswahl „Design“: Erscheinungsbild (Hell, Dunkel, AMOLED, Cyberpunk, System). [onChanged]
 * baut die Activity neu auf, wenn sich der Nachtmodus dabei nicht ändert (z. B. Dunkel ⇄ AMOLED).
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
                    prefs.appearance = appearance.name
                    val nightBefore = Design.isNight(activity)
                    val nightAfter = when (appearance.nightMode) {
                        androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES -> true
                        androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO -> false
                        else -> Design.isNight(android.content.res.Resources.getSystem().configuration)
                    }
                    // Wechselt der Nachtmodus, baut Android die Activity selbst neu auf.
                    Design.applyNightMode(prefs)
                    if (nightBefore == nightAfter) {
                        // gleicher Nachtmodus, andere Farben (z. B. Dunkel ⇄ AMOLED ⇄ Cyberpunk)
                        dialog.dismiss()
                        onChanged()
                    }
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
