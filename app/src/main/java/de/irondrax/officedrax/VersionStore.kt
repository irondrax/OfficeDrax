package de.irondrax.officedrax

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Ältere Versionen gespeicherter Dokumente (nur im privaten Speicher der App): Vor jedem
 * Überschreiben legt die App den bisherigen Inhalt hier ab. Je Dokument höchstens [perDocument],
 * insgesamt höchstens [maxBytes] – das Älteste fällt zuerst weg.
 */
class VersionStore(
    private val dir: File,
    private val perDocument: Int = 20,
    private val maxBytes: Long = 300L shl 20,
) {
    data class Version(val name: String, val time: Long, val size: Long, val file: File)

    private fun folder(uri: String) = File(dir, sha256(uri.toByteArray()).take(32))

    /** Bisherigen Inhalt aufheben (kopiert [content]). [time]: wann diese Fassung ersetzt wurde. */
    @Synchronized
    fun add(uri: String, name: String, content: File, time: Long = System.currentTimeMillis()): Boolean {
        val size = content.length()
        if (size == 0L || size > maxBytes / 4) return false
        return try {
            val folder = folder(uri).apply { mkdirs() }
            val hash = hash(content)
            val list = load(folder)
            // Derselbe Inhalt noch einmal gespeichert: keine neue Fassung
            if (list.maxByOrNull { it.getLong("time") }?.optString("hash") == hash) return true
            val stamp = generateSequence(time) { it + 1 }.first { t -> !File(folder, "$t.bin").exists() }
            val file = File(folder, "$stamp.bin")
            val part = File(folder, "$stamp.part")
            content.copyTo(part, overwrite = true)
            if (!part.renameTo(file)) return false
            save(folder, list + JSONObject().put("time", stamp).put("name", name).put("hash", hash))
            prune(folder)
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Fassungen eines Dokuments, neueste zuerst. */
    @Synchronized
    fun list(uri: String): List<Version> = versions(folder(uri))

    fun has(uri: String): Boolean = list(uri).isNotEmpty()

    @Synchronized
    fun totalBytes(): Long = folders().sumOf { f -> versions(f).sumOf { it.size } }

    @Synchronized
    fun clear() {
        dir.deleteRecursively()
    }

    @Synchronized
    fun remove(uri: String) {
        folder(uri).deleteRecursively()
    }

    private fun folders(): List<File> = dir.listFiles { f -> f.isDirectory }.orEmpty().toList()

    private fun versions(folder: File): List<Version> = load(folder).mapNotNull { o ->
        val file = File(folder, "${o.getLong("time")}.bin")
        if (file.length() == 0L) null else Version(o.getString("name"), o.getLong("time"), file.length(), file)
    }.sortedByDescending { it.time }

    private fun prune(current: File) {
        versions(current).drop(perDocument).forEach { it.file.delete() }
        var total = totalBytes()
        if (total > maxBytes) {
            for (v in folders().flatMap { versions(it) }.sortedBy { it.time }) {
                if (total <= maxBytes) break
                total -= v.size
                v.file.delete()
            }
        }
        // Verzeichnisse an die übrigen Dateien angleichen
        for (f in folders()) {
            val left = load(f).filter { File(f, "${it.getLong("time")}.bin").exists() }
            if (left.isEmpty()) f.deleteRecursively() else save(f, left)
        }
    }

    private fun load(folder: File): List<JSONObject> = try {
        val a = JSONArray(File(folder, INDEX).readText())
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    } catch (_: Exception) {
        emptyList()
    }

    private fun save(folder: File, list: List<JSONObject>) {
        val next = File(folder, "$INDEX.new")
        next.writeText(JSONArray().apply { list.forEach { put(it) } }.toString())
        next.renameTo(File(folder, INDEX))
    }

    private fun hash(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    companion object {
        private const val INDEX = "versions.json"

        fun of(context: android.content.Context) = VersionStore(File(context.filesDir, "versions"))
    }
}
