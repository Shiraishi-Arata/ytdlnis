package com.deniscerri.ytdl.ui.player

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Full-screen video gestures: tap to toggle chrome, double-tap ±10s, swipe to seek/volume/brightness. */
class PlayerGestureView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    interface Callback {
        fun onSingleTap()
        fun onDoubleTapSeek(forward: Boolean, x: Float, y: Float)
        fun onSeekPreview(targetMs: Long, startMs: Long)
        fun onSeekCommit(targetMs: Long)
        fun onVolumePreview(volume: Float)
        fun onBrightnessPreview(brightness: Float)
        fun getDurationMs(): Long
        fun getPositionMs(): Long
        fun getVolume(): Float
        fun getBrightness(): Float
    }

    var callback: Callback? = null

    private enum class Mode { NONE, SEEK, VOLUME, BRIGHTNESS }

    private data class Pulse(
        val x: Float,
        val y: Float,
        val forward: Boolean,
        val startMs: Long
    )

    private var mode = Mode.NONE
    private var startX = 0f
    private var startY = 0f
    private var startPositionMs = 0L
    private var startVolume = 0f
    private var startBrightness = 0.5f
    private var targetMs = 0L
    private var suppressTapUntil = 0L

    private var hudText: String? = null
    private val pulses = mutableListOf<Pulse>()

    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val hudPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(220, 7, 10, 20)
    }
    private val hudStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = Color.argb(90, 124, 231, 208)
    }
    private val hudTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 15f * resources.displayMetrics.scaledDensity
        textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
    }
    private val pulseCirclePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pulseTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 13f * resources.displayMetrics.scaledDensity
        textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
    }
    private val hudRect = RectF()

    private val hideHudRunnable = Runnable {
        hudText = null
        invalidate()
    }

    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            if (SystemClock.uptimeMillis() < suppressTapUntil) return false
            callback?.onSingleTap()
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (SystemClock.uptimeMillis() < suppressTapUntil) return false
            val forward = e.x >= width / 2f
            suppressTapUntil = SystemClock.uptimeMillis() + 350L
            pulses.add(Pulse(e.x, e.y, forward, SystemClock.uptimeMillis()))
            callback?.onDoubleTapSeek(forward, e.x, e.y)
            invalidate()
            return true
        }
    })

    init {
        isClickable = true
        isFocusable = true
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(hideHudRunnable)
        super.onDetachedFromWindow()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        gestureDetector.onTouchEvent(event)
        val cb = callback
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                mode = Mode.NONE
                startX = event.x
                startY = event.y
                startPositionMs = cb?.getPositionMs() ?: 0L
                startVolume = cb?.getVolume() ?: 1f
                val brightness = cb?.getBrightness() ?: -1f
                startBrightness = if (brightness < 0f) 0.5f else brightness
                targetMs = startPositionMs
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - startX
                val dy = event.y - startY
                if (mode == Mode.NONE && hypot(dx.toDouble(), dy.toDouble()) > touchSlop * 1.4) {
                    suppressTapUntil = SystemClock.uptimeMillis() + 250L
                    mode = when {
                        abs(dx) > abs(dy) * 1.15f -> Mode.SEEK
                        startX > width / 2f -> Mode.VOLUME
                        else -> Mode.BRIGHTNESS
                    }
                }
                updateGesture(dx, dy, cb)
                if (mode != Mode.NONE) return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (mode == Mode.SEEK) {
                    cb?.onSeekCommit(targetMs)
                }
                if (mode != Mode.NONE) {
                    scheduleHudHide()
                    mode = Mode.NONE
                    return true
                }
                mode = Mode.NONE
            }
        }
        return true
    }

    private fun updateGesture(dx: Float, dy: Float, cb: Callback?) {
        if (cb == null) return
        when (mode) {
            Mode.SEEK -> {
                val duration = cb.getDurationMs()
                if (duration <= 0L) return
                val delta = (dx / width.coerceAtLeast(1) * 90_000f).toLong()
                targetMs = (startPositionMs + delta).coerceIn(0L, duration)
                val shownDelta = targetMs - startPositionMs
                val sign = if (shownDelta >= 0) "+" else "-"
                hudText = "${formatTime(targetMs)}  ($sign${abs(shownDelta) / 1000}s)"
                cb.onSeekPreview(targetMs, startPositionMs)
            }
            Mode.VOLUME -> {
                val value = (startVolume - dy / height.coerceAtLeast(1)).coerceIn(0f, 1f)
                hudText = "Volume  ${(value * 100).roundToInt()}%"
                cb.onVolumePreview(value)
            }
            Mode.BRIGHTNESS -> {
                val value = (startBrightness - dy / height.coerceAtLeast(1)).coerceIn(0.03f, 1f)
                hudText = "Brightness  ${(value * 100).roundToInt()}%"
                cb.onBrightnessPreview(value)
            }
            Mode.NONE -> Unit
        }
        invalidate()
    }

    private fun scheduleHudHide() {
        removeCallbacks(hideHudRunnable)
        postDelayed(hideHudRunnable, 900L)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        // Double-tap ripples
        val now = SystemClock.uptimeMillis()
        if (pulses.isNotEmpty()) {
            val iterator = pulses.iterator()
            while (iterator.hasNext()) {
                val pulse = iterator.next()
                val progress = (now - pulse.startMs) / 620f
                if (progress >= 1f) {
                    iterator.remove()
                    continue
                }
                val cx = pulse.x.coerceIn(60f * density, width - 60f * density)
                val cy = pulse.y.coerceIn(60f * density, height - 60f * density)
                val radius = (26f + 30f * progress) * density
                pulseCirclePaint.color = Color.argb((110 * (1f - progress)).toInt().coerceAtLeast(0), 255, 255, 255)
                canvas.drawCircle(cx, cy, radius, pulseCirclePaint)
                val label = if (pulse.forward) "+10s" else "-10s"
                val baseline = cy - (pulseTextPaint.ascent() + pulseTextPaint.descent()) / 2f
                canvas.drawText(label, cx, baseline, pulseTextPaint)
            }
            if (pulses.isNotEmpty()) postInvalidateOnAnimation()
        }

        val text = hudText ?: return
        val textWidth = hudTextPaint.measureText(text)
        val hudWidth = (textWidth + 44f * density).coerceAtMost(width - 32f * density)
        val hudHeight = 46f * density
        val cx = width / 2f
        val cy = height / 2f
        hudRect.set(cx - hudWidth / 2f, cy - hudHeight / 2f, cx + hudWidth / 2f, cy + hudHeight / 2f)
        canvas.drawRoundRect(hudRect, hudHeight / 2f, hudHeight / 2f, hudPaint)
        canvas.drawRoundRect(hudRect, hudHeight / 2f, hudHeight / 2f, hudStrokePaint)
        val baseline = cy - (hudTextPaint.ascent() + hudTextPaint.descent()) / 2f
        canvas.drawText(text, cx, baseline, hudTextPaint)
    }

    private fun formatTime(ms: Long): String {
        val totalSeconds = (ms.coerceAtLeast(0L) / 1000L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0) String.format("%d:%02d:%02d", hours, minutes, seconds)
        else String.format("%d:%02d", minutes, seconds)
    }
}
