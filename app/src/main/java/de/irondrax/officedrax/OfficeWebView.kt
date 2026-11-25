package de.irondrax.officedrax

import android.content.Context
import android.text.InputType
import android.util.AttributeSet
import android.util.Log
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.webkit.WebView

/**
 * WebView für den Editor.
 *
 * Der Editor nimmt Tastatureingaben über ein unsichtbares Textfeld an, das er nach jedem Wort
 * leert. Tastaturen (z. B. Samsung) sehen dann ein leeres Feld, halten jedes Wort für einen
 * Satzanfang und schreiben es groß – auch wenn das Feld „keine Großschreibung“ verlangt.
 * Hier wird die automatische Großschreibung der Tastatur deshalb verbindlich abgeschaltet.
 * Satzanfänge schreibt stattdessen die Autokorrektur des Editors groß (wie in Word).
 */
class OfficeWebView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : WebView(context, attrs) {

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val ic = super.onCreateInputConnection(outAttrs) ?: return null
        outAttrs.inputType = outAttrs.inputType and CAPS_FLAGS.inv()
        outAttrs.initialCapsMode = 0
        Log.i(TAG, "inputType=0x${Integer.toHexString(outAttrs.inputType)} caps=off")
        return object : InputConnectionWrapper(ic, true) {
            override fun getCursorCapsMode(reqModes: Int): Int = 0
        }
    }

    companion object {
        private const val TAG = "OfficeDraxIme"
        private const val CAPS_FLAGS = InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or
            InputType.TYPE_TEXT_FLAG_CAP_WORDS or
            InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
    }
}
