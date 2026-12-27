package de.irondrax.officedrax

import kotlin.math.roundToInt
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.provider.Settings
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.PopupMenu
import android.widget.TextView
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import com.google.android.material.snackbar.Snackbar
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    companion object {
        /** Öffnet beim Start direkt die Design-Auswahl (CI-Bildschirmfoto). */
        const val EXTRA_SHOW_DESIGN = "de.irondrax.officedrax.SHOW_DESIGN"

        /** Öffnet beim Start direkt die Einstellungen (CI-Bildschirmfoto). */
        const val EXTRA_SHOW_SETTINGS = "de.irondrax.officedrax.SHOW_SETTINGS"

        /** Nur für den CI-Test: Update-Prüfung mit diesem Token (wird nicht gespeichert). */
        const val EXTRA_TEST_UPDATE_TOKEN = "de.irondrax.officedrax.TEST_UPDATE_TOKEN"
        /** CI: Delta-Update aus getExternalFilesDir()/delta-test.odpatch anwenden und Ergebnis loggen. */
        const val EXTRA_TEST_DELTA = "de.irondrax.officedrax.TEST_DELTA"
        /** Nur für den CI-Test: vorhandene Sicherung ohne Nachfrage öffnen. */
        const val EXTRA_TEST_RECOVERY = "de.irondrax.officedrax.TEST_RECOVERY"
        /** Nur für den CI-Test: Stimme laden, zwei Sätze vorlesen und das Ergebnis loggen. */
        const val EXTRA_TEST_SPEECH = "de.irondrax.officedrax.TEST_SPEECH"
        /** Nur für den CI-Test: Ordner-Ansicht öffnen. */
        const val EXTRA_TEST_FOLDERS = "de.irondrax.officedrax.TEST_FOLDERS"
    }

    private lateinit var prefs: Prefs
    private val updater by lazy { Updater(this) }
    private var pendingApk: java.io.File? = null

    /** Rückkehr aus „Unbekannte Apps installieren“: jetzt installieren, falls erlaubt. */
    private val installPermission =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            val apk = pendingApk ?: return@registerForActivityResult
            pendingApk = null
            if (updater.canInstall()) {
                runCatching { startActivity(updater.installIntent(apk)) }
            } else {
                snack(getString(R.string.update_need_permission))
            }
        }
    private lateinit var recents: RecentStore
    private lateinit var adapter: RecentAdapter
    private lateinit var emptyText: TextView
    private var filter: DocKind? = null
    /** Suchbegriff aus Einstellungen › Dokumente durchsuchen (leer = alle). */
    private var nameQuery: String = ""
    private var designSheet: com.google.android.material.bottomsheet.BottomSheetDialog? = null
    private var reopenDesign = false
    private lateinit var defaultCard: View

    /** Laufende Einrichtung als Standard-App: welche Art und welcher Schritt. */
    private var pendingDefault: DocKind? = null
    private var pendingStep: String? = null // "clear" = in App-Infos der anderen App, "choose" = Auswahldialog

    private val openDocument = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            persistPermission(uri)
            startActivity(EditorActivity.openIntent(this, uri))
        }
    }

    /** Ergebnis des Scanners (Google Play-Dienste): fertiges PDF. */
    private val scanLauncher =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            val pdf = GmsDocumentScanningResult.fromActivityResultIntent(result.data)?.pdf
            if (result.resultCode == RESULT_OK && pdf != null) openScan(pdf.uri)
        }

    /** Papier mit der Kamera erfassen: Ränder erkennen, geraderücken, mehrere Seiten → PDF. */
    private fun scanDocument() {
        val options = GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_PDF)
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .build()
        GmsDocumentScanning.getClient(options).getStartScanIntent(this)
            .addOnSuccessListener { scanLauncher.launch(IntentSenderRequest.Builder(it).build()) }
            .addOnFailureListener { e ->
                DiagLog.note("Scanner nicht gestartet", e.toString())
                snack(getString(R.string.scan_unavailable))
            }
    }

    /** Der Scan öffnet sich als neues, noch nicht gespeichertes PDF. */
    private fun openScan(uri: Uri) {
        val id = java.util.UUID.randomUUID().toString()
        // Sofort als „offen“ merken, sonst bietet die Startseite den Scan zum Wiederherstellen an
        RecoveryStore.live.add(id)
        lifecycleScope.launch {
            val stamp = java.text.SimpleDateFormat("yyyy-MM-dd HH.mm", java.util.Locale.ROOT).format(java.util.Date())
            val ok = withContext(Dispatchers.IO) {
                val tmp = java.io.File(cacheDir, "scan-$id.pdf")
                runCatching { contentResolver.openInputStream(uri)!!.use { i -> tmp.outputStream().use { i.copyTo(it) } } }.isSuccess &&
                    RecoveryStore.of(this@MainActivity).put(id, getString(R.string.scan_name, stamp) + ".pdf", null, "pdf", tmp)
            }
            if (ok) {
                startActivity(EditorActivity.copyIntent(this@MainActivity, id, EditorActivity.ORIGIN_SCAN))
            } else {
                RecoveryStore.live.remove(id)
                snack(getString(R.string.scan_failed))
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        prefs = Prefs(this)
        Design.applyTo(this, prefs)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        setContentView(R.layout.activity_main)
        recents = RecentStore(this)

        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        toolbar.setBackgroundColor(Color.TRANSPARENT)
        // Kopfzeile: nur Logo, Name und Einstellungen – einfarbig, flach und eckig
        val header = findViewById<View>(R.id.appBar)
        Design.paintBar(header, Design.barColor(this, null))
        toolbar.title = wordmark()
        toolbar.inflateMenu(R.menu.menu_main)
        toolbar.setOnMenuItemClickListener { item ->
            if (item.itemId == R.id.action_settings) showSettings()
            true
        }

        // Suche in „Zuletzt verwendet“ (Name enthält …), filtert beim Tippen
        val searchField = findViewById<android.widget.EditText>(R.id.searchField)
        val searchClear = findViewById<View>(R.id.searchClear)
        searchField.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                nameQuery = s?.toString()?.trim().orEmpty()
                searchClear.visibility = if (nameQuery.isEmpty()) View.GONE else View.VISIBLE
                refresh()
            }
        })
        searchField.setOnEditorActionListener { v, _, _ ->
            v.clearFocus()
            (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                .hideSoftInputFromWindow(v.windowToken, 0)
            true
        }
        searchClear.setOnClickListener { searchField.setText("") }

        setupNewCard(R.id.newWord, DocKind.WORD)
        setupNewCard(R.id.newCell, DocKind.CELL)
        setupNewCard(R.id.newSlide, DocKind.SLIDE)
        setupNewCard(R.id.newPdf, DocKind.PDF)

        findViewById<MaterialButton>(R.id.scanButton).setOnClickListener { scanDocument() }
        findViewById<MaterialButton>(R.id.foldersButton).setOnClickListener {
            startActivity(Intent(this, FolderActivity::class.java))
        }

        emptyText = findViewById(R.id.emptyText)
        adapter = RecentAdapter()
        findViewById<RecyclerView>(R.id.recentList).apply {
            addItemDecoration(
                com.google.android.material.divider.MaterialDividerItemDecoration(
                    this@MainActivity, com.google.android.material.divider.MaterialDividerItemDecoration.VERTICAL,
                ).apply {
                    isLastItemDecorated = false
                    dividerInsetStart = (76 * resources.displayMetrics.density).toInt()
                    dividerInsetEnd = (16 * resources.displayMetrics.density).toInt()
                },
            )
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = this@MainActivity.adapter
            // zur Seite wischen = aus der Liste entfernen (mit „Rückgängig“)
            androidx.recyclerview.widget.ItemTouchHelper(object : androidx.recyclerview.widget.ItemTouchHelper.SimpleCallback(
                0, androidx.recyclerview.widget.ItemTouchHelper.LEFT or androidx.recyclerview.widget.ItemTouchHelper.RIGHT,
            ) {
                override fun onMove(rv: RecyclerView, vh: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder): Boolean = false

                override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) {
                    val pos = vh.bindingAdapterPosition
                    val doc = this@MainActivity.adapter.itemAt(pos)
                    if (doc == null) refresh() else removeRecent(doc)
                }
            }).attachToRecyclerView(this)
        }

        findViewById<ChipGroup>(R.id.filters).setOnCheckedStateChangeListener { _, ids ->
            filter = when (ids.firstOrNull()) {
                R.id.chipWord -> DocKind.WORD
                R.id.chipCell -> DocKind.CELL
                R.id.chipSlide -> DocKind.SLIDE
                R.id.chipPdf -> DocKind.PDF
                else -> null
            }
            refresh()
        }

        defaultCard = findViewById(R.id.defaultCard)
        findViewById<MaterialButton>(R.id.defaultSetup).setOnClickListener { showDefaultApps() }
        findViewById<MaterialButton>(R.id.defaultLater).setOnClickListener {
            prefs.defaultCardDismissed = true
            defaultCard.visibility = View.GONE
        }
        if (savedInstanceState == null) autoCheckUpdates()
        // Update fertig geladen, während die Startseite sichtbar ist (auch ohne offenes Fenster)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                UpdateJob.state.collect { if (it is UpdateJob.State.Ready) offerReadyUpdate() }
            }
        }
        if (savedInstanceState?.getBoolean("designOpen") == true || intent.getBooleanExtra(EXTRA_SHOW_DESIGN, false)) {
            toolbar.post { showDesign() }
        } else if (savedInstanceState == null && intent.getBooleanExtra(EXTRA_SHOW_SETTINGS, false)) {
            toolbar.post { showSettings() }
        }
        if (savedInstanceState != null) {
            pendingDefault = savedInstanceState.getString("pendingDefault")?.let { runCatching { DocKind.valueOf(it) }.getOrNull() }
            pendingStep = savedInstanceState.getString("pendingStep")
        }

        val fab = findViewById<ExtendedFloatingActionButton>(R.id.fabOpen)
        fab.setOnClickListener { openDocument.launch(Formats.pickerMimeTypes) }

        val appBar = findViewById<AppBarLayout>(R.id.appBar)
        val scroll = findViewById<NestedScrollView>(R.id.scroll)
        // Beim Herunterscrollen nur noch das Symbol zeigen, beim Hochscrollen wieder den Text
        scroll.setOnScrollChangeListener(NestedScrollView.OnScrollChangeListener { _, _, y, _, oldY ->
            if (y > oldY + 6 && fab.isExtended) fab.shrink()
            else if ((y < oldY - 6 || y == 0) && !fab.isExtended) fab.extend()
        })
        val fabMargin = resources.getDimensionPixelSize(R.dimen.fab_margin)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            appBar.updatePadding(top = bars.top, left = bars.left, right = bars.right)
            scroll.updatePadding(left = bars.left, right = bars.right, bottom = bars.bottom)
            fab.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                bottomMargin = fabMargin + bars.bottom
                rightMargin = fabMargin + bars.right
            }
            insets
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
        prewarmWebView()
        offerCrashReport()
        offerRecovery()
        continueDefaultSetup()
        updateDefaultCard()
        offerReadyUpdate()
    }

    override fun onDestroy() {
        recoveryDialog?.dismiss()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("pendingDefault", pendingDefault?.name)
        outState.putString("pendingStep", pendingStep)
        outState.putBoolean("designOpen", reopenDesign || designSheet?.isShowing == true)
    }

    // ---------------------------------------------------------------- Standard-App

    private fun updateDefaultCard() {
        defaultCard.visibility =
            if (!prefs.defaultCardDismissed && !DefaultApps.allOurs(this)) View.VISIBLE else View.GONE
    }

    private fun kindFiles(kind: DocKind) = getString(R.string.default_files, getString(kind.label))

    private fun showDefaultApps() {
        val kinds = DocKind.values()
        val items = kinds.map { kind ->
            val status = when (val s = DefaultApps.status(this, kind)) {
                is DefaultApps.Status.Ours -> getString(R.string.default_status_ours)
                is DefaultApps.Status.None -> getString(R.string.default_status_none)
                is DefaultApps.Status.Other -> getString(R.string.default_status_other, s.label)
            }
            kindFiles(kind) + "\n" + status
        }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.default_dialog_title)
            .setItems(items) { _, which -> setupDefault(kinds[which]) }
            .setPositiveButton(R.string.ok, null)
            .show()
    }

    private fun setupDefault(kind: DocKind) {
        when (val status = DefaultApps.status(this, kind)) {
            is DefaultApps.Status.Ours -> snack(getString(R.string.default_already, getString(kind.label)))
            is DefaultApps.Status.None -> {
                MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.default_choose_title)
                    .setMessage(getText(R.string.default_choose_text))
                    .setPositiveButton(R.string.ok) { _, _ -> launchChooser(kind) }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
            }
            is DefaultApps.Status.Other -> {
                MaterialAlertDialogBuilder(this)
                    .setTitle(getString(R.string.default_other_title, getString(kind.label), status.label))
                    .setMessage(R.string.default_other_text)
                    .setPositiveButton(R.string.default_open_settings) { _, _ ->
                        pendingDefault = kind
                        pendingStep = "clear"
                        try {
                            startActivity(
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                                    .setData(Uri.fromParts("package", status.packageName, null)),
                            )
                        } catch (_: Exception) {
                            pendingDefault = null
                            startActivity(Intent(Settings.ACTION_SETTINGS))
                        }
                    }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
            }
        }
    }

    /** Öffnet eine Beispieldatei – Android zeigt dann „Öffnen mit … / Immer“. */
    private fun launchChooser(kind: DocKind) {
        pendingDefault = kind
        pendingStep = "choose"
        try {
            startActivity(
                DefaultApps.viewIntent(this, kind).putExtra(EditorActivity.EXTRA_SETUP_DEFAULT, kind.name),
            )
        } catch (e: Exception) {
            pendingDefault = null
            snack(e.message ?: "")
        }
    }

    /** Nach Rückkehr aus App-Infos bzw. Auswahldialog: Ergebnis prüfen und ggf. weiterführen. */
    private fun continueDefaultSetup() {
        val kind = pendingDefault ?: return
        val step = pendingStep
        pendingDefault = null
        pendingStep = null
        when (val status = DefaultApps.status(this, kind)) {
            is DefaultApps.Status.Ours -> snack(getString(R.string.default_done, getString(kind.label)))
            is DefaultApps.Status.None ->
                if (step == "clear") launchChooser(kind) else snack(getString(R.string.default_not_set))
            is DefaultApps.Status.Other -> snack(getString(R.string.default_still_other, status.label))
        }
    }

    private fun snack(message: String) {
        Snackbar.make(findViewById(R.id.root), message, Snackbar.LENGTH_LONG).show()
    }

    /**
     * Startet die WebView-Engine schon im Leerlauf des Startbildschirms, damit das
     * erste Dokument nicht auf deren Initialisierung warten muss.
     */
    /** Nach einem Absturz einmalig anbieten, den Fehlerbericht anzusehen. */
    private fun offerCrashReport() {
        if (!DiagLog.hasUnseenCrash(this)) return
        DiagLog.markCrashSeen(this)
        com.google.android.material.snackbar.Snackbar
            .make(findViewById(R.id.root), R.string.diag_crashed, com.google.android.material.snackbar.Snackbar.LENGTH_LONG)
            .setAction(R.string.diag_show) { DiagLog.show(this) }
            .show()
    }

    private var recoveryDialog: androidx.appcompat.app.AlertDialog? = null

    /** Ungespeicherte Änderungen aus einer automatischen Sicherung anbieten (nach Absturz o. Ä.). */
    private fun offerRecovery() {
        if (recoveryDialog?.isShowing == true) return
        val store = RecoveryStore.of(this)
        val entry = store.pending().firstOrNull { it.id !in RecoveryStore.postponed } ?: return
        if (intent.getBooleanExtra(EXTRA_TEST_RECOVERY, false)) {
            RecoveryStore.postponed.add(entry.id)
            startActivity(EditorActivity.recoverIntent(this, entry.id).putExtra(EditorActivity.EXTRA_AUTOTEST, "recovery"))
            return
        }
        val time = DateUtils.formatDateTime(this, entry.time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME)
        recoveryDialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.recovery_title)
            .setMessage(getString(R.string.recovery_text, entry.name, time))
            .setCancelable(false)
            .setPositiveButton(R.string.recovery_restore) { _, _ ->
                startActivity(EditorActivity.recoverIntent(this, entry.id))
            }
            .setNegativeButton(R.string.unsaved_discard) { _, _ -> store.remove(entry.id) }
            .setNeutralButton(R.string.recovery_later) { _, _ -> RecoveryStore.postponed.add(entry.id) }
            .show()
    }

    /** Editor-WebView im Leerlauf vorbereiten – das nächste Dokument öffnet schneller. */
    private fun prewarmWebView() {
        WebViewWarmup.prewarm(this)
    }

    /** Farbe der Dateiart, sanft auf die Fläche gelegt (Kacheln, Symbolhintergründe). */
    private fun tint(kind: DocKind, amount: Float): Int {
        val surface = com.google.android.material.color.MaterialColors.getColor(
            findViewById(R.id.root), com.google.android.material.R.attr.colorSurfaceContainerLow,
        )
        val k = ContextCompat.getColor(this, kind.color)
        return androidx.core.graphics.ColorUtils.blendARGB(surface, k, if (Design.isNight(this)) amount * 1.6f else amount)
    }

    /**
     * Titel der Startseite: Logo und Schriftzug „OfficeDrax“ in einer Zeile (gleiche Grundlinie),
     * O und D wie im Logo: türkiser Ring und weißes Blatt-D statt normaler Buchstaben.
     */
    private fun wordmark(): CharSequence {
        // Höhe der Großbuchstaben bei 22 sp (Titel der Leiste)
        val capH = android.util.TypedValue.applyDimension(
            android.util.TypedValue.COMPLEX_UNIT_SP, 22f * 0.72f, resources.displayMetrics,
        )
        // Abstände wie zwischen den übrigen Buchstaben: in der Systemschrift (auf Samsung-Geräten
        // z. B. SamsungOne) messen, wie viel Luft zwischen den Buchstaben von „ffice“ und „rax“
        // liegt, und O bzw. D genauso weit vom Nachbarbuchstaben setzen.
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            textSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 22f, resources.displayMetrics)
            typeface = android.graphics.Typeface.DEFAULT
        }
        val bounds = android.graphics.Rect()
        fun inkLeft(c: String): Float { paint.getTextBounds(c, 0, 1, bounds); return bounds.left.toFloat() }
        fun inkRightSpace(c: String): Float { paint.getTextBounds(c, 0, 1, bounds); return paint.measureText(c) - bounds.right }
        val pairs = listOf("fi", "ic", "ce", "ra", "ax")
        val letterGap = pairs.map { inkRightSpace(it.substring(0, 1)) + inkLeft(it.substring(1, 2)) }.average().toFloat()
        // Runde Formen wirken näher als gerade – ein halbes dp Ausgleich
        val optical = 0.5f * resources.displayMetrics.density
        val oRight = (letterGap - inkLeft("f") + optical).roundToInt().coerceAtLeast(0)
        val dLeft = (letterGap - inkRightSpace("e")).roundToInt().coerceAtLeast(0)
        fun span(res: Int, ratio: Float, left: Int, right: Int): android.text.style.ImageSpan {
            val d = ContextCompat.getDrawable(this, res)!!.mutate()
            val h = capH.toInt()
            val w = (capH * ratio).toInt()
            val inset = android.graphics.drawable.InsetDrawable(d, left, 0, right, 0)
            inset.setBounds(0, 0, w + left + right, h)
            return android.text.style.ImageSpan(inset, android.text.style.ImageSpan.ALIGN_BASELINE)
        }
        // Logo, Lücke, dann „OfficeDrax“ – alles auf derselben Grundlinie
        val out = android.text.SpannableStringBuilder(" OfficeDrax")
        val logo = ContextCompat.getDrawable(this, R.drawable.ic_logo_small)!!.mutate()
        val logoW = (capH * 61.75f / 32.5f).toInt()
        val rightGap = (10 * resources.displayMetrics.density).toInt()
        val logoInset = android.graphics.drawable.InsetDrawable(logo, 0, 0, rightGap, 0)
        logoInset.setBounds(0, 0, logoW + rightGap, capH.toInt())
        out.setSpan(android.text.style.ImageSpan(logoInset, android.text.style.ImageSpan.ALIGN_BASELINE), 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        out.setSpan(span(R.drawable.ic_wordmark_o, 1f, left = 0, right = oRight), 1, 2, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        out.setSpan(span(R.drawable.ic_wordmark_d, 27f / 32f, left = dLeft, right = 0), 7, 8, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return out
    }

    private fun setupNewCard(id: Int, kind: DocKind) {
        val card = findViewById<View>(id)
        (card as? com.google.android.material.card.MaterialCardView)?.apply {
            setCardBackgroundColor(tint(kind, 0.10f))
            strokeWidth = 0
        }
        card.findViewById<ImageView>(R.id.newIcon).setImageResource(kind.icon)
        card.findViewById<TextView>(R.id.newLabel).setText(if (kind == DocKind.PDF) R.string.kind_pdf_short else kind.label)
        if (kind == DocKind.PDF) {
            // Ein leeres PDF gibt es nicht: die Kachel öffnet die Dateiauswahl für PDFs.
            card.contentDescription = getString(R.string.home_open) + ": " + getString(kind.label)
            card.setOnClickListener { openDocument.launch(arrayOf("application/pdf")) }
        } else {
            card.contentDescription = getString(R.string.home_new) + ": " + getString(kind.label)
            card.setOnClickListener { startActivity(EditorActivity.newIntent(this, kind)) }
        }
    }

    private fun refresh() {
        val items = recents.list()
            .filter { filter == null || Formats.kindOf(it.name) == filter }
            .filter { nameQuery.isBlank() || it.name.contains(nameQuery, ignoreCase = true) }
        adapter.submit(items)
        emptyText.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun persistPermission(uri: Uri) {
        val rw = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        try {
            contentResolver.takePersistableUriPermission(uri, rw)
        } catch (_: Exception) {
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {
            }
        }
    }

    private fun openRecent(doc: RecentDoc) {
        val uri = Uri.parse(doc.uri)
        lifecycleScope.launch {
            val readable = withContext(Dispatchers.IO) {
                try {
                    contentResolver.openInputStream(uri)?.use { true } ?: false
                } catch (_: Exception) {
                    false
                }
            }
            if (readable) {
                startActivity(EditorActivity.openIntent(this@MainActivity, uri))
            } else {
                // Favoriten bleiben (z. B. Cloud-Datei, gerade ohne Netz)
                if (!doc.pinned) recents.remove(doc.uri)
                refresh()
                MaterialAlertDialogBuilder(this@MainActivity)
                    .setTitle(doc.name)
                    .setMessage(R.string.recent_unavailable)
                    .setPositiveButton(R.string.home_open) { _, _ -> openDocument.launch(Formats.pickerMimeTypes) }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
            }
        }
    }

    /** Aus „Zuletzt verwendet“ entfernen – mit „Rückgängig“. */
    private fun removeRecent(doc: RecentDoc) {
        recents.remove(doc.uri)
        refresh()
        Snackbar.make(findViewById(R.id.root), getString(R.string.recent_removed, doc.name), Snackbar.LENGTH_LONG)
            .setAnchorView(R.id.fabOpen)
            .setAction(R.string.action_undo) {
                recents.restore(doc)
                refresh()
            }
            .show()
    }

    private fun showRecentMenu(anchor: View, doc: RecentDoc) {
        val popup = PopupMenu(anchor.context, anchor)
        popup.menu.add(0, 1, 0, R.string.recent_share)
        popup.menu.add(0, 3, 1, if (doc.pinned) R.string.favorite_remove else R.string.favorite_add)
        popup.menu.add(0, 4, 2, R.string.versions_title)
        popup.menu.add(0, 2, 3, R.string.recent_remove)
        popup.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> shareRecent(doc)
                2 -> removeRecent(doc)
                3 -> togglePin(doc)
                4 -> VersionDialog(this, Uri.parse(doc.uri), doc.name) { refresh() }.show()
            }
            true
        }
        popup.show()
    }

    private fun togglePin(doc: RecentDoc) {
        recents.pin(doc, !doc.pinned)
        refresh()
    }

    private fun shareRecent(doc: RecentDoc) {
        val uri = Uri.parse(doc.uri)
        val send = Intent(Intent.ACTION_SEND)
            .setType(Formats.mimeOfExt(Formats.ext(doc.name)))
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivity(Intent.createChooser(send, doc.name))
        } catch (e: Exception) {
            Snackbar.make(findViewById(R.id.root), e.message ?: "", Snackbar.LENGTH_LONG).show()
        }
    }

    // ---------------------------------------------------------------- Einstellungen

    /** Einstellungen: alles an einem Ort (Design, Mobilansicht, Updates, Standard-App …). */
    private fun showSettings() {
        SettingsSheet(this, prefs, updater, object : SettingsSheet.Actions {
            override fun openDesign() = showDesign()
            override fun openUpdates() = showUpdates()
            override fun openDefaultApps() = showDefaultApps()
            override fun clearRecents() {
                recents.clear()
                refresh()
            }
            override fun openDiagnostics() = DiagLog.show(this@MainActivity)
            override fun openAbout() = showAbout()
        }).show()
    }

    private fun showDesign() {
        designSheet = DesignSheet(this, prefs) {
            reopenDesign = true
            recreate()
        }.show()
    }

    // ------------------------------------------------------------------ Updates

    private fun showUpdates(known: Updater.Check? = null) {
        UpdateSheet(this, updater, known) { apk ->
            pendingApk = apk
            snack(getString(R.string.update_need_permission))
            installPermission.launch(updater.installPermissionIntent())
        }.show()
    }

    private var readySnack: Snackbar? = null

    /**
     * Geladenes Update: Ging der Bildschirm während des Downloads aus, öffnet sich das
     * Installationsfenster jetzt; sonst bleibt ein Hinweis mit „Installieren“, bis es installiert ist.
     */
    private fun offerReadyUpdate() {
        val (file, name) = updater.readyApk() ?: return
        if (UpdateJob.installWhenVisible) {
            UpdateJob.installWhenVisible = false
            installApk(file)
            return
        }
        if (readySnack?.isShownOrQueued == true) return
        readySnack = Snackbar.make(findViewById(R.id.fabOpen), getString(R.string.update_ready_snack, name), Snackbar.LENGTH_INDEFINITE)
            .setAction(R.string.update_install_now) { installApk(file) }
            .also { it.show() }
    }

    private fun installApk(file: java.io.File) {
        if (!updater.canInstall()) {
            pendingApk = file
            snack(getString(R.string.update_need_permission))
            installPermission.launch(updater.installPermissionIntent())
            return
        }
        runCatching { startActivity(updater.installIntent(file)) }
    }

    /** Beim Start höchstens alle 12 Stunden still nachsehen; bei neuer Version ein Hinweis. */
    private fun autoCheckUpdates() {
        if (intent.getBooleanExtra(EXTRA_TEST_FOLDERS, false)) {
            startActivity(Intent(this, FolderActivity::class.java))
            return
        }
        if (intent.getBooleanExtra(EXTRA_TEST_SPEECH, false)) {
            testSpeech()
            return
        }
        if (intent.getBooleanExtra(EXTRA_TEST_DELTA, false)) {
            lifecycleScope.launch(Dispatchers.IO) {
                val patch = java.io.File(getExternalFilesDir(null), "delta-test.odpatch")
                val out = java.io.File(cacheDir, "delta-test.apk")
                val r = runCatching { updater.applyPatch(patch, out, requireFrom = null) { _, _ -> } }
                out.delete()
                Log.i("OfficeDraxTest", "OFFICEDRAX_DELTA " + r.fold({ "ok sha=$it" }, { "fail $it" }))
            }
            return
        }
        intent.getStringExtra(EXTRA_TEST_UPDATE_TOKEN)?.let { token ->
            lifecycleScope.launch {
                val r = updater.check(overrideToken = token)
                val latest = when (r) {
                    is Updater.Check.Available -> r.release
                    is Updater.Check.UpToDate -> r.latest
                    else -> null
                }
                val probe = latest?.let { updater.probeDownload(it, token) }
                Log.i("OfficeDraxTest", "OFFICEDRAX_UPDATE result=${r.javaClass.simpleName} current=${updater.currentVersionCode} " +
                    "latest=${latest?.versionCode} asset=${latest?.size} download=$probe ${(r as? Updater.Check.Failed)?.message ?: ""}")
            }
            return
        }
        if (!updater.autoCheck) return
        if (System.currentTimeMillis() - updater.lastCheck < Updater.AUTO_INTERVAL_MS) return
        lifecycleScope.launch {
            val r = updater.check()
            if (r is Updater.Check.Available && r.release.versionCode != updater.dismissedVersion && !isFinishing) {
                Snackbar.make(findViewById(R.id.fabOpen), getString(R.string.update_snack, r.release.versionName), Snackbar.LENGTH_INDEFINITE)
                    .setAction(R.string.update_snack_show) { showUpdates(r) }
                    .addCallback(object : Snackbar.Callback() {
                        override fun onDismissed(bar: Snackbar?, event: Int) {
                            if (event == Snackbar.Callback.DISMISS_EVENT_SWIPE) updater.dismissedVersion = r.release.versionCode
                        }
                    })
                    .show()
            }
        }
    }

    /** CI: Stimme herunterladen, auspacken und zwei Sätze (Deutsch, Englisch) sprechen. */
    private fun testSpeech() {
        VoiceStore.start(this)
        lifecycleScope.launch {
            var step = ""
            VoiceStore.state.collect { s ->
                if (s.javaClass.simpleName != step) {
                    step = s.javaClass.simpleName
                    Log.i("OfficeDraxTest", "OFFICEDRAX_SPEECH $step ${(s as? VoiceStore.State.Failed)?.message ?: ""}")
                    if (s is VoiceStore.State.Ready) {
                        val chunks = SpeechText.chunks(listOf("Guten Morgen, das ist ein Test.", "And this is the second one."), "de")
                        Speaker.start(this@MainActivity, "test", "Test", chunks, 0, prefs.voice, 1f)
                        SpeechService.start(this@MainActivity)
                    }
                }
            }
        }
        lifecycleScope.launch {
            var last = -1
            Speaker.state.collect { s ->
                if (s.paragraph != last && !s.waiting) {
                    last = s.paragraph
                    Log.i("OfficeDraxTest", "OFFICEDRAX_SPEECH satz=${s.paragraph} ${Speaker.stats}")
                }
                if (s.finished || s.error != null) {
                    Log.i("OfficeDraxTest", "OFFICEDRAX_SPEECH ENDE satz=${s.paragraph} fehler=${s.error} ${Speaker.stats}")
                    Speaker.stop()
                }
            }
        }
    }

    private fun showAbout() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.menu_about)
            .setIcon(R.mipmap.ic_launcher)
            .setMessage(getString(R.string.about_text, BuildConfig.VERSION_NAME))
            .setPositiveButton(R.string.ok, null)
            .show()
    }

    // ---------------------------------------------------------------- Liste

    private inner class RecentAdapter : RecyclerView.Adapter<RecentAdapter.Holder>() {
        private var items: List<RecentDoc> = emptyList()

        fun submit(list: List<RecentDoc>) {
            items = list
            notifyDataSetChanged()
        }

        fun itemAt(position: Int): RecentDoc? = items.getOrNull(position)

        inner class Holder(view: View) : RecyclerView.ViewHolder(view) {
            val icon: ImageView = view.findViewById(R.id.recentIcon)
            val iconBox: View = view.findViewById(R.id.recentIconBox)
            val name: TextView = view.findViewById(R.id.recentName)
            val info: TextView = view.findViewById(R.id.recentInfo)
            val star: ImageButton = view.findViewById(R.id.recentStar)
            val more: ImageButton = view.findViewById(R.id.recentMore)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_recent, parent, false))

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val doc = items[position]
            val kind = Formats.kindOf(doc.name)
            holder.icon.setImageResource(kind?.icon ?: R.drawable.ic_kind_word)
            holder.name.text = doc.name
            // Favorit aus einem Ordner, der noch nie geöffnet wurde: keine Zeitangabe
            val time = if (doc.lastOpened == 0L) "" else DateUtils.getRelativeTimeSpanString(
                doc.lastOpened, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS,
            )
            FolderActivity.paintStar(holder.star, doc.pinned)
            holder.star.setOnClickListener { togglePin(doc) }
            val ext = Formats.ext(doc.name).uppercase()
            holder.info.text = listOf(ext, time.toString(), RecentStore.locationLabel(doc.authority))
                .filter { it.isNotBlank() }.joinToString(" · ")
            holder.itemView.setOnClickListener { openRecent(doc) }
            holder.itemView.setOnLongClickListener {
                showRecentMenu(holder.more, doc)
                true
            }
            holder.more.setOnClickListener { anchor -> showRecentMenu(anchor, doc) }
        }
    }
}
