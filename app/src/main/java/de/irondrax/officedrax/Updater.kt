package de.irondrax.officedrax

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import java.util.zip.GZIPInputStream

/**
 * Sucht im GitHub-Repository nach neuen OfficeDrax-Versionen (Releases „v1.0.N“), lädt die APK
 * und startet die Installation. Das Repository ist öffentlich; ein GitHub-Zugangstoken ist nur
 * nötig, falls es wieder privat wird (es wird verschlüsselt auf dem Gerät gespeichert).
 */
class Updater(private val context: Context) {

    data class Release(
        val versionCode: Int,
        val versionName: String,
        val title: String,
        val notes: String,
        val apiAssetUrl: String,
        val size: Long,
        val pageUrl: String,
        /** Delta-Update von der installierten Version (nur die Änderungen), falls vorhanden. */
        val patchUrl: String? = null,
        val patchSize: Long = 0,
    ) {
        /** So viel wird tatsächlich geladen. */
        val downloadSize: Long get() = if (patchUrl != null) patchSize else size
    }

    sealed class Check {
        data class Available(val release: Release) : Check()
        data class UpToDate(val latest: Release?) : Check()
        data class Failed(val message: String, val needsToken: Boolean = false) : Check()
    }

    private val prefs = context.getSharedPreferences("updater", Context.MODE_PRIVATE)

    val currentVersionCode: Int get() = BuildConfig.VERSION_CODE
    val currentVersionName: String get() = BuildConfig.VERSION_NAME

    var autoCheck: Boolean
        get() = prefs.getBoolean("auto", true)
        set(value) = prefs.edit().putBoolean("auto", value).apply()

    var lastCheck: Long
        get() = prefs.getLong("last_check", 0L)
        set(value) = prefs.edit().putLong("last_check", value).apply()

    /**
     * Fertig geladene und geprüfte APK einer neueren Version (bleibt erhalten, bis sie installiert
     * ist – auch wenn die App zwischendurch in den Hintergrund ging oder neu aufgebaut wurde).
     */
    fun readyApk(): Pair<File, String>? {
        val path = prefs.getString("ready_path", null) ?: return null
        val code = prefs.getInt("ready_code", 0)
        val file = File(path)
        if (code <= currentVersionCode || !file.isFile) {
            // schon installiert oder Datei weg: aufräumen
            prefs.edit().remove("ready_path").remove("ready_code").remove("ready_name").apply()
            if (code <= currentVersionCode) file.delete()
            return null
        }
        return file to (prefs.getString("ready_name", null) ?: "")
    }

    internal fun markReady(file: File, release: Release) {
        prefs.edit()
            .putString("ready_path", file.path)
            .putInt("ready_code", release.versionCode)
            .putString("ready_name", release.versionName)
            .apply()
    }

    /** Version, zu der der Nutzer „Später“ gesagt hat (kein erneuter Hinweis beim Start). */
    var dismissedVersion: Int
        get() = prefs.getInt("dismissed", 0)
        set(value) = prefs.edit().putInt("dismissed", value).apply()

    // ------------------------------------------------------------------ Token (verschlüsselt)

    var token: String?
        get() = prefs.getString("token", null)?.let { runCatching { decrypt(it) }.getOrNull() }
        set(value) {
            if (value.isNullOrBlank()) prefs.edit().remove("token").apply()
            else prefs.edit().putString("token", encrypt(value.trim())).apply()
        }

