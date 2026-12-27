package de.irondrax.officedrax

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.PowerManager
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.max

/**
 * Vorlesen: rechnet die Sprache Stück für Stück voraus (immer ein paar Sätze Vorsprung) und spielt
 * sie ab. Unabhängig von der Activity – läuft bei ausgeschaltetem Bildschirm weiter ([SpeechService]).
 */
object Speaker {
    data class State(
        val active: Boolean = false,
        val playing: Boolean = false,
        /** Stimme wird vorbereitet bzw. der nächste Satz ist noch nicht fertig. */
        val waiting: Boolean = false,
        val chunk: Int = 0,
        val paragraph: Int = -1,
        val title: String = "",
        val finished: Boolean = false,
        val error: String? = null,
    )

    private class Sound(val index: Int, val samples: FloatArray, val rate: Int)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    /** Wer das Vorlesen gestartet hat (Editor-Kennung) – nur der zeigt Leiste und Markierung. */
    @Volatile
    var owner: String? = null
        private set

    /** Aufgabe (Task), in der dieser Editor liegt – für das Antippen der Benachrichtigung. */
    @Volatile
    var taskId = -1

    private lateinit var app: Context
    private var chunks: List<SpeechText.Chunk> = emptyList()
    private var job: Job? = null
    private val engineLock = Mutex()
    private var engine: OfflineTts? = null

    @Volatile
    private var paused = false

    @Volatile
    private var track: AudioTrack? = null

    /** Bisher an [track] übergebene Töne. */
    private var written = 0

    @Volatile
    private var voice = 0

    @Volatile
    private var speed = 1f
    private var pausedByFocus = false
    private var focus: AudioFocusRequest? = null
    private var wakeLock: PowerManager.WakeLock? = null

    /** Für den CI-Test: gerechnete Töne und Rechenzeit. */
    @Volatile
    var stats = "-"
        private set

    val chunkCount: Int get() = chunks.size

    fun start(context: Context, owner: String, title: String, chunks: List<SpeechText.Chunk>, from: Int, voice: Int, speed: Float) {
        app = context.applicationContext
        this.owner = owner
        this.chunks = chunks
        this.voice = voice
        this.speed = speed
        paused = false
        _state.value = State(active = true, playing = true, waiting = true, chunk = from, title = title)
        requestFocus()
        acquireWakeLock()
        play(from)
    }

    fun toggle() = if (_state.value.playing) pause() else resume()

    fun pause() {
        if (!_state.value.active || paused) return
        paused = true
        runCatching { track?.pause() }
        _state.update { it.copy(playing = false) }
        releaseWakeLock()
    }

    fun resume() {
        if (!_state.value.active) return
        pausedByFocus = false
        requestFocus()
        acquireWakeLock()
        paused = false
        runCatching { track?.play() }
        _state.update { it.copy(playing = true) }
    }

    /** Einen Absatz vor bzw. zurück (zurück: erst an den Anfang des laufenden Absatzes). */
    fun skip(direction: Int) {
        val s = _state.value
        if (!s.active || chunks.isEmpty()) return
        val here = chunks[s.chunk.coerceIn(chunks.indices)].index
        val first = chunks.indexOfFirst { it.index == here }
        val target = if (direction > 0) {
            chunks.indexOfFirst { it.index > here }.takeIf { it >= 0 } ?: return
        } else if (s.chunk > first) {
            first
        } else {
            chunks.getOrNull(first - 1)?.let { p -> chunks.indexOfFirst { it.index == p.index } } ?: 0
        }
        play(target)
    }

    fun setVoice(value: Int, newSpeed: Float) {
        if (value == voice && newSpeed == speed) return
        voice = value
        speed = newSpeed
        if (_state.value.active) play(_state.value.chunk)
    }

    fun stop() {
        val old = job
        job = null
        owner = null
        chunks = emptyList()
        paused = false
        _state.value = State()
        runCatching { track?.pause() }
        abandonFocus()
        releaseWakeLock()
        scope.launch {
            old?.cancelAndJoin()
            // Speicher freigeben (gut 200 MB) – sofern nicht gleich wieder vorgelesen wird
            engineLock.withLock {
                if (job == null) {
                    engine?.release()
                    engine = null
                }
            }
        }
    }

    // ------------------------------------------------------------------ Ablauf

    private fun play(from: Int) {
        val old = job
        runCatching { track?.pause() }
        _state.update { it.copy(waiting = true, chunk = from, paragraph = chunks[from].index) }
        val list = chunks
        job = scope.launch {
            old?.cancelAndJoin()
            try {
                run(list, from)
                ensureActive()
                _state.update { it.copy(active = false, playing = false, waiting = false, finished = true) }
                abandonFocus()
                releaseWakeLock()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) { // auch UnsatisfiedLinkError, OutOfMemoryError
                DiagLog.note("Vorlesen fehlgeschlagen", e.toString())
                _state.update { it.copy(
                    active = false, playing = false, waiting = false, error = e.message ?: e.javaClass.simpleName,
                ) }
                abandonFocus()
                releaseWakeLock()
            }
        }
    }

    private suspend fun run(list: List<SpeechText.Chunk>, from: Int) = coroutineScope {
        val ready = Channel<Sound>(3)
        val done = java.util.concurrent.atomic.AtomicInteger(from)
        val producer = launch(Dispatchers.Default) {
            for (i in from until list.size) {
                ensureActive()
                val sound = synthesize(list[i], i)
                done.set(i + 1)
                ready.send(sound)
            }
            ready.close()
        }
        try {
            for (sound in ready) {
                playSound(sound, list[sound.index])
                _state.update { it.copy(waiting = done.get() <= sound.index + 1 && sound.index < list.lastIndex) }
            }
            drain()
        } finally {
            producer.cancel()
            track?.let { t ->
                track = null
                runCatching { t.pause() }
                runCatching { t.flush() }
                t.release()
            }
        }
    }

