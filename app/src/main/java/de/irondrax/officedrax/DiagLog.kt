package de.irondrax.officedrax

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Build
import android.util.Log
import android.util.TypedValue
import android.widget.TextView
import android.widget.Toast
import androidx.core.widget.NestedScrollView
import androidx.webkit.WebViewCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Fehlerbericht: merkt sich Abstürze und die letzten Fehler (Öffnen, Speichern, Editor), damit
 * man sie bequem kopieren oder teilen kann. Enthält nur technische Angaben – App-, Android- und
 * WebView-Version, Gerät, Fehlermeldungen –, nie Dokumentinhalte oder Dateinamen.
 * Alles bleibt auf dem Gerät, bis man den Bericht selbst teilt.
 */
object DiagLog {

    private const val TAG = "OfficeDraxDiag"
    private const val MAX_EVENTS = 60
    private const val MAX_LINE = 400
    private const val PREFS = "diag"

    private var appContext: Context? = null
    private val lock = Any()

    private fun dir(ctx: Context) = File(ctx.filesDir, "diag").apply { mkdirs() }
    private fun eventsFile(ctx: Context) = File(dir(ctx), "events.log")
    private fun crashFile(ctx: Context) = File(dir(ctx), "crash.txt")

    /** Beim App-Start: Abstürze mitschreiben (danach beendet Android die App wie gewohnt). */
    fun install(context: Context) {
        val app = context.applicationContext
        appContext = app
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val sw = StringWriter()
                error.printStackTrace(PrintWriter(sw))
                crashFile(app).writeText(
                    "Absturz ${stamp()} (Thread „${thread.name}“)\n" + sanitize(sw.toString(), emptyList()).take(16_000),
                )
                app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putLong("crashAt", System.currentTimeMillis()).commit()
            } catch (_: Throwable) {
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /**
     * Ereignis merken (z. B. „Öffnen fehlgeschlagen“). [hide] = Texte, die nicht in den Bericht
     * dürfen (Dateiname); sie werden durch „<Datei>“ ersetzt.
     */
    fun note(event: String, detail: String = "", hide: List<String> = emptyList()) {
        val ctx = appContext ?: return
        val line = "${stamp()}  $event" + if (detail.isBlank()) "" else ": " + sanitize(detail, hide)
        Log.i(TAG, line)
        synchronized(lock) {
            try {
                val f = eventsFile(ctx)
                val lines = if (f.exists()) f.readLines() else emptyList()
                f.writeText(trimLines(lines + line.take(MAX_LINE), MAX_EVENTS).joinToString("\n") + "\n")
            } catch (_: Throwable) {
            }
        }
    }

    /** Die letzten [max] Zeilen; doppelte Zeilen direkt hintereinander nur einmal. */
    internal fun trimLines(lines: List<String>, max: Int): List<String> {
        val out = ArrayList<String>(lines.size)
        var lastBody: String? = null
        for (l in lines) {
            val body = l.substringAfter("  ", l)
            if (body == lastBody) continue
            lastBody = body
            out.add(l)
        }
        return if (out.size > max) out.subList(out.size - max, out.size) else out
    }

    /**
     * Private Angaben entfernen: angegebene Texte (Dateinamen), Inhalts-URIs und Pfade, die auf
     * Dateinamen enden können.
     */
    internal fun sanitize(text: String, hide: List<String>): String {
        var s = text
        for (p in hide.filter { it.length >= 3 }.sortedByDescending { it.length }) {
            s = s.replace(p, "<Datei>", ignoreCase = true)
        }
        s = s.replace(Regex("content://[^\\s\"')]+"), "content://<…>")
        s = s.replace(Regex("file://[^\\s\"')]+"), "file://<…>")
        s = s.replace(Regex("/storage/[^\\s\"')]+"), "/storage/<…>")
        s = s.replace(Regex("/__doc/[0-9a-f-]{8,}"), "/__doc/<…>")
        return s
    }

    fun hasUnseenCrash(context: Context): Boolean {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return p.getLong("crashAt", 0) > p.getLong("crashSeen", 0)
    }

    fun markCrashSeen(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong("crashSeen", System.currentTimeMillis()).apply()
    }

    fun isEmpty(context: Context): Boolean =
        !crashFile(context).exists() && (!eventsFile(context).exists() || eventsFile(context).length() == 0L)

    /** Der vollständige Bericht als Text. */
    fun report(context: Context): String = buildString {
        append("OfficeDrax-Fehlerbericht\n")
        append("Erstellt: ").append(stamp()).append('\n')
        append("App: ").append(BuildConfig.VERSION_NAME).append(" (").append(BuildConfig.VERSION_CODE).append(")\n")
        append("Android: ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
        append("Gerät: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
        val wv = try {
            WebViewCompat.getCurrentWebViewPackage(context)?.let { "${it.packageName} ${it.versionName}" }
        } catch (_: Throwable) {
            null
        }
        append("WebView: ").append(wv ?: "unbekannt").append('\n')
        val rt = Runtime.getRuntime()
        append("Speicher (App): ").append(rt.totalMemory() / 1_048_576).append(" / ")
            .append(rt.maxMemory() / 1_048_576).append(" MB\n")
        append("Sprache: ").append(Locale.getDefault().toLanguageTag()).append('\n')
        val crash = crashFile(context)
        append("\n--- Letzter Absturz ---\n")
        append(if (crash.exists()) crash.readText().trim() else "keiner").append('\n')
        append("\n--- Letzte Ereignisse ---\n")
        val ev = eventsFile(context)
        append(if (ev.exists() && ev.length() > 0) ev.readText().trim() else "keine").append('\n')
    }

    fun clear(context: Context) {
        synchronized(lock) {
            crashFile(context).delete()
            eventsFile(context).delete()
        }
        markCrashSeen(context)
    }

    /** Bericht anzeigen: Kopieren, Teilen, Löschen. */
    fun show(activity: Activity) {
        markCrashSeen(activity)
        val text = report(activity)
        val pad = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 20f, activity.resources.displayMetrics).toInt()
        val body = TextView(activity).apply {
            this.text = text
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setTextIsSelectable(true)
            setPadding(pad, pad / 2, pad, 0)
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.diag_title)
            .setView(NestedScrollView(activity).apply { addView(body) })
            .setPositiveButton(R.string.diag_share) { _, _ -> share(activity, text) }
            .setNeutralButton(R.string.diag_copy) { _, _ -> copy(activity, text) }
            .setNegativeButton(R.string.diag_clear) { _, _ ->
                clear(activity)
                Toast.makeText(activity, R.string.diag_cleared, Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun copy(activity: Activity, text: String) {
        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("OfficeDrax-Fehlerbericht", text))
        // Ab Android 13 zeigt das System selbst eine Bestätigung
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(activity, R.string.diag_copied, Toast.LENGTH_SHORT).show()
    }

    private fun share(activity: Activity, text: String) {
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, "OfficeDrax-Fehlerbericht ${BuildConfig.VERSION_NAME}")
            .putExtra(Intent.EXTRA_TEXT, text)
        try {
            activity.startActivity(Intent.createChooser(send, activity.getString(R.string.diag_share)))
        } catch (_: Throwable) {
            copy(activity, text)
        }
    }

    private fun stamp(): String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.GERMANY).format(Date())
}
