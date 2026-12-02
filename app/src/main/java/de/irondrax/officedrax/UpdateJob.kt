package de.irondrax.officedrax

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * Laden eines Updates – unabhängig vom Einstellungsfenster und von der Activity. Geht der
 * Bildschirm aus oder wird die Startseite neu aufgebaut, läuft der Download weiter und die
 * geladene APK bleibt installierbar.
 */
object UpdateJob {
    sealed class State {
        object Idle : State()
        data class Running(val versionName: String, val done: Long, val total: Long) : State()
        data class Ready(val file: File, val versionName: String) : State()
        data class Failed(val message: String) : State()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state
    private var job: Job? = null

    /**
     * Das Installationsfenster soll sich öffnen, sobald OfficeDrax wieder im Vordergrund ist
     * (Android erlaubt das nicht aus dem Hintergrund, z. B. bei ausgeschaltetem Bildschirm).
     */
    @Volatile
    var installWhenVisible = false

    fun start(context: Context, release: Updater.Release) {
        if (job?.isActive == true) return
        val updater = Updater(context.applicationContext)
        _state.value = State.Running(release.versionName, 0, release.size)
        job = scope.launch {
            val result = runCatching {
                updater.download(release) { done, total ->
                    _state.value = State.Running(release.versionName, done, total)
                }
            }
            result.onSuccess { file ->
                updater.markReady(file, release)
                installWhenVisible = true
                _state.value = State.Ready(file, release.versionName)
            }.onFailure { e ->
                _state.value = State.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    /** Zustand nach dem Öffnen des Fensters: laufender Download oder bereits geladene APK. */
    fun current(updater: Updater): State {
        val s = _state.value
        if (s is State.Running || s is State.Ready) return s
        return updater.readyApk()?.let { (file, name) -> State.Ready(file, name) } ?: s
    }
}
