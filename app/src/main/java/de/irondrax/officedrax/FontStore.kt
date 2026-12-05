package de.irondrax.officedrax

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Schriften, die nicht in der APK liegen (Chinesisch, Japanisch, Koreanisch, Tibetisch – zusammen
 * gut 150 MB). Braucht ein Dokument eine davon, lädt die App sie einmalig aus dem GitHub-Release
 * „fonts-…“ und legt sie im App-Speicher ab; danach steht sie auch offline zur Verfügung.
 *
 * Welche Dateien das sind, steht in www/fonts-ondemand.json (beim Bau der Engine erzeugt).
 * Jede Datei wird vor der Verwendung per SHA-256 geprüft.
 */
class FontStore(private val context: Context) {

    internal class Entry(val file: String, val size: Long, val sha256: String)

    private val dir = File(context.filesDir, "fonts")
    private val locks = ConcurrentHashMap<String, Any>()

    /** Release-Tag und Einträge; leer, wenn die Engine keine ausgelagerten Schriften hat. */
    private val manifest: Pair<String, Map<String, Entry>> by lazy {
        try {
            parseManifest(context.assets.open("www/fonts-ondemand.json").bufferedReader().use { it.readText() })
        } catch (_: IOException) {
            "" to emptyMap()
        }
    }

    fun isOnDemand(name: String): Boolean = manifest.second.containsKey(name)

    /**
     * Liefert die Schriftdatei (lädt sie bei Bedarf herunter). Läuft auf dem Thread der WebView-
     * Anfrage, nicht auf dem Hauptthread. null, wenn sie nicht geladen werden konnte (z. B. offline).
     */
    fun get(name: String): File? {
        val entry = manifest.second[name] ?: return null
        val target = File(dir, entry.file)
        if (target.length() == entry.size) return target
        synchronized(locks.getOrPut(name) { Any() }) {
            if (target.length() == entry.size) return target
            return try {
                download(entry, target)
                target
            } catch (e: Exception) {
                Log.w(TAG, "Schrift ${entry.file} nicht geladen", e)
                null
            }
        }
    }

    private fun download(entry: Entry, target: File) {
        dir.mkdirs()
        notifyOnce()
        val url = "https://github.com/${Updater.REPO}/releases/download/${manifest.first}/${entry.file}"
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 30000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "OfficeDrax")
        try {
            if (conn.responseCode != 200) throw IOException("HTTP ${conn.responseCode}")
            val tmp = File(dir, entry.file + ".part")
            val digest = MessageDigest.getInstance("SHA-256")
            conn.inputStream.use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(1 shl 16)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        digest.update(buf, 0, n)
                        out.write(buf, 0, n)
                    }
                }
            }
            val hex = digest.digest().joinToString("") { "%02x".format(it) }
            if (hex != entry.sha256 || tmp.length() != entry.size) {
                tmp.delete()
                throw IOException("Prüfsumme stimmt nicht")
            }
            if (!tmp.renameTo(target)) throw IOException("Umbenennen fehlgeschlagen")
            Log.i(TAG, "Schrift ${entry.file} geladen (${entry.size / 1024} KB)")
        } finally {
            conn.disconnect()
        }
    }

    /** Kurzer Hinweis beim ersten Nachladen (pro App-Start). */
    private fun notifyOnce() {
        if (notified) return
        notified = true
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(context, R.string.font_downloading, Toast.LENGTH_SHORT).show()
        }
    }

    companion object {
        private const val TAG = "OfficeDraxFonts"

        /** fonts-ondemand.json → (Release-Tag, Dateiname → Eintrag). Nur sichere Dateinamen. */
        internal fun parseManifest(json: String): Pair<String, Map<String, Entry>> {
            val o = JSONObject(json)
            val tag = o.getString("tag")
            require(SAFE.matches(tag)) { "ungültiger Release-Name" }
            val arr = o.getJSONArray("files")
            val map = HashMap<String, Entry>()
            for (i in 0 until arr.length()) {
                val e = arr.getJSONObject(i)
                val file = e.getString("file")
                // Nur einfache Namen (kein „../“): die Datei landet im App-Speicher
                if (!SAFE.matches(file)) continue
                map[file] = Entry(file, e.getLong("size"), e.getString("sha256").lowercase())
            }
            return tag to map
        }

        private val SAFE = Regex("[A-Za-z0-9._-]{1,64}")

        @Volatile
        private var notified = false
    }
}
