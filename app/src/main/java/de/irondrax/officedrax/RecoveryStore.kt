package de.irondrax.officedrax

import org.json.JSONObject
import java.io.File
import java.util.Collections

/**
 * Automatische Sicherungen ungespeicherter Dokumente (nur im privaten Speicher der App). Je offenem
 * Dokument gibt es höchstens eine; sie verschwindet beim Speichern oder Verwerfen. Was nach einem
 * Absturz übrig ist, bietet die Startseite zum Wiederherstellen an.
 */
class RecoveryStore(private val dir: File) {

    data class Entry(
        val id: String,
        /** Name des Dokuments, z. B. „Brief.doc“ (die Sicherung selbst kann DOCX sein). */
        val name: String,
        /** Originaldatei oder null (neues Dokument). */
        val uri: String?,
        /** Format der Sicherung. */
        val ext: String,
        val time: Long,
        val file: File,
    )

    private fun data(id: String) = File(dir, "$id.bin")
    private fun meta(id: String) = File(dir, "$id.json")

    /** [content] übernehmen (wird verschoben) und die bisherige Sicherung dieses Dokuments ersetzen. */
    fun put(id: String, name: String, uri: String?, ext: String, content: File, time: Long = System.currentTimeMillis()): Boolean {
        if (!SAFE.matches(id) || content.length() == 0L) return false
        return try {
            dir.mkdirs()
            val next = File(dir, "$id.new")
            if (!content.renameTo(next)) {
                content.copyTo(next, overwrite = true)
                content.delete()
            }
            val json = JSONObject().put("name", name).put("ext", ext).put("time", time)
            if (uri != null) json.put("uri", uri)
            val nextMeta = File(dir, "$id.json.new")
            nextMeta.writeText(json.toString())
            next.renameTo(data(id)) && nextMeta.renameTo(meta(id))
        } catch (_: Exception) {
            false
        }
    }

    fun get(id: String): Entry? {
        if (!SAFE.matches(id)) return null
        val file = data(id)
        if (file.length() == 0L) return null
        return try {
            val o = JSONObject(meta(id).readText())
            Entry(id, o.getString("name"), o.optString("uri").ifEmpty { null }, o.getString("ext"), o.optLong("time"), file)
        } catch (_: Exception) {
            null
        }
    }

    fun remove(id: String) {
        if (!SAFE.matches(id)) return
        for (f in listOf(data(id), meta(id), File(dir, "$id.new"), File(dir, "$id.json.new"))) f.delete()
    }

    /** Übrig gebliebene Sicherungen, neueste zuerst – ohne die gerade geöffneten Dokumente. */
    fun pending(exclude: Set<String> = live): List<Entry> =
        dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty()
            .map { it.name.removeSuffix(".json") }
            .filter { it !in exclude }
            .mapNotNull { get(it) }
            .sortedByDescending { it.time }

    companion object {
        private val SAFE = Regex("[A-Za-z0-9-]{1,64}")

        /** Dokumente, die gerade in einem Editor offen sind. */
        val live: MutableSet<String> = Collections.synchronizedSet(HashSet())

        /** „Später“ gewählt: bis zum nächsten Start der App nicht mehr fragen. */
        val postponed: MutableSet<String> = Collections.synchronizedSet(HashSet())

        fun of(context: android.content.Context) = RecoveryStore(File(context.filesDir, "recovery"))
    }
}
