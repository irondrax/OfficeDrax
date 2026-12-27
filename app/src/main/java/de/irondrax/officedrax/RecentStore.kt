package de.irondrax.officedrax

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

data class RecentDoc(
    val uri: String,
    val name: String,
    val lastOpened: Long,
    val authority: String,
    /** Favorit: steht immer oben und wird nie automatisch entfernt. */
    val pinned: Boolean = false,
)

/** „Zuletzt verwendet“-Liste (lokal gespeichert, max. 60 Einträge) samt Favoriten (ohne Grenze). */
class RecentStore(context: Context) {
    private val sp = context.getSharedPreferences("recent", Context.MODE_PRIVATE)

    fun list(): List<RecentDoc> {
        val raw = sp.getString(KEY, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                RecentDoc(
                    uri = o.optString("uri"),
                    name = o.optString("name"),
                    lastOpened = o.optLong("time"),
                    authority = o.optString("authority"),
                    pinned = o.optBoolean("pinned"),
                )
            }.filter { it.uri.isNotEmpty() }.let { order(it) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun touch(uri: Uri, name: String) {
        val pinned = isPinned(uri.toString())
        put(RecentDoc(uri.toString(), name, System.currentTimeMillis(), uri.authority ?: "", pinned))
    }

    fun isPinned(uri: String): Boolean = list().any { it.uri == uri && it.pinned }

    /** Als Favorit merken bzw. lösen; [doc] muss noch nicht in der Liste stehen (dann: nie geöffnet). */
    fun pin(doc: RecentDoc, on: Boolean) {
        val d = (list().firstOrNull { it.uri == doc.uri } ?: doc.copy(lastOpened = 0)).copy(pinned = on)
        if (!on && d.lastOpened == 0L) remove(d.uri) else put(d)
    }

    fun remove(uri: String) = save(list().filterNot { it.uri == uri })

    /** Entfernten Eintrag wiederherstellen (Rückgängig). */
    fun restore(doc: RecentDoc) = put(doc)

    /** Liste leeren – Favoriten bleiben. */
    fun clear() = save(list().filter { it.pinned })

    private fun put(doc: RecentDoc) = save(limit(list().filterNot { it.uri == doc.uri } + doc))

    private fun save(entries: List<RecentDoc>) {
        val arr = JSONArray()
        entries.forEach {
            arr.put(
                JSONObject()
                    .put("uri", it.uri)
                    .put("name", it.name)
                    .put("pinned", it.pinned)
                    .put("time", it.lastOpened)
                    .put("authority", it.authority),
            )
        }
        sp.edit().putString(KEY, arr.toString()).apply()
    }

    companion object {
        private const val KEY = "entries"
        private const val MAX = 60

        /** Favoriten zuerst (nach Name), danach das zuletzt Geöffnete. */
        internal fun order(entries: List<RecentDoc>): List<RecentDoc> {
            val (pinned, others) = entries.partition { it.pinned }
            return pinned.sortedBy { it.name.lowercase() } + others.sortedByDescending { it.lastOpened }
        }

        internal fun limit(entries: List<RecentDoc>): List<RecentDoc> {
            val (pinned, others) = order(entries).partition { it.pinned }
            return pinned + others.take(MAX)
        }

        /** Lesbarer Name des Speicherorts anhand des Content-Providers. */
        fun locationLabel(authority: String): String = when {
            authority == "com.android.externalstorage.documents" -> "Interner Speicher"
            authority == "com.android.providers.downloads.documents" -> "Downloads"
            authority.startsWith("com.android.providers.media") -> "Medien"
            authority.startsWith("com.google.android.apps.docs") -> "Google Drive"
            authority.contains("skydrive") || authority.contains("onedrive") -> "OneDrive"
            authority.contains("dropbox") -> "Dropbox"
            authority.startsWith("com.sec.android.app.myfiles") -> "Eigene Dateien"
            authority.contains("nextcloud") -> "Nextcloud"
            authority.contains("whatsapp") -> "WhatsApp"
            authority.contains("telegram") -> "Telegram"
            authority.contains("mail") || authority.contains("email") -> "E-Mail"
            authority.startsWith("de.irondrax.officedrax") -> "OfficeDrax"
            authority.isEmpty() -> "Unbekannt"
            else -> "Andere App"
        }
    }
}
