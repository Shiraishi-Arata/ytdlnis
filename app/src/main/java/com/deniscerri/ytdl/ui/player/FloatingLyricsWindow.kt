package com.deniscerri.ytdl.ui.player

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.TextView
import com.deniscerri.ytdl.R
import com.deniscerri.ytdl.database.models.Lyrics
import kotlin.math.min

/**
 * Draggable system overlay showing the current lyric line with previous / next context while audio
 * plays, even when the user leaves the app.
 */
class FloatingLyricsWindow(context: Context) {
    private val appContext = context.applicationContext
    private val windowManager = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var root: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var titleView: TextView? = null
    private var prevView: TextView? = null
    private var currentView: TextView? = null
    private var nextView: TextView? = null
    private var progressView: MiniProgressBar? = null

    var onClosed: (() -> Unit)? = null
    val isShowing: Boolean get() = root != null

    fun show() {
        if (root != null) return
        val view = LayoutInflater.from(appContext).inflate(R.layout.view_lyrics_overlay, null)
        val metrics = appContext.resources.displayMetrics
        val width = min(metrics.widthPixels - playerDp(appContext, 24), playerDp(appContext, 320))
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val params = WindowManager.LayoutParams(
            width,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = ((metrics.widthPixels - width) / 2).coerceAtLeast(0)
            y = (metrics.heightPixels * 0.66f).toInt()
        }

        titleView = view.findViewById(R.id.overlay_title)
        prevView = view.findViewById(R.id.overlay_prev)
        currentView = view.findViewById(R.id.overlay_current)
        nextView = view.findViewById(R.id.overlay_next)
        progressView = view.findViewById(R.id.overlay_progress)

        view.findViewById<ImageButton>(R.id.overlay_close).setOnClickListener {
            hide()
            onClosed?.invoke()
        }

        view.setOnTouchListener(object : View.OnTouchListener {
            private var downRawX = 0f
            private var downRawY = 0f
            private var startX = 0
            private var startY = 0

            override fun onTouch(v: View, event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downRawX = event.rawX
                        downRawY = event.rawY
                        startX = params.x
                        startY = params.y
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val maxX = (metrics.widthPixels - width).coerceAtLeast(0)
                        val maxY = (metrics.heightPixels - v.height).coerceAtLeast(0)
                        params.x = (startX + (event.rawX - downRawX).toInt()).coerceIn(0, maxX)
                        params.y = (startY + (event.rawY - downRawY).toInt()).coerceIn(0, maxY)
                        runCatching { windowManager.updateViewLayout(v, params) }
                        return true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> return true
                }
                return false
            }
        })

        val added = runCatching { windowManager.addView(view, params) }.isSuccess
        if (added) {
            root = view
            layoutParams = params
        }
    }

    fun hide() {
        val view = root ?: return
        runCatching { windowManager.removeView(view) }
        root = null
        layoutParams = null
        titleView = null
        prevView = null
        currentView = null
        nextView = null
        progressView = null
    }

    fun update(
        title: String,
        author: String,
        lyrics: Lyrics?,
        activeIndex: Int,
        positionMs: Long,
        durationMs: Long,
        loading: Boolean = false
    ) {
        if (root == null) return
        titleView?.text = listOf(title, author).filter { it.isNotBlank() }.joinToString(" · ")
            .ifBlank { appContext.getString(R.string.player_now_playing) }

        val fraction = if (durationMs > 0L) {
            (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        } else 0f
        progressView?.progress = fraction

        if (lyrics == null) {
            prevView?.text = ""
            currentView?.text = appContext.getString(
                if (loading) R.string.player_lyrics_loading else R.string.player_no_lyrics_short
            )
            nextView?.text = ""
            return
        }

        if (lyrics.isSynced && lyrics.synced.isNotEmpty()) {
            val lines = lyrics.synced
            val index = activeIndex
            prevView?.text = if (index > 0) lines.getOrNull(index - 1)?.text.orEmpty() else ""
            currentView?.text = if (index >= 0) lines.getOrNull(index)?.text?.ifBlank { "♪" } ?: "♪" else "♪"
            nextView?.text = if (index >= 0) lines.getOrNull(index + 1)?.text.orEmpty()
            else lines.firstOrNull()?.text.orEmpty()
            return
        }

        val plainLines = PlayerLyricsStore.plainLines(lyrics)
        if (plainLines.isEmpty()) {
            prevView?.text = ""
            currentView?.text = appContext.getString(R.string.player_no_lyrics_short)
            nextView?.text = ""
            return
        }
        val index = (fraction * plainLines.size).toInt().coerceIn(0, plainLines.size - 1)
        prevView?.text = plainLines.getOrNull(index - 1).orEmpty()
        currentView?.text = plainLines.getOrNull(index).orEmpty()
        nextView?.text = plainLines.getOrNull(index + 1).orEmpty()
    }
}
