package de.irondrax.officedrax

import android.content.Context
import android.net.Uri
import android.util.Log
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Liefert alle Inhalte für die WebView unter https://appassets.androidplatform.net
 * direkt aus der APK bzw. aus der geöffneten Datei. Es gibt keinen echten Server
 * und keinen Netzwerkzugriff – alles bleibt auf dem Gerät.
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
                path == "/officedrax/host.html" -> serveHost(url)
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
        Log.d(TAG, "404 $path")
        return status(404, "Not Found")
    }

    private fun serveAsset(assetPath: String): WebResourceResponse {
        val stream = openAsset(assetPath) ?: return status(404, "Not Found")
        return ok(mimeFor(assetPath), stream)
    }

    /** Host-Seite mit passender Viewport-Einstellung (mobil oder Desktop-Breite). */
    private fun serveHost(url: Uri): WebResourceResponse {
        val desktop = url.getQueryParameter("mode") == "desktop"
        val width = url.getQueryParameter("w")?.toIntOrNull()?.coerceIn(800, 3840) ?: 1280
        val viewport = if (desktop) {
            "width=$width, minimum-scale=0.1, maximum-scale=6, user-scalable=yes"
        } else {
            "width=device-width, initial-scale=1, maximum-scale=1, user-scalable=no, viewport-fit=cover"
        }
        val html = context.assets.open("officedrax/host.html").bufferedReader().use { it.readText() }
            .replace("{{VIEWPORT}}", viewport)
            .replace("{{MODE}}", if (desktop) "desktop" else "mobile")
        return ok("text/html", ByteArrayInputStream(html.toByteArray(Charsets.UTF_8)))
    }

    private fun serveDoc(id: String): WebResourceResponse {
        val source = docs[id] ?: return status(404, "Not Found")
        val stream: InputStream = when (source) {
            is Source.Content -> context.contentResolver.openInputStream(source.uri)
                ?: return status(404, "Not Found")
            is Source.LocalFile -> FileInputStream(source.file)
            is Source.Asset -> context.assets.open(source.path)
        }
        return ok("application/octet-stream", stream, mapOf("Cache-Control" to "no-store"))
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