    private suspend fun synthesize(chunk: SpeechText.Chunk, index: Int): Sound = engineLock.withLock {
        val tts = engine ?: OfflineTts(config = config(VoiceStore.dir(app).path)).also { engine = it }
        val t0 = System.nanoTime()
        val audio = tts.generateWithConfig(
            chunk.text,
            GenerationConfig(sid = voice, speed = speed, numSteps = steps, extra = mapOf("lang" to chunk.lang)),
        )
        val took = (System.nanoTime() - t0) / 1e9
        val length = audio.samples.size / audio.sampleRate.toDouble()
        if (audio.samples.isNotEmpty()) {
            // Langsames Gerät: weniger Rechenschritte, damit keine Pausen entstehen
            if (took > length * 0.7) steps = 5
            stats = "text=${chunk.lang} ton=%.1fs rechnen=%.1fs rate=%d".format(java.util.Locale.ROOT, length, took, audio.sampleRate)
        }
        val silence = (audio.sampleRate * (if (chunk.paragraphEnd) 0.45 else 0.12) / speed).toInt()
        Sound(index, audio.samples.copyOf(audio.samples.size + silence), audio.sampleRate)
    }

    @Volatile
    private var steps = 8

    private fun config(dir: String) = OfflineTtsConfig(
        model = OfflineTtsModelConfig(
            supertonic = OfflineTtsSupertonicModelConfig(
                durationPredictor = "$dir/duration_predictor.int8.onnx",
                textEncoder = "$dir/text_encoder.int8.onnx",
                vectorEstimator = "$dir/vector_estimator.int8.onnx",
                vocoder = "$dir/vocoder.int8.onnx",
                ttsJson = "$dir/tts.json",
                unicodeIndexer = "$dir/unicode_indexer.bin",
                voiceStyle = "$dir/voice.bin",
            ),
            numThreads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4),
        ),
    )

    private suspend fun playSound(sound: Sound, chunk: SpeechText.Chunk) = coroutineScope {
        val t = track ?: newTrack(sound.rate).also {
            written = 0
            track = it
            if (!paused) it.play()
        }
        _state.update { it.copy(waiting = false, chunk = sound.index, paragraph = chunk.index) }
        wakeLock?.let { if (it.isHeld) it.acquire(WAKE_MS) }
        var at = 0
        while (at < sound.samples.size) {
            ensureActive()
            if (paused) {
                delay(60)
                continue
            }
            val n = t.write(sound.samples, at, minOf(2048, sound.samples.size - at), AudioTrack.WRITE_NON_BLOCKING)
            if (n < 0) throw IllegalStateException("AudioTrack $n")
            at += n
            written += n
            // Puffer voll (oder gerade angehalten): kurz warten statt zu blockieren
            if (n == 0) {
                if (!paused && t.playState != AudioTrack.PLAYSTATE_PLAYING) t.play()
                delay(20)
            }
        }
    }

    /**
     * Den Rest im Puffer noch ausspielen lassen: Stille nachschieben und warten, bis der letzte Ton
     * durch ist (AudioTrack.stop() meldet danach keine Position mehr, flush() schnitte das Ende ab).
     */
    private suspend fun drain() = coroutineScope {
        val t = track ?: return@coroutineScope
        val end = written
        val silence = FloatArray(t.bufferSizeInFrames)
        var last = -1
        var idle = 0
        var at = 0
        while (isActive && idle < 20) {
            if (!paused) {
                if (at < silence.size) at += max(0, t.write(silence, at, silence.size - at, AudioTrack.WRITE_NON_BLOCKING))
                val head = t.playbackHeadPosition
                if (head >= end) break
                if (head == last) idle++ else idle = 0
                last = head
            }
            delay(50)
        }
    }

    private fun newTrack(rate: Int): AudioTrack {
        val format = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(rate)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        return AudioTrack.Builder().setAudioAttributes(attributes()).setAudioFormat(format)
            .setBufferSizeInBytes(max(min, rate * 4 / 4)).setTransferMode(AudioTrack.MODE_STREAM).build()
    }

    private fun attributes() = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()

    // ------------------------------------------------------------------ Android: Tonfokus, wach bleiben

    /** Anruf, Navigationsansage, andere Wiedergabe: anhalten und danach weiterlesen. */
    private fun requestFocus() {
        val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val request = focus ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attributes())
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener { change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_LOSS -> pause()
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK ->
                        if (_state.value.playing) {
                            pause()
                            pausedByFocus = true
                        }
                    AudioManager.AUDIOFOCUS_GAIN -> if (pausedByFocus) resume()
                }
            }.build().also { focus = it }
        am.requestAudioFocus(request)
    }

    private fun abandonFocus() {
        pausedByFocus = false
        val f = focus ?: return
        focus = null
        (app.getSystemService(Context.AUDIO_SERVICE) as AudioManager).abandonAudioFocusRequest(f)
    }

    private const val WAKE_MS = 5 * 60_000L

    private fun acquireWakeLock() {
        val lock = wakeLock ?: (app.getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "OfficeDrax:Vorlesen")
            .apply { setReferenceCounted(false) }.also { wakeLock = it }
        lock.acquire(WAKE_MS)
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
    }
}
