package de.irondrax.officedrax

import android.text.format.Formatter
import android.view.View
import android.widget.ImageButton
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Vorlesen im Editor: Bedienleiste unten, Stimme einmalig laden, Ansicht mitlaufen lassen. */
class SpeechBar(
    private val activity: AppCompatActivity,
    private val prefs: Prefs,
    private val owner: String,
    private val title: () -> String,
    private val language: () -> String,
    /** Befehl an den Editor: „text“, „follow“ (mit Absatz) oder „end“. */
    private val command: (String, Int) -> Unit,
) {
    private val bar: View = activity.findViewById(R.id.speechBar)
    private val play: ImageButton = activity.findViewById(R.id.speechPlay)
    private val status: TextView = activity.findViewById(R.id.speechStatus)
    private val speed: TextView = activity.findViewById(R.id.speechSpeed)
    private var watch: Job? = null
    private var requested = false
    private var followed = -1
    private var paragraphs = 0

    init {
        play.setOnClickListener { Speaker.toggle() }
        activity.findViewById<View>(R.id.speechPrevious).setOnClickListener { Speaker.skip(-1) }
        activity.findViewById<View>(R.id.speechNext).setOnClickListener { Speaker.skip(1) }
        activity.findViewById<View>(R.id.speechClose).setOnClickListener { stop() }
        activity.findViewById<View>(R.id.speechVoice).setOnClickListener { chooseVoice() }
        speed.setOnClickListener { chooseSpeed() }
    }

    private fun mine() = Speaker.owner == owner && Speaker.state.value.active

    /** Menü „Vorlesen“: starten bzw. beenden. */
    fun toggle() {
        if (mine()) stop() else if (VoiceStore.installed(activity)) begin() else offerVoice()
    }

    fun stop() {
        requested = false
        if (Speaker.owner == owner) Speaker.stop()
        hide()
    }

    /** Der Editor wird geschlossen. */
    fun release() {
        watch?.cancel()
        if (Speaker.owner == owner) Speaker.stop()
    }

    private fun begin() {
        requested = true
        bar.visibility = View.VISIBLE
        status.setText(R.string.speak_preparing)
        showSpeed()
        command("text", 0)
    }

    /** Der Editor hat den Text geliefert. */
    fun onText(data: JSONObject) {
        if (!requested) return
        requested = false
        val arr = data.optJSONArray("paras")
        val paras = List(arr?.length() ?: 0) { arr!!.optString(it) }
        val first = data.optInt("start")
        val lang = if (language() == "en") "en" else "de"
        activity.lifecycleScope.launch {
            val chunks = withContext(Dispatchers.Default) { SpeechText.chunks(paras, lang) }
            if (chunks.isEmpty()) {
                hide()
                snack(R.string.speak_no_text)
                return@launch
            }
            paragraphs = paras.size
            val from = chunks.indexOfFirst { it.index >= first }.coerceAtLeast(0)
            followed = -1
            Speaker.taskId = activity.taskId
            Speaker.start(activity, owner, title(), chunks, from, prefs.voice, prefs.voiceSpeed)
            runCatching { SpeechService.start(activity) }
            watch()
        }
    }

    private fun watch() {
        watch?.cancel()
        watch = activity.lifecycleScope.launch {
            Speaker.state.collect { s ->
                if (Speaker.owner != owner) {
                    hide()
                } else if (s.error != null) {
                    Speaker.stop()
                    hide()
                    Snackbar.make(bar, activity.getString(R.string.speak_failed, s.error), Snackbar.LENGTH_LONG).show()
                } else if (s.finished) {
                    Speaker.stop()
                    hide()
                } else {
                    render(s)
                    if (s.paragraph != followed) follow()
                }
            }
        }
    }

    private fun render(s: Speaker.State) {
        play.setImageResource(if (s.playing) R.drawable.ic_pause else R.drawable.ic_play)
        play.contentDescription = activity.getString(if (s.playing) R.string.speak_pause else R.string.speak_play)
        status.text = if (s.waiting && s.playing) activity.getString(R.string.speak_preparing)
        else activity.getString(R.string.speak_position, s.paragraph + 1, paragraphs)
        showSpeed()
    }

    /** Aktuellen Absatz im Dokument zeigen – nicht, während jemand tippt (das würde den Cursor versetzen). */
    fun follow() {
        if (!mine()) return
        val typing = ViewCompat.getRootWindowInsets(bar)?.isVisible(WindowInsetsCompat.Type.ime()) == true
        val p = Speaker.state.value.paragraph
        if (p < 0 || typing) return
        followed = p
        command("follow", p)
    }

    private fun hide() {
        watch?.cancel()
        watch = null
        if (bar.visibility == View.VISIBLE) {
            bar.visibility = View.GONE
            command("end", 0)
        }
    }

    private fun snack(text: Int) = Snackbar.make(bar.rootView.findViewById(R.id.root), text, Snackbar.LENGTH_LONG).show()

    // ------------------------------------------------------------------ Tempo und Stimme

    private fun showSpeed() {
        speed.text = activity.getString(R.string.speak_speed_value, label(prefs.voiceSpeed))
    }

    private fun label(v: Float) = java.text.DecimalFormat("0.0#").format(v.toDouble())

    private fun chooseSpeed() {
        val values = floatArrayOf(0.7f, 0.85f, 1f, 1.15f, 1.3f, 1.5f, 1.8f)
        val current = values.indices.minByOrNull { kotlin.math.abs(values[it] - prefs.voiceSpeed) } ?: 2
        MaterialAlertDialogBuilder(activity).setTitle(R.string.speak_speed)
            .setSingleChoiceItems(values.map { activity.getString(R.string.speak_speed_value, label(it)) }.toTypedArray(), current) { d, i ->
                prefs.voiceSpeed = values[i]
                Speaker.setVoice(prefs.voice, prefs.voiceSpeed)
                showSpeed()
                d.dismiss()
            }.show()
    }

    /** Antippen lässt die Stimme sofort weiterlesen – so lässt sie sich gleich anhören. */
    private fun chooseVoice() {
        val names = Array(VoiceStore.VOICES) {
            if (it < 5) activity.getString(R.string.voice_female, it + 1) else activity.getString(R.string.voice_male, it - 4)
        }
        MaterialAlertDialogBuilder(activity).setTitle(R.string.speak_voice)
            .setSingleChoiceItems(names, prefs.voice) { _, i ->
                prefs.voice = i
                Speaker.setVoice(i, prefs.voiceSpeed)
            }
            .setPositiveButton(R.string.ok, null).show()
    }

    // ------------------------------------------------------------------ Stimme laden

    private fun offerVoice() {
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.voice_title)
            .setMessage(activity.getString(R.string.voice_text, Formatter.formatShortFileSize(activity, VoiceStore.DOWNLOAD_BYTES)))
            .setPositiveButton(R.string.voice_load) { _, _ -> loadVoice() }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun loadVoice() {
        val density = activity.resources.displayMetrics.density
        val progress = LinearProgressIndicator(activity).apply { max = 1000 }
        val box = android.widget.FrameLayout(activity).apply {
            setPadding((24 * density).toInt(), (20 * density).toInt(), (24 * density).toInt(), 0)
            addView(progress)
        }
        var job: Job? = null
        val dialog: AlertDialog = MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.voice_title)
            .setMessage(R.string.voice_loading)
            .setView(box)
            .setCancelable(false)
            .setNegativeButton(R.string.cancel) { _, _ ->
                job?.cancel()
                VoiceStore.cancel()
            }
            .show()
        VoiceStore.start(activity)
        job = activity.lifecycleScope.launch {
            VoiceStore.state.collect { s ->
                when (s) {
                    is VoiceStore.State.Loading -> progress.setProgressCompat((s.done * 1000 / s.total).toInt(), true)
                    is VoiceStore.State.Unpacking -> {
                        dialog.setMessage(activity.getString(R.string.voice_unpacking))
                        progress.visibility = View.INVISIBLE
                        progress.isIndeterminate = true
                        progress.visibility = View.VISIBLE
                    }
                    is VoiceStore.State.Ready -> {
                        dialog.dismiss()
                        begin()
                        job?.cancel()
                    }
                    is VoiceStore.State.Failed -> {
                        dialog.dismiss()
                        MaterialAlertDialogBuilder(activity).setTitle(R.string.voice_title)
                            .setMessage(activity.getString(R.string.voice_failed, s.message))
                            .setPositiveButton(R.string.voice_retry) { _, _ -> loadVoice() }
                            .setNegativeButton(R.string.cancel, null).show()
                        job?.cancel()
                    }
                    is VoiceStore.State.Idle -> Unit
                }
            }
        }
    }
}
