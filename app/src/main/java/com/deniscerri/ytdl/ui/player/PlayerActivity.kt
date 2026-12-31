package com.deniscerri.ytdl.ui.player

import android.Manifest
import android.annotation.SuppressLint
import android.app.Dialog
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Rational
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.deniscerri.ytdl.R
import com.deniscerri.ytdl.database.models.LrcLine
import com.deniscerri.ytdl.database.models.Lyrics
import com.google.common.util.concurrent.ListenableFuture
import com.squareup.picasso.Picasso
import com.squareup.picasso.Target
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Full-screen media player. Audio lives inside [PlaybackService], so closing this activity keeps
 * music running in the background with a docked mini player in the rest of the app.
 */
@OptIn(UnstableApi::class)
class PlayerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_PATHS = "paths"
        const val EXTRA_TITLE = "title"
        const val EXTRA_AUTHOR = "author"
        const val EXTRA_TYPE = "type"
        const val EXTRA_URL = "url"
        const val EXTRA_DURATION_MS = "duration_ms"
        const val EXTRA_QUEUE = "player_queue"
        const val EXTRA_START_INDEX = "player_start_index"
        const val TYPE_AUDIO = "audio"
        const val TYPE_VIDEO = "video"

        private const val PREF_SHUFFLE = "player_shuffle"
        private const val PREF_REPEAT = "player_repeat"
        private const val PREF_SPEED = "player_speed"
        private const val PREF_ASPECT = "player_aspect"
        private const val PREF_NOTIFICATION_ASKED = "player_notif_asked"
        private const val TICK_MS = 250L
        private const val CONTROLS_HIDE_DELAY_MS = 3600L
    }

    private data class QueuePayload(val queue: ArrayList<PlayerMedia>, val startIndex: Int)

    private var preferences: android.content.SharedPreferences? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var playerListener: Player.Listener? = null
    private var connected = false
    private var connectGeneration = 0

    private var pendingQueue: ArrayList<PlayerMedia>? = null
    private var pendingStartIndex = 0

    private var currentMedia: PlayerMedia? = null
    private var currentMediaKey: String? = null
    private val queueItems = mutableListOf<PlayerMedia>()

    private var lyricsJob: Job? = null
    private var currentLyrics: Lyrics? = null
    private var lyricsIsLoading = false
    private var lastLyricLine = -2
    private var lastLyricKey: String? = null
    private var pendingFloatingShow = false
    private var floatingShown = false

    private var shuffleEnabled = false
    private var repeatMode = Player.REPEAT_MODE_OFF
    private var playbackSpeed = 1f
    private var aspectMode = 0
    private var audioOnly = false
    private var muted = false
    private var volumeBeforeMute = 1f

    private var sleepMinutes = 0
    private var sleepDeadlineMs = 0L

    private var scrubbing = false
    private var gestureSeeking = false
    private var tickerRunning = false
    private var lastDurationMs = -1L

    private var controlsVisible = true
    private var isInPip = false
    private var playbackError: PlaybackException? = null
    private var lastVideoWidth = 16
    private var lastVideoHeight = 9

    private var insetsTop = 0
    private var insetsBottom = 0
    private var insetsLeft = 0
    private var insetsRight = 0
    private var audioDockHeight = 0
    private var lastRootWidth = 0
    private var lastRootHeight = 0

    private var catalogDialog: PlayerCatalogDialog? = null
    private var optionsDialog: PlayerOptionsDialog? = null
    private var trackDialog: PlayerTrackDialog? = null
    private var artworkTarget: Target? = null

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    private val hideControlsRunnable = Runnable {
        if (shouldAutoHideControls()) setControlsVisible(false, animate = true)
    }

    private val ticker = object : Runnable {
        override fun run() {
            tickerRunning = true
            val ctrl = controller
            if (ctrl != null) {
                updateProgressAndLyrics(ctrl)
                checkSleepTimer(ctrl)
            }
            handler.postDelayed(this, TICK_MS)
        }
    }

    // Views
    private lateinit var root: View
    private lateinit var aurora: AuroraBackgroundView
    private lateinit var videoStage: View
    private lateinit var playerView: PlayerView
    private lateinit var videoGestures: PlayerGestureView
    private lateinit var videoLoading: View
    private lateinit var videoErrorBox: View
    private lateinit var videoErrorText: TextView
    private lateinit var videoRetry: TextView
    private lateinit var videoCenterPlay: ImageButton
    private lateinit var audioStage: ConstraintLayout
    private lateinit var vinylContainer: View
    private lateinit var vinylGlow: View
    private lateinit var vinylArt: VinylArtworkView
    private lateinit var audioInfo: LinearLayout
    private lateinit var audioNowPlaying: TextView
    private lateinit var audioTitle: TextView
    private lateinit var audioAuthor: TextView
    private lateinit var audioLyricsPreview: LinearLayout
    private lateinit var audioLyricPrev: TextView
    private lateinit var audioLyricCurrent: TextView
    private lateinit var audioLyricNext: TextView
    private lateinit var audioTrackCounter: TextView
    private lateinit var topScrim: View
    private lateinit var bottomScrim: View
    private lateinit var topBar: View
    private lateinit var bottomContainer: View
    private lateinit var topTitle: TextView
    private lateinit var topAuthor: TextView
    private lateinit var btnBack: ImageButton
    private lateinit var btnPip: ImageButton
    private lateinit var btnQueue: ImageButton
    private lateinit var queueBadge: TextView
    private lateinit var btnCatalog: ImageButton
    private lateinit var seekWaveform: WaveformSeekBar
    private lateinit var timeCurrent: TextView
    private lateinit var timeDuration: TextView
    private lateinit var btnShuffle: ImageButton
    private lateinit var btnPrev: ImageButton
    private lateinit var btnPlay: ImageButton
    private lateinit var btnNext: ImageButton
    private lateinit var btnRepeat: ImageButton
    private lateinit var chipSpeed: View
    private lateinit var speedLabel: TextView
    private lateinit var chipLyrics: View
    private lateinit var chipFloat: View
    private lateinit var floatLabel: TextView
    private lateinit var chipSubtitles: View
    private lateinit var chipAspect: View
    private lateinit var aspectLabel: TextView
    private lateinit var chipAudioOnly: View
    private lateinit var audioOnlyLabel: TextView

    private lateinit var queueScrim: View
    private lateinit var queuePanel: View
    private lateinit var queueList: RecyclerView
    private lateinit var queueEmpty: TextView
    private lateinit var queueSubtitle: TextView
    private lateinit var queueClose: ImageButton
    private lateinit var queueAdapter: PlayerQueueAdapter

    private lateinit var lyricsOverlay: View
    private lateinit var lyricsList: RecyclerView
    private lateinit var lyricsLoading: View
    private lateinit var lyricsMessageBox: View
    private lateinit var lyricsMessage: TextView
    private lateinit var lyricsRetry: TextView
    private lateinit var lyricsHeader: View
    private lateinit var lyricsClose: ImageButton
    private lateinit var lyricsTitle: TextView
    private lateinit var lyricsProvider: TextView
    private lateinit var lyricsFloatToggle: ImageButton
    private lateinit var lyricsHint: TextView
    private lateinit var lyricsAdapter: PlayerLyricsAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)

        preferences = PreferenceManager.getDefaultSharedPreferences(this)
        loadPreferences()
        bindViews()
        setupWindow()
        setupPlayerView()
        setupRecyclers()
        setupInsets()
        setupGestures()
        setupTouchTargets()
        setupBackHandling()
        updateResponsiveLayout()
        requestNotificationPermissionIfNeeded()

        val payload = parseQueuePayload(intent)
        if (payload != null) {
            if (payload.queue.isEmpty()) {
                Toast.makeText(this, R.string.no_media_file, Toast.LENGTH_SHORT).show()
                finish()
                return
            }
            pendingQueue = payload.queue
            pendingStartIndex = payload.startIndex
        }
        connectController()
    }

    private fun loadPreferences() {
        val prefs = preferences ?: PreferenceManager.getDefaultSharedPreferences(this)
        shuffleEnabled = prefs.getBoolean(PREF_SHUFFLE, false)
        repeatMode = prefs.getInt(PREF_REPEAT, Player.REPEAT_MODE_OFF)
            .let { if (it in 0..2) it else Player.REPEAT_MODE_OFF }
        playbackSpeed = prefs.getFloat(PREF_SPEED, 1f).coerceIn(0.5f, 2f)
        aspectMode = prefs.getInt(PREF_ASPECT, 0).coerceIn(0, 2)
        val deadline = PlaybackService.sleepDeadline(this)
        val now = System.currentTimeMillis()
        if (deadline > now) {
            sleepDeadlineMs = deadline
            sleepMinutes = ceil((deadline - now) / 60_000.0).toInt().coerceAtLeast(1)
        } else {
            sleepDeadlineMs = 0L
            sleepMinutes = 0
        }
    }

    private fun bindViews() {
        root = findViewById(R.id.player_root)
        aurora = findViewById(R.id.aurora_background)
        videoStage = findViewById(R.id.video_stage)
        playerView = findViewById(R.id.player_view)
        videoGestures = findViewById(R.id.video_gestures)
        videoLoading = findViewById(R.id.video_loading)
        videoErrorBox = findViewById(R.id.video_error)
        videoErrorText = findViewById(R.id.video_error_text)
        videoRetry = findViewById(R.id.video_retry)
        videoCenterPlay = findViewById(R.id.video_center_play)
        audioStage = findViewById(R.id.audio_stage)
        vinylContainer = findViewById(R.id.vinyl_container)
        vinylGlow = findViewById(R.id.vinyl_glow)
        vinylArt = findViewById(R.id.vinyl_art)
        audioInfo = findViewById(R.id.audio_info)
        audioNowPlaying = findViewById(R.id.audio_now_playing)
        audioTitle = findViewById(R.id.audio_title)
        audioAuthor = findViewById(R.id.audio_author)
        audioLyricsPreview = findViewById(R.id.audio_lyrics_preview)
        audioLyricPrev = findViewById(R.id.audio_lyric_prev)
        audioLyricCurrent = findViewById(R.id.audio_lyric_current)
        audioLyricNext = findViewById(R.id.audio_lyric_next)
        audioTrackCounter = findViewById(R.id.audio_track_counter)
        topScrim = findViewById(R.id.top_scrim)
        bottomScrim = findViewById(R.id.bottom_scrim)
        topBar = findViewById(R.id.top_bar)
        bottomContainer = findViewById(R.id.bottom_container)
        topTitle = findViewById(R.id.top_title)
        topAuthor = findViewById(R.id.top_author)
        btnBack = findViewById(R.id.btn_back)
        btnPip = findViewById(R.id.btn_pip)
        btnQueue = findViewById(R.id.btn_queue)
        queueBadge = findViewById(R.id.queue_badge)
        btnCatalog = findViewById(R.id.btn_catalog)
        seekWaveform = findViewById(R.id.seek_waveform)
        timeCurrent = findViewById(R.id.time_current)
        timeDuration = findViewById(R.id.time_duration)
        btnShuffle = findViewById(R.id.btn_shuffle)
        btnPrev = findViewById(R.id.btn_prev)
        btnPlay = findViewById(R.id.btn_play)
        btnNext = findViewById(R.id.btn_next)
        btnRepeat = findViewById(R.id.btn_repeat)
        chipSpeed = findViewById(R.id.chip_speed)
        speedLabel = findViewById(R.id.speed_label)
        chipLyrics = findViewById(R.id.chip_lyrics)
        chipFloat = findViewById(R.id.chip_float)
        floatLabel = findViewById(R.id.float_label)
        chipSubtitles = findViewById(R.id.chip_subtitles)
        chipAspect = findViewById(R.id.chip_aspect)
        aspectLabel = findViewById(R.id.aspect_label)
        chipAudioOnly = findViewById(R.id.chip_audio_only)
        audioOnlyLabel = findViewById(R.id.audio_only_label)
        queueScrim = findViewById(R.id.queue_scrim)
        queuePanel = findViewById(R.id.queue_panel)
        queueList = findViewById(R.id.queue_list)
        queueEmpty = findViewById(R.id.queue_empty)
        queueSubtitle = findViewById(R.id.queue_subtitle)
        queueClose = findViewById(R.id.queue_close)
        lyricsOverlay = findViewById(R.id.lyrics_overlay)
        lyricsList = findViewById(R.id.lyrics_list)
        lyricsLoading = findViewById(R.id.lyrics_loading)
        lyricsMessageBox = findViewById(R.id.lyrics_message_box)
        lyricsMessage = findViewById(R.id.lyrics_message)
        lyricsRetry = findViewById(R.id.lyrics_retry)
        lyricsHeader = findViewById(R.id.lyrics_header)
        lyricsClose = findViewById(R.id.lyrics_close)
        lyricsTitle = findViewById(R.id.lyrics_title)
        lyricsProvider = findViewById(R.id.lyrics_provider)
        lyricsFloatToggle = findViewById(R.id.lyrics_float_toggle)
        lyricsHint = findViewById(R.id.lyrics_hint)
    }

    private fun setupWindow() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
    }

    private fun setupPlayerView() {
        playerView.resizeMode = aspectResizeMode(aspectMode)
        playerView.subtitleView?.let { subtitleView ->
            subtitleView.setStyle(
                CaptionStyleCompat(
                    Color.WHITE,
                    Color.TRANSPARENT,
                    Color.TRANSPARENT,
                    CaptionStyleCompat.EDGE_TYPE_OUTLINE,
                    Color.BLACK,
                    Typeface.create("sans-serif-medium", Typeface.NORMAL)
                )
            )
            subtitleView.setApplyEmbeddedStyles(false)
            subtitleView.setApplyEmbeddedFontSizes(false)
            subtitleView.setFractionalTextSize(0.052f)
            subtitleView.setBottomPaddingFraction(0.13f)
        }
    }

    private fun setupRecyclers() {
        queueAdapter = PlayerQueueAdapter { position ->
            val ctrl = controller
            if (ctrl != null && position in 0 until ctrl.mediaItemCount) {
                ctrl.seekTo(position, 0L)
                ctrl.play()
                closeQueuePanel()
            }
        }
        queueList.layoutManager = LinearLayoutManager(this)
        queueList.adapter = queueAdapter
        val touchHelper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0
        ) {
            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                val from = viewHolder.bindingAdapterPosition
                val to = target.bindingAdapterPosition
                if (from == RecyclerView.NO_POSITION || to == RecyclerView.NO_POSITION) return false
                if (queueAdapter.moveItem(from, to)) {
                    controller?.moveMediaItem(from, to)
                    queueAdapter.notifyItemChanged(from)
                    queueAdapter.notifyItemChanged(to)
                    return true
                }
                return false
            }

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) = Unit

            override fun isLongPressDragEnabled(): Boolean = false

            override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
                super.clearView(recyclerView, viewHolder)
                controller?.let { updateQueueState(it) }
            }
        })
        touchHelper.attachToRecyclerView(queueList)
        queueAdapter.onStartDrag = { holder -> touchHelper.startDrag(holder) }

        lyricsAdapter = PlayerLyricsAdapter { index ->
            val ctrl = controller ?: return@PlayerLyricsAdapter
            val lines = lyricsLinesForSeek()
            val line = lines.getOrNull(index) ?: return@PlayerLyricsAdapter
            ctrl.seekTo(line.timeMs.coerceAtLeast(0L))
            updateProgressAndLyrics(ctrl)
        }
        lyricsList.layoutManager = LinearLayoutManager(this)
        lyricsList.adapter = lyricsAdapter
    }

    private fun setupInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            insetsTop = bars.top
            insetsBottom = bars.bottom
            insetsLeft = bars.left
            insetsRight = bars.right
            applyInsets()
            insets
        }
        bottomContainer.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val height = bottomContainer.height
            if (height > 0 && height != audioDockHeight) {
                audioDockHeight = height
                updateResponsiveLayout()
            }
        }
        root.addOnLayoutChangeListener { _, w, h, _, _, oldW, oldH, _, _ ->
            if (w != lastRootWidth || h != lastRootHeight || w != oldW || h != oldH) {
                lastRootWidth = w
                lastRootHeight = h
                val maxPanel = min(playerDp(this, 340), (w * 0.88f).toInt())
                if (maxPanel > 0 && queuePanel.layoutParams.width != maxPanel) {
                    queuePanel.updateLayoutParams { width = maxPanel }
                }
                root.post { updateResponsiveLayout() }
            }
        }
    }

    private fun applyInsets() {
        val side = playerDp(this, 8)
        topBar.setPadding(
            insetsLeft + side,
            insetsTop + playerDp(this, 8),
            insetsRight + side,
            playerDp(this, 8)
        )
        bottomContainer.setPadding(
            insetsLeft + playerDp(this, 12),
            0,
            insetsRight + playerDp(this, 12),
            insetsBottom + playerDp(this, 10)
        )
        queuePanel.setPadding(0, insetsTop, insetsRight, insetsBottom)
        lyricsHeader.setPadding(
            insetsLeft + side,
            insetsTop + playerDp(this, 8),
            insetsRight + side,
            playerDp(this, 8)
        )
        lyricsHint.setPadding(
            insetsLeft + playerDp(this, 16),
            playerDp(this, 8),
            insetsRight + playerDp(this, 16),
            insetsBottom + playerDp(this, 12)
        )
        lyricsList.setPadding(
            insetsLeft,
            insetsTop + playerDp(this, 84),
            insetsRight,
            insetsBottom + playerDp(this, 64)
        )
        updateResponsiveLayout()
    }

    private fun updateResponsiveLayout() {
        if (!::root.isInitialized) return
        val width = root.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val height = root.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        val landscape = width > height || resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val dock = bottomContainer.height.takeIf { it > 0 } ?: audioDockHeight.takeIf { it > 0 } ?: playerDp(this, 220)
        val topPad = insetsTop + playerDp(this, 72)
        val bottomPad = max(dock, insetsBottom + playerDp(this, 72)) + playerDp(this, 8)
        val available = (height - topPad - bottomPad).coerceAtLeast(playerDp(this, 90))

        audioStage.setPadding(
            insetsLeft + playerDp(this, 16),
            topPad,
            insetsRight + playerDp(this, 16),
            bottomPad
        )

        val hideVinyl = available < playerDp(this, 112)
        val artSize = if (landscape) {
            (available * 0.46f).roundToInt().coerceIn(playerDp(this, 56), playerDp(this, 168))
        } else {
            (available * 0.40f).roundToInt().coerceIn(playerDp(this, 76), playerDp(this, 236))
        }
        vinylContainer.visibility = if (hideVinyl) View.GONE else View.VISIBLE
        vinylArt.updateLayoutParams { this.width = artSize; this.height = artSize }
        val glowExtra = if (compactSafe(available)) 0 else playerDp(this, 28)
        vinylGlow.updateLayoutParams {
            this.width = artSize + glowExtra
            this.height = artSize + glowExtra
        }
        vinylContainer.updateLayoutParams {
            this.width = ViewGroup.LayoutParams.WRAP_CONTENT
            this.height = ViewGroup.LayoutParams.WRAP_CONTENT
        }

        val compact = available < playerDp(this, 400)
        val tight = available < playerDp(this, 240)
        audioNowPlaying.visibility = if (compact) View.GONE else View.VISIBLE
        audioTitle.textSize = if (compact) 18f else 22f
        audioTitle.maxLines = if (compact) 1 else 2
        audioAuthor.visibility = if (tight) View.GONE else View.VISIBLE
        audioLyricsPreview.visibility = if (tight) View.GONE else View.VISIBLE
        audioLyricPrev.visibility = if (compact) View.GONE else View.VISIBLE
        audioLyricNext.visibility = if (compact) View.GONE else View.VISIBLE
        audioLyricCurrent.maxLines = if (compact) 1 else 2
        audioTrackCounter.visibility = if (compact || queueItems.size <= 1) View.GONE else View.VISIBLE
    }

    private fun compactSafe(available: Int): Boolean =
        available < playerDp(this, 280)

    private fun setupGestures() {
        videoGestures.callback = object : PlayerGestureView.Callback {
            override fun onSingleTap() {
                if (isVideoStageVisible() && !isInPip) toggleControls()
            }

            override fun onDoubleTapSeek(forward: Boolean, x: Float, y: Float) {
                val ctrl = controller ?: return
                val duration = effectiveDuration(ctrl)
                if (duration <= 0L) return
                val target = (ctrl.currentPosition + if (forward) 10_000L else -10_000L)
                    .coerceIn(0L, duration)
                ctrl.seekTo(target)
                showControlsTemporarily()
                updateProgressAndLyrics(ctrl)
            }

            override fun onSeekPreview(targetMs: Long, startMs: Long) {
                gestureSeeking = true
                val ctrl = controller ?: return
                val duration = effectiveDuration(ctrl)
                if (duration > 0L) {
                    seekWaveform.progress = (targetMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
                }
                timeCurrent.text = formatPlayerTime(targetMs)
            }

            override fun onSeekCommit(targetMs: Long) {
                gestureSeeking = false
                controller?.seekTo(targetMs.coerceAtLeast(0L))
                controller?.let { updateProgressAndLyrics(it) }
            }

            override fun onVolumePreview(volume: Float) {
                setPlayerVolume(volume)
            }

            override fun onBrightnessPreview(brightness: Float) {
                val params = window.attributes
                params.screenBrightness = brightness.coerceIn(0.03f, 1f)
                window.attributes = params
            }

            override fun getDurationMs(): Long = controller?.let { effectiveDuration(it) } ?: 0L

            override fun getPositionMs(): Long = controller?.currentPosition ?: 0L

            override fun getVolume(): Float = controller?.volume ?: 1f

            override fun getBrightness(): Float {
                val value = window.attributes.screenBrightness
                return if (value in 0f..1f) value else 0.5f
            }
        }
    }

    private fun setupTouchTargets() {
        btnBack.setOnClickListener { finish() }
        btnPip.setOnClickListener { enterPipMode() }
        btnQueue.setOnClickListener { toggleQueuePanel() }
        btnCatalog.setOnClickListener { showCatalog() }
        btnShuffle.setOnClickListener { toggleShuffle() }
        btnPrev.setOnClickListener { controller?.seekAdjacent(forward = false); showControlsTemporarily() }
        btnNext.setOnClickListener { controller?.seekAdjacent(forward = true); showControlsTemporarily() }
        btnPlay.setOnClickListener { togglePlayPause() }
        btnRepeat.setOnClickListener { cycleRepeatMode() }
        videoCenterPlay.setOnClickListener { togglePlayPause() }
        videoRetry.setOnClickListener {
            playbackError = null
            videoErrorBox.visibility = View.GONE
            val ctrl = controller ?: return@setOnClickListener
            runCatching {
                ctrl.prepare()
                ctrl.play()
            }.onFailure { showPlaybackError(it) }
            updatePlaybackUi(ctrl)
        }
        chipSpeed.setOnClickListener { showOptionsDialog() }
        chipLyrics.setOnClickListener { openLyricsOverlay() }
        chipFloat.setOnClickListener { toggleFloatingLyrics() }
        chipSubtitles.setOnClickListener { showSubtitleDialog() }
        chipAspect.setOnClickListener { showOptionsDialog() }
        chipAudioOnly.setOnClickListener { setAudioOnly(!audioOnly) }
        audioLyricsPreview.setOnClickListener { openLyricsOverlay() }
        queueScrim.setOnClickListener { closeQueuePanel() }
        queueClose.setOnClickListener { closeQueuePanel() }
        lyricsClose.setOnClickListener { closeLyricsOverlay() }
        lyricsRetry.setOnClickListener { loadLyricsForCurrent(force = true) }
        lyricsFloatToggle.setOnClickListener { toggleFloatingLyrics() }

        seekWaveform.listener = object : WaveformSeekBar.Listener {
            override fun onScrubStart() {
                scrubbing = true
            }

            override fun onScrub(progress: Float) {
                val ctrl = controller ?: return
                val duration = effectiveDuration(ctrl)
                if (duration > 0L) {
                    timeCurrent.text = formatPlayerTime((duration * progress).toLong())
                }
            }

            override fun onScrubEnd(progress: Float) {
                scrubbing = false
                val ctrl = controller ?: return
                val duration = effectiveDuration(ctrl)
                if (duration > 0L) {
                    ctrl.seekTo((duration * progress).toLong().coerceAtLeast(0L))
                }
                updateProgressAndLyrics(ctrl)
            }
        }
    }

    private fun setupBackHandling() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    lyricsOverlay.visibility == View.VISIBLE -> closeLyricsOverlay()
                    queuePanel.visibility == View.VISIBLE -> closeQueuePanel()
                    isInPip -> finish()
                    else -> finish()
                }
            }
        })
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val prefs = preferences ?: return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) return
        if (prefs.getBoolean(PREF_NOTIFICATION_ASKED, false)) return
        prefs.edit().putBoolean(PREF_NOTIFICATION_ASKED, true).apply()
        runCatching { notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
    }

    private fun parseQueuePayload(source: Intent): QueuePayload? {
        val queue = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            source.getParcelableArrayListExtra(EXTRA_QUEUE, PlayerMedia::class.java)
        } else {
            @Suppress("DEPRECATION")
            source.getParcelableArrayListExtra(EXTRA_QUEUE)
        }
        if (!queue.isNullOrEmpty()) {
            val start = source.getIntExtra(EXTRA_START_INDEX, 0).coerceIn(0, queue.size - 1)
            return QueuePayload(ArrayList(queue), start)
        }
        if (!source.hasExtra(EXTRA_PATHS) && !source.hasExtra(EXTRA_TYPE)) return null
        val paths = source.getStringArrayListExtra(EXTRA_PATHS).orEmpty()
        val title = source.getStringExtra(EXTRA_TITLE).orEmpty()
        val author = source.getStringExtra(EXTRA_AUTHOR).orEmpty()
        val type = source.getStringExtra(EXTRA_TYPE) ?: TYPE_VIDEO
        val url = source.getStringExtra(EXTRA_URL).orEmpty()
        val duration = source.getLongExtra(EXTRA_DURATION_MS, 0L)
        val media = PlayerMediaFactory.fromLegacy(paths, title, author, type, url, duration)
            ?: return QueuePayload(arrayListOf(), 0)
        return QueuePayload(arrayListOf(media), 0)
    }

    private fun connectController() {
        if (controllerFuture != null) return
        val generation = ++connectGeneration
        controllerFuture = PlayerControllerUtil.connect(
            context = this,
            onConnected = { mediaController ->
                if (generation != connectGeneration) {
                    runCatching { mediaController.release() }
                    return@connect
                }
                controller = mediaController
                connected = true
                val listener = createPlayerListener()
                playerListener = listener
                mediaController.addListener(listener)
                playerView.player = mediaController
                onControllerReady(mediaController)
            },
            onError = {
                if (generation == connectGeneration) {
                    controllerFuture = null
                    connected = false
                    Toast.makeText(this, R.string.player_error, Toast.LENGTH_LONG).show()
                    finish()
                }
            }
        )
    }

    private fun onControllerReady(ctrl: MediaController) {
        val hadPendingQueue = pendingQueue != null
        pendingQueue?.let { queue ->
            pendingQueue = null
            if (queue.isNotEmpty()) applyQueue(ctrl, queue, pendingStartIndex)
        }
        if (ctrl.mediaItemCount == 0 && !hadPendingQueue) {
            Toast.makeText(this, R.string.no_media_file, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        ctrl.setPlaybackSpeed(playbackSpeed)
        val currentVolume = ctrl.volume
        if (currentVolume <= 0.001f) {
            muted = true
        } else {
            muted = false
            volumeBeforeMute = currentVolume
        }
        ctrl.currentMediaItem?.let { item ->
            val media = PlayerMedia.fromMediaItem(item)
            if (!media.isAudio) {
                audioOnly = ctrl.trackSelectionParameters.disabledTrackTypes
                    .contains(C.TRACK_TYPE_VIDEO)
            }
        }
        handleMediaChanged(ctrl, force = true)
        refreshQueue(ctrl)
        updatePlaybackUi(ctrl)
        updatePlayControls(ctrl)
        syncCycleButtons()
        updateAspectUi()
        updateAudioOnlyUi()
        updateFloatingUi()
        startTicker()
        if (ctrl.playbackState == Player.STATE_IDLE && ctrl.mediaItemCount > 0) {
            // session restored but idle; keep it ready without auto-playing
            runCatching { ctrl.prepare() }
        }
    }

    private fun applyQueue(ctrl: MediaController, queue: List<PlayerMedia>, startIndex: Int) {
        val items = queue.map { it.toMediaItem(this) }
        if (items.isEmpty()) return
        val start = startIndex.coerceIn(0, items.size - 1)
        ctrl.setMediaItems(items, start, 0L)
        audioOnly = false
        setVideoTrackDisabled(ctrl, false)
        ctrl.setPlaybackSpeed(playbackSpeed)
        ctrl.repeatMode = Player.REPEAT_MODE_OFF
        ctrl.shuffleModeEnabled = false
        ctrl.prepare()
        ctrl.play()
        currentMediaKey = null
        handleMediaChanged(ctrl, force = true)
        refreshQueue(ctrl)
    }

    private fun createPlayerListener() = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            updatePlaybackUi(player)
            updatePlayControls(player)
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val ctrl = controller ?: return
            handleMediaChanged(ctrl, force = false)
            updateQueueState(ctrl)
            updatePlaybackUi(ctrl)
            updatePlayControls(ctrl)
            showControlsTemporarily()
        }

        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
            val ctrl = controller ?: return
            refreshQueue(ctrl)
            updateQueueState(ctrl)
            handleMediaChanged(ctrl, force = false)
        }

        override fun onTracksChanged(tracks: Tracks) {
            updateSubtitleUi()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            val ctrl = controller ?: return
            updatePlayControls(ctrl)
            updatePlaybackUi(ctrl)
            aurora.setPlaying(isPlaying)
            vinylArt.setPlaying(isPlaying)
            seekWaveform.setPlaying(isPlaying)
            queueAdapter.updateState(ctrl.currentMediaItemIndex, isPlaying)
            if (isPlaying) {
                scheduleHideControls()
            } else if (isVideoStageVisible()) {
                setControlsVisible(true, animate = true)
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val ctrl = controller ?: return
            if (playbackState == Player.STATE_READY) {
                playbackError = null
                videoErrorBox.visibility = View.GONE
            }
            updatePlaybackUi(ctrl)
            updatePlayControls(ctrl)
            updateProgressAndLyrics(ctrl)
        }

        override fun onPlayerError(error: PlaybackException) {
            showPlaybackError(error)
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (videoSize.width > 0 && videoSize.height > 0) {
                lastVideoWidth = videoSize.width
                lastVideoHeight = videoSize.height
            }
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            this@PlayerActivity.repeatMode = repeatMode
            syncCycleButtons()
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            this@PlayerActivity.shuffleEnabled = shuffleModeEnabled
            syncCycleButtons()
        }

        override fun onPlaybackParametersChanged(playbackParameters: androidx.media3.common.PlaybackParameters) {
            updateSpeedUi()
        }

        override fun onVolumeChanged(volume: Float) {
            // Volume is driven by the sheet/slider/gestures; keeping the state here avoids drift.
            if (volume > 0.001f) volumeBeforeMute = volume
        }
    }

    private fun handleMediaChanged(ctrl: Player, force: Boolean) {
        val item = ctrl.currentMediaItem
        if (item == null) {
            currentMedia = null
            currentMediaKey = null
            return
        }
        val key = item.mediaId.ifBlank { item.localConfiguration?.uri?.toString().orEmpty() }
        if (!force && key == currentMediaKey) return
        currentMediaKey = key
        val media = PlayerMedia.fromMediaItem(item)
        currentMedia = media

        playbackError = null
        videoErrorBox.visibility = View.GONE
        videoLoading.visibility = View.GONE

        val displayTitle = media.title.ifBlank {
            media.mediaPath.substringAfterLast('/').substringBeforeLast('.').ifBlank {
                getString(if (media.isAudio) R.string.lyrics else R.string.play)
            }
        }
        topTitle.text = displayTitle
        topAuthor.text = media.author
        audioTitle.text = displayTitle
        audioAuthor.text = media.author.ifBlank {
            getString(if (media.isAudio) R.string.player_audio_only else R.string.player_audio_video)
        }
        lyricsTitle.text = displayTitle

        seekWaveform.setWaveSeed((key.hashCode() and 0xFFFF).toFloat() / 173f)
        lastDurationMs = -1L
        lastLyricLine = -2
        lastLyricKey = null

        applyArtwork(media)
        applyCycleForCurrentMedia(ctrl)
        syncCycleButtons()
        updateStage()
        updateSubtitleUi()
        updateAspectUi()
        updateAudioOnlyUi()
        updateFloatingUi()
        loadLyricsForCurrent(force = false)
        updatePlaybackUi(ctrl)
        updatePlayControls(ctrl)
        updateProgressAndLyrics(ctrl)
        if (media.isAudio) {
            setVideoTrackDisabled(ctrl, false)
        } else {
            setVideoTrackDisabled(ctrl, audioOnly)
        }
    }

    private fun applyCycleForCurrentMedia(ctrl: Player) {
        val audioMode = isAudioMode()
        if (audioMode) {
            ctrl.repeatMode = repeatMode
            ctrl.shuffleModeEnabled = shuffleEnabled
        } else {
            ctrl.repeatMode = Player.REPEAT_MODE_OFF
            ctrl.shuffleModeEnabled = false
        }
    }

    private fun isAudioMode(): Boolean {
        val media = currentMedia ?: return false
        return media.isAudio || audioOnly
    }

    private fun isVideoStageVisible(): Boolean {
        val media = currentMedia ?: return false
        return !media.isAudio && !audioOnly
    }

    private fun updateStage() {
        val media = currentMedia
        val audioMode = media != null && (media.isAudio || audioOnly)
        audioStage.visibility = if (audioMode) View.VISIBLE else View.GONE
        videoStage.visibility = if (media != null && !audioMode) View.VISIBLE else View.GONE
        if (!audioMode) {
            audioStage.visibility = View.GONE
        }
        val showAudio = audioMode
        if (showAudio) {
            setControlsVisible(true, animate = false)
        } else {
            setControlsVisible(controlsVisible || !isInPip, animate = false)
        }
        btnPip.visibility = if (!showAudio && media != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            View.VISIBLE
        } else View.GONE
        chipAspect.visibility = if (!showAudio && media != null) View.VISIBLE else View.GONE
        chipAudioOnly.visibility = if (media != null && !media.isAudio) View.VISIBLE else View.GONE
        chipSubtitles.visibility = if (!showAudio && media != null &&
            (media.subtitlePaths.isNotEmpty() || hasTextTracks()) &&
            media.isAudio.not()
        ) View.VISIBLE else View.GONE
        audioNowPlaying.visibility = if (showAudio && audioStage.height > 0) View.VISIBLE else audioNowPlaying.visibility
        updateAudioOnlyUi()
        updateSubtitleUi()
        updateResponsiveLayout()
    }

    private fun hasTextTracks(): Boolean {
        val ctrl = controller ?: return false
        return ctrl.currentTracks.groups.any { it.type == C.TRACK_TYPE_TEXT }
    }

    private fun updateSubtitleUi() {
        val ctrl = controller
        val media = currentMedia
        val showChip = media != null && !media.isAudio && !audioOnly && !isAudioMode() &&
            (media.subtitlePaths.isNotEmpty() || (ctrl?.currentTracks?.groups?.any { it.type == C.TRACK_TYPE_TEXT } == true))
        chipSubtitles.visibility = if (showChip) View.VISIBLE else View.GONE
        if (ctrl != null && showChip) {
            val active = isSubtitleActive(ctrl)
            chipSubtitles.setBackgroundResource(
                if (active) R.drawable.bg_player_chip_selected else R.drawable.bg_player_chip
            )
        }
    }

    private fun isSubtitleActive(ctrl: Player): Boolean {
        val params = ctrl.trackSelectionParameters
        if (params.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)) return false
        return ctrl.currentTracks.groups.any { group ->
            group.type == C.TRACK_TYPE_TEXT && group.isSelected
        }
    }

    private fun updateAudioOnlyUi() {
        val media = currentMedia
        val isVideoFile = media != null && !media.isAudio
        chipAudioOnly.visibility = if (isVideoFile) View.VISIBLE else View.GONE
        chipAudioOnly.setBackgroundResource(
            if (audioOnly) R.drawable.bg_player_chip_selected else R.drawable.bg_player_chip
        )
        audioOnlyLabel.text = getString(if (audioOnly) R.string.player_on else R.string.player_audio_only)
        audioOnlyLabel.setTextColor(
            getColor(if (audioOnly) R.color.player_text else R.color.player_text_secondary)
        )
    }

    private fun updateAspectUi() {
        aspectLabel.text = getString(
            when (aspectMode) {
                1 -> R.string.player_aspect_fill
                2 -> R.string.player_aspect_zoom
                else -> R.string.player_aspect_fit
            }
        )
    }

    private fun aspectResizeMode(mode: Int): Int = when (mode) {
        1 -> AspectRatioFrameLayout.RESIZE_MODE_FILL
        2 -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
    }

    private fun setAspect(mode: Int) {
        aspectMode = mode.coerceIn(0, 2)
        playerView.resizeMode = aspectResizeMode(aspectMode)
        preferences?.edit()?.putInt(PREF_ASPECT, aspectMode)?.apply()
        updateAspectUi()
    }

    private fun setAudioOnly(enabled: Boolean) {
        val media = currentMedia ?: return
        if (media.isAudio) return
        if (audioOnly == enabled) return
        audioOnly = enabled
        controller?.let { reapplyAudioOnly(it); applyCycleForCurrentMedia(it) }
        syncCycleButtons()
        updateStage()
        updateAudioOnlyUi()
        updatePlayControls(controller)
        updatePlaybackUi(controller)
        if (enabled) {
            setControlsVisible(true, animate = false)
        } else {
            setControlsVisible(true, animate = false)
        }
        if (!enabled) updateSubtitleUi()
    }

    private fun reapplyAudioOnly(ctrl: Player) {
        setVideoTrackDisabled(ctrl, audioOnly)
    }

    private fun setVideoTrackDisabled(ctrl: Player, disabled: Boolean) {
        val params = ctrl.trackSelectionParameters
        if (params.disabledTrackTypes.contains(C.TRACK_TYPE_VIDEO) == disabled) return
        ctrl.trackSelectionParameters = params.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, disabled)
            .build()
    }

    private fun toggleShuffle() {
        if (!isAudioMode()) return
        val ctrl = controller ?: return
        val next = !shuffleEnabled
        ctrl.shuffleModeEnabled = next
        shuffleEnabled = next
        preferences?.edit()?.putBoolean(PREF_SHUFFLE, next)?.apply()
        syncCycleButtons()
        Toast.makeText(
            this,
            getString(R.string.player_shuffle) + ": " + getString(if (next) R.string.player_on else R.string.player_off),
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun cycleRepeatMode() {
        if (!isAudioMode()) return
        val ctrl = controller ?: return
        val next = when (repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        ctrl.repeatMode = next
        repeatMode = next
        preferences?.edit()?.putInt(PREF_REPEAT, next)?.apply()
        syncCycleButtons()
        val label = when (next) {
            Player.REPEAT_MODE_ALL -> getString(R.string.player_repeat)
            Player.REPEAT_MODE_ONE -> getString(R.string.player_repeat_one)
            else -> getString(R.string.player_repeat) + ": " + getString(R.string.player_off)
        }
        Toast.makeText(this, label, Toast.LENGTH_SHORT).show()
    }

    private fun syncCycleButtons() {
        val audioMode = isAudioMode()
        val shuffleOn = audioMode && shuffleEnabled
        val repeat = if (audioMode) repeatMode else Player.REPEAT_MODE_OFF
        val repeatOn = repeat != Player.REPEAT_MODE_OFF

        val shuffleColor = getColor(if (shuffleOn) R.color.player_accent else R.color.player_text)
        btnShuffle.visibility = if (audioMode) View.VISIBLE else View.INVISIBLE
        btnShuffle.imageTintList = ColorStateList.valueOf(shuffleColor)
        btnShuffle.setBackgroundResource(
            if (shuffleOn) R.drawable.bg_player_chip_selected else R.drawable.bg_player_icon_button
        )
        btnShuffle.contentDescription = getString(R.string.player_shuffle) + ": " +
            getString(if (shuffleOn) R.string.player_on else R.string.player_off)

        val repeatColor = getColor(if (repeatOn) R.color.player_accent else R.color.player_text)
        btnRepeat.visibility = if (audioMode) View.VISIBLE else View.INVISIBLE
        btnRepeat.imageTintList = ColorStateList.valueOf(repeatColor)
        btnRepeat.setImageResource(
            if (repeat == Player.REPEAT_MODE_ONE) R.drawable.ic_player_repeat_one else R.drawable.ic_player_repeat
        )
        btnRepeat.setBackgroundResource(
            if (repeatOn) R.drawable.bg_player_chip_selected else R.drawable.bg_player_icon_button
        )
        btnRepeat.contentDescription = when (repeat) {
            Player.REPEAT_MODE_ONE -> getString(R.string.player_repeat_one)
            Player.REPEAT_MODE_ALL -> getString(R.string.player_repeat) + ": " + getString(R.string.player_on)
            else -> getString(R.string.player_repeat) + ": " + getString(R.string.player_off)
        }
    }

    private fun togglePlayPause() {
        val ctrl = controller ?: return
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
        showControlsTemporarily()
    }

    private fun updatePlayControls(player: Player?) {
        val ctrl = player ?: controller ?: return
        val active = ctrl.playbackState != Player.STATE_ENDED &&
            (ctrl.isPlaying || ctrl.playWhenReady)
        val icon = if (active) R.drawable.ic_player_pause else R.drawable.ic_player_play
        btnPlay.setImageResource(icon)
        btnPlay.contentDescription = getString(if (active) R.string.pause else R.string.play)
        val videoVisible = isVideoStageVisible()
        val buffering = ctrl.playbackState == Player.STATE_BUFFERING
        val centerVisible = videoVisible && !active && !buffering && playbackError == null && controlsVisible && !isInPip
        videoCenterPlay.visibility = if (centerVisible) View.VISIBLE else View.GONE
        aurora.setPlaying(ctrl.isPlaying)
        vinylArt.setPlaying(ctrl.isPlaying)
        seekWaveform.setPlaying(ctrl.isPlaying)
        queueAdapter.updateState(ctrl.currentMediaItemIndex, ctrl.isPlaying)
        playerView.keepScreenOn = videoVisible && active
    }

    private fun updatePlaybackUi(player: Player?) {
        val ctrl = player ?: controller ?: return
        val videoVisible = isVideoStageVisible()
        val buffering = ctrl.playbackState == Player.STATE_BUFFERING ||
            (ctrl.playbackState == Player.STATE_IDLE && ctrl.playWhenReady)
        videoLoading.visibility = if (videoVisible && buffering && playbackError == null) View.VISIBLE else View.GONE
        if (playbackError != null) {
            videoErrorBox.visibility = if (videoVisible) View.VISIBLE else View.GONE
            videoCenterPlay.visibility = View.GONE
        } else if (!videoVisible) {
            videoErrorBox.visibility = View.GONE
        }
        val active = ctrl.playbackState != Player.STATE_ENDED &&
            (ctrl.isPlaying || ctrl.playWhenReady)
        videoCenterPlay.visibility = if (videoVisible && !active &&
            ctrl.playbackState != Player.STATE_BUFFERING && playbackError == null && controlsVisible && !isInPip
        ) View.VISIBLE else View.GONE
    }

    private fun showPlaybackError(error: Throwable) {
        val pe = error as? PlaybackException
        playbackError = pe
        val message = error.localizedMessage?.takeIf { it.isNotBlank() } ?: getString(R.string.player_error)
        if (isVideoStageVisible()) {
            videoLoading.visibility = View.GONE
            videoErrorBox.visibility = View.VISIBLE
            videoErrorText.text = message
            videoCenterPlay.visibility = View.GONE
            setControlsVisible(true, animate = false)
        } else {
            Toast.makeText(this, R.string.player_error, Toast.LENGTH_LONG).show()
            if (::audioLyricCurrent.isInitialized) {
                audioLyricPrev.text = ""
                audioLyricCurrent.text = getString(R.string.player_error)
                audioLyricNext.text = message
            }
        }
        updatePlayControls(controller)
    }

    private fun effectiveDuration(ctrl: Player): Long =
        ctrl.duration.takeIf { it > 0L && it != C.TIME_UNSET }
            ?: currentMedia?.durationMs?.takeIf { it > 0L }
            ?: 0L

    private fun startTicker() {
        if (tickerRunning) return
        tickerRunning = true
        handler.post(ticker)
    }

    private fun stopTicker() {
        tickerRunning = false
        handler.removeCallbacks(ticker)
        handler.removeCallbacks(hideControlsRunnable)
    }

    private fun updateProgressAndLyrics(ctrl: Player) {
        val duration = effectiveDuration(ctrl)
        val position = ctrl.currentPosition.coerceAtLeast(0L)
        if (duration > 0L && duration != lastDurationMs) {
            lastDurationMs = duration
            seekWaveform.setDurationMs(duration)
            timeDuration.text = formatPlayerDuration(duration)
        } else if (duration <= 0L) {
            timeDuration.text = getString(R.string.player_loading)
        }
        seekWaveform.buffered = (ctrl.bufferedPercentage.coerceIn(0, 100)) / 100f
        if (!scrubbing && !gestureSeeking && duration > 0L) {
            val fraction = (position.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
            seekWaveform.progress = fraction
            timeCurrent.text = formatPlayerTime(position)
        }
        updateLyricPreview(position, duration)
        updateLyricsOverlayProgress(position)
        val showingFloat = PlaybackService.isFloatingLyricsVisible()
        if (showingFloat != floatingShown) updateFloatingUi()
        if (queuePanel.visibility == View.VISIBLE) updateQueueState(ctrl)
    }

    private fun loadLyricsForCurrent(force: Boolean) {
        val media = currentMedia ?: return
        val key = media.stableKey
        lyricsJob?.cancel()
        currentLyrics = null
        lyricsIsLoading = true
        lastLyricLine = -2
        lastLyricKey = null
        updateLyricPreview(controller?.currentPosition ?: 0L, controller?.let { effectiveDuration(it) } ?: 0L)
        refreshLyricsOverlay(forceScroll = false)
        lyricsJob = scope.launch {
            val found = runCatching {
                PlayerLyricsStore.load(
                    applicationContext,
                    media.title,
                    media.author,
                    media.durationMs,
                    media.url,
                    force
                )
            }.getOrNull()
            if (currentMedia?.stableKey != key) return@launch
            currentLyrics = found
            lyricsIsLoading = false
            lastLyricLine = -2
            lastLyricKey = null
            val ctrl = controller
            if (ctrl != null) {
                updateLyricPreview(ctrl.currentPosition, effectiveDuration(ctrl))
            }
            refreshLyricsOverlay(forceScroll = true)
            updateLyricsOverlayProgress(controller?.currentPosition ?: 0L)
        }
    }

    private fun lyricLines(): List<LrcLine> {
        val lyrics = currentLyrics ?: return emptyList()
        return if (lyrics.isSynced && lyrics.synced.isNotEmpty()) {
            lyrics.synced
        } else {
            PlayerLyricsStore.plainLines(lyrics).mapIndexed { index, line ->
                LrcLine(index.toLong(), line)
            }
        }
    }

    private fun lyricsLinesForSeek(): List<LrcLine> {
        val lyrics = currentLyrics ?: return emptyList()
        return if (lyrics.isSynced) lyrics.synced else emptyList()
    }

    private fun updateLyricPreview(positionMs: Long, durationMs: Long) {
        if (!::audioLyricCurrent.isInitialized) return
        if (currentMedia?.isAudio == false && !audioOnly) return
        val lyrics = currentLyrics
        if (lyricsIsLoading) {
            audioLyricPrev.text = ""
            audioLyricCurrent.text = getString(R.string.player_lyrics_loading)
            audioLyricNext.text = ""
            return
        }
        if (lyrics == null) {
            audioLyricPrev.text = ""
            audioLyricCurrent.text = getString(R.string.player_no_lyrics_short)
            audioLyricNext.text = getString(R.string.player_no_lyrics_hint)
            return
        }
        if (lyrics.isSynced && lyrics.synced.isNotEmpty()) {
            val lines = lyrics.synced
            val index = PlayerLyricsStore.activeLineIndex(lyrics, positionMs)
            if (index >= 0) {
                audioLyricPrev.text = lines.getOrNull(index - 1)?.text.orEmpty()
                audioLyricCurrent.text = lines[index].text.ifBlank { "♪" }
                audioLyricNext.text = lines.getOrNull(index + 1)?.text.orEmpty()
            } else {
                audioLyricPrev.text = ""
                audioLyricCurrent.text = lines.firstOrNull()?.text?.ifBlank { "♪" } ?: getString(R.string.player_lyrics_tap)
                audioLyricNext.text = lines.getOrNull(1)?.text.orEmpty()
            }
            return
        }
        val plain = PlayerLyricsStore.plainLines(lyrics)
        if (plain.isEmpty()) {
            audioLyricPrev.text = ""
            audioLyricCurrent.text = getString(R.string.player_no_lyrics_short)
            audioLyricNext.text = ""
            return
        }
        val fraction = if (durationMs > 0L) {
            (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 0.9999f)
        } else 0f
        val index = (fraction * plain.size).toInt().coerceIn(0, plain.size - 1)
        audioLyricPrev.text = plain.getOrNull(index - 1).orEmpty()
        audioLyricCurrent.text = plain[index]
        audioLyricNext.text = plain.getOrNull(index + 1).orEmpty()
    }

    private fun openLyricsOverlay() {
        if (currentMedia == null) return
        if (queuePanel.visibility == View.VISIBLE) closeQueuePanel()
        lyricsOverlay.visibility = View.VISIBLE
        refreshLyricsOverlay(forceScroll = true)
        updateLyricsOverlayProgress(controller?.currentPosition ?: 0L)
    }

    private fun closeLyricsOverlay() {
        if (lyricsOverlay.visibility != View.VISIBLE) return
        lyricsOverlay.visibility = View.GONE
        if (isVideoStageVisible()) showControlsTemporarily()
    }

    private fun refreshLyricsOverlay(forceScroll: Boolean) {
        if (!::lyricsAdapter.isInitialized) return
        val media = currentMedia
        lyricsTitle.text = media?.title.orEmpty().ifBlank { getString(R.string.lyrics) }
        if (lyricsOverlay.visibility != View.VISIBLE && !forceScroll) {
            // Still update header data if the screen is open later.
            lyricsProvider.text = currentLyrics?.provider?.label.orEmpty()
            return
        }
        if (lyricsIsLoading) {
            lyricsProvider.text = ""
            lyricsLoading.visibility = View.VISIBLE
            lyricsMessageBox.visibility = View.GONE
            lyricsList.visibility = View.GONE
            lyricsHint.visibility = View.GONE
            return
        }
        val lyrics = currentLyrics
        val lines = lyricLines()
        if (lyrics == null || lines.isEmpty()) {
            lyricsLoading.visibility = View.GONE
            lyricsMessageBox.visibility = View.VISIBLE
            lyricsMessage.text = getString(
                if (lyrics == null) R.string.player_lyrics_failed else R.string.player_no_lyrics_hint
            )
            lyricsRetry.visibility = View.VISIBLE
            lyricsList.visibility = View.GONE
            lyricsHint.visibility = View.GONE
            lyricsProvider.text = ""
            lyricsAdapter.submit(emptyList(), false)
            return
        }
        lyricsLoading.visibility = View.GONE
        lyricsMessageBox.visibility = View.GONE
        lyricsList.visibility = View.VISIBLE
        lyricsHint.visibility = View.VISIBLE
        lyricsProvider.text = lyrics.provider.label
        val synced = lyrics.isSynced && lyrics.synced.isNotEmpty()
        lyricsAdapter.submit(lines, synced)
        lyricsHint.text = getString(
            when {
                synced && lyrics.synced.any { it.words.isNotEmpty() } -> R.string.player_lyrics_hint
                synced -> R.string.player_lyrics_hint
                else -> R.string.player_lyrics_plain_hint
            }
        )
        if (forceScroll) {
            lyricsList.post {
                if (synced) {
                    val index = PlayerLyricsStore.activeLineIndex(lyrics, controller?.currentPosition ?: 0L)
                    if (index >= 0) {
                        (lyricsList.layoutManager as? LinearLayoutManager)
                            ?.scrollToPositionWithOffset(index, lyricsList.height / 3)
                    }
                } else {
                    lyricsList.scrollToPosition(0)
                }
            }
            if (!synced) lastLyricLine = -2
        }
    }

    private fun updateLyricsOverlayProgress(positionMs: Long) {
        if (lyricsOverlay.visibility != View.VISIBLE) return
        val lyrics = currentLyrics ?: return
        if (!lyrics.isSynced || lyrics.synced.isEmpty()) return
        val index = PlayerLyricsStore.activeLineIndex(lyrics, positionMs)
        val line = lyrics.synced.getOrNull(index)
        val sung = if (line != null && line.words.isNotEmpty()) {
            line.words.count { it.timeMs <= positionMs }
        } else 0
        lyricsAdapter.setCurrent(index, sung)
        val key = "${currentMedia?.stableKey}|$index"
        if (index != lastLyricLine || key != lastLyricKey) {
            lastLyricLine = index
            lastLyricKey = key
            if (index >= 0) {
                lyricsList.post {
                    if (lyricsOverlay.visibility == View.VISIBLE) {
                        (lyricsList.layoutManager as? LinearLayoutManager)
                            ?.scrollToPositionWithOffset(index, lyricsList.height / 3)
                    }
                }
            }
        }
    }

    private fun toggleFloatingLyrics() {
        if (PlaybackService.isFloatingLyricsVisible()) {
            PlaybackService.setFloatingLyricsVisible(false)
            updateFloatingUi()
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            pendingFloatingShow = true
            Toast.makeText(this, R.string.player_overlay_permission, Toast.LENGTH_LONG).show()
            runCatching {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )
            }.onFailure {
                pendingFloatingShow = false
                Toast.makeText(this, R.string.player_overlay_permission, Toast.LENGTH_LONG).show()
            }
            return
        }
        showFloatingLyrics()
    }

    private fun showFloatingLyrics() {
        if (currentMedia == null) return
        if (!PlaybackService.setFloatingLyricsVisible(true)) {
            Toast.makeText(this, R.string.player_overlay_permission, Toast.LENGTH_LONG).show()
            return
        }
        updateFloatingUi()
    }

    private fun updateFloatingUi() {
        val showing = PlaybackService.isFloatingLyricsVisible()
        floatingShown = showing
        if (::chipFloat.isInitialized) {
            chipFloat.setBackgroundResource(
                if (showing) R.drawable.bg_player_chip_selected else R.drawable.bg_player_chip
            )
            floatLabel.setTextColor(getColor(if (showing) R.color.player_text else R.color.player_text_secondary))
        }
        if (::lyricsFloatToggle.isInitialized) {
            lyricsFloatToggle.imageTintList = ColorStateList.valueOf(
                getColor(if (showing) R.color.player_accent else R.color.player_text_secondary)
            )
            lyricsFloatToggle.setBackgroundResource(
                if (showing) R.drawable.bg_player_chip_selected else R.drawable.bg_player_icon_button
            )
        }
    }

    private fun toggleQueuePanel() {
        if (queuePanel.visibility == View.VISIBLE) closeQueuePanel() else openQueuePanel()
    }

    private fun openQueuePanel() {
        if (queuePanel.visibility == View.VISIBLE) return
        handler.removeCallbacks(hideControlsRunnable)
        refreshQueue(controller)
        val current = controller?.currentMediaItemIndex ?: 0
        if (current >= 0) queueList.scrollToPosition(current)
        queueScrim.visibility = View.VISIBLE
        queueScrim.alpha = 0f
        queueScrim.animate().alpha(1f).setDuration(220L).start()
        queuePanel.visibility = View.VISIBLE
        val offset = (queuePanel.width.takeIf { it > 0 } ?: playerDp(this, 340)).toFloat()
        queuePanel.translationX = offset
        queuePanel.animate()
            .translationX(0f)
            .setDuration(260L)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    private fun closeQueuePanel() {
        if (queuePanel.visibility != View.VISIBLE) return
        queueScrim.animate().alpha(0f).setDuration(180L).withEndAction {
            queueScrim.visibility = View.GONE
        }.start()
        val offset = (queuePanel.width.takeIf { it > 0 } ?: playerDp(this, 340)).toFloat()
        queuePanel.animate()
            .translationX(offset)
            .setDuration(200L)
            .withEndAction {
                queuePanel.visibility = View.GONE
                queuePanel.translationX = 0f
                if (isVideoStageVisible()) showControlsTemporarily()
            }
            .start()
    }

    private fun refreshQueue(ctrl: Player?) {
        if (!::queueAdapter.isInitialized) return
        val player = ctrl ?: controller ?: return
        queueItems.clear()
        for (index in 0 until player.mediaItemCount) {
            player.getMediaItemAt(index)?.let { queueItems.add(PlayerMedia.fromMediaItem(it)) }
        }
        val current = player.currentMediaItemIndex
        queueAdapter.submit(queueItems.toList(), current, player.isPlaying)
        queueEmpty.visibility = if (queueItems.isEmpty()) View.VISIBLE else View.GONE
        queueList.visibility = if (queueItems.isEmpty()) View.GONE else View.VISIBLE
        queueSubtitle.text = getString(R.string.player_queue_count, queueItems.size)
        queueBadge.visibility = if (queueItems.size > 1) View.VISIBLE else View.GONE
        queueBadge.text = queueItems.size.toString()
        updateTrackCounter(current, queueItems.size)
        updateResponsiveLayout()
    }

    private fun updateQueueState(ctrl: Player) {
        if (!::queueAdapter.isInitialized) return
        val current = ctrl.currentMediaItemIndex
        queueAdapter.updateState(current, ctrl.isPlaying)
        updateTrackCounter(current, queueItems.size)
    }

    private fun updateTrackCounter(current: Int, count: Int) {
        if (!::audioTrackCounter.isInitialized) return
        if (count > 1 && current >= 0) {
            audioTrackCounter.text = "${current + 1} / $count"
            audioTrackCounter.visibility = if (audioStage.visibility == View.VISIBLE) View.VISIBLE else View.GONE
        } else {
            audioTrackCounter.visibility = View.GONE
        }
    }

    private fun updateSpeedUi() {
        if (!::speedLabel.isInitialized) return
        speedLabel.text = speedText(playbackSpeed)
    }

    private fun speedText(value: Float): String {
        val rounded = (value * 100f).roundToInt() / 100f
        val text = if (abs(rounded - rounded.roundToInt().toFloat()) < 0.001f) {
            String.format(Locale.US, "%.1f", rounded)
        } else {
            String.format(Locale.US, "%.2f", rounded).trimEnd('0').trimEnd('.')
        }
        return "${text}x"
    }

    private fun showOptionsDialog() {
        if (currentMedia == null) return
        val ctrl = controller ?: return
        val state = PlayerOptionsDialog.State(
            speed = playbackSpeed,
            volume = if (muted) volumeBeforeMute else ctrl.volume,
            muted = muted,
            aspect = aspectMode,
            isVideo = currentMedia?.isAudio == false,
            audioOnly = audioOnly,
            sleepMinutes = sleepMinutes
        )
        val dialog = PlayerOptionsDialog(
            context = this,
            state = state,
            onSpeedChanged = { setPlaybackSpeed(it) },
            onVolumeChanged = { value ->
                setPlayerVolume(value)
                if (value > 0.001f) {
                    muted = false
                    volumeBeforeMute = value
                }
            },
            onToggleMute = { toggleMute() },
            onAspectChanged = { mode -> setAspect(mode) },
            onAudioOnlyChanged = { enabled -> setAudioOnly(enabled) },
            onSleepTimerChanged = { minutes -> setSleepTimer(minutes) }
        )
        dialog.setOnDismissListener { optionsDialog = null }
        optionsDialog = dialog
        dialog.show()
    }

    private fun setPlaybackSpeed(value: Float) {
        playbackSpeed = value.coerceIn(0.5f, 2f)
        controller?.setPlaybackSpeed(playbackSpeed)
        preferences?.edit()?.putFloat(PREF_SPEED, playbackSpeed)?.apply()
        updateSpeedUi()
    }

    private fun setPlayerVolume(value: Float) {
        val clamped = value.coerceIn(0f, 1f)
        controller?.volume = clamped
        if (clamped > 0.001f) {
            muted = false
            volumeBeforeMute = clamped
        } else {
            muted = true
        }
    }

    private fun toggleMute() {
        muted = !muted
        if (muted) {
            val current = controller?.volume ?: 1f
            if (current > 0.001f) volumeBeforeMute = current
            controller?.volume = 0f
        } else {
            controller?.volume = volumeBeforeMute.coerceIn(0.05f, 1f)
        }
    }

    private fun setSleepTimer(minutes: Int) {
        sleepMinutes = minutes.coerceAtLeast(0)
        sleepDeadlineMs = if (sleepMinutes > 0) {
            System.currentTimeMillis() + sleepMinutes * 60_000L
        } else 0L
        PlaybackService.scheduleSleepTimer(this, sleepDeadlineMs)
        if (sleepMinutes > 0) {
            Toast.makeText(
                this,
                getString(R.string.player_sleep_timer) + ": " + getString(R.string.player_sleep_minutes, sleepMinutes),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun checkSleepTimer(ctrl: Player) {
        if (sleepDeadlineMs > 0L && System.currentTimeMillis() >= sleepDeadlineMs) {
            sleepDeadlineMs = 0L
            sleepMinutes = 0
            // The service owns the timer so it also fires while the activity is closed.
            if (ctrl.isPlaying || ctrl.playWhenReady) ctrl.pause()
        }
    }

    private fun showCatalog() {
        val media = currentMedia ?: return
        val ctrl = controller
        val audioMode = isAudioMode()
        val actions = mutableListOf<PlayerCatalogDialog.Action>()

        actions.add(
            PlayerCatalogDialog.Action(
                R.drawable.ic_player_queue,
                getString(R.string.player_queue),
                getString(R.string.player_queue_count, queueItems.size)
            ) { openQueuePanel() }
        )
        actions.add(
            PlayerCatalogDialog.Action(
                R.drawable.ic_player_lyrics,
                getString(R.string.lyrics),
                when {
                    lyricsIsLoading -> getString(R.string.player_lyrics_loading)
                    currentLyrics != null -> currentLyrics?.provider?.label.orEmpty()
                    else -> getString(R.string.player_no_lyrics_short)
                }
            ) { openLyricsOverlay() }
        )
        actions.add(
            PlayerCatalogDialog.Action(
                R.drawable.ic_player_notification,
                getString(R.string.player_float_lyrics),
                getString(if (PlaybackService.isFloatingLyricsVisible()) R.string.player_on else R.string.player_off)
            ) { toggleFloatingLyrics() }
        )
        if (audioMode) {
            actions.add(
                PlayerCatalogDialog.Action(
                    R.drawable.ic_player_shuffle,
                    getString(R.string.player_shuffle),
                    getString(if (shuffleEnabled) R.string.player_on else R.string.player_off)
                ) { toggleShuffle() }
            )
            actions.add(
                PlayerCatalogDialog.Action(
                    R.drawable.ic_player_repeat,
                    getString(R.string.player_repeat),
                    when (repeatMode) {
                        Player.REPEAT_MODE_ALL -> getString(R.string.player_on)
                        Player.REPEAT_MODE_ONE -> getString(R.string.player_repeat_one)
                        else -> getString(R.string.player_off)
                    }
                ) { cycleRepeatMode() }
            )
        }
        actions.add(
            PlayerCatalogDialog.Action(
                R.drawable.ic_player_speed,
                getString(R.string.player_options),
                speedText(playbackSpeed)
            ) { showOptionsDialog() }
        )
        if (!media.isAudio) {
            actions.add(
                PlayerCatalogDialog.Action(
                    R.drawable.ic_player_subtitles,
                    getString(R.string.player_subtitles_menu),
                    if (ctrl != null && isSubtitleActive(ctrl)) getString(R.string.player_on)
                    else getString(R.string.player_off)
                ) { showSubtitleDialog() }
            )
            actions.add(
                PlayerCatalogDialog.Action(
                    R.drawable.ic_player_aspect,
                    getString(R.string.player_aspect),
                    getString(
                        when (aspectMode) {
                            1 -> R.string.player_aspect_fill
                            2 -> R.string.player_aspect_zoom
                            else -> R.string.player_aspect_fit
                        }
                    )
                ) { showOptionsDialog() }
            )
            actions.add(
                PlayerCatalogDialog.Action(
                    R.drawable.ic_player_music,
                    getString(R.string.player_audio_only),
                    getString(if (audioOnly) R.string.player_on else R.string.player_off)
                ) { setAudioOnly(!audioOnly) }
            )
        }
        actions.add(
            PlayerCatalogDialog.Action(
                R.drawable.ic_player_sleep,
                getString(R.string.player_sleep_timer),
                if (sleepMinutes <= 0) getString(R.string.player_sleep_off)
                else getString(R.string.player_sleep_minutes, sleepMinutes)
            ) { showOptionsDialog() }
        )
        if (!media.isAudio && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            actions.add(
                PlayerCatalogDialog.Action(
                    R.drawable.ic_player_pip,
                    getString(R.string.player_pip),
                    ""
                ) { enterPipMode() }
            )
        }
        actions.add(
            PlayerCatalogDialog.Action(
                R.drawable.ic_player_share,
                getString(R.string.player_share),
                ""
            ) { shareCurrentMedia() }
        )
        actions.add(
            PlayerCatalogDialog.Action(
                R.drawable.ic_player_close,
                getString(R.string.player_stop_playback),
                ""
            ) { stopPlayback() }
        )

        val subtitle = listOf(media.title, media.author)
            .filter { it.isNotBlank() }
            .joinToString(" · ")
        val dialog = PlayerCatalogDialog(this, subtitle.ifBlank { media.mediaPath }, actions)
        dialog.setOnDismissListener { catalogDialog = null }
        catalogDialog = dialog
        dialog.show()
    }

    private fun showSubtitleDialog() {
        val ctrl = controller ?: return
        val media = currentMedia ?: return
        val params = ctrl.trackSelectionParameters
        val textDisabled = params.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
        val options = mutableListOf<PlayerTrackDialog.Option>()
        options.add(
            PlayerTrackDialog.Option(
                label = getString(R.string.player_subtitle_off),
                meta = "",
                selected = textDisabled || !isSubtitleActive(ctrl),
                onSelect = {
                    val builder = ctrl.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                        .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                    ctrl.trackSelectionParameters = builder.build()
                    updateSubtitleUi()
                }
            )
        )
        var counter = 0
        ctrl.currentTracks.groups.forEach { group ->
            if (group.type == C.TRACK_TYPE_TEXT) {
                for (index in 0 until group.length) {
                    counter++
                    val format = group.getTrackFormat(index)
                    val label = format.label?.takeIf { it.isNotBlank() }
                        ?: format.language?.takeIf { it.isNotBlank() }
                        ?: getString(R.string.player_subtitle_track, counter)
                    val meta = listOfNotNull(
                        format.language?.takeIf { it.isNotBlank() && it != label },
                        format.codecs?.takeIf { it.isNotBlank() }
                    ).distinct().joinToString(" · ")
                    val selected = !textDisabled && group.isTrackSelected(index)
                    options.add(
                        PlayerTrackDialog.Option(
                            label = label,
                            meta = meta,
                            selected = selected,
                            onSelect = {
                                val builder = ctrl.trackSelectionParameters.buildUpon()
                                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                    .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                                    .addOverride(TrackSelectionOverride(group.mediaTrackGroup, index))
                                ctrl.trackSelectionParameters = builder.build()
                                updateSubtitleUi()
                            }
                        )
                    )
                }
            }
        }
        if (options.size <= 1) {
            if (media.subtitlePaths.isEmpty()) {
                Toast.makeText(this, R.string.no_subtitles, Toast.LENGTH_SHORT).show()
                return
            }
            // Sidecar subtitles can appear after the track list settles; if they are not ready yet
            // still offer Off so the menu is never broken.
        }
        val dialog = PlayerTrackDialog(this, options)
        dialog.setOnDismissListener { trackDialog = null }
        trackDialog = dialog
        dialog.show()
    }

    private fun shareCurrentMedia() {
        val media = currentMedia ?: return
        val send = Intent(Intent.ACTION_SEND)
        val path = media.mediaPath
        val local = path.isNotBlank() && !path.startsWith("http") && !path.startsWith("content://") && File(path).exists()
        if (local || path.startsWith("content://")) {
            val uri = PlayerMedia.uriForPath(this, path)
            send.type = if (media.isAudio) "audio/*" else "video/*"
            send.putExtra(Intent.EXTRA_STREAM, uri)
            send.clipData = android.content.ClipData.newUri(contentResolver, "media", uri)
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } else {
            send.type = "text/plain"
            send.putExtra(Intent.EXTRA_TEXT, media.url.ifBlank { media.title })
            send.putExtra(Intent.EXTRA_SUBJECT, media.title)
        }
        runCatching { startActivity(Intent.createChooser(send, getString(R.string.player_share))) }
            .onFailure { Toast.makeText(this, R.string.player_error, Toast.LENGTH_SHORT).show() }
    }

    private fun stopPlayback() {
        PlaybackService.setFloatingLyricsVisible(false)
        PlaybackService.scheduleSleepTimer(this, 0L)
        sleepDeadlineMs = 0L
        sleepMinutes = 0
        val ctrl = controller
        if (ctrl != null) {
            runCatching {
                ctrl.stop()
                ctrl.clearMediaItems()
            }
        }
        finish()
    }

    private fun enterPipMode() {
        if (!isVideoStageVisible()) {
            Toast.makeText(this, R.string.player_pip, Toast.LENGTH_SHORT).show()
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            Toast.makeText(this, R.string.player_pip, Toast.LENGTH_SHORT).show()
            return
        }
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            Toast.makeText(this, R.string.player_pip, Toast.LENGTH_SHORT).show()
            return
        }
        val ctrl = controller ?: return
        val vw = ctrl.videoSize.width.takeIf { it > 0 } ?: lastVideoWidth
        val vh = ctrl.videoSize.height.takeIf { it > 0 } ?: lastVideoHeight
        val ratio = if (vw > 0 && vh > 0) {
            val r = vw.toFloat() / vh.toFloat()
            when {
                r < 0.5f -> Rational(1, 2)
                r > 2.39f -> Rational(239, 100)
                else -> Rational(vw, vh)
            }
        } else Rational(16, 9)
        val params = PictureInPictureParams.Builder()
            .setAspectRatio(ratio)
            .build()
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setPictureInPictureParams(params)
            }
            enterPictureInPictureMode(params)
        }.onFailure {
            Toast.makeText(this, R.string.player_error, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            isVideoStageVisible() &&
            controller?.isPlaying == true &&
            !isFinishing &&
            !isInPip &&
            lyricsOverlay.visibility != View.VISIBLE &&
            queuePanel.visibility != View.VISIBLE &&
            catalogDialog?.isShowing != true &&
            optionsDialog?.isShowing != true &&
            trackDialog?.isShowing != true
        ) {
            enterPipMode()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPip = isInPictureInPictureMode
        if (isInPictureInPictureMode) {
            handler.removeCallbacks(hideControlsRunnable)
            setControlsVisible(false, animate = false)
        } else {
            setControlsVisible(true, animate = false)
            updateResponsiveLayout()
            updatePlaybackUi(controller)
            updatePlayControls(controller)
        }
    }

    private fun shouldAutoHideControls(): Boolean {
        val ctrl = controller ?: return false
        return isVideoStageVisible() &&
            ctrl.isPlaying &&
            !isInPip &&
            lyricsOverlay.visibility != View.VISIBLE &&
            queuePanel.visibility != View.VISIBLE &&
            catalogDialog?.isShowing != true &&
            optionsDialog?.isShowing != true &&
            trackDialog?.isShowing != true
    }

    private fun scheduleHideControls() {
        handler.removeCallbacks(hideControlsRunnable)
        if (shouldAutoHideControls()) {
            handler.postDelayed(hideControlsRunnable, CONTROLS_HIDE_DELAY_MS)
        }
    }

    private fun showControlsTemporarily() {
        if (isInPip || !isVideoStageVisible()) return
        if (!controlsVisible) {
            setControlsVisible(true, animate = true)
        } else {
            scheduleHideControls()
        }
        val ctrl = controller
        val active = ctrl != null && ctrl.playbackState != Player.STATE_ENDED &&
            (ctrl.isPlaying || ctrl.playWhenReady)
        videoCenterPlay.visibility = if (
            ctrl != null && !active && ctrl.playbackState != Player.STATE_BUFFERING &&
            playbackError == null && controlsVisible && !isInPip
        ) View.VISIBLE else View.GONE
    }

    private fun toggleControls() {
        if (isInPip || !isVideoStageVisible()) return
        val ctrl = controller
        if (controlsVisible && ctrl?.isPlaying == true) {
            setControlsVisible(false, animate = true)
        } else {
            setControlsVisible(true, animate = true)
            if (ctrl?.isPlaying == true) scheduleHideControls()
        }
    }

    private fun setControlsVisible(visible: Boolean, animate: Boolean) {
        val audioMode = isAudioMode()
        val targetVisible = if (audioMode) true else visible
        controlsVisible = targetVisible
        val views = listOf(topScrim, topBar, bottomScrim, bottomContainer)
        if (!animate || audioMode) {
            views.forEach { view ->
                view.animate().cancel()
                view.visibility = if (targetVisible) View.VISIBLE else View.GONE
                view.alpha = if (targetVisible) 1f else 0f
            }
        } else {
            views.forEach { view ->
                view.animate().cancel()
                if (targetVisible) {
                    view.visibility = View.VISIBLE
                    view.alpha = 0f
                    view.animate().alpha(1f).setDuration(200L).start()
                } else {
                    view.animate().alpha(0f).setDuration(180L).withEndAction {
                        if (!controlsVisible) view.visibility = View.GONE
                    }.start()
                }
            }
        }
        if (targetVisible) {
            if (!audioMode) scheduleHideControls()
        } else {
            handler.removeCallbacks(hideControlsRunnable)
        }
        if (::videoCenterPlay.isInitialized && targetVisible) {
            updatePlaybackUi(controller)
            updatePlayControls(controller)
        }
    }

    private fun applyArtwork(media: PlayerMedia) {
        val key = media.stableKey
        val fallback = fallbackPalette(key)
        vinylArt.setArtwork(null)
        aurora.setPalette(fallback.first, fallback.second)
        val uri = media.artworkUri(this) ?: return
        val target = object : Target {
            override fun onBitmapLoaded(bitmap: Bitmap?, from: Picasso.LoadedFrom?) {
                if (bitmap == null || currentMedia?.stableKey != key) return
                vinylArt.setArtwork(bitmap)
                val palette = extractPalette(bitmap)
                if (palette != null) {
                    aurora.setPalette(palette.first, palette.second)
                }
            }

            override fun onBitmapFailed(e: Exception?, errorDrawable: Drawable?) = Unit

            override fun onPrepareLoad(placeHolderDrawable: Drawable?) = Unit
        }
        artworkTarget = target
        runCatching {
            Picasso.get()
                .load(uri)
                .resize(640, 640)
                .centerCrop()
                .noFade()
                .into(target)
        }
    }

    private fun fallbackPalette(key: String): Pair<Int, Int> {
        val hue = ((key.hashCode() and 0x7FFFFFFF) % 360).toFloat()
        val hue2 = (hue + 55f) % 360f
        val first = Color.HSVToColor(floatArrayOf(hue, 0.52f, 0.92f))
        val second = Color.HSVToColor(floatArrayOf(hue2, 0.58f, 0.9f))
        return first to second
    }

    private fun extractPalette(bitmap: Bitmap): Pair<Int, Int>? {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
        val buckets = arrayOfNulls<IntArray>(12)
        val stepX = max(1, bitmap.width / 28)
        val stepY = max(1, bitmap.height / 28)
        val hsv = FloatArray(3)
        var y = 0
        while (y < bitmap.height) {
            var x = 0
            while (x < bitmap.width) {
                val color = bitmap.getPixel(x, y)
                Color.colorToHSV(color, hsv)
                val sat = hsv[1]
                val valLum = hsv[2]
                if (sat > 0.18f && valLum > 0.18f) {
                    val bucket = (hsv[0] / 30f).toInt().coerceIn(0, 11)
                    val slot = buckets[bucket] ?: IntArray(4)
                    slot[0] += 1
                    slot[1] += Color.red(color)
                    slot[2] += Color.green(color)
                    slot[3] += Color.blue(color)
                    buckets[bucket] = slot
                }
                x += stepX
            }
            y += stepY
        }
        val ranked = buckets.filterNotNull().sortedByDescending { it[0] }
        if (ranked.isEmpty()) return null
        fun colorOf(slot: IntArray): Int {
            val count = slot[0].coerceAtLeast(1)
            return Color.rgb(slot[1] / count, slot[2] / count, slot[3] / count)
        }
        val first = colorOf(ranked.first())
        val second = if (ranked.size > 1) colorOf(ranked[1]) else {
            val hsv = FloatArray(3)
            Color.colorToHSV(first, hsv)
            hsv[0] = (hsv[0] + 68f) % 360f
            hsv[1] = (hsv[1] * 0.9f).coerceIn(0.35f, 0.8f)
            hsv[2] = hsv[2].coerceIn(0.55f, 0.95f)
            Color.HSVToColor(hsv)
        }
        return first to second
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val payload = parseQueuePayload(intent) ?: return
        if (payload.queue.isEmpty()) {
            Toast.makeText(this, R.string.no_media_file, Toast.LENGTH_SHORT).show()
            return
        }
        val ctrl = controller
        if (ctrl != null) {
            pendingStartIndex = payload.startIndex
            applyQueue(ctrl, payload.queue, payload.startIndex)
            updatePlayControls(ctrl)
            updatePlaybackUi(ctrl)
        } else {
            pendingQueue = payload.queue
            pendingStartIndex = payload.startIndex
        }
    }

    override fun onResume() {
        super.onResume()
        if (pendingFloatingShow) {
            pendingFloatingShow = false
            if (Settings.canDrawOverlays(this)) {
                showFloatingLyrics()
            }
        }
        if (connected) {
            controller?.let {
                updatePlayControls(it)
                updatePlaybackUi(it)
                updateProgressAndLyrics(it)
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        root.post { updateResponsiveLayout() }
    }

    override fun onDestroy() {
        val finishing = isFinishing
        val ctrl = controller
        val media = currentMedia ?: ctrl?.currentMediaItem?.let { PlayerMedia.fromMediaItem(it) }
        if (finishing && media != null && !media.isAudio && !audioOnly) {
            // Leaving a video closes the video experience; audio (and audio-only video) keeps playing.
            runCatching {
                ctrl?.pause()
                ctrl?.stop()
                ctrl?.clearMediaItems()
            }
        }
        handler.removeCallbacksAndMessages(null)
        stopTicker()
        scope.cancel()
        lyricsJob = null
        playerListener?.let { runCatching { ctrl?.removeListener(it) } }
        playerListener = null
        runCatching { playerView.player = null }
        PlayerControllerUtil.release(controllerFuture)
        controllerFuture = null
        controller = null
        connected = false
        catalogDialog?.dismiss()
        optionsDialog?.dismiss()
        trackDialog?.dismiss()
        super.onDestroy()
    }
}
