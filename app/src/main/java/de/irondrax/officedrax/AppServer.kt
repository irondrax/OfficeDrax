package de.irondrax.officedrax

import android.content.Context
import android.net.Uri
import android.util.Log
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Liefert alle Inhalte für die WebView unter https://appassets.androidplatform.net
 * direkt aus der APK bzw. aus der geöffneten Datei. Es gibt keinen echten Server;
 * das Dokument verlässt nie das Gerät. Einzige Ausnahme beim Netz: große Schriften für
 * asiatische Zeichen werden bei Bedarf einmalig nachgeladen (siehe [FontStore]).
 *
 *  /officedrax/…  → assets/officedrax (Host-Seite, Vorlagen, Hilfsskripte)
 *  /__doc/<id>    → die zu öffnende Datei (Content-URI, lokale Datei oder Vorlage)
 *  alles andere   → assets/www (die Editor-Engine)
 */
class AppServer(private val context: Context) {

    sealed class Source {
        data class Content(val uri: Uri) : Source()
        data class LocalFile(val file: File) : Source()
        data class Asset(val path: String) : Source()
    }

    private val docs = ConcurrentHashMap<String, Source>()
    private val fonts = FontStore(context)

    fun register(source: Source): String {
        val id = UUID.randomUUID().toString()
        docs[id] = source
        return "/__doc/$id"
    }

    fun handle(url: Uri): WebResourceResponse? {
        if (url.host != HOST) return null
        // Doppelte Schrägstriche zusammenfassen (wie es Webserver tun) – die Engine
        // fragt z. B. "/sdkjs/slide/themes//themes.js" an.
        val path = (url.path ?: "/").replace(Regex("/{2,}"), "/")
        return try {
            when {
                path.startsWith("/__doc/") -> serveDoc(path.removePrefix("/__doc/"))
                path.startsWith("/officedrax/") -> serveAsset("officedrax/" + path.removePrefix("/officedrax/"))
                else -> serveWww(path)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Fehler bei $path", e)
            status(500, "Internal Error")
        }
    }

    private fun serveWww(path: String): WebResourceResponse {
        var rel = path.trimStart('/')
        if (rel.isEmpty() || rel.endsWith("/")) rel += "index.html"
        val candidates = if (Formats.ext(rel.substringAfterLast('/')).isEmpty()) {
            listOf("$rel.html", "$rel/index.html", rel)
        } else {
            listOf(rel)
        }
        for (candidate in candidates) {
            val stream = openAsset("www/$candidate") ?: continue
            return ok(mimeFor(candidate), stream)
        }
        // Ausgelagerte Schrift (nicht in der APK): bei Bedarf herunterladen
        if (rel.startsWith("fonts/")) {
            val name = rel.removePrefix("fonts/")
            if (fonts.isOnDemand(name)) {
                fonts.get(name)?.let { return ok("application/octet-stream", FileInputStream(it)) }
                // Offline o. Ä.: eine mitgelieferte Schrift als Ersatz, sonst meldet der Editor
                // „Schriftarten nicht hochgeladen“ (z. B. der Diagramm-Editor, der beim Start
                // auch asiatische Schriften lädt). Nicht zwischenspeichern – beim nächsten Mal
                // soll wieder die echte Schrift versucht werden.
                fallbackFont()?.let {
                    return ok("application/octet-stream", it, mapOf("Cache-Control" to "no-store"))
                }
            }
        }
        Log.d(TAG, "404 $path")
        return status(404, "Not Found")
    }

    /** Irgendeine mitgelieferte Schriftdatei der Engine (als Ersatz für eine fehlende). */
    private fun fallbackFont(): InputStream? {
        val name = fallbackFontName ?: try {
            context.assets.list("www/fonts")?.sorted()?.firstOrNull { !fonts.isOnDemand(it) }
        } catch (_: IOException) {
            null
        }?.also { fallbackFontName = it } ?: return null
        return openAsset("www/fonts/$name")
    }

    @Volatile
    private var fallbackFontName: String? = null

    private fun serveAsset(assetPath: String): WebResourceResponse {
        val stream = openAsset(assetPath) ?: return status(404, "Not Found")
        return ok(mimeFor(assetPath), stream)
    }

    private fun serveDoc(id: String): WebResourceResponse {
        val source = docs[id] ?: return status(404, "Not Found")
        val stream = open(source) ?: return status(404, "Not Found")
        return ok("application/octet-stream", stream, mapOf("Cache-Control" to "no-store"))
    }

    fun open(source: Source): InputStream? = when (source) {
        is Source.Content -> context.contentResolver.openInputStream(source.uri)
        is Source.LocalFile -> FileInputStream(source.file)
        is Source.Asset -> context.assets.open(source.path)
    }

    private fun openAsset(path: String): InputStream? = try {
        context.assets.open(path)
    } catch (_: FileNotFoundException) {
        null
    } catch (_: java.io.IOException) {
        null
    }

    private fun ok(mime: String, data: InputStream, extra: Map<String, String> = emptyMap()): WebResourceResponse {
        val textual = mime.startsWith("text/") || mime.endsWith("javascript") || mime.endsWith("json") ||
            mime.endsWith("xml") || mime == "image/svg+xml"
        val headers = HashMap<String, String>()
        headers["Access-Control-Allow-Origin"] = "*"
        headers["Cache-Control"] = "no-cache"
        headers.putAll(extra)
        return WebResourceResponse(mime, if (textual) "utf-8" else null, 200, "OK", headers, data)
    }

    private fun status(code: Int, reason: String): WebResourceResponse =
        WebResourceResponse("text/plain", "utf-8", code, reason, mapOf("Cache-Control" to "no-store"),
            ByteArrayInputStream(ByteArray(0)))

    companion object {
        const val HOST = "appassets.androidplatform.net"
        const val ORIGIN = "https://$HOST"
        private const val TAG = "OfficeDraxServer"

        fun mimeFor(path: String): String {
            val name = path.substringAfterLast('/').lowercase()
            if (name.endsWith(".wasm.br") || name.endsWith(".wasm")) return "application/wasm"
            return when (Formats.ext(name)) {
                "html", "htm" -> "text/html"
                "js", "mjs" -> "text/javascript"
                "css" -> "text/css"
                "json", "map" -> "application/json"
                "svg" -> "image/svg+xml"
                "png" -> "image/png"
                "jpg", "jpeg" -> "image/jpeg"
                "gif" -> "image/gif"
                "webp" -> "image/webp"
                "ico" -> "image/x-icon"
                "woff" -> "font/woff"
                "woff2" -> "font/woff2"
                "ttf" -> "font/ttf"
                "otf" -> "font/otf"
                "txt" -> "text/plain"
                "xml" -> "application/xml"
                "webmanifest" -> "application/manifest+json"
                "mp3" -> "audio/mpeg"
                "mp4" -> "video/mp4"
                "docx", "xlsx", "pptx", "doc", "xls", "ppt", "odt", "ods", "odp", "pdf", "csv", "rtf" ->
                    Formats.mimeOfExt(Formats.ext(name))
                else -> "application/octet-stream"
            }
        }
    }
}
