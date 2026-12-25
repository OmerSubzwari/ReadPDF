package com.personal.readpdf.aloud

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
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import androidx.compose.runtime.snapshotFlow
import com.personal.readpdf.App
import com.personal.readpdf.MainActivity
import com.personal.readpdf.R
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** The PDF that is being read aloud, for the lock screen. */
class NowReading(val aloud: Aloud, val pages: Int, private val getTitle: () -> String) {
    val title get() = getTitle()
}

/** Keeps the voice going while the screen is off or another app is used, and shows its buttons there. */
class AloudService : Service() {
    private data class Shown(val title: String, val page: Int, val pages: Int, val isPlaying: Boolean)

    private val scope = MainScope()
    private var watching: Job? = null
    private var shown: Shown? = null
    private val aloud get() = (application as App).nowReading?.aloud
    private lateinit var session: MediaSession
    private lateinit var wake: PowerManager.WakeLock
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private val audio by lazy { getSystemService(AudioManager::class.java) }

    /**
     * Android sends the buttons of headphones to the app that played sound last. The voice is played by another app,
     * so this one has to play something too: silence.
     */
    private val silence by lazy {
        val format = AudioFormat.Builder().setSampleRate(8000).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        val second = ShortArray(8000)
        AudioTrack.Builder().setAudioAttributes(SPEECH).setAudioFormat(format).setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(second.size * 2).build().apply {
            write(second, 0, second.size)
            setLoopPoints(0, second.size, -1)
        }
    }

    private var hasFocus = false
    private var goOn = false // when the other sound is over
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(SPEECH).setWillPauseWhenDucked(true)
        .setOnAudioFocusChangeListener({ change ->
            when (change) {
                AudioManager.AUDIOFOCUS_GAIN -> if (goOn) aloud?.play()
                AudioManager.AUDIOFOCUS_LOSS -> { hasFocus = false; aloud?.pause() }
                else -> if (aloud?.isPlaying == true) { aloud?.pause(); goOn = true }
            }
        }, Handler(Looper.getMainLooper())).build()

    /** The headphones were pulled out. Nobody wants to go on over the loudspeaker then. */
    private val unplugged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { aloud?.pause() }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        notifications.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.aloud), NotificationManager.IMPORTANCE_LOW))
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ReadPDF:aloud").apply { setReferenceCounted(false) }
        session = MediaSession(this, "ReadPDF").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { aloud?.play() }
                override fun onPause() { aloud?.pause() }
                override fun onStop() { aloud?.stop() }
                override fun onSkipToNext() { aloud?.next() }
                override fun onSkipToPrevious() { aloud?.back() }
            }, Handler(Looper.getMainLooper()))
            setSessionActivity(openApp())
            isActive = true
        }
        registerReceiver(unplugged, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            BACK -> aloud?.back()
            PLAY -> aloud?.run { if (isPlaying) pause() else play() }
            NEXT -> aloud?.next()
        }
        // Android wants to see this after every start, even if the voice has stopped meanwhile
        val now = now() ?: shown ?: Shown(getString(R.string.app_name), 1, 1, isPlaying = false)
        tell(now)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) startForeground(NOTICE, notice(now), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        else startForeground(NOTICE, notice(now))
        if (watching == null) watching = scope.launch { snapshotFlow(::now).collect(::show) }
        return START_NOT_STICKY
    }

    private fun now(): Shown? {
        val now = (application as App).nowReading ?: return null
        val piece = now.aloud.piece ?: return null
        return Shown(now.title, piece.page + 1, now.pages, now.aloud.isPlaying)
    }

    private fun show(now: Shown?) {
        if (now == null) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        shown = now
        tell(now)
        notifications.notify(NOTICE, notice(now))
        if (now.isPlaying) {
            goOn = false
            if (!hasFocus) hasFocus = audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            if (!hasFocus) return aloud?.pause() ?: Unit // for example during a call
            wake.acquire()
            silence.play()
        } else {
            wake.release()
            silence.pause()
        }
    }

    private fun tell(now: Shown) {
        val can = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP or
            PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS
        session.setPlaybackState(
            PlaybackState.Builder().setActions(can)
                .setState(if (now.isPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f).build()
        )
        session.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, now.title).putString(MediaMetadata.METADATA_KEY_ARTIST, now.place()).build())
    }

    private fun Shown.place() = getString(R.string.page_description, page, pages)

    private fun notice(now: Shown): Notification = Notification.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.ic_voice).setContentTitle(now.title).setContentText(now.place())
        .setContentIntent(openApp()).setVisibility(Notification.VISIBILITY_PUBLIC).setOngoing(now.isPlaying)
        .addAction(action(BACK, R.drawable.ic_previous, R.string.aloud_before))
        .addAction(if (now.isPlaying) action(PLAY, R.drawable.ic_pause, R.string.aloud_pause) else action(PLAY, R.drawable.ic_play, R.string.aloud_play))
        .addAction(action(NEXT, R.drawable.ic_next, R.string.aloud_next))
        .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1, 2))
        .build()

    private fun action(name: String, icon: Int, title: Int) = Notification.Action.Builder(
        Icon.createWithResource(this, icon), getString(title),
        PendingIntent.getService(this, 0, Intent(this, AloudService::class.java).setAction(name), PendingIntent.FLAG_IMMUTABLE),
    ).build()

    private fun openApp() = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), PendingIntent.FLAG_IMMUTABLE,
    )

    /** The app was swiped away. */
    override fun onTaskRemoved(rootIntent: Intent?) { aloud?.stop() }

    override fun onDestroy() {
        scope.cancel()
        unregisterReceiver(unplugged)
        audio.abandonAudioFocusRequest(focus)
        wake.release()
        silence.release()
        session.release()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "aloud"
        private const val NOTICE = 1
        private const val BACK = "back"
        private const val PLAY = "play"
        private const val NEXT = "next"

        /** Only works while the app is on the screen. Without it, the voice is silent as soon as the user leaves the app. */
        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, AloudService::class.java))
            } catch (e: IllegalStateException) {
                Log.w("AloudService", "The voice can't go on in the background", e)
            }
        }
    }
}
