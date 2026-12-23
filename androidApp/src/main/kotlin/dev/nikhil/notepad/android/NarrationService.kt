package dev.nikhil.notepad.android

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
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import dev.nikhil.notepad.app.NotepadStore
import dev.nikhil.notepad.app.SpeechIntent
import dev.nikhil.notepad.narrator.NarrationState
import dev.nikhil.notepad.narrator.PlaybackStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Keeps speech going with the screen off, and puts its controls in the notification, on the lock
 * screen and on headphone buttons. It runs while something is being read aloud.
 */
class NarrationService : Service() {
    private class Shown(val title: String, val status: PlaybackStatus, val rate: Float) {
        val isPlaying: Boolean get() = status == PlaybackStatus.Playing
        override fun equals(other: Any?) = other is Shown && title == other.title && status == other.status && rate == other.rate
        override fun hashCode() = title.hashCode() * 31 + status.hashCode()
    }

    private val scope: CoroutineScope = MainScope()
    private val store: NotepadStore get() = (application as NotepadApplication).store
    private lateinit var session: MediaSession
    private lateinit var focus: SpeechFocus
    private lateinit var wakeLock: PowerManager.WakeLock

    private val headphonesUnplugged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = store.dispatch(SpeechIntent.Pause)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL, getString(R.string.reading_aloud), NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        session = MediaSession(this, "narration").apply {
            setCallback(Controls(store))
            setPlaybackToLocal(SPEECH)
            isActive = true
        }
        focus = SpeechFocus(getSystemService(AudioManager::class.java), store)
        wakeLock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:narration")
        registerReceiver(headphonesUnplugged, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        scope.launch {
            combine(store.narration, store.state.map { it.speech.source?.title.orEmpty() }) { now, title -> shown(now, title) }
                .distinctUntilChanged()
                .collect(::show)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // The system expects a notification soon after every start.
        show(shown(store.narration.value, store.state.value.speech.source?.title.orEmpty()))
        when (intent?.action) {
            PLAY_OR_PAUSE -> store.dispatch(SpeechIntent.PlayOrPause)
            BACK -> store.dispatch(SpeechIntent.Skip(-1))
            FORWARD -> store.dispatch(SpeechIntent.Skip(1))
            STOP -> store.dispatch(SpeechIntent.Stop)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        scope.cancel()
        unregisterReceiver(headphonesUnplugged)
        focus.release()
        if (wakeLock.isHeld) wakeLock.release()
        session.release()
        super.onDestroy()
    }

    private fun shown(now: NarrationState, title: String) = Shown(title, now.status, now.rate)

    private fun show(now: Shown) {
        describe(now)
        val notification = notification(now)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIFICATION, notification)
        }
        if (now.isPlaying) {
            focus.request()
            if (!wakeLock.isHeld) wakeLock.acquire(LONGEST_LISTENING_MILLIS)
        } else if (wakeLock.isHeld) {
            wakeLock.release()
        }
        if (now.status == PlaybackStatus.Idle) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun describe(now: Shown) {
        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, now.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, getString(R.string.app_name))
                .build(),
        )
        val state = when (now.status) {
            PlaybackStatus.Idle -> PlaybackState.STATE_STOPPED
            PlaybackStatus.Playing -> PlaybackState.STATE_PLAYING
            PlaybackStatus.Paused, PlaybackStatus.Failed -> PlaybackState.STATE_PAUSED
        }
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(ACTIONS)
                .setState(state, PlaybackState.PLAYBACK_POSITION_UNKNOWN, if (now.isPlaying) now.rate else 0f, SystemClock.elapsedRealtime())
                .build(),
        )
    }

    private fun notification(now: Shown): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        return builder
            .setSmallIcon(R.drawable.ic_speaker)
            .setContentTitle(now.title)
            .setContentText(getString(R.string.reading_aloud))
            .setContentIntent(open)
            .setOngoing(now.isPlaying)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(action(android.R.drawable.ic_media_previous, R.string.previous_sentence, BACK))
            .addAction(
                if (now.isPlaying) action(android.R.drawable.ic_media_pause, R.string.pause, PLAY_OR_PAUSE)
                else action(android.R.drawable.ic_media_play, R.string.play, PLAY_OR_PAUSE),
            )
            .addAction(action(android.R.drawable.ic_media_next, R.string.next_sentence, FORWARD))
            .addAction(action(android.R.drawable.ic_menu_close_clear_cancel, R.string.stop, STOP))
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1, 2))
            .build()
    }

    private fun action(icon: Int, label: Int, name: String): Notification.Action {
        val intent = PendingIntent.getService(this, 0, Intent(this, NarrationService::class.java).setAction(name), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Action.Builder(Icon.createWithResource(this, icon), getString(label), intent).build()
    }

    /** Buttons on the lock screen, headphones, watches and in cars. */
    private class Controls(private val store: NotepadStore) : MediaSession.Callback() {
        override fun onPlay() = store.dispatch(SpeechIntent.Resume)
        override fun onPause() = store.dispatch(SpeechIntent.Pause)
        override fun onStop() = store.dispatch(SpeechIntent.Stop)
        override fun onSkipToNext() = store.dispatch(SpeechIntent.Skip(1))
        override fun onSkipToPrevious() = store.dispatch(SpeechIntent.Skip(-1))
    }

    companion object {
        private const val CHANNEL = "narration"
        private const val NOTIFICATION = 1
        private const val PLAY_OR_PAUSE = "play_or_pause"
        private const val BACK = "back"
        private const val FORWARD = "forward"
        private const val STOP = "stop"
        private const val LONGEST_LISTENING_MILLIS = 12 * 60 * 60 * 1000L
        private const val ACTIONS = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_STOP or PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS

        private var isRunning = false

        private fun start(context: Context) {
            val intent = Intent(context, NarrationService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent) else context.startService(intent)
        }

        /** The system refuses while the app is in the background, for example when a voice download ends there. */
        fun startOrPause(context: Context, store: NotepadStore) {
            if (isRunning) return
            try {
                start(context)
            } catch (_: IllegalStateException) {
                store.dispatch(SpeechIntent.Pause)
            }
        }
    }
}

