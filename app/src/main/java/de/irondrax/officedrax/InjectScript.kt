package de.irondrax.officedrax

import android.content.res.AssetManager

/**
 * Das Skript, das die App in die Editor-Seiten einspeist (mobile Oberfläche, Gesten …). Es liegt
 * in Teilen unter assets/officedrax/inject/ und wird in der Reihenfolge der Dateinamen
 * zusammengesetzt – zusammen bilden die Teile eine einzige Funktion (siehe 00-kern.js).
 */
object InjectScript {
    private const val DIR = "officedrax/inject"

    @Volatile
    private var cached: String? = null

    fun load(assets: AssetManager): String {
        cached?.let { return it }
        val parts = assets.list(DIR).orEmpty().filter { it.endsWith(".js") }.sorted()
        check(parts.isNotEmpty()) { "Keine Teile in $DIR" }
        val script = buildString {
            for (name in parts) append(assets.open("$DIR/$name").bufferedReader().use { it.readText() })
        }
        cached = script
        return script
    }
}
