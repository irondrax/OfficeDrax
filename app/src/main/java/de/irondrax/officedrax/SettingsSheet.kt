package de.irondrax.officedrax

import android.text.format.Formatter
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.color.MaterialColors
import com.google.android.material.divider.MaterialDivider
import com.google.android.material.materialswitch.MaterialSwitch

/**
 * Einstellungen (Zahnrad auf der Startseite): alle Einstellungen an einem Ort.
 */
class SettingsSheet(
    private val activity: AppCompatActivity,
    private val prefs: Prefs,
    private val updater: Updater,
    private val actions: Actions,
) {
    interface Actions {
        fun openDesign()
        fun openUpdates()
        fun openDefaultApps()
        fun clearRecents()
        fun openDiagnostics()
        fun openAbout()
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), activity.resources.displayMetrics).toInt()

    fun show() {
        val dialog = BottomSheetDialog(activity)
        val ctx = dialog.context
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(16))
        }
        root.addView(TextView(ctx).apply {
            setText(R.string.settings_title)
            appearance(com.google.android.material.R.attr.textAppearanceTitleLarge)
            setPadding(dp(24), dp(8), dp(24), dp(8))
        })

        fun header(res: Int) = root.addView(TextView(ctx).apply {
            setText(res)
            appearance(com.google.android.material.R.attr.textAppearanceLabelLarge)
            setTextColor(MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary))
            // bündig mit den Titeln der Zeilen (hinter den Symbolen)
            setPadding(dp(68), dp(16), dp(24), dp(4))
        })

        fun row(icon: Int, title: Int, subtitle: String?, trailing: View? = null, onClick: (() -> Unit)?) {
            val item = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(56)
                setPadding(dp(24), dp(8), dp(16), dp(8))
                if (onClick != null) {
                    isClickable = true
                    isFocusable = true
                    val bg = TypedValue()
                    ctx.theme.resolveAttribute(android.R.attr.selectableItemBackground, bg, true)
                    setBackgroundResource(bg.resourceId)
                    setOnClickListener { onClick() }
                }
            }
            // Symbol vorne (wie in den Android-Einstellungen)
            item.addView(
                android.widget.ImageView(ctx).apply {
                    setImageResource(icon)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    imageTintList = android.content.res.ColorStateList.valueOf(
                        MaterialColors.getColor(item, com.google.android.material.R.attr.colorOnSurfaceVariant),
                    )
                },
                LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(20) },
            )
            val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(TextView(ctx).apply {
                setText(title)
                appearance(com.google.android.material.R.attr.textAppearanceBodyLarge)
            })
            if (!subtitle.isNullOrBlank()) {
                texts.addView(TextView(ctx).apply {
                    text = subtitle
                    appearance(com.google.android.material.R.attr.textAppearanceBodyMedium)
                    setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant))
                })
            }
            item.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            trailing?.let { item.addView(it) }
            root.addView(item)
        }

        // ---- Darstellung
        header(R.string.settings_section_look)
        row(
            R.drawable.ic_palette,
            R.string.settings_design,
            activity.getString(Design.appearance(prefs).label),
        ) {
            dialog.dismiss()
            actions.openDesign()
        }
        val compactSwitch = MaterialSwitch(ctx).apply {
            isChecked = prefs.compactToolbar
            setOnCheckedChangeListener { _, checked -> prefs.compactToolbar = checked }
        }
        row(R.drawable.ic_density, R.string.settings_compact, activity.getString(R.string.settings_compact_hint), compactSwitch) {
            compactSwitch.toggle()
        }
        val autoHideSwitch = MaterialSwitch(ctx).apply {
            isChecked = prefs.autoHideToolbar
            setOnCheckedChangeListener { _, checked -> prefs.autoHideToolbar = checked }
        }
        row(R.drawable.ic_unfold_less, R.string.settings_auto_hide, activity.getString(R.string.settings_auto_hide_hint), autoHideSwitch) {
            autoHideSwitch.toggle()
        }

        val spellSwitch = MaterialSwitch(ctx).apply {
            isChecked = prefs.spellCheck
            setOnCheckedChangeListener { _, checked -> prefs.spellCheck = checked }
        }
        row(R.drawable.ic_spellcheck, R.string.settings_spell, activity.getString(R.string.settings_spell_hint), spellSwitch) {
            spellSwitch.toggle()
        }

        // ---- Dokumente
        root.addView(MaterialDivider(ctx).apply { setPadding(0, dp(8), 0, 0) })
        header(R.string.settings_section_docs)
        val versionSwitch = MaterialSwitch(ctx).apply {
            isChecked = prefs.keepVersions
            setOnCheckedChangeListener { _, checked -> prefs.keepVersions = checked }
        }
        row(R.drawable.ic_history, R.string.settings_versions, activity.getString(R.string.settings_versions_hint), versionSwitch) {
            versionSwitch.toggle()
        }
        val versionBytes = VersionStore.of(activity).totalBytes()
        if (versionBytes > 0) {
            row(R.drawable.ic_delete, R.string.settings_versions_clear, Formatter.formatShortFileSize(activity, versionBytes)) {
                dialog.dismiss()
                confirmDelete(R.string.settings_versions_clear, R.string.settings_versions_clear_text) { VersionStore.of(activity).clear() }
            }
        }
        if (VoiceStore.installed(activity)) {
            row(R.drawable.ic_voice, R.string.settings_voice_delete, Formatter.formatShortFileSize(activity, VoiceStore.installedBytes(activity))) {
                dialog.dismiss()
                confirmDelete(R.string.settings_voice_delete, R.string.settings_voice_delete_text) {
                    Speaker.stop()
                    VoiceStore.delete(activity)
                }
            }
        }

        // ---- App
        root.addView(MaterialDivider(ctx).apply { setPadding(0, dp(8), 0, 0) })
        header(R.string.settings_section_app)
        row(R.drawable.ic_download, R.string.menu_updates, activity.getString(R.string.update_current, updater.currentVersionName)) {
            dialog.dismiss()
            actions.openUpdates()
        }
        row(R.drawable.ic_apps, R.string.menu_default_apps, activity.getString(R.string.settings_default_hint)) {
            dialog.dismiss()
            actions.openDefaultApps()
        }
        row(R.drawable.ic_delete, R.string.settings_clear_recents, null) {
            dialog.dismiss()
            actions.clearRecents()
        }
        row(R.drawable.ic_bug, R.string.diag_title, activity.getString(R.string.diag_hint)) {
            dialog.dismiss()
            actions.openDiagnostics()
        }
        row(R.drawable.ic_info, R.string.menu_about, null) {
            dialog.dismiss()
            actions.openAbout()
        }

        dialog.setContentView(androidx.core.widget.NestedScrollView(ctx).apply { addView(root) })
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.show()
    }

    private fun confirmDelete(title: Int, text: Int, action: () -> Unit) {
        com.google.android.material.dialog.MaterialAlertDialogBuilder(activity)
            .setTitle(title)
            .setMessage(text)
            .setPositiveButton(R.string.diag_clear) { _, _ -> action() }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun TextView.appearance(attr: Int) {
        val tv = TypedValue()
        if (context.theme.resolveAttribute(attr, tv, true)) setTextAppearance(tv.resourceId)
    }
}
