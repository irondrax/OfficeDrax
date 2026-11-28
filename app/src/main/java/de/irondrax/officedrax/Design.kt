package de.irondrax.officedrax

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import androidx.annotation.ColorRes
import androidx.annotation.StringRes
import androidx.annotation.StyleRes
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.MaterialColors

/**
 * Designs: Farbe (Akzent) und Erscheinungsbild (hell/dunkel …) für App und Editor.
 */
object Design {

    enum class Accent(@StringRes val label: Int, @StyleRes val overlay: Int, @ColorRes val bar: Int) {
        OFFICE(R.string.accent_office, R.style.ThemeOverlay_OfficeDrax_Accent_Office, R.color.brand),
        OCEAN(R.string.accent_ocean, R.style.ThemeOverlay_OfficeDrax_Accent_Ocean, R.color.accent_bar_ocean),
        PETROL(R.string.accent_petrol, R.style.ThemeOverlay_OfficeDrax_Accent_Petrol, R.color.accent_bar_petrol),
        VIOLET(R.string.accent_violet, R.style.ThemeOverlay_OfficeDrax_Accent_Violet, R.color.accent_bar_violet),
        BORDEAUX(R.string.accent_bordeaux, R.style.ThemeOverlay_OfficeDrax_Accent_Bordeaux, R.color.accent_bar_bordeaux),
        ORANGE(R.string.accent_orange, R.style.ThemeOverlay_OfficeDrax_Accent_Orange, R.color.accent_bar_orange),
        GRAPHITE(R.string.accent_graphite, R.style.ThemeOverlay_OfficeDrax_Accent_Graphite, R.color.accent_bar_graphite),

        /** Farben aus dem Hintergrundbild (Material You, ab Android 12). */
        DYNAMIC(R.string.accent_dynamic, R.style.ThemeOverlay_OfficeDrax_Accent_Office, R.color.brand),
    }

    /**
     * Struktur der Leisten (statt weiterer Farben): ein feines Muster über der Farbe.
     * [key] ist der Name, den auch der Editor kennt (inject.js, textureTile).
     */
    enum class Texture(@StringRes val label: Int, val key: String) {
        NONE(R.string.texture_none, "none"),
        GRAIN(R.string.texture_grain, "grain"),
        LINES(R.string.texture_lines, "lines"),
        PINSTRIPE(R.string.texture_pinstripe, "pinstripe"),
        DOTS(R.string.texture_dots, "dots"),
        GRID(R.string.texture_grid, "grid"),
        WAVES(R.string.texture_waves, "waves"),
        CHECKS(R.string.texture_checks, "checks"),
    }

    fun texture(prefs: Prefs): Texture =
        runCatching { Texture.valueOf(prefs.texture) }.getOrDefault(Texture.NONE)

    /** Leiste (App-Leiste, Statusleisten-Bereich) in Farbe und Struktur des Designs einfärben. */
    fun paintBar(view: android.view.View, color: Int, prefs: Prefs) {
        val t = texture(prefs)
        if (t == Texture.NONE) view.setBackgroundColor(color)
        else view.background = TextureDrawable(color, t, view.resources.displayMetrics.density)
    }

    /** Erscheinungsbild: Nachtmodus der App + Oberfläche des Editors (OnlyOffice-Theme). */
    enum class Appearance(@StringRes val label: Int, val nightMode: Int, val editorTheme: String?) {
        LIGHT(R.string.appearance_light, AppCompatDelegate.MODE_NIGHT_NO, "theme-light"),
        CLASSIC(R.string.appearance_classic, AppCompatDelegate.MODE_NIGHT_NO, "theme-classic-light"),
        DARK(R.string.appearance_dark, AppCompatDelegate.MODE_NIGHT_YES, "theme-dark"),
        CONTRAST(R.string.appearance_contrast, AppCompatDelegate.MODE_NIGHT_YES, "theme-contrast-dark"),
        NIGHT(R.string.appearance_night, AppCompatDelegate.MODE_NIGHT_YES, "theme-night"),
        SYSTEM(R.string.appearance_system, AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM, null),
    }

    fun availableAccents(): List<Accent> =
        Accent.values().filter { it != Accent.DYNAMIC || DynamicColors.isDynamicColorAvailable() }

    fun accent(prefs: Prefs): Accent =
        runCatching { Accent.valueOf(prefs.accent) }.getOrDefault(Accent.OFFICE)
            .let { if (it == Accent.DYNAMIC && !DynamicColors.isDynamicColorAvailable()) Accent.OFFICE else it }

    fun appearance(prefs: Prefs): Appearance =
        runCatching { Appearance.valueOf(prefs.appearance) }.getOrDefault(Appearance.LIGHT)

    /** Muss vor super.onCreate() der Activity aufgerufen werden. */
    fun applyTo(activity: Activity, prefs: Prefs) {
        val accent = accent(prefs)
        activity.theme.applyStyle(accent.overlay, true)
        if (accent == Accent.DYNAMIC) DynamicColors.applyToActivityIfAvailable(activity)
    }

    fun applyNightMode(prefs: Prefs) {
        val mode = appearance(prefs).nightMode
        if (AppCompatDelegate.getDefaultNightMode() != mode) AppCompatDelegate.setDefaultNightMode(mode)
    }

    fun isNight(context: Context): Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    /** Farbe der oberen Leiste (App-Leiste und Kopfzeile des Editors). */
    fun barColor(context: Context, prefs: Prefs, kind: DocKind?): Int {
        val accent = accent(prefs)
        val night = isNight(context)
        if (accent == Accent.DYNAMIC) {
            val attr = if (night) {
                com.google.android.material.R.attr.colorPrimaryContainer
            } else {
                androidx.appcompat.R.attr.colorPrimary
            }
            return MaterialColors.getColor(context, attr, ContextCompat.getColor(context, R.color.brand))
        }
        val base = if (accent == Accent.OFFICE && kind != null) {
            ContextCompat.getColor(context, kind.color)
        } else {
            ContextCompat.getColor(context, accent.bar)
        }
        if (!night) return base
        val darken = if (appearance(prefs) == Appearance.NIGHT) 0.7f else 0.4f
        return ColorUtils.blendARGB(base, Color.BLACK, darken)
    }

    /** OnlyOffice-Theme-ID für den Editor. */
    fun editorTheme(context: Context, prefs: Prefs): String =
        appearance(prefs).editorTheme ?: if (isNight(context)) "theme-dark" else "theme-light"

    fun hex(color: Int): String = String.format("#%06X", 0xFFFFFF and color)
}
