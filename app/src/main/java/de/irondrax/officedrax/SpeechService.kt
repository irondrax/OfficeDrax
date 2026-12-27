package de.irondrax.officedrax

import android.app.Activity
import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Hält das Vorlesen bei ausgeschaltetem Bildschirm am Laufen und zeigt die Wiedergabe in der
 * Benachrichtigungsleiste und auf dem Sperrbildschirm (auch Kopfhörertasten).
 */
class SpeechService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var session: MediaSession

    /** Kopfhörer abgezogen: nicht über den Lautsprecher weiterlesen. */
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = Speaker.pause()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.action_speak), NotificationManager.IMPORTANCE_LOW),
        )
        session = MediaSession(this, "OfficeDrax").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = Speaker.resume()
                override fun onPause() = Speaker.pause()
                override fun onSkipToNext() = Speaker.skip(1)
                override fun onSkipToPrevious() = Speaker.skip(-1)
                override fun onStop() = Speaker.stop()
            })
            isActive = true
        }
        ContextCompat.registerReceiver(
            this, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        show(Speaker.state.value)
        scope.launch {
            Speaker.state.map { Triple(it.active, it.playing, it.title) }.distinctUntilChanged().collect {
                val s = Speaker.state.value
                if (s.active) show(s) else stopSelf()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            TOGGLE -> Speaker.toggle()
            NEXT -> Speaker.skip(1)
            PREVIOUS -> Speaker.skip(-1)
            STOP -> Speaker.stop()
        }
        // Jeder Start mit startForegroundService muss in den Vordergrund gehen
        show(Speaker.state.value)
        if (!Speaker.state.value.active) stopSelf()
        return START_NOT_STICKY
    }

    private fun show(s: Speaker.State) {
        session.setMetadata(
            MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, s.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, getString(R.string.app_name)).build(),
        )
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                        PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_STOP,
                )
                .setState(
                    if (s.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f,
                ).build(),
        )
        val n = notification(s)
        if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) else startForeground(ID, n)
    }

    private fun notification(s: Speaker.State): Notification {
        fun action(icon: Int, title: Int, action: String) = Notification.Action.Builder(
            Icon.createWithResource(this, icon), getString(title),
            PendingIntent.getService(this, 0, Intent(this, SpeechService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE),
        ).build()
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, SpeechOpenActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_volume)
            .setContentTitle(s.title)
            .setContentText(getString(R.string.action_speak))
            .setContentIntent(open)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(s.playing)
            .addAction(action(R.drawable.ic_skip_previous, R.string.speak_previous, PREVIOUS))
            .addAction(
                if (s.playing) action(R.drawable.ic_pause, R.string.speak_pause, TOGGLE)
                else action(R.drawable.ic_play, R.string.speak_play, TOGGLE),
            )
            .addAction(action(R.drawable.ic_skip_next, R.string.speak_next, NEXT))
            .addAction(action(R.drawable.ic_close, R.string.speak_stop, STOP))
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1, 2))
            .build()
    }

    /** App aus der Übersicht gewischt: Vorlesen beenden. */
    override fun onTaskRemoved(rootIntent: Intent?) = Speaker.stop()

    override fun onDestroy() {
        scope.cancel()
        unregisterReceiver(noisy)
        session.release()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "vorlesen"
        private const val ID = 7
        private const val TOGGLE = "de.irondrax.officedrax.SPEECH_TOGGLE"
        private const val NEXT = "de.irondrax.officedrax.SPEECH_NEXT"
        private const val PREVIOUS = "de.irondrax.officedrax.SPEECH_PREVIOUS"
        private const val STOP = "de.irondrax.officedrax.SPEECH_STOP"

        fun start(context: Context) = ContextCompat.startForegroundService(context, Intent(context, SpeechService::class.java))
    }
}

/**
 * Antippen der Benachrichtigung: holt den Editor nach vorn, der gerade vorliest – auch wenn er in
 * der Aufgabe einer anderen App steckt (z. B. aus einer E-Mail geöffnet). Zeigt selbst nichts an.
 */
class SpeechOpenActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        getSystemService(ActivityManager::class.java).appTasks
            .firstOrNull { runCatching { @Suppress("DEPRECATION") it.taskInfo.id == Speaker.taskId }.getOrDefault(false) }
            ?.moveToFront()
        finish()
    }
}
