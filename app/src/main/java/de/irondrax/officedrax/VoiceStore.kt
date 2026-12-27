package de.irondrax.officedrax

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Die Stimme zum Vorlesen („Supertonic 3“, spricht Deutsch und Englisch). Sie liegt nicht in der
 * APK: Beim ersten Vorlesen lädt die App sie nach Rückfrage einmalig herunter (geprüft per SHA-256, siehe checksum.txt im Release tts-models);
 * danach entsteht die Sprache komplett auf dem Gerät.
 */
object VoiceStore {
    private const val NAME = "sherpa-onnx-supertonic-3-tts-int8-2026-05-11"
    private const val URL_ = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/$NAME.tar.bz2"
    private const val SHA256 = "82fa96f91c4ef8abaae3a14a3f4153facf88bed821d1f7331cec2700f432c427"
    const val DOWNLOAD_BYTES = 128_774_318L
    private const val UNPACKED_BYTES = 146_000_000L

    /** Dateien, die gebraucht werden – alles andere im Archiv wird übergangen. */
    private val FILES = setOf(
        "duration_predictor.int8.onnx", "text_encoder.int8.onnx", "vector_estimator.int8.onnx", "vocoder.int8.onnx",
        "tts.json", "unicode_indexer.bin", "voice.bin", "LICENSE",
    )

    /** Anzahl der Stimmen: 0–4 weiblich, 5–9 männlich. */
    const val VOICES = 10

    sealed class State {
        object Idle : State()
        data class Loading(val done: Long, val total: Long) : State()
        object Unpacking : State()
        object Ready : State()
        data class Failed(val message: String) : State()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state
    private var job: Job? = null

    private fun root(context: Context) = File(context.filesDir, "voice")
    fun dir(context: Context) = File(root(context), NAME)

    /** Der Ordner entsteht erst ganz am Ende durch Umbenennen – ist er da, ist er vollständig. */
    fun installed(context: Context): Boolean = dir(context).isDirectory

    fun installedBytes(context: Context): Long = root(context).walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun delete(context: Context) {
        cancel()
        root(context).deleteRecursively()
        _state.value = State.Idle
    }

    fun cancel() {
        job?.cancel()
        job = null
        if (_state.value !is State.Ready) _state.value = State.Idle
    }

    fun start(context: Context) {
        if (job?.isActive == true) return
        val app = context.applicationContext
        if (installed(app)) {
            _state.value = State.Ready
            return
        }
        _state.value = State.Loading(0, DOWNLOAD_BYTES)
        job = scope.launch {
            try {
                val archive = File(root(app).apply { mkdirs() }, "$NAME.part")
                if (app.filesDir.usableSpace < DOWNLOAD_BYTES - archive.length() + UNPACKED_BYTES + (50L shl 20)) {
                    throw IOException(app.getString(R.string.voice_no_space))
                }
                download(archive) { done ->
                    ensureActive()
                    _state.value = State.Loading(done, DOWNLOAD_BYTES)
                }
                _state.value = State.Unpacking
                unpack(archive, app) { ensureActive() }
                archive.delete()
                _state.value = State.Ready
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                DiagLog.note("Stimme nicht geladen", e.message ?: e.javaClass.simpleName)
                _state.value = State.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    /** Lädt das Archiv; ein abgebrochener Download wird fortgesetzt. */
    private fun download(target: File, progress: (Long) -> Unit) {
        if (target.length() > DOWNLOAD_BYTES) target.delete()
        if (target.length() < DOWNLOAD_BYTES) {
            val conn = URL(URL_).openConnection() as HttpURLConnection
            conn.connectTimeout = 15000
            conn.readTimeout = 30000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", "OfficeDrax")
            val have = target.length()
            if (have > 0) conn.setRequestProperty("Range", "bytes=$have-")
            try {
                val code = conn.responseCode
                if (code != 200 && code != 206) throw IOException("HTTP $code")
                RandomAccessFile(target, "rw").use { out ->
                    var done = if (code == 206) have else 0L
                    out.setLength(done)
                    out.seek(done)
                    var shown = 0L
                    conn.inputStream.use { input ->
                        val buf = ByteArray(1 shl 16)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            done += n
                            if (done > DOWNLOAD_BYTES) throw IOException("Unerwartete Größe")
                            out.write(buf, 0, n)
                            if (done - shown > 500_000) {
                                shown = done
                                progress(done)
                            }
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }
        }
        val md = MessageDigest.getInstance("SHA-256")
        target.inputStream().use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        if (md.digest().joinToString("") { "%02x".format(it) } != SHA256) {
            // Unvollständig: beim nächsten Versuch fortsetzen; volle Länge, aber falsch: neu laden
            if (target.length() >= DOWNLOAD_BYTES) target.delete()
            throw IOException("Download unvollständig")
        }
    }

    private fun unpack(archive: File, context: Context, check: () -> Unit) {
        val tmp = File(root(context), "$NAME.tmp")
        tmp.deleteRecursively()
        tmp.mkdirs()
        val missing = FILES.toMutableSet()
        TarArchiveInputStream(BZip2CompressorInputStream(archive.inputStream().buffered(1 shl 16))).use { tar ->
            while (true) {
                val entry = tar.nextTarEntry ?: break
                // Nur bekannte Namen: nichts aus dem Archiv bestimmt den Ort der Datei
                val name = entry.name.substringAfterLast('/')
                if (entry.isDirectory || !missing.remove(name)) continue
                File(tmp, name).outputStream().use { out ->
                    val buf = ByteArray(1 shl 16)
                    while (true) {
                        val n = tar.read(buf)
                        if (n < 0) break
                        check()
                        out.write(buf, 0, n)
                    }
                }
            }
        }
        if (missing.isNotEmpty() || !tmp.renameTo(dir(context))) throw IOException("Stimme unvollständig")
    }
}
