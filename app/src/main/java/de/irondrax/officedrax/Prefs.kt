package de.irondrax.officedrax

import android.content.Context

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Farbe (Design.Accent-Name). */
    var accent: String
        get() = sp.getString("accent", null) ?: "OFFICE"
        set(value) = sp.edit().putString("accent", value).apply()

    /** Erscheinungsbild (Design.Appearance-Name). Früher: „Editor folgt System“ (Ja/Nein). */
    var appearance: String
        get() = sp.getString("appearance", null)
            ?: if (sp.getBoolean("editor_system_theme", false)) "SYSTEM" else "LIGHT"
        set(value) = sp.edit().putString("appearance", value).apply()

    /** Hinweiskarte „Als Standard-App festlegen“ ausgeblendet. */
    var defaultCardDismissed: Boolean
        get() = sp.getBoolean("default_card_dismissed", false)
        set(value) = sp.edit().putBoolean("default_card_dismissed", value).apply()
}
