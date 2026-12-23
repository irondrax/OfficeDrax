package de.irondrax.officedrax

import android.content.Context

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Erscheinungsbild (Design.Appearance-Name). Früher: „Editor folgt System“ (Ja/Nein). */
    var appearance: String
        get() = sp.getString("appearance", null)
            ?: if (sp.getBoolean("editor_system_theme", false)) "SYSTEM" else "LIGHT"
        set(value) = sp.edit().putString("appearance", value).apply()

    /** Word-Dokumente in der Mobilansicht öffnen (Text an die Bildschirmbreite umbrochen). */
    var mobileView: Boolean
        get() = sp.getBoolean("mobile_view", false)
        set(value) = sp.edit().putBoolean("mobile_view", value).apply()

    /** Kompakte Werkzeugleiste im Editor (kleinere Knöpfe, mehr Platz für das Dokument). */
    var compactToolbar: Boolean
        get() = sp.getBoolean("compact_toolbar", false)
        set(value) = sp.edit().putBoolean("compact_toolbar", value).apply()

    /** Werkzeugleiste klappt beim Scrollen nach unten ein und beim Scrollen nach oben wieder aus. */
    var autoHideToolbar: Boolean
        get() = sp.getBoolean("auto_hide_toolbar", false)
        set(value) = sp.edit().putBoolean("auto_hide_toolbar", value).apply()

    /** Werkzeugleiste des Editors am unteren Rand statt oben. */
    var toolbarBottom: Boolean
        get() = sp.getBoolean("toolbar_bottom", false)
        set(value) = sp.edit().putBoolean("toolbar_bottom", value).apply()

    /** Hinweiskarte „Als Standard-App festlegen“ ausgeblendet. */
    var defaultCardDismissed: Boolean
        get() = sp.getBoolean("default_card_dismissed", false)
        set(value) = sp.edit().putBoolean("default_card_dismissed", value).apply()
}
