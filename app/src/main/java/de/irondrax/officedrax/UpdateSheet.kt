package de.irondrax.officedrax

import android.content.Intent
import android.net.Uri
import android.text.InputType
import android.text.format.Formatter
import android.util.TypedValue
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.launch
import java.io.File
import java.text.DateFormat
import java.util.Date

/**
 * Einstellungen › Updates: aktuelle Version, nach neuer Version suchen, laden und installieren,
 * GitHub-Zugangstoken (privates Repository) und automatische Prüfung beim Start.
 */
class UpdateSheet(
    private val activity: AppCompatActivity,
    private val updater: Updater,
    /** Bereits bekanntes Ergebnis (z. B. von der automatischen Prüfung) – dann nicht erneut prüfen. */
    private val known: Updater.Check? = null,
    /** Aufruf, wenn die Installation die Erlaubnis „Unbekannte Apps installieren“ braucht. */
    private val onNeedInstallPermission: (File) -> Unit,
) {
    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), activity.resources.displayMetrics).toInt()

    private lateinit var dialog: BottomSheetDialog
    private lateinit var status: TextView
    private lateinit var notes: TextView
    private lateinit var action: MaterialButton
    private lateinit var progress: LinearProgressIndicator
    private lateinit var tokenLayout: TextInputLayout
    private var release: Updater.Release? = null
    private var busy = false

    fun show() {
        dialog = BottomSheetDialog(activity)
        val ctx = dialog.context
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(24))
        }
        root.addView(title(R.string.update_title, com.google.android.material.R.attr.textAppearanceTitleLarge, 8))
        root.addView(TextView(ctx).apply {
            text = activity.getString(R.string.update_current, updater.currentVersionName)
            setPadding(0, dp(4), 0, 0)
        })
        status = TextView(ctx).apply {
            setPadding(0, dp(12), 0, 0)
            setTextAppearanceAttr(com.google.android.material.R.attr.textAppearanceTitleSmall)
        }
        root.addView(status)
        notes = TextView(ctx).apply {
            setPadding(0, dp(6), 0, 0)
            setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant))
            visibility = View.GONE
        }
        root.addView(notes)
        progress = LinearProgressIndicator(ctx).apply {
            isIndeterminate = true
            visibility = View.GONE
        }
        root.addView(progress, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(12)
        })
        action = MaterialButton(ctx).apply {
            setText(R.string.update_check_now)
            setOnClickListener { onAction() }
        }
        root.addView(action, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(12)
        })

        // ---- automatisch prüfen
        root.addView(MaterialSwitch(ctx).apply {
            setText(R.string.update_auto)
            isChecked = updater.autoCheck
            setOnCheckedChangeListener { _, checked -> updater.autoCheck = checked }
            setPadding(0, dp(12), 0, 0)
        })

        // ---- Zugangstoken
        root.addView(title(R.string.update_token_title, com.google.android.material.R.attr.textAppearanceTitleSmall, 16))
        root.addView(TextView(ctx).apply {
            setText(R.string.update_token_hint)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant))
        })
        tokenLayout = TextInputLayout(ctx, null, com.google.android.material.R.attr.textInputOutlinedStyle).apply {
            setHint(R.string.update_token_field)
            endIconMode = TextInputLayout.END_ICON_PASSWORD_TOGGLE
        }
        val tokenField = TextInputEditText(tokenLayout.context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            isSingleLine = true
            if (updater.hasToken) setText(PLACEHOLDER)
        }
        tokenLayout.addView(tokenField)
        root.addView(tokenLayout, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        })
        val tokenButtons = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        tokenButtons.addView(MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            setText(R.string.update_token_save)
            setOnClickListener {
                val value = tokenField.text?.toString()?.trim().orEmpty()
                if (value != PLACEHOLDER) updater.token = value.ifBlank { null }
                tokenLayout.error = null
                check()
            }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        tokenButtons.addView(MaterialButton(ctx, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
            setText(R.string.update_token_create)
            setOnClickListener { open(Updater.TOKEN_PAGE) }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(tokenButtons)

        dialog.setContentView(root)
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.show()

        when (known) {
            null -> check()
            else -> showResult(known)
        }
    }

    private fun title(res: Int, attr: Int, top: Int) = TextView(dialog.context).apply {
        setText(res)
        setTextAppearanceAttr(attr)
        setPadding(0, dp(top), 0, dp(4))
    }

    private fun TextView.setTextAppearanceAttr(attr: Int) {
        val tv = TypedValue()
        if (context.theme.resolveAttribute(attr, tv, true)) setTextAppearance(tv.resourceId)
    }

    private fun onAction() {
        if (busy) return
        val r = release
        if (r == null) check() else download(r)
    }

    private fun check() {
        busy = true
        release = null
        status.setText(R.string.update_checking)
        notes.visibility = View.GONE
        progress.isIndeterminate = true
        progress.visibility = View.VISIBLE
        action.isEnabled = false
        activity.lifecycleScope.launch {
            val result = updater.check()
            busy = false
            if (dialog.isShowing) showResult(result)
        }
    }

    private fun showResult(result: Updater.Check) {
        progress.visibility = View.GONE
        action.isEnabled = true
        when (result) {
            is Updater.Check.Available -> {
                release = result.release
                status.text = activity.getString(
                    R.string.update_available,
                    result.release.versionName,
                    Formatter.formatShortFileSize(activity, result.release.size),
                )
                val text = result.release.notes.trim()
                notes.text = text
                notes.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
                action.setText(R.string.update_install)
            }
            is Updater.Check.UpToDate -> {
                release = null
                val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(updater.lastCheck))
                status.text = activity.getString(R.string.update_up_to_date, time)
                action.setText(R.string.update_check_now)
            }
            is Updater.Check.Failed -> {
                release = null
                status.text = result.message
                if (result.needsToken) tokenLayout.error = activity.getString(R.string.update_token_needed)
                action.setText(R.string.update_check_now)
            }
        }
    }

    private fun download(r: Updater.Release) {
        busy = true
        action.isEnabled = false
        status.text = activity.getString(R.string.update_downloading, r.versionName)
        progress.isIndeterminate = false
        progress.max = 1000
        progress.progress = 0
        progress.visibility = View.VISIBLE
        activity.lifecycleScope.launch {
            val apk = runCatching {
                updater.download(r) { done, total ->
                    activity.runOnUiThread {
                        if (total > 0) progress.setProgressCompat((done * 1000 / total).toInt(), true)
                    }
                }
            }
            busy = false
            action.isEnabled = true
            progress.visibility = View.GONE
            apk.onSuccess { file ->
                status.text = activity.getString(R.string.update_ready, r.versionName)
                action.setText(R.string.update_install_now)
                action.setOnClickListener { install(file) }
                install(file)
            }.onFailure { e ->
                status.text = activity.getString(R.string.update_download_failed, e.message ?: "")
            }
        }
    }

    private fun install(apk: File) {
        if (!updater.canInstall()) {
            onNeedInstallPermission(apk)
            return
        }
        runCatching { activity.startActivity(updater.installIntent(apk)) }
            .onFailure { status.text = activity.getString(R.string.update_download_failed, it.message ?: "") }
    }

    private fun open(url: String) {
        runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }

    companion object {
        /** Platzhalter im Feld, wenn bereits ein Token gespeichert ist (das Token selbst wird nie angezeigt). */
        private const val PLACEHOLDER = "••••••••••••"
    }
}
