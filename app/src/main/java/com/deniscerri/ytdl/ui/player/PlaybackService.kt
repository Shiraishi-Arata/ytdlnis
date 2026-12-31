package com.deniscerri.ytdl.ui.player

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.preference.PreferenceManager
import com.deniscerri.ytdl.R
import com.deniscerri.ytdl.database.models.Lyrics
import com.deniscerri.ytdl.util.VideoPlayerUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Hosts the ExoPlayer and MediaSession so audio keeps playing when PlayerActivity is closed.
 * The system notification is provided by MediaSessionService and controls the same session.
 */
class PlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null
    private val handler = Handler(Looper.getMainLooper())
    private var sleepRunnable: Runnable? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var floatingWindow: FloatingLyricsWindow? = null
    private var floatingLyricsData: Lyrics? = null
    private var floatingLoading = false
    private var floatingTrackKey: String? = null
    private var floatRunnable: Runnable? = null
    private var floatLyricsJob: Job? = null

    companion object {
        private const val PREF_SLEEP_DEADLINE = "player_sleep_deadline"

        @Volatile
        private var instance: PlaybackService? = null

        /** Persisted wall-clock deadline so the timer survives the player activity closing. */
        fun sleepDeadline(context: Context): Long =
            PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
                .getLong(PREF_SLEEP_DEADLINE, 0L)

        fun scheduleSleepTimer(context: Context, deadlineMs: Long) {
            val prefs = PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
            if (deadlineMs > 0L) {
                prefs.edit().putLong(PREF_SLEEP_DEADLINE, deadlineMs).apply()
            } else {
                prefs.edit().remove(PREF_SLEEP_DEADLINE).apply()
            }
            instance?.applySleepDeadline(deadlineMs)
        }

        /** Shows or hides the system lyrics overlay. Returns true when the requested state applied. */
        fun setFloatingLyricsVisible(visible: Boolean): Boolean =
            instance?.setFloatingLyricsVisibleInternal(visible) ?: false

        fun isFloatingLyricsVisible(): Boolean =
            instance?.floatingWindow?.isShowing == true
    }

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        instance = this
        val player = VideoPlayerUtil.buildPlayer(this, handleAudioFocus = true)
        player.setWakeMode(C.WAKE_MODE_NETWORK)

        val openPlayer = Intent(this, PlayerActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val sessionActivity = PendingIntent.getActivity(
            this,
            0,
            openPlayer,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(sessionActivity)
            .build()
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (floatingWindow?.isShowing != true) return
                if (mediaItem == null) {
                    stopFloatingLyrics()
                    return
                }
                val media = PlayerMedia.fromMediaItem(mediaItem)
                if (floatingTrackKey != media.stableKey) loadFloatingLyrics(media)
                updateFloatingNow(player, media)
            }

            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                if (floatingWindow?.isShowing == true && player.mediaItemCount == 0) {
                    stopFloatingLyrics()
                }
            }
        })
        applySleepDeadline(sleepDeadline(this))
    }

    private fun setFloatingLyricsVisibleInternal(visible: Boolean): Boolean {
        val player = mediaSession?.player ?: return false
        if (!visible) {
            stopFloatingLyrics()
            return true
        }
        if (player.mediaItemCount == 0) return false
        val window = floatingWindow ?: FloatingLyricsWindow(applicationContext).also { created ->
            created.onClosed = {
                floatingWindow?.hide()
                stopFloatTicker()
                floatLyricsJob?.cancel()
                floatLyricsJob = null
                floatingTrackKey = null
                floatingLyricsData = null
                floatingLoading = false
            }
            floatingWindow = created
        }
        if (!window.isShowing) {
            window.show()
            if (!window.isShowing) return false
        }
        startFloatTicker()
        val item = player.currentMediaItem ?: return false
        val media = PlayerMedia.fromMediaItem(item)
        if (floatingTrackKey != media.stableKey) loadFloatingLyrics(media)
        updateFloatingNow(player, media)
        return true
    }

    private fun stopFloatingLyrics() {
        stopFloatTicker()
        floatLyricsJob?.cancel()
        floatLyricsJob = null
        floatingWindow?.hide()
        floatingLyricsData = null
        floatingLoading = false
        floatingTrackKey = null
    }

    private fun startFloatTicker() {
        if (floatRunnable != null) return
        val runnable = object : Runnable {
            override fun run() {
                val player = mediaSession?.player
                val window = floatingWindow
                if (player == null || window == null || !window.isShowing) {
                    floatRunnable = null
                    return
                }
                val item = player.currentMediaItem
                if (item == null) {
                    stopFloatingLyrics()
                    return
                }
                val media = PlayerMedia.fromMediaItem(item)
                if (floatingTrackKey != media.stableKey) loadFloatingLyrics(media)
                updateFloatingNow(player, media)
                handler.postDelayed(this, 250L)
            }
        }
        floatRunnable = runnable
        handler.post(runnable)
    }

    private fun stopFloatTicker() {
        floatRunnable?.let { handler.removeCallbacks(it) }
        floatRunnable = null
    }

    private fun loadFloatingLyrics(media: PlayerMedia) {
        floatLyricsJob?.cancel()
        floatingTrackKey = media.stableKey
        floatingLyricsData = null
        floatingLoading = true
        val key = media.stableKey
        floatLyricsJob = scope.launch {
            val found = runCatching {
                PlayerLyricsStore.load(
                    applicationContext,
                    media.title,
                    media.author,
                    media.durationMs,
                    media.url
                )
            }.getOrNull()
            if (floatingTrackKey != key) return@launch
            floatingLyricsData = found
            floatingLoading = false
            val player = mediaSession?.player ?: return@launch
            updateFloatingNow(player, media)
        }
    }

    private fun updateFloatingNow(player: Player, media: PlayerMedia) {
        val window = floatingWindow ?: return
        if (!window.isShowing) return
        val position = player.currentPosition.coerceAtLeast(0L)
        val duration = player.duration.takeIf { it > 0L && it != C.TIME_UNSET } ?: media.durationMs
        val lyrics = floatingLyricsData
        val active = if (lyrics?.isSynced == true) {
            PlayerLyricsStore.activeLineIndex(lyrics, position)
        } else -1
        window.update(
            title = media.title,
            author = media.author,
            lyrics = lyrics,
            activeIndex = active,
            positionMs = position,
            durationMs = duration,
            loading = floatingLoading
        )
    }

    private fun applySleepDeadline(deadlineMs: Long) {
        sleepRunnable?.let { handler.removeCallbacks(it) }
        sleepRunnable = null
        if (deadlineMs <= 0L) return
        val delay = deadlineMs - System.currentTimeMillis()
        if (delay <= 0L) {
            handler.post { finishSleepTimer() }
            return
        }
        val runnable = Runnable {
            if (System.currentTimeMillis() < deadlineMs) {
                applySleepDeadline(deadlineMs)
                return@Runnable
            }
            finishSleepTimer()
        }
        sleepRunnable = runnable
        handler.postDelayed(runnable, delay)
    }

    private fun finishSleepTimer() {
        sleepRunnable = null
        PreferenceManager.getDefaultSharedPreferences(applicationContext)
            .edit().remove(PREF_SLEEP_DEADLINE).apply()
        val player = mediaSession?.player
        if (player != null) {
            player.pause()
            Toast.makeText(applicationContext, R.string.player_sleep_done, Toast.LENGTH_LONG).show()
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0 ||
            player.playbackState == Player.STATE_ENDED
        ) {
            stopFloatingLyrics()
            handler.removeCallbacksAndMessages(null)
            sleepRunnable = null
            PreferenceManager.getDefaultSharedPreferences(applicationContext)
                .edit().remove(PREF_SLEEP_DEADLINE).apply()
            stopSelf()
        }
        // Otherwise keep playing in the background, as requested for audio playback.
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        stopFloatingLyrics()
        scope.cancel()
        handler.removeCallbacksAndMessages(null)
        sleepRunnable = null
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }
}
