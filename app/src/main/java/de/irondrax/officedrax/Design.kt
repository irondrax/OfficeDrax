package de.irondrax.officedrax

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat

/**
 * Design: Office-Farben, Erscheinungsbild (Hell, Dunkel, AMOLED, System) für App und Editor
 * sowie eine dezente Struktur im Hintergrund der Startseite.
 */
object Design {

    /**
     * Strukturen für den Hintergrund der Startseite: dezent, aber sichtbar. Die Leisten bleiben
     * einfarbig in den Office-Farben.
     */
    enum class Texture(@StringRes val label: Int) {
        NONE(R.string.texture_none),
        PAPER(R.string.texture_paper),
        LINEN(R.string.texture_linen),
        DOTGRID(R.string.texture_dotgrid),
        DIAGONAL(R.string.texture_diagonal),
        SOFTWAVES(R.string.texture_softwaves),
        MILLIMETER(R.string.texture_millimeter),
    }

    fun texture(prefs: Prefs): Texture =
        runCatching { Texture.valueOf(prefs.texture) }.getOrDefault(Texture.NONE)

    /** Leiste einfarbig (volle Deckkraft) einfärben. */
    fun paintBar(view: android.view.View, color: Int) {
        view.setBackgroundColor(color)
    }

    /** Erscheinungsbild: Nachtmodus der App + Oberfläche des Editors (OnlyOffice-Theme). */
    enum class Appearance(@StringRes val label: Int, val nightMode: Int, val editorTheme: String?) {
        LIGHT(R.string.appearance_light, AppCompatDelegate.MODE_NIGHT_NO, "theme-light"),
        DARK(R.string.appearance_dark, AppCompatDelegate.MODE_NIGHT_YES, "theme-dark"),

        /** Tiefschwarz für OLED/AMOLED-Displays (spart Strom, kräftiger Kontrast). */
        AMOLED(R.string.appearance_amoled, AppCompatDelegate.MODE_NIGHT_YES, "theme-night"),
        SYSTEM(R.string.appearance_system, AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM, null),
    }

    fun appearance(prefs: Prefs): Appearance = when (prefs.appearance) {
        // frühere Erscheinungsbilder auf die neuen abbilden
        "CLASSIC" -> Appearance.LIGHT
        "CONTRAST" -> Appearance.DARK
        "NIGHT" -> Appearance.AMOLED
        else -> runCatching { Appearance.valueOf(prefs.appearance) }.getOrDefault(Appearance.LIGHT)
    }

    /** Muss vor super.onCreate() der Activity aufgerufen werden. */
    fun applyTo(activity: Activity, prefs: Prefs) {
        activity.theme.applyStyle(R.style.ThemeOverlay_OfficeDrax_Accent_Office, true)
        if (appearance(prefs) == Appearance.AMOLED) activity.theme.applyStyle(R.style.ThemeOverlay_OfficeDrax_Amoled, true)
    }

    fun applyNightMode(prefs: Prefs) {
        val mode = appearance(prefs).nightMode
        if (AppCompatDelegate.getDefaultNightMode() != mode) AppCompatDelegate.setDefaultNightMode(mode)
    }

    fun isNight(context: Context): Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    /** Farbe der oberen Leiste: Office-Farbe der Dateiart (Startseite: Markenfarbe), volle Deckkraft. */
    fun barColor(context: Context, @Suppress("UNUSED_PARAMETER") prefs: Prefs, kind: DocKind?): Int =
        ContextCompat.getColor(context, kind?.color ?: R.color.brand)

    /** OnlyOffice-Theme-ID für den Editor. */
    fun editorTheme(context: Context, prefs: Prefs): String =
        appearance(prefs).editorTheme ?: if (isNight(context)) "theme-dark" else "theme-light"

    fun hex(color: Int): String = String.format("#%06X", 0xFFFFFF and color)
}