    val hasToken: Boolean get() = prefs.contains("token")

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return gen.generateKey()
    }

    private fun encrypt(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val enc = c.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(c.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(enc, Base64.NO_WRAP)
    }

    private fun decrypt(stored: String): String {
        val (iv, data) = stored.split(":", limit = 2)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
        return String(c.doFinal(Base64.decode(data, Base64.NO_WRAP)), Charsets.UTF_8)
    }

    // ------------------------------------------------------------------ Prüfen

    suspend fun check(overrideToken: String? = null): Check = withContext(Dispatchers.IO) {
        var tok = overrideToken ?: token
        try {
            var conn = open("$API/repos/$REPO/releases?per_page=20", tok)
            var code = conn.responseCode
            if (tok != null && code in listOf(401, 403, 404)) {
                // Öffentliches Repository: ein Token ohne Rechte darauf soll nicht im Weg stehen.
                conn.disconnect()
                tok = null
                conn = open("$API/repos/$REPO/releases?per_page=20", null)
                code = conn.responseCode
            }
            if (code != 200) {
                conn.disconnect()
                return@withContext when (code) {
                    401 -> Check.Failed(context.getString(R.string.update_err_token_invalid), needsToken = true)
                    403 -> Check.Failed(
                        if (tok == null) context.getString(R.string.update_err_rate) else context.getString(R.string.update_err_token_rights),
                        needsToken = tok == null,
                    )
                    404 -> Check.Failed(
                        context.getString(if (tok == null) R.string.update_err_need_token else R.string.update_err_token_rights),
                        needsToken = true,
                    )
                    else -> Check.Failed(context.getString(R.string.update_err_http, code))
                }
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            lastCheck = System.currentTimeMillis()
            val latest = parse(JSONArray(body))
            if (latest != null && latest.versionCode > currentVersionCode) Check.Available(latest) else Check.UpToDate(latest)
        } catch (e: IOException) {
            Check.Failed(context.getString(R.string.update_err_network, e.message ?: e.javaClass.simpleName))
        } catch (e: Exception) {
            Check.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    /** Neuestes Release mit APK (Entwürfe und Vorabversionen ausgenommen). */
    private fun parse(arr: JSONArray): Release? {
        var best: Release? = null
        for (i in 0 until arr.length()) {
            val r = arr.getJSONObject(i)
            if (r.optBoolean("draft") || r.optBoolean("prerelease")) continue
            val tag = r.optString("tag_name")
            val m = TAG.matchEntire(tag) ?: continue
            val code = m.groupValues[2].toIntOrNull() ?: continue
            val asset = apk(r.optJSONArray("assets")) ?: continue
            val patch = patch(r.optJSONArray("assets"))
            if (best == null || code > best.versionCode) {
                best = Release(
                    versionCode = code,
                    versionName = m.groupValues[1],
                    title = r.optString("name").ifBlank { "OfficeDrax ${m.groupValues[1]}" },
                    notes = r.optString("body"),
                    apiAssetUrl = asset.optString("url"),
                    size = asset.optLong("size"),
                    pageUrl = r.optString("html_url"),
                    patchUrl = patch?.optString("url")?.takeIf { it.isNotBlank() },
                    patchSize = patch?.optLong("size") ?: 0,
                )
            }
        }
        return best
    }

    private fun apk(assets: JSONArray?): JSONObject? {
        if (assets == null) return null
        var fallback: JSONObject? = null
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            val name = a.optString("name")
            if (name == "OfficeDrax.apk") return a
            if (name.endsWith(".apk") && fallback == null) fallback = a
        }
        return fallback
    }

    /** Patch von genau der installierten Version: „OfficeDrax-delta-from-<versionCode>.odpatch“. */
    private fun patch(assets: JSONArray?): JSONObject? {
        if (assets == null) return null
        val name = "OfficeDrax-delta-from-$currentVersionCode.odpatch"
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            if (a.optString("name") == name) return a
        }
        return null
    }

    // ------------------------------------------------------------------ Laden

    /**
     * Update laden. Gibt es ein Delta-Update von der installierten Version, werden nur die
     * Änderungen geladen und mit der installierten APK zur neuen APK zusammengesetzt (Byte für
     * Byte, geprüft per SHA-256). Klappt das nicht, wird wie bisher die ganze APK geladen.
     * [onProgress] meldet Fortschritt als (erledigt, gesamt).
     */
    suspend fun download(release: Release, onProgress: (Long, Long) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val target = File(dir, "OfficeDrax-${release.versionName}.apk")
        release.patchUrl?.let { url ->
            val delta = runCatching {
                val patch = File(dir, "update.odpatch")
                // Fortschritt: Laden 0–30 %, Zusammensetzen 30–100 %
                fetch(url, patch, release.patchSize) { d, t -> onProgress(d * 300 / maxOf(t, 1L), 1000) }
                applyPatch(patch, target) { w, t -> onProgress(300 + w * 700 / maxOf(t, 1L), 1000) }
                patch.delete()
                verify(target, release)
            }
            if (delta.isSuccess) return@withContext target
            android.util.Log.w("OfficeDraxUpdate", "Delta-Update fehlgeschlagen, lade die ganze APK", delta.exceptionOrNull())
            dir.listFiles()?.forEach { it.delete() }
        }
        fetch(release.apiAssetUrl, target, release.size, onProgress)
        verify(target, release)
        target
    }

    /**
     * Release-Asset laden. GitHub leitet die Asset-Adresse auf einen zeitlich begrenzten
     * Download-Link um; dorthin wird das Token nicht mitgeschickt.
     */
    private fun fetch(assetUrl: String, target: File, expected: Long, onProgress: (Long, Long) -> Unit) {
        var conn = open(assetUrl, token, accept = "application/octet-stream", follow = false)
        if (conn.responseCode in listOf(401, 403, 404) && token != null) {
            conn.disconnect()
            conn = open(assetUrl, null, accept = "application/octet-stream", follow = false)
        }
        var hops = 0
        while (conn.responseCode in 300..399 && hops++ < 5) {
            val next = conn.getHeaderField("Location") ?: break
            conn.disconnect()
            conn = open(next, null, accept = "application/octet-stream", follow = true)
        }
        if (conn.responseCode != 200) {
            val code = conn.responseCode
            conn.disconnect()
            throw IOException(context.getString(R.string.update_err_http, code))
        }
        val total = conn.contentLengthLong.takeIf { it > 0 } ?: expected
        conn.inputStream.use { input ->
            target.outputStream().use { out ->
                val buf = ByteArray(256 * 1024)
                var done = 0L
                var lastReport = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    done += n
                    if (done - lastReport > 512 * 1024) {
                        lastReport = done
                        onProgress(done, total)
                    }
                }
                onProgress(done, total)
            }
        }
        conn.disconnect()
    }

    /**
     * Delta-Update anwenden (Format siehe scripts/make-delta.py): Bereiche aus der installierten
     * APK kopieren, neue Bytes aus dem Patch übernehmen; am Ende Größe und SHA-256 prüfen.
     * [requireFrom] = installierte Version, für die der Patch gebaut sein muss (null = nicht prüfen).
     */
    internal fun applyPatch(
        patch: File,
        target: File,
        requireFrom: Int? = currentVersionCode,
        onProgress: (Long, Long) -> Unit,
    ): String {
        val corrupt = IOException(context.getString(R.string.update_err_corrupt))
        val base = File(context.applicationInfo.sourceDir)
        return DataInputStream(BufferedInputStream(GZIPInputStream(patch.inputStream(), 1 shl 16), 1 shl 16)).use { p ->
            val magic = ByteArray(4)
            p.readFully(magic)
            if (String(magic, Charsets.US_ASCII) != "ODP1") throw corrupt
            val head = ByteArray(p.readInt())
            p.readFully(head)
            val meta = JSONObject(String(head, Charsets.UTF_8))
            if (requireFrom != null && meta.optInt("from") != requireFrom) throw corrupt
            val size = meta.getLong("size")
            val sha = meta.getString("sha256")
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(1 shl 20)
            var written = 0L
            var lastReport = 0L
            RandomAccessFile(base, "r").use { old ->
                BufferedOutputStream(FileOutputStream(target), 1 shl 20).use { out ->
                    loop@ while (true) {
                        when (p.readUnsignedByte()) {
                            'C'.code -> {
                                old.seek(p.readLong())
                                var len = p.readLong()
                                while (len > 0) {
                                    val n = old.read(buf, 0, minOf(len, buf.size.toLong()).toInt())
                                    if (n < 0) throw corrupt
                                    out.write(buf, 0, n)
                                    md.update(buf, 0, n)
                                    len -= n
                                    written += n
                                }
                            }
                            'L'.code -> {
                                var len = p.readLong()
                                while (len > 0) {
                                    val n = p.read(buf, 0, minOf(len, buf.size.toLong()).toInt())
                                    if (n < 0) throw corrupt
                                    out.write(buf, 0, n)
                                    md.update(buf, 0, n)
                                    len -= n
                                    written += n
                                }
                            }
                            'E'.code -> break@loop
                            else -> throw corrupt
                        }
                        if (written - lastReport > 4L * 1024 * 1024) {
                            lastReport = written
                            onProgress(written, size)
                        }
                    }
                }
            }
            onProgress(written, size)
            val got = md.digest().joinToString("") { "%02x".format(it) }
            if (written != size || got != sha) {
                target.delete()
                throw corrupt
            }
            got
        }
    }

    /** Nur eine echte, neuere OfficeDrax-APK mit derselben Signatur akzeptieren. */
    private fun verify(file: File, release: Release) {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
        val archive = pm.getPackageArchiveInfo(file.path, flags)
            ?: throw IOException(context.getString(R.string.update_err_corrupt))
        if (archive.packageName != context.packageName) throw IOException(context.getString(R.string.update_err_corrupt))
        val code = if (Build.VERSION.SDK_INT >= 28) archive.longVersionCode.toInt() else @Suppress("DEPRECATION") archive.versionCode
        if (code <= currentVersionCode) throw IOException(context.getString(R.string.update_err_not_newer))
        val installed = if (Build.VERSION.SDK_INT >= 33) {
            pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION") pm.getPackageInfo(context.packageName, flags)
        }
        if (signatures(archive) != signatures(installed)) throw IOException(context.getString(R.string.update_err_signature))
        if (release.versionCode != code) {
            // Nur zur Info – die Datei ist trotzdem neuer und korrekt signiert.
            android.util.Log.w("OfficeDraxUpdate", "Release ${release.versionCode}, APK $code")
        }
    }

    private fun signatures(info: PackageInfo): Set<String> {
        val sigs = if (Build.VERSION.SDK_INT >= 28) {
            info.signingInfo?.let { if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory }
        } else {
            @Suppress("DEPRECATION") info.signatures
        } ?: return emptySet()
        val md = MessageDigest.getInstance("SHA-256")
        return sigs.map { s -> md.digest(s.toByteArray()).joinToString("") { "%02x".format(it) } }.toSet()
    }

    /** CI: Download-Adresse auflösen, ohne die Datei zu laden (Antwortcode der Umleitung). */
    suspend fun probeDownload(release: Release, tok: String?): Int = withContext(Dispatchers.IO) {
        runCatching {
            val conn = open(release.apiAssetUrl, tok, accept = "application/octet-stream", follow = false)
            val code = conn.responseCode
            conn.disconnect()
            code
        }.getOrDefault(-1)
    }

    // ------------------------------------------------------------------ Installieren

    /** Darf OfficeDrax Apps installieren? (Einstellung „Unbekannte Apps installieren“) */
    fun canInstall(): Boolean =
        Build.VERSION.SDK_INT < 26 || context.packageManager.canRequestPackageInstalls()

    fun installPermissionIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))

    fun installIntent(apk: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    // ------------------------------------------------------------------ HTTP

    private fun open(url: String, tok: String?, accept: String = "application/vnd.github+json", follow: Boolean = true): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 30000
        conn.instanceFollowRedirects = follow
        conn.setRequestProperty("Accept", accept)
        conn.setRequestProperty("User-Agent", "OfficeDrax-Updater")
        if (url.startsWith(API)) {
            conn.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            if (!tok.isNullOrBlank()) conn.setRequestProperty("Authorization", "Bearer $tok")
        }
        return conn
    }

    companion object {
        /** Öffentliches Repository der App (früher im privaten Repo „irondrax.github.io“). */
        const val REPO = "irondrax/OfficeDrax"
        const val RELEASES_PAGE = "https://github.com/$REPO/releases"
        const val TOKEN_PAGE = "https://github.com/settings/personal-access-tokens/new"
        private const val API = "https://api.github.com"
        private const val KEY_ALIAS = "officedrax-updater"
        /** „v1.0.25“ oder „officedrax-v1.0.25“ → Gruppe 1 = „1.0.25“, Gruppe 2 = Build-Nummer 25 (= versionCode). */
        private val TAG = Regex("(?:officedrax-)?v(\\d+\\.\\d+\\.(\\d+))")

        /** Automatische Prüfung höchstens alle 12 Stunden. */
        const val AUTO_INTERVAL_MS = 12L * 60 * 60 * 1000
    }
}
