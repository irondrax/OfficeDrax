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
)

/** „Zuletzt verwendet“-Liste (lokal gespeichert, max. 60 Einträge). */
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
                )
            }.filter { it.uri.isNotEmpty() }.sortedByDescending { it.lastOpened }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun touch(uri: Uri, name: String) {
        val entries = list().filterNot { it.uri == uri.toString() }.toMutableList()
        entries.add(0, RecentDoc(uri.toString(), name, System.currentTimeMillis(), uri.authority ?: ""))
        save(entries.take(MAX))
    }

    fun remove(uri: String) = save(list().filterNot { it.uri == uri })

    /** Entfernten Eintrag wiederherstellen (Rückgängig). */
    fun restore(doc: RecentDoc) =
        save((list().filterNot { it.uri == doc.uri } + doc).sortedByDescending { it.lastOpened }.take(MAX))

    fun clear() = sp.edit().remove(KEY).apply()

    private fun save(entries: List<RecentDoc>) {
        val arr = JSONArray()
        entries.forEach {
            arr.put(
                JSONObject()
                    .put("uri", it.uri)
                    .put("name", it.name)
                    .put("time", it.lastOpened)
                    .put("authority", it.authority),
            )
        }
        sp.edit().putString(KEY, arr.toString()).apply()
    }

    companion object {
        private const val KEY = "entries"
        private const val MAX = 60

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
