package com.deniscerri.ytdl.ui.player

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import com.deniscerri.ytdl.R
import com.deniscerri.ytdl.database.models.Lyrics
import com.google.common.util.concurrent.ListenableFuture
import com.squareup.picasso.Picasso
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Docked mini player shown at the bottom of MainActivity while audio is playing. It is bound to
 * the same MediaSession as the full player, so closing PlayerActivity never interrupts audio.
 */
class MiniPlayerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    var onVisibilityChanged: ((Boolean) -> Unit)? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())
    private var future: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var listener: Player.Listener? = null
    private var connected = false
    private var generation = 0
    private var tickRunnable: Runnable? = null
    private var lyricsJob: Job? = null
    private var lastTrackKey: String? = null
    private var currentMedia: PlayerMedia? = null
    private var currentLyrics: Lyrics? = null
    private var lyricsLoading = false
    private var dockVisible = false

    private val artwork: ImageView
    private val titleView: TextView
    private val lyricView: TextView
    private val progressView: MiniProgressBar
    private val playButton: ImageButton
    private val nextButton: ImageButton
    private val closeButton: ImageButton

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = ContextCompat.getDrawable(context, R.drawable.bg_mini_player)
        clipToOutline = true
        isClickable = true
        isFocusable = true
        setPadding(playerDp(context, 10), playerDp(context, 10), playerDp(context, 10), playerDp(context, 10))
        elevation = playerDp(context, 10).toFloat()
        visibility = View.GONE

        LayoutInflater.from(context).inflate(R.layout.view_mini_player, this, true)
        artwork = findViewById(R.id.mini_art)
        titleView = findViewById(R.id.mini_title)
        lyricView = findViewById(R.id.mini_lyric)
        progressView = findViewById(R.id.mini_progress)
        playButton = findViewById(R.id.mini_play)
        nextButton = findViewById(R.id.mini_next)
        closeButton = findViewById(R.id.mini_close)

        setOnClickListener { openPlayer() }
        playButton.setOnClickListener {
            val ctrl = controller ?: return@setOnClickListener
            when {
                ctrl.playbackState == Player.STATE_ENDED -> {
                    ctrl.seekTo(0, 0L)
                    ctrl.play()
                }
                ctrl.playWhenReady -> ctrl.pause()
                else -> {
                    if (ctrl.playbackState == Player.STATE_IDLE) ctrl.prepare()
                    ctrl.play()
                }
            }
        }
        nextButton.setOnClickListener { controller?.seekAdjacent(forward = true) }
        closeButton.setOnClickListener {
            PlaybackService.setFloatingLyricsVisible(false)
            PlaybackService.scheduleSleepTimer(context, 0L)
            val ctrl = controller
            ctrl?.pause()
            ctrl?.stop()
            ctrl?.clearMediaItems()
            setDockVisible(false)
        }
    }

    fun connect() {
        if (connected || future != null) return
        val requestGeneration = ++generation
        future = PlayerControllerUtil.connect(
            context,
            onConnected = { mediaController ->
                if (requestGeneration != generation) {
                    runCatching { mediaController.release() }
                    return@connect
                }
                controller = mediaController
                connected = true
                val playerListener = object : Player.Listener {
                    override fun onEvents(player: Player, events: Player.Events) {
                        refreshFromController(player)
                    }

                    override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
                        refreshTrack(mediaController)
                    }

                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        updatePlayUi(mediaController)
                        updateProgress(mediaController)
                    }

                    override fun onTimelineChanged(
                        timeline: androidx.media3.common.Timeline,
                        reason: Int
                    ) {
                        refreshFromController(mediaController)
                    }
                }
                listener = playerListener
                mediaController.addListener(playerListener)
                startTicker()
                refreshFromController(mediaController)
            },
            onError = {
                if (requestGeneration == generation) {
                    future = null
                    connected = false
                }
            }
        )
    }

    fun disconnect() {
        generation++
        stopTicker()
        lyricsJob?.cancel()
        lyricsJob = null
        listener?.let { controller?.removeListener(it) }
        listener = null
        PlayerControllerUtil.release(future)
        future = null
        controller = null
        connected = false
        lastTrackKey = null
        currentMedia = null
        currentLyrics = null
        lyricsLoading = false
        setDockVisible(false)
    }

    private fun openPlayer() {
        val intent = Intent(context, PlayerActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        context.startActivity(intent)
    }

    private fun startTicker() {
        if (tickRunnable != null) return
        val runnable = object : Runnable {
            override fun run() {
                controller?.let { updateProgress(it) }
                handler.postDelayed(this, 300L)
            }
        }
        tickRunnable = runnable
        handler.post(runnable)
    }

    private fun stopTicker() {
        tickRunnable?.let { handler.removeCallbacks(it) }
        tickRunnable = null
        handler.removeCallbacksAndMessages(null)
    }

    private fun refreshFromController(player: Player) {
        refreshTrack(player)
        updateVisibility(player)
        updatePlayUi(player)
        updateProgress(player)
    }

    private fun refreshTrack(player: Player) {
        val item = player.currentMediaItem
        if (item == null) {
            lastTrackKey = null
            currentMedia = null
            return
        }
        val key = item.mediaId.ifBlank { item.localConfiguration?.uri?.toString().orEmpty() }
        if (key.isNotBlank() && key == lastTrackKey) return
        lastTrackKey = key
        val media = PlayerMedia.fromMediaItem(item)
        currentMedia = media
        titleView.text = media.title.ifBlank {
            media.author.ifBlank { if (media.isAudio) "Audio" else "Video" }
        }
        val artUri = media.artworkUri(context)
        artwork.setImageDrawable(null)
        if (artUri != null) {
            Picasso.get()
                .load(artUri)
                .noFade()
                .error(ColorDrawable(Color.TRANSPARENT))
                .into(artwork)
        }
        loadLyrics(media)
    }

    private fun loadLyrics(media: PlayerMedia) {
        lyricsJob?.cancel()
        currentLyrics = null
        lyricsLoading = true
        lyricView.text = context.getString(R.string.player_lyrics_loading)
        val key = media.stableKey
        lyricsJob = scope.launch {
            val loaded = runCatching {
                PlayerLyricsStore.load(
                    context.applicationContext,
                    media.title,
                    media.author,
                    media.durationMs,
                    media.url
                )
            }.getOrNull()
            if (currentMedia?.stableKey == key) {
                currentLyrics = loaded
                lyricsLoading = false
                controller?.let { updateProgress(it) }
            }
        }
    }

    private fun updateVisibility(player: Player) {
        val media = currentMedia
        val audioOnlyVideo = media != null && !media.isAudio &&
            player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_VIDEO)
        val visible = connected && player.mediaItemCount > 0 && media != null &&
            (media.isAudio || audioOnlyVideo)
        setDockVisible(visible)
    }

    private fun setDockVisible(visible: Boolean) {
        if (dockVisible == visible) return
        dockVisible = visible
        visibility = if (visible) View.VISIBLE else View.GONE
        onVisibilityChanged?.invoke(visible)
    }

    private fun updatePlayUi(player: Player?) {
        val playing = player != null && player.playbackState != Player.STATE_ENDED &&
            (player.isPlaying || player.playWhenReady)
        playButton.setImageResource(if (playing) R.drawable.ic_player_pause else R.drawable.ic_player_play)
        playButton.contentDescription = context.getString(if (playing) R.string.pause else R.string.play)
    }

    private fun updateProgress(player: Player?) {
        val ctrl = player ?: return
        if (!dockVisible) return
        val media = currentMedia ?: return
        val duration = ctrl.duration.takeIf { it > 0L } ?: media.durationMs
        val position = ctrl.currentPosition.coerceAtLeast(0L)
        progressView.progress = if (duration > 0L) (position.toFloat() / duration.toFloat()).coerceIn(0f, 1f) else 0f

        val lyrics = currentLyrics
        val line = when {
            lyricsLoading -> context.getString(R.string.player_lyrics_loading)
            lyrics == null -> context.getString(R.string.player_no_lyrics_short)
            lyrics.isSynced -> {
                val active = PlayerLyricsStore.activeLineText(lyrics, position)
                active?.ifBlank { "♪" } ?: context.getString(R.string.player_lyrics_tap)
            }
            else -> {
                val lines = PlayerLyricsStore.plainLines(lyrics)
                if (lines.isEmpty()) {
                    context.getString(R.string.player_no_lyrics_short)
                } else {
                    val fraction = if (duration > 0L) {
                        (position.toFloat() / duration.toFloat()).coerceIn(0f, 0.9999f)
                    } else 0f
                    val index = (fraction * lines.size).toInt().coerceIn(0, lines.size - 1)
                    lines[index]
                }
            }
        }
        if (lyricView.text != line) lyricView.text = line
    }

    override fun onDetachedFromWindow() {
        disconnect()
        scope.cancel()
        super.onDetachedFromWindow()
    }
}
