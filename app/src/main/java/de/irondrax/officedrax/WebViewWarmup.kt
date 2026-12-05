package de.irondrax.officedrax

import android.app.Activity
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.MutableContextWrapper
import android.content.res.Configuration
import android.os.Looper
import android.util.Log

/**
 * Schnellerer Start des Editors: Während die Startseite zu sehen ist, wird im Leerlauf schon eine
 * WebView angelegt. Damit sind die Browser-Engine geladen und ihr Darstellungsprozess gestartet,
 * bevor ein Dokument geöffnet wird – der Editor übernimmt diese WebView dann einfach.
 *
 * Verlässt man die App, wird die vorbereitete WebView wieder freigegeben (kein Speicher im
 * Hintergrund belegt).
 */
object WebViewWarmup {

    private const val TAG = "OfficeDraxWarmup"
    private var spare: OfficeWebView? = null
    private var callbacksRegistered = false

    /** Im Leerlauf des Hauptthreads eine WebView vorbereiten (nur eine, nur einmal). */
    fun prewarm(context: Context) {
        val app = context.applicationContext
        registerCallbacks(app)
        Looper.myQueue().addIdleHandler {
            if (spare == null) {
                try {
                    val t = android.os.SystemClock.elapsedRealtime()
                    spare = OfficeWebView(MutableContextWrapper(app)).apply {
                        // Startet den Darstellungsprozess der WebView
                        loadUrl("about:blank")
                    }
                    Log.i(TAG, "WebView vorbereitet (${android.os.SystemClock.elapsedRealtime() - t} ms)")
                } catch (e: Throwable) {
                    // z. B. WebView gerade in Aktualisierung – dann eben ohne Vorbereitung
                    Log.w(TAG, "WebView nicht vorbereitet", e)
                    spare = null
                }
            }
            false
        }
    }

    /** Vorbereitete WebView für [activity] übernehmen (oder null, wenn keine bereitliegt). */
    fun take(activity: Activity): OfficeWebView? {
        val view = spare ?: return null
        spare = null
        (view.context as? MutableContextWrapper)?.baseContext = activity
        return view
    }

    fun release() {
        spare?.let {
            try {
                it.destroy()
            } catch (_: Throwable) {
            }
        }
        spare = null
    }

    private fun registerCallbacks(app: Context) {
        if (callbacksRegistered) return
        callbacksRegistered = true
        app.registerComponentCallbacks(object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) {
                // App nicht mehr sichtbar oder Speicher knapp: freigeben
                @Suppress("DEPRECATION")
                if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) release()
            }

            override fun onConfigurationChanged(newConfig: Configuration) {}

            @Deprecated("Deprecated in Java")
            override fun onLowMemory() = release()
        })
    }
}