private val SPEECH: AudioAttributes = AudioAttributes.Builder()
    .setUsage(AudioAttributes.USAGE_MEDIA)
    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
    .build()

/** Pauses for phone calls and other apps, and goes on after short interruptions. */
private class SpeechFocus(private val audio: AudioManager, private val store: NotepadStore) : AudioManager.OnAudioFocusChangeListener {
    private var isHeld = false
    private var resumeLater = false
    private var request: AudioFocusRequest? = null

    fun request() {
        resumeLater = false
        if (isHeld) return
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val wanted = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(SPEECH)
                // Quieter speech under a navigation prompt would be lost, so pause instead.
                .setWillPauseWhenDucked(true)
                .setOnAudioFocusChangeListener(this)
                .build()
            request = wanted
            audio.requestAudioFocus(wanted)
        } else {
            @Suppress("DEPRECATION")
            audio.requestAudioFocus(this, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        }
        isHeld = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (!isHeld) store.dispatch(SpeechIntent.Pause)
    }

    override fun onAudioFocusChange(change: Int) {
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> if (resumeLater) store.dispatch(SpeechIntent.Resume)
            AudioManager.AUDIOFOCUS_LOSS -> {
                isHeld = false
                store.dispatch(SpeechIntent.Pause)
            }
            else -> {
                resumeLater = store.narration.value.isPlaying
                store.dispatch(SpeechIntent.Pause)
            }
        }
    }

    fun release() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            request?.let(audio::abandonAudioFocusRequest)
        } else {
            @Suppress("DEPRECATION")
            audio.abandonAudioFocus(this)
        }
        isHeld = false
    }
}
