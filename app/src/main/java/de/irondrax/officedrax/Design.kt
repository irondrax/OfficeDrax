package de.irondrax.officedrax

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat

/**
 * Design: Office-Farben, Erscheinungsbild (Hell, Dunkel, AMOLED, Cyberpunk, System) für App und Editor.
 */
object Design {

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

        /** Neon-Gelb, Cyan und Rot auf Fast-Schwarz, abgeschrägte Ecken. */
        CYBERPUNK(R.string.appearance_cyberpunk, AppCompatDelegate.MODE_NIGHT_YES, "theme-night"),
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
        when (appearance(prefs)) {
            Appearance.AMOLED -> activity.theme.applyStyle(R.style.ThemeOverlay_OfficeDrax_Amoled, true)
            Appearance.CYBERPUNK -> activity.theme.applyStyle(R.style.ThemeOverlay_OfficeDrax_Cyberpunk, true)
            else -> Unit
        }
    }

    fun applyNightMode(prefs: Prefs) {
        val mode = appearance(prefs).nightMode
        if (AppCompatDelegate.getDefaultNightMode() != mode) AppCompatDelegate.setDefaultNightMode(mode)
    }

    fun isNight(context: Context): Boolean = isNight(context.resources.configuration)

    fun isNight(config: Configuration): Boolean =
        (config.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    /**
     * Farbe der oberen Leiste: Office-Farbe der Dateiart, volle Deckkraft. Startseite:
     * Markenfarbe, im Design „Cyberpunk“ fast schwarz (mit Neon-Kante, siehe [paintHomeBar]).
     */
    fun barColor(context: Context, prefs: Prefs, kind: DocKind?): Int = ContextCompat.getColor(
        context,
        kind?.color ?: if (appearance(prefs) == Appearance.CYBERPUNK) R.color.cyber_bar else R.color.brand,
    )

    /** Kopfleiste der Startseite; im Design „Cyberpunk“ mit neongelber Unterkante. */
    fun paintHomeBar(view: android.view.View, prefs: Prefs, radius: Float) {
        val color = barColor(view.context, prefs, null)
        if (appearance(prefs) != Appearance.CYBERPUNK) return paintBar(view, color)
        val line = 3 * view.resources.displayMetrics.density
        fun bottomRounded(c: Int) = android.graphics.drawable.GradientDrawable().apply {
            setColor(c)
            cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, radius, radius, radius, radius)
        }
        val layers = android.graphics.drawable.LayerDrawable(
            arrayOf<android.graphics.drawable.Drawable>(bottomRounded(ContextCompat.getColor(view.context, R.color.cyber_yellow)), bottomRounded(color)),
        )
        layers.setLayerInset(1, 0, 0, 0, line.toInt())
        view.background = layers
    }

    /** OnlyOffice-Theme-ID für den Editor. */
    fun editorTheme(context: Context, prefs: Prefs): String =
        appearance(prefs).editorTheme ?: if (isNight(context)) "theme-dark" else "theme-light"

    fun hex(color: Int): String = String.format("#%06X", 0xFFFFFF and color)
}
