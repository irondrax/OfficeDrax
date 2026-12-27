package de.irondrax.officedrax

import android.text.InputType
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout

/** Eingabefenster für Passwörter: Datei öffnen bzw. Passwort festlegen. */
object PasswordDialog {
    private fun field(ctx: android.content.Context, hint: Int): TextInputLayout {
        val layout = TextInputLayout(ctx).apply {
            this.hint = ctx.getString(hint)
            endIconMode = TextInputLayout.END_ICON_PASSWORD_TOGGLE
        }
        layout.addView(
            TextInputEditText(layout.context).apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                maxLines = 1
            },
        )
        return layout
    }

    private fun TextInputLayout.value() = editText?.text?.toString().orEmpty()

    private fun show(builder: MaterialAlertDialogBuilder, first: TextInputLayout): AlertDialog = builder.create().apply {
        // Passwort nicht in Bildschirmfotos und der App-Übersicht
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        show()
        first.requestFocus()
    }

    private fun box(ctx: android.content.Context) = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        val d = resources.displayMetrics.density
        setPadding((24 * d).toInt(), (12 * d).toInt(), (24 * d).toInt(), 0)
    }

    /**
     * Passwort zum Öffnen. [check] prüft es und ruft den Rückgabeweg mit „richtig?“ auf; bei falschem
     * Passwort bleibt das Fenster offen.
     */
    fun ask(activity: AppCompatActivity, name: String, onCancel: () -> Unit, check: (String, (Boolean) -> Unit) -> Unit) {
        val input = field(activity, R.string.password)
        val dialog = show(
            MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.password_open_title)
                .setMessage(activity.getString(R.string.password_open_text, name))
                .setView(box(activity).apply { addView(input) })
                .setCancelable(false)
                .setPositiveButton(R.string.home_open, null)
                .setNegativeButton(R.string.cancel) { _, _ -> onCancel() },
            input,
        )
        val ok = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        fun submit() {
            if (!ok.isEnabled || input.value().isEmpty()) return
            ok.isEnabled = false
            input.error = null
            check(input.value()) { right ->
                if (right) {
                    if (dialog.isShowing) dialog.dismiss()
                } else {
                    ok.isEnabled = true
                    input.error = activity.getString(R.string.password_wrong)
                }
            }
        }
        ok.setOnClickListener { submit() }
        input.editText?.setOnEditorActionListener { _, _, _ ->
            submit()
            true
        }
    }

    /** Passwort festlegen oder ändern; [onRemove] nur, wenn schon eines gesetzt ist. */
    fun choose(activity: AppCompatActivity, onRemove: (() -> Unit)?, onSet: (String) -> Unit) {
        val first = field(activity, R.string.password_new)
        val second = field(activity, R.string.password_repeat)
        val builder = MaterialAlertDialogBuilder(activity)
            .setTitle(if (onRemove == null) R.string.password_set_title else R.string.password_change_title)
            .setMessage(R.string.password_set_text)
            .setView(box(activity).apply { addView(first); addView(second) })
            .setPositiveButton(R.string.ok, null)
            .setNegativeButton(R.string.cancel, null)
        if (onRemove != null) builder.setNeutralButton(R.string.password_remove) { _, _ -> onRemove() }
        val dialog = show(builder, first)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            first.error = null
            second.error = null
            when {
                first.value().isEmpty() -> first.error = activity.getString(R.string.password_empty)
                first.value() != second.value() -> second.error = activity.getString(R.string.password_mismatch)
                else -> {
                    onSet(first.value())
                    dialog.dismiss()
                }
            }
        }
    }
}
