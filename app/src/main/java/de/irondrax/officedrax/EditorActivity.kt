package de.irondrax.officedrax

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Message
import android.print.PrintManager
import android.provider.OpenableColumns
import android.util.Base64
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.snackbar.Snackbar
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class EditorActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_NEW_KIND = "de.irondrax.officedrax.NEW_KIND"
        const val EXTRA_AUTOTEST = "de.irondrax.officedrax.AUTOTEST"

        /** Aufruf aus „Als Standard-App festlegen“: nur die Auswahl übernehmen, nichts öffnen. */
        const val EXTRA_SETUP_DEFAULT = "de.irondrax.officedrax.SETUP_DEFAULT"

        /** Nur für den CI-Test: Design „FARBE:ERSCHEINUNGSBILD“ setzen, z. B. VIOLET:DARK. */
        const val EXTRA_TEST_DESIGN = "de.irondrax.officedrax.TEST_DESIGN"

        /** Automatische Sicherung mit dieser Kennung wiederherstellen (siehe [RecoveryStore]). */
        const val EXTRA_RECOVERY = "de.irondrax.officedrax.RECOVERY"

        /** Zusammen mit [EXTRA_RECOVERY]: keine Sicherung nach Absturz, sondern Scan oder ältere Version. */
        const val EXTRA_ORIGIN = "de.irondrax.officedrax.ORIGIN"
        const val ORIGIN_SCAN = "scan"
        const val ORIGIN_VERSION = "version"

        private const val SNAPSHOT_CHECK_MS = 5_000L
        private const val SNAPSHOT_MIN_MS = 20_000L
        private const val SNAPSHOT_URGENT_MS = 120_000L
        private const val TAG = "OfficeDrax"
        private const val TEST_TAG = "OfficeDraxTest"

        fun openIntent(context: Context, uri: Uri): Intent =
            Intent(context, EditorActivity::class.java)
                .setAction(Intent.ACTION_VIEW)
                .setData(uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)

        fun newIntent(context: Context, kind: DocKind): Intent =
            Intent(context, EditorActivity::class.java).putExtra(EXTRA_NEW_KIND, kind.name)

        fun recoverIntent(context: Context, id: String): Intent =
            Intent(context, EditorActivity::class.java).putExtra(EXTRA_RECOVERY, id)

        /** Neues, noch nicht gespeichertes Dokument aus dem [RecoveryStore] öffnen. */
        fun copyIntent(context: Context, id: String, origin: String): Intent = recoverIntent(context, id).putExtra(EXTRA_ORIGIN, origin)
    }

    /** Eine vom Editor gelieferte Datei (Speichern, PDF, Download …). */
    private class Transfer(
        val id: String,
        val name: String,
        val mime: String,
        val purpose: String,
        val extra: JSONObject,
        val file: File,
    ) {
        @Volatile
        var out: OutputStream? = null
        val ext: String get() = Formats.ext(name)
    }

    private lateinit var prefs: Prefs
    private lateinit var recents: RecentStore
    private lateinit var server: AppServer
    private lateinit var webView: WebView
    private lateinit var appBar: AppBarLayout
    private lateinit var toolbar: MaterialToolbar
    private lateinit var progress: LinearProgressIndicator
    private lateinit var overlay: View
    private lateinit var overlayText: TextView

    private lateinit var kind: DocKind
    private var docUri: Uri? = null
    private var docName = "Dokument.docx"
    private var currentSource: AppServer.Source? = null
    private var editorName = docName
    private var dirty = false
    private var opened = false
    private var readOnly = false

    /** Apple Pages: nur Ansicht; Speichern nur als neue Word-/PDF-Datei. */
    private var viewOnly = false

    /** Word: Mobilansicht an (Lesemodus der Engine, das Dokument bleibt unverändert). */
    private var mobileView = false
    private var fullscreen = false
    private lateinit var fullscreenInfo: View
    private var jsErrorsNoted = 0

    /** Dateiname (mit und ohne Endung) – kommt nie in den Fehlerbericht. */
    private fun privateNames(): List<String> =
        if (docName.isBlank()) emptyList() else listOf(docName, Formats.baseName(docName))
    private var batteryReceiver: BroadcastReceiver? = null
    private var canUndo = false
    private var canRedo = false
    private var viewFormat = "docx"
    private var busy = false
    private var closeAfterSave = false
    private var rendererDead = false

    /** Passwort des Dokuments: Beim Speichern wird die Datei damit wieder verschlüsselt. */
    private var password: String? = null
    private var autotest: String? = null
    private var autotestStage = 0
    private var createdAt = 0L

    // Automatische Sicherung (RecoveryStore)
    private lateinit var recovery: RecoveryStore
    private var recoveryId = ""
    private var recoveredVia: String? = null
    private var snapshotRunning = false
    private var snapshotStarted = 0L
    private var snapshotNextAt = 0L

    /** Seit der letzten Sicherung geändert (und seit wann). */
    private var snapshotNeeded = false
    private var changedSince = 0L

    private val transfers = ConcurrentHashMap<String, Transfer>()
    private val requestSeq = AtomicInteger(0)
    private var pendingCreate: Transfer? = null
    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null

    private val createDocumentLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val transfer = pendingCreate ?: return@registerForActivityResult
            pendingCreate = null
            val uri = result.data?.data
            if (result.resultCode == Activity.RESULT_OK && uri != null) {
                lifecycleScope.launch { finishCreate(transfer, uri) }
            } else {
                setBusy(false)
                closeAfterSave = false
                if (transfer.purpose == "download") sendResult(transfer.id, false)
                transfer.file.delete()
            }
        }

    private val signatures by lazy { SignatureStore(this) }

    /** Vorlesen: Leiste unten, Stimme laden, Markierung im Dokument. */
    private val speech by lazy {
        SpeechBar(
            this, prefs, recoveryId,
            title = { Formats.baseName(docName) },
            language = { Locale.getDefault().language },
            command = { action, index ->
                if (!stopped || action != "follow") {
                    sendCommand(JSONObject().put("cmd", "speech").put("action", action).put("index", index))
                }
            },
        )
    }

    /** Unterschrift aus einer Bilddatei (PNG, JPG, WebP …) importieren. */
    private val signatureImageLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) importSignature(uri)
        }

    private val fileChooserLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val callback = fileChooserCallback ?: return@registerForActivityResult
            fileChooserCallback = null
            val data = result.data
            val uris = mutableListOf<Uri>()
            if (result.resultCode == Activity.RESULT_OK && data != null) {
                val clip = data.clipData
                if (clip != null) {
                    for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { uris.add(it) }
                } else {
                    data.data?.let { uris.add(it) }
                }
            }
            callback.onReceiveValue(if (uris.isEmpty()) null else uris.toTypedArray())
        }

    // ------------------------------------------------------------------ Lebenszyklus

    override fun onCreate(savedInstanceState: Bundle?) {
        prefs = Prefs(this)
        // CI: „ERSCHEINUNGSBILD[:MOBILE]“
        intent.getStringExtra(EXTRA_TEST_DESIGN)?.split(':')?.takeIf { it.isNotEmpty() }?.let { parts ->
            prefs.appearance = parts[0]
            prefs.mobileView = parts.getOrNull(1) == "MOBILE"
            Design.applyNightMode(prefs)
        }
        Design.applyTo(this, prefs)
        mobileView = savedInstanceState?.getBoolean("mobileView") ?: prefs.mobileView
        super.onCreate(savedInstanceState)
        if (intent.hasExtra(EXTRA_SETUP_DEFAULT)) {
            // Die Wahl im Dialog „Öffnen mit“ ist damit gespeichert; zurück zur Startseite.
            finish()
            return
        }
        recovery = RecoveryStore.of(this)
        recoveryId = savedInstanceState?.getString("recoveryId")
            ?: intent.getStringExtra(EXTRA_RECOVERY)?.takeIf { recovery.get(it) != null }
            ?: java.util.UUID.randomUUID().toString()
        RecoveryStore.live.add(recoveryId)
        cleanTransfers()
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        setContentView(R.layout.activity_editor)

        recents = RecentStore(this)
        server = AppServer(applicationContext)
        // Vorbereitete WebView der Startseite übernehmen (schnellerer Start), sonst neu anlegen
        webView = WebViewWarmup.take(this) ?: OfficeWebView(this)
        webView.id = R.id.webView
        findViewById<ViewGroup>(R.id.webViewHost).addView(
            webView,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        appBar = findViewById(R.id.appBar)
        toolbar = findViewById(R.id.toolbar)
        progress = findViewById(R.id.progress)
        overlay = findViewById(R.id.loadingOverlay)
        overlayText = findViewById(R.id.loadingText)

        createdAt = android.os.SystemClock.elapsedRealtime()
        autotest = intent.getStringExtra(EXTRA_AUTOTEST)
        PDFBoxResourceLoader.init(applicationContext)

        fullscreenInfo = findViewById(R.id.fullscreenInfo)
        val root = findViewById<View>(R.id.root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            appBar.updatePadding(top = bars.top)
            // Vollbild: Titelleiste weg – oben eine schmale Info-Leiste in der Dokumentfarbe, so hoch
            // wie die Kamera-Aussparung (mindestens 28 dp)
            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            fullscreenInfo.updateLayoutParams<ViewGroup.LayoutParams> {
                height = maxOf(cutout.top, (28 * resources.displayMetrics.density).toInt())
            }
            v.updatePadding(left = bars.left, right = bars.right, bottom = maxOf(bars.bottom, ime.bottom), top = 0)
            WindowInsetsCompat.CONSUMED
        }

        toolbar.inflateMenu(R.menu.menu_editor)
        toolbar.setOnMenuItemClickListener { onMenuItem(it.itemId); true }
        toolbar.setNavigationOnClickListener { attemptClose() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = if (fullscreen) setFullscreen(false) else attemptClose()
        })
        findViewById<View>(R.id.fullscreenToggle).setOnClickListener { setFullscreen(!fullscreen) }

        setupWebView()
        if (!openRecovery(savedInstanceState) && !openFromIntent(intent)) {
            finish()
            return
        }
        applyKindStyle()
        updateUi()
        startSnapshots()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (!::kind.isInitialized) return
        outState.putString("recoveryId", recoveryId)
        outState.putBoolean("mobileView", mobileView)
        outState.putString("docUri", docUri?.toString())
        outState.putString("docName", docName)
    }

    // ------------------------------------------------------------------ Automatische Sicherung

    private fun startSnapshots() {
        lifecycleScope.launch {
            while (true) {
                delay(SNAPSHOT_CHECK_MS)
                val now = android.os.SystemClock.elapsedRealtime()
                // In einer Tipp-Pause sichern; wer lange durchschreibt, bei der ersten kurzen
                if (now >= snapshotNextAt) snapshot(if (now - changedSince > SNAPSHOT_URGENT_MS) 800 else 3000)
            }
        }
    }

    /** Aktuellen Stand sichern, wenn seit [idleMs] nicht getippt wurde. true = Sicherung angestoßen. */
    private fun snapshot(idleMs: Int): Boolean {
        if (!snapshotNeeded || snapshotRunning || busy || !opened || viewOnly || rendererDead) return false
        snapshotNeeded = false
        snapshotRunning = true
        snapshotStarted = android.os.SystemClock.elapsedRealtime()
        sendCommand(
            JSONObject().put("cmd", "save").put("purpose", "recovery").put("id", nextId("rec"))
                .put("ext", Formats.saveExtFor(Formats.ext(docName))).put("idle", idleMs),
        )
        return true
    }

    private fun snapshotDone(ok: Boolean) {
        val now = android.os.SystemClock.elapsedRealtime()
        snapshotRunning = false
        if (ok) {
            // Große Dokumente seltener sichern
            snapshotNextAt = now + maxOf(SNAPSHOT_MIN_MS, (now - snapshotStarted) * 10)
        } else {
            snapshotNeeded = dirty
        }
        if (stopped) pauseWebView()
    }

    private fun snapshotComplete(t: Transfer) {
        // Inzwischen gespeichert oder verworfen: Sicherung nicht mehr nötig
        val ok = dirty && !isFinishing && recovery.put(recoveryId, docName, docUri?.toString(), t.ext, t.file)
        if (t.extra.optBoolean("dirty")) markChanged()
        if (autotest != null) Log.i(TEST_TAG, "OFFICEDRAX_AUTOTEST recovery-saved ok=$ok")
        t.file.delete()
        snapshotDone(ok)
    }

    private fun markChanged() {
        if (!snapshotNeeded) changedSince = android.os.SystemClock.elapsedRealtime()
        snapshotNeeded = true
    }

    /** Vor dem Schreiben bzw. der Ortswahl: Stand sichern, falls die App dabei beendet wird. */
    private fun keepForRecovery(t: Transfer) {
        if (!dirty || t.ext != Formats.saveExtFor(Formats.ext(docName))) return
        runCatching {
            val copy = File(transferDir(), "keep-${System.nanoTime()}.bin")
            t.file.copyTo(copy)
            recovery.put(recoveryId, docName, docUri?.toString(), t.ext, copy)
        }
    }

    /** Nach Absturz oder Neustart: gesicherten Stand als ungespeichertes Dokument öffnen. */
    private fun openRecovery(state: Bundle?): Boolean {
        val entry = recovery.get(recoveryId)
        if (entry != null) {
            val k = Formats.kindOf(entry.name) ?: return false
            kind = k
            docUri = entry.uri?.let { Uri.parse(it) }
            docName = entry.name
            // Eine nur angesehene ältere Version muss niemand speichern
            dirty = state != null || intent.getStringExtra(EXTRA_ORIGIN) != ORIGIN_VERSION
            recoveredVia = if (state != null) "neustart" else "liste"
            openSource(AppServer.Source.LocalFile(entry.file), Formats.baseName(entry.name) + "." + entry.ext)
            return true
        }
        // Unter neuem Namen gespeichert und von Android neu aufgebaut: diese Datei statt der ursprünglichen
        val uri = state?.getString("docUri") ?: return false
        val name = state.getString("docName") ?: return false
        kind = Formats.kindOf(name) ?: return false
        docUri = Uri.parse(uri)
        docName = name
        setViewOnly(name)
        openSource(AppServer.Source.Content(Uri.parse(uri)), name)
        return true
    }

    private fun transferDir() = File(cacheDir, "transfers/$recoveryId").apply { mkdirs() }

    /** Reste beendeter Editoren löschen – nicht die anderer, gerade offener Dokumente. */
    private fun cleanTransfers() {
        File(cacheDir, "transfers").listFiles()?.forEach { if (it.name !in RecoveryStore.live) it.deleteRecursively() }
    }

    /**
     * Akku: Ist der Editor nicht zu sehen (andere App, Bildschirm aus), die WebView anhalten – die
     * Seite gilt dann als verborgen, Animationen und die wiederkehrenden Prüfungen ruhen. Läuft gerade
     * ein Speichervorgang, bleibt sie aktiv, damit er nicht gebremst wird.
     */
    private var webViewPaused = false
    private var stopped = false

    private fun pauseWebView() {
        if (::webView.isInitialized && !rendererDead && !busy && !webViewPaused) {
            webView.onPause()
            webViewPaused = true
        }
    }

    override fun onStop() {
        super.onStop()
        stopped = true
        // Im Hintergrund kann Android die App jederzeit beenden: vorher sichern, dann erst anhalten
        if (snapshot(0) || snapshotRunning) webView.postDelayed({ if (stopped) pauseWebView() }, 30_000)
        else pauseWebView()
    }

    override fun onStart() {
        super.onStart()
        stopped = false
        if (webViewPaused && ::webView.isInitialized && !rendererDead) webView.onResume()
        webViewPaused = false
        if (opened) speech.follow()
    }

    override fun onResume() {
        super.onResume()
        // Nach dem Zurückkehren (z. B. aus „Speichern unter“ oder einer anderen App) neu zeichnen:
        // Android kann im Hintergrund den Inhalt der Zeichenflächen verwerfen.
        if (::webView.isInitialized && opened && !rendererDead) {
            webView.postDelayed({ sendCommand(JSONObject().put("cmd", "repaint")) }, 150)
        }
    }

    override fun onDestroy() {
        fileChooserCallback?.onReceiveValue(null)
        fileChooserCallback = null
        if (::webView.isInitialized && !rendererDead) {
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.destroy()
        }
        if (::webView.isInitialized) speech.release()
        if (recoveryId.isNotEmpty()) {
            File(cacheDir, "transfers/$recoveryId").deleteRecursively()
            RecoveryStore.live.remove(recoveryId)
        }
        stopBatteryUpdates()
        super.onDestroy()
    }

    // ------------------------------------------------------------------ Öffnen

    private fun openFromIntent(intent: Intent): Boolean {
        intent.getStringExtra(EXTRA_NEW_KIND)?.let { name ->
            kind = runCatching { DocKind.valueOf(name) }.getOrDefault(DocKind.WORD)
            docUri = null
            docName = "${kind.defaultName}.${kind.defaultExt}"
            val asset = if (autotest == "fixture") {
                docName = "Beispiel.${kind.defaultExt}"
                "officedrax/test/sample.${kind.defaultExt}"
            } else if (autotest == "pages") {
                docName = "Beispiel.pages"
                "officedrax/test/sample.pages"
            } else if (autotest == "locked") {
                docName = "Beispiel.${kind.defaultExt}"
                "officedrax/test/locked.${kind.defaultExt}"
            } else if (autotest == "variant") {
                // Testet Varianten wie DOCM/XLTX/PPSX (Öffnen unter Grundendung, Speichern als OOXML).
                val ext = when (kind) {
                    DocKind.WORD -> "docm"
                    DocKind.CELL -> "xltx"
                    DocKind.SLIDE -> "ppsx"
                    DocKind.PDF -> "pdf"
                }
                docName = "Beispiel.$ext"
                "officedrax/test/sample.$ext"
            } else {
                "officedrax/templates/blank.${kind.defaultExt}"
            }
            setViewOnly(docName)
            if (autotest == "locked") openSource(AppServer.Source.Asset(asset), docName)
            else loadEditor(AppServer.Source.Asset(asset), docName)
            return true
        }

        val uri: Uri = when (intent.action) {
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            else -> intent.data
        } ?: return false

        var name = queryDisplayName(uri) ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Dokument"
        if (!Formats.isSupported(name)) {
            // Manche Apps liefern keinen Anzeigenamen, aber die Endung steht im Pfad.
            val fromPath = uri.lastPathSegment?.substringAfterLast('/')
            if (fromPath != null && Formats.isSupported(fromPath)) name = fromPath
        }
        if (!Formats.isSupported(name)) {
            val ext = Formats.extOfMime(intent.type ?: runCatching { contentResolver.getType(uri) }.getOrNull())
            if (ext != null && Formats.kindOfExt(ext) != null) name = "$name.$ext"
        }
        val k = Formats.kindOf(name)
        if (k == null) {
            Toast.makeText(this, R.string.unsupported_file, Toast.LENGTH_LONG).show()
            return false
        }
        kind = k
        docUri = uri
        setViewOnly(name)
        docName = name
        persistPermission(uri)
        recents.touch(uri, name)
        openSource(AppServer.Source.Content(uri), name)
        return true
    }

    private fun setViewOnly(name: String) {
        viewOnly = Formats.isViewOnly(Formats.ext(name))
        if (viewOnly) readOnly = true
    }

    private fun persistPermission(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        } catch (_: Exception) {
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {
            }
        }
    }

    private fun queryDisplayName(uri: Uri): String? = try {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
        }
    } catch (_: Exception) {
        null
    }

    /** Datei öffnen; ist sie mit einem Passwort geschützt, erst danach fragen und sie entsperren. */
    private fun openSource(source: AppServer.Source, name: String) {
        showOverlay(R.string.loading_document)
        val ext = Formats.ext(name)
        lifecycleScope.launch {
            val copy = File(transferDir(), "locked-${System.nanoTime()}.bin")
            val state = withContext(Dispatchers.IO) {
                try {
                    if (!DocLock.suspicious(ext) { server.open(source) }) return@withContext DocLock.State.OPEN
                    (server.open(source) ?: return@withContext DocLock.State.OPEN).use { i -> copy.outputStream().use { i.copyTo(it) } }
                    DocLock.state(copy, ext)
                } catch (e: Exception) {
                    Log.w(TAG, "Schutzprüfung", e)
                    DocLock.State.OPEN // nicht lesbar: der Editor meldet es
                }
            }
            if (isFinishing || isDestroyed) return@launch
            when (state) {
                DocLock.State.OPEN -> {
                    copy.delete()
                    loadEditor(source, name)
                }
                DocLock.State.UNSUPPORTED -> {
                    copy.delete()
                    MaterialAlertDialogBuilder(this@EditorActivity)
                        .setTitle(R.string.password_open_title)
                        .setMessage(if (ext.startsWith("od")) R.string.password_unsupported_odf else R.string.password_unsupported)
                        .setPositiveButton(R.string.ok) { _, _ -> finish() }
                        .setCancelable(false)
                        .show()
                }
                DocLock.State.LOCKED -> unlock(copy, name, ext)
            }
        }
    }

    private fun unlock(locked: File, name: String, ext: String) {
        val plain = File(transferDir(), "offen-${System.nanoTime()}.bin")
        fun attempt(pw: String, done: (Boolean?) -> Unit) {
            lifecycleScope.launch {
                val r = withContext(Dispatchers.Default) {
                    try {
                        Result.success(DocLock.unlock(locked, plain, ext, pw))
                    } catch (e: Exception) {
                        Result.failure(e)
                    } catch (e: OutOfMemoryError) {
                        Result.failure(e)
                    }
                }
                if (isDestroyed) return@launch
                r.onFailure {
                    DiagLog.note("Entsperren fehlgeschlagen (.$ext)", it.toString(), privateNames())
                    done(null)
                    onHostEvent("openFailed", JSONObject().put("message", it.message ?: it.javaClass.simpleName))
                }.onSuccess { ok ->
                    done(ok)
                    if (ok) {
                        password = pw
                        locked.delete()
                        loadEditor(AppServer.Source.LocalFile(plain), name)
                    }
                }
            }
        }
        if (autotest == "locked") {
            attempt("test123") { Log.i(TEST_TAG, "OFFICEDRAX_AUTOTEST unlocked $it") }
            return
        }
        fun ask() = PasswordDialog.ask(this, docName, onCancel = { finish() }) { pw, result ->
            // Bei einem Fehler übernimmt dessen Meldung – das Eingabefenster schließt
            attempt(pw) { result(it != false) }
        }
        // Excel schützt „nur lesen“-Dateien mit einem festen, allgemein bekannten Passwort
        if (Formats.kindOfExt(ext) == DocKind.CELL) {
            attempt(DocLock.EXCEL_DEFAULT) { if (it == false) ask() }
        } else {
            ask()
        }
    }

    /** Passwort festlegen, ändern oder entfernen – wirkt ab dem nächsten Speichern. */
    private fun choosePassword() {
        if (!DocLock.canProtect(Formats.saveExtFor(Formats.ext(docName)))) {
            MaterialAlertDialogBuilder(this).setTitle(R.string.password_set_title)
                .setMessage(R.string.password_format).setPositiveButton(R.string.ok, null).show()
            return
        }
        fun changed(pw: String?, message: Int) {
            password = pw
            dirty = true
            markChanged()
            updateUi()
            snack(getString(message))
        }
        PasswordDialog.choose(
            this,
            onRemove = if (password == null) null else { { changed(null, R.string.password_removed) } },
        ) { changed(it, R.string.password_saved) }
    }

    /** Soll diese Datei vom Editor verschlüsselt werden? Drucken und Exporte in andere Formate nicht. */
    private fun needsLock(t: Transfer) = password != null && DocLock.canProtect(t.ext) &&
        (t.ext != "pdf" || kind == DocKind.PDF) &&
        t.purpose in setOf("save", "saveas", "pdf", "share", "download", "recovery")

    /** Lädt die Host-Seite, die den Editor startet und die Datei öffnet. */
    private fun loadEditor(source: AppServer.Source, fileName: String) {
        // Varianten (DOCM, PPSX, XLTX …) liest die Engine unter der Grundendung.
        val name = Formats.baseName(fileName) + "." + Formats.editorExt(Formats.ext(fileName))
        currentSource = source
        editorName = name
        opened = false
        showOverlay(R.string.loading_engine)
        val docPath = server.register(source)
        val url = Uri.parse("${AppServer.ORIGIN}/officedrax/host.html").buildUpon()
            .appendQueryParameter("doc", docPath)
            .appendQueryParameter("name", name)
            .appendQueryParameter("ro", if (readOnly) "1" else "0")
            .appendQueryParameter("lang", editorLanguage())
            // Design: Kopfzeilenfarbe und Oberfläche des Editors
            .appendQueryParameter("hc", Design.hex(Design.barColor(this, kind)))
            .appendQueryParameter("ui", Design.editorTheme(this, prefs))
            // Word: Mobilansicht (Text an die Bildschirmbreite umbrochen) – nur Darstellung
            .appendQueryParameter("mv", if (mobileView) "1" else "0")
            .appendQueryParameter("ah", if (prefs.autoHideToolbar) "1" else "0")
            .appendQueryParameter("cp", if (prefs.compactToolbar) "1" else "0")
            .appendQueryParameter("sp", if (prefs.spellCheck) "1" else "0")
            .apply { if (autotest != null) appendQueryParameter("dbg", "1") }
            .build()
        webView.loadUrl(url.toString())
    }

    private fun editorLanguage(): String {
        val locale = Locale.getDefault()
        return if (locale.country.isNullOrEmpty()) locale.language else "${locale.language}-${locale.country}"
    }

    // ------------------------------------------------------------------ WebView

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG || autotest != null)
        webView.setBackgroundColor(ContextCompat.getColor(this, R.color.editor_canvas))
        with(webView.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(true)
            mediaPlaybackRequiresUserGesture = true
            textZoom = 100
            useWideViewPort = true
            setSupportZoom(false) // Zoomen übernimmt der Editor selbst (zwei Finger)
            builtInZoomControls = false
            displayZoomControls = false
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(webView.settings, false)
        }
        webView.addJavascriptInterface(Bridge(), "OfficeDraxNative")
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            val script = InjectScript.load(assets)
            WebViewCompat.addDocumentStartJavaScript(webView, script, setOf(AppServer.ORIGIN))
        } else {
            Log.w(TAG, "DOCUMENT_START_SCRIPT nicht verfügbar – bitte Android System WebView aktualisieren")
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                server.handle(request.url)

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url
                if (url.host == AppServer.HOST || !request.isForMainFrame) return false
                openExternal(url)
                return true
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                onRendererGone()
                return true
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                val priority = when (message.messageLevel()) {
                    ConsoleMessage.MessageLevel.ERROR -> Log.ERROR
                    ConsoleMessage.MessageLevel.WARNING -> Log.WARN
                    else -> Log.INFO
                }
                Log.println(priority, "OfficeDraxJS", "${message.message()} (${message.sourceId()}:${message.lineNumber()})")
                // Skriptfehler für den Fehlerbericht (höchstens einige pro Dokument)
                if (priority == Log.ERROR && jsErrorsNoted < 12) {
                    jsErrorsNoted++
                    val src = message.sourceId().substringAfterLast('/').substringBefore('?')
                    DiagLog.note("Skriptfehler", "${message.message().take(240)} ($src:${message.lineNumber()})", privateNames())
                }
                return true
            }

            override fun onShowFileChooser(
                view: WebView,
                callback: ValueCallback<Array<Uri>>,
                params: FileChooserParams,
            ): Boolean {
                fileChooserCallback?.onReceiveValue(null)
                fileChooserCallback = callback
                val intent = try {
                    params.createIntent()
                } catch (_: Exception) {
                    Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                }
                if (params.mode == FileChooserParams.MODE_OPEN_MULTIPLE) {
                    intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }
                return try {
                    fileChooserLauncher.launch(intent)
                    true
                } catch (_: ActivityNotFoundException) {
                    fileChooserCallback = null
                    false
                }
            }

            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
                // Links aus Dokumenten (window.open) im externen Browser öffnen.
                val temp = WebView(this@EditorActivity)
                temp.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                        openExternal(request.url)
                        v.post { v.destroy() }
                        return true
                    }
                }
                val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                transport.webView = temp
                resultMsg.sendToTarget()
                return true
            }
        }
    }

    /**
     * Link im Dokument angetippt: öffnen (Browser bzw. Sprung im Dokument) oder bearbeiten.
     */
    private fun showLinkDialog(data: JSONObject) {
        if (isFinishing) return
        val url = data.optString("url").trim()
        val text = data.optString("text").trim()
        val internal = url.isEmpty()
        val target = when {
            !internal -> url
            // interne Namen wie „_top“ oder „_Toc123“ nicht anzeigen
            data.optString("target").let { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("_") } ->
                getString(R.string.link_in_document_named, data.optString("target"))
            else -> getString(R.string.link_in_document)
        }
        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(if (text.isNotEmpty() && text != url) text else getString(R.string.link_title))
            .setMessage(target)
            .setPositiveButton(R.string.link_open) { _, _ ->
                if (internal) {
                    sendCommand(JSONObject().put("cmd", "link").put("action", "follow"))
                } else {
                    openLink(url)
                }
            }
            .setNegativeButton(R.string.cancel, null)
        if (!readOnly && !viewOnly && !data.optBoolean("noedit")) {
            builder.setNeutralButton(R.string.link_edit) { _, _ ->
                sendCommand(JSONObject().put("cmd", "link").put("action", "edit"))
            }
        }
        builder.show()
    }

    /** Adresse aus einem Dokument im Browser (bzw. Mail-/Telefon-App) öffnen. */
    private fun openLink(raw: String) {
        // „www.beispiel.de“ ohne Schema → https; E-Mail-Adresse ohne „mailto:“ → mailto
        val fixed = when {
            Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(raw) -> raw
            Regex("^[^@\\s/]+@[^@\\s/]+\\.[a-zA-Z]{2,}$").matches(raw) -> "mailto:$raw"
            else -> "https://$raw"
        }
        val uri = Uri.parse(fixed)
        val scheme = uri.scheme?.lowercase()
        if (scheme !in setOf("http", "https", "mailto", "tel")) {
            Toast.makeText(this, R.string.link_unsupported, Toast.LENGTH_SHORT).show()
            return
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.link_no_app, Toast.LENGTH_SHORT).show()
        }
    }

    private fun openExternal(url: Uri) {
        val scheme = url.scheme?.lowercase() ?: return
        if (scheme !in setOf("http", "https", "mailto", "tel")) return
        try {
            startActivity(Intent(Intent.ACTION_VIEW, url).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (_: ActivityNotFoundException) {
        }
    }

    private fun onRendererGone() {
        rendererDead = true
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.destroy()
        if (autotest != null) Log.e(TEST_TAG, "OFFICEDRAX_AUTOTEST FAIL renderer-gone")
        DiagLog.note("Editor-Prozess beendet (.${if (::kind.isInitialized) Formats.ext(docName) else "?"})")
        if (isFinishing) return
        val saved = dirty && recovery.get(recoveryId) != null
        MaterialAlertDialogBuilder(this)
            .setMessage(
                when {
                    saved -> R.string.editor_crashed_recover
                    dirty -> R.string.editor_crashed
                    else -> R.string.editor_crashed_clean
                },
            )
            .setCancelable(false)
            .setPositiveButton(if (saved) R.string.recovery_restore else R.string.ok) { _, _ ->
                if (saved) {
                    startActivity(recoverIntent(this, recoveryId))
                    // Die Sicherung gehört jetzt dem neuen Fenster
                    recoveryId = ""
                }
                finish()
            }
            .setNeutralButton(R.string.diag_title) { _, _ ->
                DiagLog.show(this)
                finish()
            }
            .show()
    }

    // ------------------------------------------------------------------ Brücke JS ⇄ App

    inner class Bridge {
        /**
         * Tastatur öffnen, nachdem ins Dokument getippt wurde. Die Berührungen verarbeitet
         * OfficeDrax selbst (Scrollen, Zoomen …) – Android sieht dabei kein Tippen auf ein
         * Eingabefeld und blendet die Tastatur sonst nicht ein.
         */
        @JavascriptInterface
        fun showKeyboard() {
            runOnUiThread {
                if (!webView.hasFocus()) webView.requestFocus()
                WindowCompat.getInsetsController(window, webView).show(WindowInsetsCompat.Type.ime())
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                imm.showSoftInput(webView, 0)
                Log.i("OfficeDraxIme", "showKeyboard")
            }
        }

        /** Kurzes Vibrieren beim langen Drücken (Kontextmenü), wie in anderen Android-Apps. */
        @JavascriptInterface
        fun haptic() {
            runOnUiThread { webView.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS) }
        }

        @JavascriptInterface
        fun onEvent(type: String, json: String) {
            val data = parseJson(json)
            runOnUiThread { onHostEvent(type, data) }
        }

        @JavascriptInterface
        fun beginTransfer(id: String, name: String, mime: String, purpose: String, extra: String) {
            try {
                val dir = transferDir()
                val safeId = id.replace(Regex("[^A-Za-z0-9_-]"), "_")
                val file = File(dir, "$safeId-${System.nanoTime()}.bin")
                val transfer = Transfer(id, name, mime, purpose, parseJson(extra), file)
                transfer.out = BufferedOutputStream(FileOutputStream(file), 1 shl 16)
                transfers[id] = transfer
            } catch (e: Exception) {
                Log.e(TAG, "beginTransfer", e)
            }
        }

        @JavascriptInterface
        fun appendTransfer(id: String, base64: String) {
            try {
                transfers[id]?.out?.write(Base64.decode(base64, Base64.DEFAULT))
            } catch (e: Exception) {
                Log.e(TAG, "appendTransfer", e)
                transfers.remove(id)?.let { t ->
                    runCatching { t.out?.close() }
                    runOnUiThread { onTransferFailed(t, e.message ?: "I/O") }
                }
            }
        }

        @JavascriptInterface
        fun endTransfer(id: String) {
            val transfer = transfers.remove(id) ?: return
            try {
                transfer.out?.close()
                transfer.out = null
                runOnUiThread { onTransferComplete(transfer) }
            } catch (e: Exception) {
                runOnUiThread { onTransferFailed(transfer, e.message ?: "I/O") }
            }
        }
    }

    private fun parseJson(json: String?): JSONObject = try {
        JSONObject(json ?: "{}")
    } catch (_: Exception) {
        JSONObject()
    }

    private fun sendCommand(cmd: JSONObject) {
        if (rendererDead) return
        webView.evaluateJavascript("window.OfficeDrax&&OfficeDrax.cmd(${JSONObject.quote(cmd.toString())})", null)
    }

    private fun sendResult(id: String, ok: Boolean, message: String? = null) {
        sendCommand(JSONObject().put("cmd", "result").put("id", id).put("ok", ok).put("message", message ?: ""))
    }

    private fun onHostEvent(type: String, data: JSONObject) {
        when (type) {
            "editorReady", "opening" -> overlayText.setText(R.string.loading_document)
            "opened" -> {
                opened = true
                readOnly = data.optBoolean("readonly", readOnly)
                Log.i(TAG, "Dokument geöffnet nach ${android.os.SystemClock.elapsedRealtime() - createdAt} ms")
                lifecycleScope.launch {
                    // Dem Editor einen Moment zum Zeichnen geben, dann einblenden.
                    delay(120)
                    hideOverlay()
                }
                updateUi()
                if (viewOnly && autotest == null) snack(getString(R.string.pages_view_only))
                autotestNext()
            }
            "openFailed" -> {
                hideOverlay()
                val message = data.optString("message")
                Log.e(TAG, "Öffnen fehlgeschlagen: $message")
                if (autotest != null) Log.e(TEST_TAG, "OFFICEDRAX_AUTOTEST FAIL open $message")
                DiagLog.note("Öffnen fehlgeschlagen (.${Formats.ext(docName)})", message, privateNames())
                MaterialAlertDialogBuilder(this)
                    .setMessage(getString(R.string.open_failed, message))
                    .setPositiveButton(R.string.ok) { _, _ -> if (!opened) finish() }
                    .setNeutralButton(R.string.diag_title) { _, _ ->
                        DiagLog.show(this)
                        if (!opened) finish()
                    }
                    .setCancelable(false)
                    .show()
            }
            "dirty" -> if (data.optBoolean("dirty")) {
                markChanged()
                if (!dirty) {
                    dirty = true
                    updateUi()
                }
            }
            "mobileview" -> {
                mobileView = data.optBoolean("on")
                updateUi()
            }
            "link" -> showLinkDialog(data)
            "speechText" -> speech.onText(data)
            "history" -> {
                canUndo = data.optBoolean("undo")
                canRedo = data.optBoolean("redo")
                updateUi()
            }
            "converted" -> {
                viewFormat = data.optString("format", "docx")
                if (autotest != null) Log.i(TEST_TAG, "OFFICEDRAX_AUTOTEST converted $viewFormat")
            }
            "readonly" -> {
                readOnly = data.optBoolean("readonly") || viewOnly
                updateUi()
            }
            "snapshotSkipped" -> snapshotDone(false)
            "saveFailed" -> if (data.optString("purpose") == "recovery") {
                Log.w(TAG, "Automatische Sicherung fehlgeschlagen: ${data.optString("message")}")
                snapshotNextAt = android.os.SystemClock.elapsedRealtime() + 60_000
                snapshotDone(false)
            } else {
                val id = data.optString("id")
                val message = data.optString("message")
                Log.e(TAG, "Speichern fehlgeschlagen ($id): $message")
                DiagLog.note("Speichern fehlgeschlagen (.${Formats.ext(docName)})", message, privateNames())
                setBusy(false)
                closeAfterSave = false
                if (autotest != null && id.startsWith("autotest")) {
                    Log.e(TEST_TAG, "OFFICEDRAX_AUTOTEST FAIL $id $message")
                }
                snack(getString(R.string.save_failed, message))
            }
            "imageInserted" -> {
                if (autotest != null) Log.i(TEST_TAG, "OFFICEDRAX_AUTOTEST signature-inserted")
                else snack(getString(R.string.signature_inserted))
            }
            "error" -> {
                val message = data.optString("message")
                Log.w(TAG, "Editor-Fehler: $message")
                if (message.isNotBlank() && opened) snack(message)
            }
        }
    }

    // ------------------------------------------------------------------ Speichern & Export

    private fun nextId(prefix: String = "n") = "$prefix-${requestSeq.incrementAndGet()}"

    private fun requestExport(ext: String, purpose: String, id: String = nextId()) {
        if (!opened || rendererDead) return
        setBusy(true)
        sendCommand(JSONObject().put("cmd", "save").put("ext", ext).put("purpose", purpose).put("id", id))
    }

    /** „Speichern“: in die Originaldatei zurückschreiben (oder Speicherort wählen). */
    private fun save() {
        if (!opened || busy) return
        if (viewOnly) {
            saveAs()
            return
        }
        val originalExt = Formats.ext(docName)
        val target = Formats.saveExtFor(originalExt)
        if (docUri != null && target == originalExt) {
            requestExport(target, "save")
        } else {
            if (target != originalExt) {
                Toast.makeText(this, getString(R.string.converted_format, target.uppercase()), Toast.LENGTH_LONG).show()
            }
            requestExport(target, "saveas")
        }
    }

    private fun saveAs() {
        if (!opened || busy) return
        val formats = when {
            viewOnly && viewFormat == "pdf" -> listOf("pdf")
            viewOnly -> listOf("docx", "pdf")
            else -> kind.exportFormats
        }
        val labels = formats.map { ext ->
            when (ext) {
                "docx" -> "Word-Dokument (.docx)"
                "odt" -> "OpenDocument-Text (.odt)"
                "rtf" -> "Rich Text (.rtf)"
                "txt" -> "Nur Text (.txt)"
                "xlsx" -> "Excel-Arbeitsmappe (.xlsx)"
                "ods" -> "OpenDocument-Tabelle (.ods)"
                "csv" -> "CSV, nur aktuelles Blatt (.csv)"
                "pptx" -> "PowerPoint-Präsentation (.pptx)"
                "odp" -> "OpenDocument-Präsentation (.odp)"
                "pdf" -> "PDF (.pdf)"
                else -> ".$ext"
            }
        }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.save_as_title)
            .setItems(labels) { _, which ->
                val ext = formats[which]
                if (password != null && (!DocLock.canProtect(ext) || (ext == "pdf" && kind != DocKind.PDF))) {
                    Toast.makeText(this, R.string.password_export, Toast.LENGTH_LONG).show()
                }
                if (ext == "pdf") requestExport("pdf", "pdf") else requestExport(ext, "saveas")
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun onTransferFailed(transfer: Transfer, message: String) {
        if (transfer.purpose == "recovery") {
            transfer.file.delete()
            snapshotNextAt = android.os.SystemClock.elapsedRealtime() + 60_000
            snapshotDone(false)
            return
        }
        setBusy(false)
        transfer.file.delete()
        if (transfer.purpose == "download") sendResult(transfer.id, false, message)
        snack(getString(R.string.save_failed, message))
    }

    private fun onTransferComplete(t: Transfer) {
        Log.i(TAG, "Datei vom Editor: ${t.name} (${t.file.length()} Bytes, Zweck ${t.purpose})")
        val pw = password
        if (pw != null && needsLock(t)) {
            lifecycleScope.launch {
                val error = withContext(Dispatchers.Default) {
                    try {
                        DocLock.protect(t.file, t.ext, pw)
                        null
                    } catch (e: Exception) {
                        e.toString()
                    } catch (e: OutOfMemoryError) {
                        e.toString()
                    }
                }
                // Nie ungeschützt speichern, wenn ein Passwort gesetzt ist
                if (error == null) deliver(t) else {
                    DiagLog.note("Verschlüsseln fehlgeschlagen (.${t.ext})", error, privateNames())
                    closeAfterSave = false
                    onTransferFailed(t, getString(R.string.password_failed))
                }
            }
            return
        }
        deliver(t)
    }

    private fun deliver(t: Transfer) {
        when (t.purpose) {
            "recovery" -> snapshotComplete(t)
            "save" -> lifecycleScope.launch { writeBack(t) }
            "saveas" -> launchCreate(t, Formats.baseName(docName) + "." + t.ext)
            "pdf" -> launchCreate(t, Formats.baseName(docName) + ".pdf")
            "share", "sharepdf" -> shareTransfer(t)
            "print" -> printTransfer(t)
            "download" -> handleEditorDownload(t)
            "autotest" -> autotestResult(t)
            else -> {
                setBusy(false)
                t.file.delete()
            }
        }
    }

    private suspend fun writeBack(t: Transfer) {
        val uri = docUri
        if (uri == null) {
            launchCreate(t, Formats.baseName(docName) + "." + t.ext)
            return
        }
        keepForRecovery(t)
        val result = withContext(Dispatchers.IO) { writeToUri(uri, t.file, requireBackup = true) }
        if (result == SafeWrite.Result.OK) {
            onNativeSaved(uri, docName, t)
        } else {
            writeFailedHint(result)
            launchCreate(t, Formats.baseName(docName) + "." + t.ext)
        }
    }

    private fun writeFailedHint(result: SafeWrite.Result) {
        val text = when (result) {
            SafeWrite.Result.RESTORED -> R.string.save_restored
            SafeWrite.Result.BROKEN -> R.string.save_broken
            else -> R.string.no_write_access
        }
        Toast.makeText(this, text, Toast.LENGTH_LONG).show()
    }

    private fun writeToUri(uri: Uri, source: File, requireBackup: Boolean): SafeWrite.Result =
        DocWriter.replace(applicationContext, uri, docName, source, transferDir(), requireBackup)

    private fun onNativeSaved(uri: Uri, name: String, t: Transfer) {
        dirty = t.extra.optBoolean("dirty", false)
        // Gespeichert: Sicherung überflüssig; nur was danach noch getippt wurde, wieder sichern
        recovery.remove(recoveryId)
        snapshotNeeded = false
        if (dirty) markChanged()
        docUri = uri
        docName = name
        currentSource = AppServer.Source.Content(uri)
        recents.touch(uri, name)
        setBusy(false)
        updateUi()
        t.file.delete()
        snack(getString(R.string.saved_ok, name))
        if (t.purpose == "download") sendResult(t.id, true)
        if (closeAfterSave && !dirty) finish()
    }

    private fun launchCreate(t: Transfer, suggestedName: String) {
        keepForRecovery(t)
        pendingCreate = t
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(Formats.mimeOfExt(Formats.ext(suggestedName)))
            .putExtra(Intent.EXTRA_TITLE, suggestedName)
        try {
            createDocumentLauncher.launch(intent)
        } catch (e: ActivityNotFoundException) {
            pendingCreate = null
            onTransferFailed(t, e.message ?: "Kein Dateimanager")
        }
    }

    private suspend fun finishCreate(t: Transfer, uri: Uri) {
        val result = withContext(Dispatchers.IO) { writeToUri(uri, t.file, requireBackup = false) }
        if (result != SafeWrite.Result.OK) {
            closeAfterSave = false
            onTransferFailed(t, getString(R.string.save_not_written))
            return
        }
        persistPermission(uri)
        val name = queryDisplayName(uri) ?: (Formats.baseName(docName) + "." + t.ext)
        // PDF aus Word/Excel/PowerPoint ist nur ein Export; ein bearbeitetes PDF ist das Dokument selbst
        val isExport = (t.ext == "pdf" || t.purpose == "pdf") && kind != DocKind.PDF
        if (isExport) {
            setBusy(false)
            t.file.delete()
            snack(getString(R.string.pdf_saved, name))
            if (t.purpose == "download") sendResult(t.id, true)
        } else {
            // Das gespeicherte Dokument wird ab jetzt die Arbeitsdatei.
            onNativeSaved(uri, name, t)
        }
    }

    /** Download über das Editor-Menü (Datei › Herunterladen als …). */
    private fun handleEditorDownload(t: Transfer) {
        val nativeExt = Formats.saveExtFor(Formats.ext(docName))
        if (t.ext == nativeExt && docUri != null && nativeExt == Formats.ext(docName)) {
            lifecycleScope.launch {
                val uri = docUri!!
                keepForRecovery(t)
                val result = withContext(Dispatchers.IO) { writeToUri(uri, t.file, requireBackup = true) }
                if (result == SafeWrite.Result.OK) {
                    onNativeSaved(uri, docName, t)
                } else {
                    writeFailedHint(result)
                    launchCreate(t, Formats.baseName(docName) + "." + t.ext)
                }
            }
        } else {
            launchCreate(t, Formats.baseName(docName) + "." + t.ext)
        }
    }

    private fun sharedCopy(t: Transfer, name: String): File {
        val dir = File(cacheDir, "shared").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val target = File(dir, name.replace(Regex("[\\\\/:*?\"<>|]"), "_"))
        t.file.copyTo(target, overwrite = true)
        t.file.delete()
        return target
    }

    private fun shareTransfer(t: Transfer) {
        setBusy(false)
        val name = Formats.baseName(docName) + "." + t.ext
        val file = sharedCopy(t, name)
        val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType(Formats.mimeOfExt(t.ext))
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, name)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(send, name))
    }

    private fun printTransfer(t: Transfer) {
        setBusy(false)
        val name = Formats.baseName(docName)
        val file = sharedCopy(t, "$name.pdf")
        val printManager = getSystemService(Context.PRINT_SERVICE) as PrintManager
        printManager.print(name, PdfPrintAdapter(file, name), null)
    }

    // ------------------------------------------------------------------ Menü & Oberfläche

    private fun onMenuItem(id: Int) {
        if (busy) return
        when (id) {
            R.id.action_save -> save()
            R.id.action_save_as -> saveAs()
            R.id.action_export_pdf -> requestExport("pdf", "pdf")
            R.id.action_share_pdf -> requestExport("pdf", "sharepdf")
            R.id.action_share -> requestExport(Formats.saveExtFor(Formats.ext(docName)), "share")
            R.id.action_print -> requestExport("pdf", "print")
            R.id.action_signature -> showSignatures()
            R.id.action_speak -> if (opened) speech.toggle()
            R.id.action_password -> if (opened) choosePassword()
            R.id.action_versions -> docUri?.let { uri ->
                VersionDialog(this, uri, docName, unsaved = dirty) {
                    // Zurückgesetzte Datei frisch laden
                    dirty = false
                    recovery.remove(recoveryId)
                    startActivity(openIntent(this, uri))
                    finish()
                }.show()
            }
            R.id.action_find -> if (opened) sendCommand(JSONObject().put("cmd", "find"))
            R.id.action_undo -> if (opened) sendCommand(JSONObject().put("cmd", "undo"))
            R.id.action_redo -> if (opened) sendCommand(JSONObject().put("cmd", "redo"))
            R.id.action_read_mode -> if (opened) {
                sendCommand(JSONObject().put("cmd", "readonly").put("value", !readOnly))
            }
        }
    }

    /**
     * Vollbild: Titelleiste und Systemleisten ausblenden. Ein- und ausgeschaltet wird mit der kleinen
     * Taste unten links; „Zurück“ beendet das Vollbild ebenfalls. Wischen vom Rand zeigt die
     * Systemleisten kurz an.
     */
    private fun setFullscreen(on: Boolean) {
        fullscreen = on
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (on) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
        appBar.visibility = if (on) View.GONE else View.VISIBLE
        fullscreenInfo.visibility = if (on) View.VISIBLE else View.GONE
        if (on) startBatteryUpdates() else stopBatteryUpdates()
        updateFullscreenInfo()
        findViewById<ImageButton>(R.id.fullscreenToggle).apply {
            setImageResource(if (on) R.drawable.ic_fullscreen_exit else R.drawable.ic_fullscreen)
            contentDescription = getString(if (on) R.string.action_fullscreen_exit else R.string.action_fullscreen)
        }
        ViewCompat.requestApplyInsets(findViewById(R.id.root))
    }

    /** Info-Leiste im Vollbild: Dateiname (● = ungespeichert), Seite, Uhrzeit, Akku. */
    private fun updateFullscreenInfo() {
        if (!fullscreen || !::kind.isInitialized) return
        findViewById<TextView>(R.id.fullscreenTitle).text =
            (if (dirty) "● " else "") + Formats.baseName(docName)
    }

    private fun startBatteryUpdates() {
        if (batteryReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = showBattery(intent)
        }
        batteryReceiver = receiver
        // ACTION_BATTERY_CHANGED ist „sticky“: liefert sofort den aktuellen Stand
        ContextCompat.registerReceiver(
            this, receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED,
        )?.let { showBattery(it) }
    }

    private fun stopBatteryUpdates() {
        batteryReceiver?.let { runCatching { unregisterReceiver(it) } }
        batteryReceiver = null
    }

    private fun showBattery(intent: Intent) {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        if (level < 0 || scale <= 0) return
        val pct = level * 100 / scale
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        findViewById<TextView>(R.id.fullscreenBattery).text = (if (charging) "⚡" else "") + "$pct %"
        findViewById<ImageView>(R.id.fullscreenBatteryIcon).setImageLevel(pct * 100)
    }

    private fun applyKindStyle() {
        val color = Design.barColor(this, kind)
        Design.paintBar(appBar, color)
        fullscreenInfo.setBackgroundColor(color)
        toolbar.setBackgroundColor(Color.TRANSPARENT)
        findViewById<ImageView>(R.id.loadingIcon).setImageResource(kind.icon)
        // Tabellen: unten liegen die Blattregister – die Vollbild-Taste darüber setzen
        findViewById<View>(R.id.fullscreenToggle).updateLayoutParams<ViewGroup.MarginLayoutParams> {
            bottomMargin = ((if (kind == DocKind.CELL) 64 else 12) * resources.displayMetrics.density).toInt()
        }
        overlay.setBackgroundColor(ContextCompat.getColor(this, R.color.editor_canvas))
    }

    private fun updateUi() {
        if (!::kind.isInitialized) return
        // Einzeilig: ● = ungespeicherte Änderungen, 🔒 = nur lesen
        val prefix = (if (dirty) "● " else "") + (if (readOnly) "🔒 " else "")
        toolbar.title = prefix + Formats.baseName(docName)
        toolbar.subtitle = null
        updateFullscreenInfo()
        toolbar.contentDescription = buildString {
            append(docName)
            if (dirty) append(", ").append(getString(R.string.status_modified))
            if (readOnly) append(", ").append(getString(R.string.status_readonly))
        }

        val menu = toolbar.menu
        menu.findItem(R.id.action_read_mode)?.isChecked = readOnly
        menu.findItem(R.id.action_read_mode)?.isVisible = !viewOnly
        val isPdf = kind == DocKind.PDF
        // Rückgängig/Wiederholen: ausgegraut, wenn nichts zurückzunehmen ist
        val editable = opened && !readOnly && !viewOnly
        for ((itemId, can) in listOf(R.id.action_undo to canUndo, R.id.action_redo to canRedo)) {
            menu.findItem(itemId)?.apply {
                isVisible = !viewOnly
                isEnabled = editable && can && !busy
                icon?.mutate()?.alpha = if (isEnabled) 255 else 90
            }
        }
        menu.findItem(R.id.action_signature)?.isVisible = isPdf
        // Tabellen liest niemand am Stück vor
        menu.findItem(R.id.action_speak)?.isVisible = kind != DocKind.CELL
        menu.findItem(R.id.action_password)?.apply {
            isVisible = !viewOnly
            setTitle(if (password == null) R.string.action_password else R.string.action_password_change)
        }
        menu.findItem(R.id.action_versions)?.isVisible = docUri != null && !viewOnly
        // Bei PDFs ist „Speichern“ schon PDF – die PDF-Export-Einträge wären doppelt.
        menu.findItem(R.id.action_export_pdf)?.isVisible = !isPdf
        menu.findItem(R.id.action_share_pdf)?.isVisible = !isPdf
        val enabled = opened && !busy
        for (itemId in intArrayOf(
            R.id.action_save, R.id.action_save_as, R.id.action_export_pdf, R.id.action_share_pdf,
            R.id.action_share, R.id.action_print, R.id.action_read_mode, R.id.action_speak, R.id.action_versions,
        )) {
            menu.findItem(itemId)?.isEnabled = enabled
        }
        menu.findItem(R.id.action_signature)?.isEnabled = enabled && !readOnly
        menu.findItem(R.id.action_password)?.isEnabled = enabled && !readOnly
    }

    private fun setBusy(value: Boolean) {
        busy = value
        progress.visibility = if (value) View.VISIBLE else View.GONE
        updateUi()
    }

    private fun showOverlay(text: Int) {
        overlayText.setText(text)
        overlay.visibility = View.VISIBLE
    }

    private fun hideOverlay() {
        overlay.visibility = View.GONE
    }

    private fun snack(message: String) {
        if (isFinishing) return
        Snackbar.make(findViewById(R.id.root), message, Snackbar.LENGTH_LONG).show()
    }

    private fun attemptClose() {
        if (dirty && opened && !rendererDead) {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.unsaved_title)
                .setMessage(getString(R.string.unsaved_message, docName))
                .setPositiveButton(R.string.unsaved_save) { _, _ ->
                    closeAfterSave = true
                    save()
                }
                .setNegativeButton(R.string.unsaved_discard) { _, _ -> closeDiscarding() }
                .setNeutralButton(R.string.cancel, null)
                .show()
        } else {
            // Noch nicht fertig geladen oder abgestürzt: eine vorhandene Sicherung bleibt erhalten
            if (dirty) finish() else closeDiscarding()
        }
    }

    /** Schließen ohne offene Änderungen (oder verworfen): Sicherung löschen. */
    private fun closeDiscarding() {
        dirty = false
        recovery.remove(recoveryId)
        finish()
    }

    // ------------------------------------------------------------------ Unterschriften (PDF)

    private fun showSignatures() {
        if (!opened || readOnly) return
        SignatureSheet(
            this,
            signatures,
            onPick = { insertSignature(it) },
            onImport = { signatureImageLauncher.launch(arrayOf("image/*")) },
        ).show()
    }

    private fun insertSignature(file: File) {
        if (!opened || rendererDead) return
        lifecycleScope.launch {
            val dataUrl = withContext(Dispatchers.IO) { runCatching { signatures.dataUrl(file) }.getOrNull() }
                ?: return@launch
            webView.evaluateJavascript("window.OfficeDrax&&OfficeDrax.insertImage(${JSONObject.quote(dataUrl)})", null)
        }
    }

    private fun importSignature(uri: Uri) {
        lifecycleScope.launch {
            val file = withContext(Dispatchers.Default) {
                SignatureStore.decode(this@EditorActivity, uri)
                    ?.let { SignatureStore.prepare(it) }
                    ?.let { signatures.save(it) }
            }
            if (file == null) snack(getString(R.string.signature_import_failed)) else insertSignature(file)
        }
    }

    // ------------------------------------------------------------------ Selbsttest (CI)

    /**
     * Automatischer Ende-zu-Ende-Test für die CI (Emulator):
     * öffnen → Oberfläche/Wischen prüfen → PDF exportieren → Originalformat speichern.
     * Wird nur mit dem Intent-Extra EXTRA_AUTOTEST aktiviert.
     */
    private fun autotestNext() {
        if (autotest == null && recoveredVia != null) {
            when (intent.getStringExtra(EXTRA_ORIGIN)) {
                ORIGIN_SCAN -> snack(getString(R.string.scan_done))
                ORIGIN_VERSION -> snack(getString(R.string.versions_viewing))
                else -> snack(getString(R.string.recovery_done))
            }
            return
        }
        if (autotest == null || autotestStage != 0) return
        autotestStage = 1
        if (autotest == "recovery") {
            autotestRecovery()
            return
        }
        val openMs = android.os.SystemClock.elapsedRealtime() - createdAt
        lifecycleScope.launch {
            Log.i(TEST_TAG, "OFFICEDRAX_AUTOTEST opened $docName openMs=$openMs")
            delay(2500)
            // Das Testskript wischt nach "state-before" über das Dokument.
            logEditorState("state-before")
            delay(9000)
            logEditorState("state-after")
            if (kind == DocKind.PDF) {
                insertTestSignature()
                delay(1500)
            }
            delay(500)
            requestExport("pdf", "autotest", "autotest-pdf")
        }
    }

    /** CI: Text einfügen; das Skript beendet danach die App. Nach dem Wiederherstellen: Text prüfen. */
    private fun autotestRecovery() {
        val api = "document.getElementById('editor').contentDocument.querySelector('iframe[name=\"frameEditor\"]').contentWindow.Asc.editor"
        lifecycleScope.launch {
            delay(1500)
            if (recoveredVia == null) {
                webView.evaluateJavascript("$api.asc_enterText([78,69,85,49])") {
                    Log.i(TEST_TAG, "OFFICEDRAX_AUTOTEST recovery-edited $it")
                }
            } else {
                webView.evaluateJavascript("$api.WordControl.m_oLogicDocument.GetCurrentParagraph().GetText()") {
                    Log.i(TEST_TAG, "OFFICEDRAX_AUTOTEST recovered via=$recoveredVia dirty=$dirty text=$it")
                }
            }
        }
    }

    /** CI: gezeichnete Test-Unterschrift speichern, einfügen und wieder aus der Liste löschen. */
    private fun insertTestSignature() {
        val bmp = android.graphics.Bitmap.createBitmap(600, 200, android.graphics.Bitmap.Config.ARGB_8888)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = SignaturePadView.BLUE
            strokeWidth = 8f
            style = android.graphics.Paint.Style.STROKE
        }
        val path = android.graphics.Path().apply {
            moveTo(20f, 150f); lineTo(80f, 40f); lineTo(120f, 160f); lineTo(170f, 60f); lineTo(220f, 150f)
            lineTo(300f, 80f); lineTo(380f, 140f); lineTo(470f, 50f); lineTo(580f, 120f)
        }
        android.graphics.Canvas(bmp).drawPath(path, paint)
        val prepared = SignatureStore.prepare(bmp) ?: return
        val file = signatures.save(prepared)
        Log.i(TEST_TAG, "OFFICEDRAX_AUTOTEST signature-saved ${prepared.width}x${prepared.height} list=${signatures.list().size}")
        insertSignature(file)
        lifecycleScope.launch {
            delay(1000)
            signatures.delete(file)
        }
    }

    private fun logEditorState(label: String) {
        if (rendererDead) return
        webView.evaluateJavascript("window.OfficeDrax&&OfficeDrax.state?JSON.stringify(OfficeDrax.state()):'null'") {
            Log.i(TEST_TAG, "OFFICEDRAX_AUTOTEST $label $it")
        }
    }

    private fun autotestResult(t: Transfer) {
        setBusy(false)
        val head = t.file.inputStream().use { input -> ByteArray(4).also { input.read(it) } }
        val magic = String(head, Charsets.ISO_8859_1).replace(Regex("[^\\x20-\\x7e]"), "?")
        // PDF: Anzahl transparenter Bilder (eingefügte Unterschrift) zählen.
        val smask = if (magic.startsWith("%PDF")) {
            String(t.file.readBytes(), Charsets.ISO_8859_1).split("/SMask").size - 1
        } else {
            -1
        }
        Log.i(TEST_TAG, "OFFICEDRAX_AUTOTEST ${t.id} name=${t.name} bytes=${t.file.length()} magic=$magic smask=$smask")
        if (autotest == "locked") {
            // Wieder verschlüsseln und mit dem Passwort öffnen – wie beim Speichern
            val ext = t.ext
            lifecycleScope.launch(Dispatchers.IO) {
                if (needsLock(Transfer(t.id, t.name, t.mime, "save", t.extra, t.file))) {
                    val plain = File(transferDir(), "test-plain.bin")
                    val r = runCatching {
                        DocLock.protect(t.file, ext, password!!)
                        "state=${DocLock.state(t.file, ext)} wrong=${DocLock.unlock(t.file, plain, ext, "x")} right=${DocLock.unlock(t.file, plain, ext, password!!)}"
                    }.getOrElse { it.toString() }
                    Log.i(TEST_TAG, "OFFICEDRAX_AUTOTEST relocked $ext $r bytes=${plain.length()}")
                }
                t.file.delete()
            }
        } else {
            t.file.delete()
        }
        when (autotestStage) {
            1 -> {
                autotestStage = 2
                requestExport(Formats.saveExtFor(Formats.ext(docName)), "autotest", "autotest-native")
            }
            2 -> {
                autotestStage = 3
                Log.i(TEST_TAG, "OFFICEDRAX_AUTOTEST DONE")
            }
        }
    }
}
