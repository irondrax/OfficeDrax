package de.irondrax.officedrax

import android.content.Context

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** true = Editor folgt dem System-Design (auch dunkel), false = immer hell. */
    var editorFollowsSystemTheme: Boolean
        get() = sp.getBoolean("editor_system_theme", false)
        set(value) = sp.edit().putBoolean("editor_system_theme", value).apply()
}
