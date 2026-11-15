package de.irondrax.officedrax

import android.content.Context

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** true = Dokumente standardmäßig in der Desktop-Ansicht öffnen. */
    var desktopByDefault: Boolean
        get() = sp.getBoolean("desktop_default", false)
        set(value) = sp.edit().putBoolean("desktop_default", value).apply()

    /** Logische Breite (CSS-Pixel) der Desktop-Ansicht. */
    var desktopWidth: Int
        get() = sp.getInt("desktop_width", 1280)
        set(value) = sp.edit().putInt("desktop_width", value).apply()

    /** true = Editor folgt dem System-Design (auch dunkel), false = immer hell. */
    var editorFollowsSystemTheme: Boolean
        get() = sp.getBoolean("editor_system_theme", false)
        set(value) = sp.edit().putBoolean("editor_system_theme", value).apply()

    companion object {
        val DESKTOP_WIDTHS = intArrayOf(1024, 1280, 1440, 1600, 1920)
    }
}
