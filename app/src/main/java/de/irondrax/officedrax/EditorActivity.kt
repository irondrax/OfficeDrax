package de.irondrax.officedrax

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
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
import androidx.core.view.WindowInsetsCompat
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
        const val EXTRA_DESKTOP = "de.irondrax.officedrax.DESKTOP"
        const val EXTRA_AUTOTEST = "de.irondrax.officedrax.AUTOTEST"
        private const val TAG = "OfficeDrax"
        private const val TEST_TAG = "OfficeDraxTest"

        fun openIntent(context: Context, uri: Uri): Intent =
            Intent(context, EditorActivity::class.java)
                .setAction(Intent.ACTION_VIEW)
                .setData(uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)

        fun newIntent(context: Context, kind: DocKind): Intent =
            Intent(context, EditorActivity::class.java).putExtra(EXTRA_NEW_KIND, kind.name)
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
    private var desktop = false
    private var busy = false
    private var closeAfterSave = false
    private var rendererDead = false
    private var autotest: String? = null
    private var autotestStage = 0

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
        if (!prefs.editorFollowsSystemTheme) delegate.localNightMode = AppCompatDelegate.MODE_NIGHT_NO
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        setContentView(R.layout.activity_editor)

        recents = RecentStore(this)
        server = AppServer(applicationContext)
        webView = findViewById(R.id.webView)
        appBar = findViewById(R.id.appBar)
        toolbar = findViewById(R.id.toolbar)
        progress = findViewById(R.id.progress)
        overlay = findViewById(R.id.loadingOverlay)
        overlayText = findViewById(R.id.loadingText)

        desktop = intent.getBooleanExtra(EXTRA_DESKTOP, prefs.desktopByDefault)
        autotest = intent.getStringExtra(EXTRA_AUTOTEST)

        val root = findViewById<View>(R.id.root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            appBar.updatePadding(top = bars.top)
            v.updatePadding(left = bars.left, right = bars.right, bottom = maxOf(bars.bottom, ime.bottom))
            WindowInsetsCompat.CONSUMED
        }

        toolbar.inflateMenu(R.menu.menu_editor)
        toolbar.setOnMenuItemClickListener { onMenuItem(it.itemId); true }
        toolbar.setNavigationOnClickListener { attemptClose() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = attemptClose()
        })

        setupWebView()
        if (!openFromIntent(intent)) {
            finish()
            return
        }
        applyKindStyle()
        updateUi()
    }

    override fun onDestroy() {
        fileChooserCallback?.onReceiveValue(null)
        fileChooserCallback = null
        if (::webView.isInitialized && !rendererDead) {
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.destroy()
        }
        File(cacheDir, "transfers").listFiles()?.forEach { it.delete() }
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
            } else {
                "officedrax/templates/blank.${kind.defaultExt}"
            }
            loadEditor(AppServer.Source.Asset(asset), docName)
            return true
        }

        val uri: Uri = when (intent.action) {
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            else -> intent.data
        } ?: return false

        var name = queryDisplayName(uri) ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Dokument"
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
        docName = name
        persistPermission(uri)
        recents.touch(uri, name)
        loadEditor(AppServer.Source.Content(uri), name)
        return true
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

    /** Lädt die Host-Seite, die den Editor startet und die Datei öffnet. */
    private fun loadEditor(source: AppServer.Source, name: String) {
        currentSource = source
        editorName = name
        opened = false
        showOverlay(R.string.loading_engine)
        val docPath = server.register(source)
        val url = Uri.parse("${AppServer.ORIGIN}/officedrax/host.html").buildUpon()
            .appendQueryParameter("mode", if (desktop) "desktop" else "mobile")
            .appendQueryParameter("w", prefs.desktopWidth.toString())
            .appendQueryParameter("doc", docPath)
            .appendQueryParameter("name", name)
            .appendQueryParameter("ro", if (readOnly) "1" else "0")
            .appendQueryParameter("lang", editorLanguage())
            .build()
        applyViewSettings()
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
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(webView.settings, false)
        }
        webView.addJavascriptInterface(Bridge(), "OfficeDraxNative")
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            val script = assets.open("officedrax/inject.js").bufferedReader().use { it.readText() }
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

    private fun applyViewSettings() {
        with(webView.settings) {
            useWideViewPort = true
            loadWithOverviewMode = desktop
            setSupportZoom(desktop)
            builtInZoomControls = desktop
            displayZoomControls = false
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
        if (isFinishing) return
        MaterialAlertDialogBuilder(this)
            .setMessage(R.string.editor_crashed)
            .setCancelable(false)
            .setPositiveButton(R.string.ok) { _, _ -> finish() }
            .show()
    }

    // ------------------------------------------------------------------ Brücke JS ⇄ App

    inner class Bridge {
        @JavascriptInterface
        fun onEvent(type: String, json: String) {
            val data = parseJson(json)
            runOnUiThread { onHostEvent(type, data) }
        }

        @JavascriptInterface
        fun beginTransfer(id: String, name: String, mime: String, purpose: String, extra: String) {
            try {
                val dir = File(cacheDir, "transfers").apply { mkdirs() }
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
                lifecycleScope.launch {
                    // Dem Editor einen Moment zum Zeichnen geben, dann einblenden.
                    delay(400)
                    hideOverlay()
                }
                updateUi()
                autotestNext()
            }
            "openFailed" -> {
                hideOverlay()
                val message = data.optString("message")
                Log.e(TAG, "Öffnen fehlgeschlagen: $message")
                if (autotest != null) Log.e(TEST_TAG, "OFFICEDRAX_AUTOTEST FAIL open $message")
                MaterialAlertDialogBuilder(this)
                    .setMessage(getString(R.string.open_failed, message))
                    .setPositiveButton(R.string.ok) { _, _ -> if (!opened) finish() }
                    .setCancelable(false)
                    .show()
            }
            "dirty" -> if (data.optBoolean("dirty")) {
                if (!dirty) {
                    dirty = true
                    updateUi()
                }
            }
            "readonly" -> {
                readOnly = data.optBoolean("readonly")
                updateUi()
            }
            "saveFailed" -> {
                val id = data.optString("id")
                val message = data.optString("message")
                Log.e(TAG, "Speichern fehlgeschlagen ($id): $message")
                setBusy(false)
                if (data.optString("purpose") == "reload") {
                    // Ansichtswechsel abgebrochen: im bisherigen Modus bleiben.
                    desktop = !desktop
                    hideOverlay()
                    updateUi()
                }
                closeAfterSave = false
                if (autotest != null && id.startsWith("autotest")) {
                    Log.e(TEST_TAG, "OFFICEDRAX_AUTOTEST FAIL $id $message")
                }
                snack(getString(R.string.save_failed, message))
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
        val formats = kind.exportFormats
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
                if (ext == "pdf") requestExport("pdf", "pdf") else requestExport(ext, "saveas")
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun onTransferFailed(transfer: Transfer, message: String) {
        setBusy(false)
        transfer.file.delete()
        if (transfer.purpose == "download") sendResult(transfer.id, false, message)
        snack(getString(R.string.save_failed, message))
    }

    private fun onTransferComplete(t: Transfer) {
        Log.i(TAG, "Datei vom Editor: ${t.name} (${t.file.length()} Bytes, Zweck ${t.purpose})")
        when (t.purpose) {
            "save" -> lifecycleScope.launch { writeBack(t) }
            "saveas" -> launchCreate(t, Formats.baseName(docName) + "." + t.ext)
            "pdf" -> launchCreate(t, Formats.baseName(docName) + ".pdf")
            "share", "sharepdf" -> shareTransfer(t)
            "print" -> printTransfer(t)
            "reload" -> reloadWith(t)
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
        val ok = withContext(Dispatchers.IO) { writeToUri(uri, t.file) }
        if (ok) {
            onNativeSaved(uri, docName, t)
        } else {
            Toast.makeText(this, R.string.no_write_access, Toast.LENGTH_LONG).show()
            launchCreate(t, Formats.baseName(docName) + "." + t.ext)
        }
    }

    private fun writeToUri(uri: Uri, source: File): Boolean {
        for (mode in arrayOf("wt", "rwt", "w")) {
            try {
                val out = contentResolver.openOutputStream(uri, mode) ?: continue
                out.use { o -> source.inputStream().use { it.copyTo(o) } }
                return true
            } catch (e: SecurityException) {
                Log.w(TAG, "Keine Schreibrechte für $uri", e)
                return false
            } catch (e: Exception) {
                Log.w(TAG, "Schreiben mit Modus $mode fehlgeschlagen", e)
            }
        }
        return false
    }

    private fun onNativeSaved(uri: Uri, name: String, t: Transfer) {
        dirty = t.extra.optBoolean("dirty", false)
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
        val ok = withContext(Dispatchers.IO) { writeToUri(uri, t.file) }
        if (!ok) {
            onTransferFailed(t, getString(R.string.no_write_access))
            return
        }
        persistPermission(uri)
        val name = queryDisplayName(uri) ?: (Formats.baseName(docName) + "." + t.ext)
        val isPdf = t.ext == "pdf" || t.purpose == "pdf"
        if (isPdf) {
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
                val ok = withContext(Dispatchers.IO) { writeToUri(docUri!!, t.file) }
                if (ok) onNativeSaved(docUri!!, docName, t) else launchCreate(t, Formats.baseName(docName) + "." + t.ext)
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

    // ------------------------------------------------------------------ Ansicht wechseln

    private fun toggleView() {
        if (busy) return
        desktop = !desktop
        if (!opened) {
            currentSource?.let { loadEditor(it, editorName) }
            return
        }
        if (dirty) {
            // Aktuellen Stand (inkl. ungespeicherter Änderungen) mitnehmen.
            showOverlay(R.string.loading_view)
            requestExport(Formats.saveExtFor(Formats.ext(docName)), "reload")
        } else {
            showOverlay(R.string.loading_view)
            currentSource?.let { loadEditor(it, editorName) }
        }
        updateUi()
    }

    private fun reloadWith(t: Transfer) {
        setBusy(false)
        val dir = File(filesDir, "session").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val keep = File(dir, "current.${t.ext}")
        t.file.copyTo(keep, overwrite = true)
        t.file.delete()
        // Die Originaldatei (docUri) bleibt das Speicherziel.
        loadEditor(AppServer.Source.LocalFile(keep), Formats.baseName(docName) + "." + t.ext)
        updateUi()
    }

    // ------------------------------------------------------------------ Menü & Oberfläche

    private fun onMenuItem(id: Int) {
        if (busy && id != R.id.action_zoom_in && id != R.id.action_zoom_out && id != R.id.action_zoom_fit) return
        when (id) {
            R.id.action_save -> save()
            R.id.action_save_as -> saveAs()
            R.id.action_export_pdf -> requestExport("pdf", "pdf")
            R.id.action_share_pdf -> requestExport("pdf", "sharepdf")
            R.id.action_share -> requestExport(Formats.saveExtFor(Formats.ext(docName)), "share")
            R.id.action_print -> requestExport("pdf", "print")
            R.id.action_toggle_view -> toggleView()
            R.id.action_read_mode -> if (opened) {
                sendCommand(JSONObject().put("cmd", "readonly").put("value", !readOnly))
            }
            R.id.action_zoom_in -> webView.zoomIn()
            R.id.action_zoom_out -> webView.zoomOut()
            R.id.action_zoom_fit -> {
                var guard = 0
                while (webView.zoomOut() && guard++ < 30) Unit
            }
        }
    }

    private fun applyKindStyle() {
        val color = ContextCompat.getColor(this, kind.color)
        appBar.setBackgroundColor(color)
        toolbar.setBackgroundColor(color)
        findViewById<ImageView>(R.id.loadingIcon).setImageResource(kind.icon)
        overlay.setBackgroundColor(ContextCompat.getColor(this, R.color.editor_canvas))
    }

    private fun updateUi() {
        if (!::kind.isInitialized) return
        // Einzeilig: ● = ungespeicherte Änderungen, 🔒 = nur lesen
        val prefix = (if (dirty) "● " else "") + (if (readOnly) "🔒 " else "")
        toolbar.title = prefix + Formats.baseName(docName)
        toolbar.subtitle = null
        toolbar.contentDescription = buildString {
            append(docName)
            if (dirty) append(", ").append(getString(R.string.status_modified))
            if (readOnly) append(", ").append(getString(R.string.status_readonly))
            if (desktop) append(", ").append(getString(R.string.status_desktop))
        }

        val menu = toolbar.menu
        menu.findItem(R.id.action_toggle_view)?.apply {
            setIcon(if (desktop) R.drawable.ic_phone else R.drawable.ic_desktop)
            setTitle(if (desktop) R.string.action_view_mobile else R.string.action_view_desktop)
        }
        menu.findItem(R.id.action_read_mode)?.isChecked = readOnly
        for (zoomId in intArrayOf(R.id.action_zoom_in, R.id.action_zoom_out, R.id.action_zoom_fit)) {
            menu.findItem(zoomId)?.isVisible = desktop
        }
        val enabled = opened && !busy
        for (itemId in intArrayOf(
            R.id.action_save, R.id.action_save_as, R.id.action_export_pdf, R.id.action_share_pdf,
            R.id.action_share, R.id.action_print, R.id.action_read_mode,
        )) {
            menu.findItem(itemId)?.isEnabled = enabled
        }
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
                .setNegativeButton(R.string.unsaved_discard) { _, _ -> finish() }
                .setNeutralButton(R.string.cancel, null)
                .show()
        } else {
            finish()
        }
    }

    // ------------------------------------------------------------------ Selbsttest (CI)

    /**
     * Automatischer Ende-zu-Ende-Test für die CI (Emulator):
     * öffnen → PDF exportieren → Originalformat speichern → Desktop-Ansicht.
     * Wird nur mit dem Intent-Extra EXTRA_AUTOTEST aktiviert.
     */
    private fun autotestNext() {
        if (autotest == null) return
        lifecycleScope.launch {
            delay(3000)
            when (autotestStage) {
                0 -> {
                    Log.i(TEST_TAG, "OFFICEDRAX_AUTOTEST opened $docName desktop=$desktop")
                    // Oberfläche & Wischen prüfen: das Testskript wischt nach "state-before".
                    logEditorState("state-before")
                    delay(9000)
                    logEditorState("state-after")
                    delay(500)
                    autotestStage = 1
                    requestExport("pdf", "autotest", "autotest-pdf")
                }
                3 -> {
                    Log.i(TEST_TAG, "OFFICEDRAX_AUTOTEST reopened desktop=$desktop")
                    Log.i(TEST_TAG, "OFFICEDRAX_AUTOTEST DONE")
                }
            }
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
        Log.i(TEST_TAG, "OFFICEDRAX_AUTOTEST ${t.id} name=${t.name} bytes=${t.file.length()} magic=$magic")
        t.file.delete()
        when (autotestStage) {
            1 -> {
                autotestStage = 2
                requestExport(Formats.saveExtFor(Formats.ext(docName)), "autotest", "autotest-native")
            }
            2 -> {
                autotestStage = 3
                dirty = true // erzwingt den Weg über den Export beim Ansichtswechsel
                toggleView()
            }
        }
    }
}
