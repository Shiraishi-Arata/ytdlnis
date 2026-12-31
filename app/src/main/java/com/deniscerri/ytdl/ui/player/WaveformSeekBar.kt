package com.deniscerri.ytdl.ui.player

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/** Draggable symmetric waveform scrubber with a living pulse around the playhead. */
class WaveformSeekBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    interface Listener {
        fun onScrubStart()
        fun onScrub(progress: Float)
        fun onScrubEnd(progress: Float)
    }

    var listener: Listener? = null

    var progress: Float = 0f
        set(value) {
            val clamped = value.coerceIn(0f, 1f)
            if (field != clamped) {
                field = clamped
                invalidate()
            }
        }

    var buffered: Float = 0f
        set(value) {
            val clamped = value.coerceIn(0f, 1f)
            if (field != clamped) {
                field = clamped
                invalidate()
            }
        }

    private var durationMs: Long = 0L
    private var playing = false
    private var scrubbing = false
    private var seed = 1f
    private var phase = 0f
    private var lastFrameMs = 0L

    private val bars = FloatArray(64) { index ->
        val x = index * 0.73f
        (0.28f + 0.44f * abs(sin(x * 1.37f + 0.4f)) + 0.28f * abs(cos(x * 2.71f))).coerceIn(0.22f, 1f)
    }

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val playedPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bufferedPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val knobPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val knobRingPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    private val density = resources.displayMetrics.density
    private val sidePadding = 8f * density
    private val barGap = 4f * density

    init {
        isClickable = true
        isFocusable = true
        contentDescription = "Playback position"
        barPaint.color = Color.argb(52, 255, 255, 255)
        bufferedPaint.color = Color.argb(92, 255, 255, 255)
        knobPaint.color = Color.WHITE
        knobRingPaint.style = Paint.Style.STROKE
        knobRingPaint.strokeWidth = 2f * density
        knobRingPaint.color = Color.argb(210, 124, 231, 208)
    }

    fun setDurationMs(duration: Long) {
        if (durationMs != duration) {
            durationMs = duration
            invalidate()
        }
    }

    fun setPlaying(isPlaying: Boolean) {
        if (playing == isPlaying) return
        playing = isPlaying
        lastFrameMs = 0L
        invalidate()
    }

    fun setWaveSeed(value: Float) {
        seed = value
        for (i in bars.indices) {
            val x = i * 0.71f + seed
            bars[i] = (0.24f + 0.42f * abs(sin(x * 1.29f + 0.3f)) + 0.30f * abs(cos(x * 2.37f + seed)))
                .coerceIn(0.2f, 1f)
        }
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val shader = LinearGradient(
            sidePadding, 0f, w - sidePadding, 0f,
            intArrayOf(Color.parseColor("#74F2CE"), Color.parseColor("#7C9BFF"), Color.parseColor("#B68CFF")),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        playedPaint.shader = shader
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val usable = (w - sidePadding * 2f).coerceAtLeast(1f)
        val centerY = h / 2f
        val barCount = bars.size
        val step = usable / barCount
        val barWidth = (step - barGap).coerceAtLeast(2f * density)
        val maxHalfHeight = (h / 2f - 12f * density).coerceAtLeast(8f * density)

        val now = SystemClock.uptimeMillis()
        if (lastFrameMs == 0L) lastFrameMs = now
        if (playing) {
            phase += ((now - lastFrameMs).coerceAtMost(60L)) / 1000f
        }
        lastFrameMs = now

        val progressIndex = progress * (barCount - 1)
        val radius = (barWidth / 2f).coerceAtLeast(1.5f * density)

        for (i in 0 until barCount) {
            val fraction = (i + 0.5f) / barCount
            var amplitude = bars[i]
            if (playing) {
                val proximity = exp(-abs(i - progressIndex) / 4.5f)
                amplitude *= 1f + 0.16f * proximity * sin(phase * 5.2f + i * 0.7f)
            }
            val halfHeight = (maxHalfHeight * amplitude.coerceIn(0.12f, 1.12f)).coerceAtLeast(2f * density)
            val left = sidePadding + i * step + (step - barWidth) / 2f
            rect.set(left, centerY - halfHeight, left + barWidth, centerY + halfHeight)
            val paint = when {
                fraction <= progress -> playedPaint
                fraction <= buffered -> bufferedPaint
                else -> barPaint
            }
            canvas.drawRoundRect(rect, radius, radius, paint)
        }

        val knobX = sidePadding + usable * progress
        val pulse = if (playing) 1f + 0.1f * sin(phase * 4.5f) else 1f
        val glowRadius = 16f * density * pulse
        glowPaint.shader = RadialGradient(
            knobX, centerY, glowRadius,
            intArrayOf(Color.argb(120, 124, 231, 208), Color.TRANSPARENT),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(knobX, centerY, glowRadius, glowPaint)
        canvas.drawCircle(knobX, centerY, 7f * density * pulse, knobPaint)
        canvas.drawCircle(knobX, centerY, 9.5f * density * pulse, knobRingPaint)

        if (playing) postInvalidateOnAnimation()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        val usable = (width - sidePadding * 2f).coerceAtLeast(1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                scrubbing = true
                parent?.requestDisallowInterceptTouchEvent(true)
                listener?.onScrubStart()
                updateFromTouch(event.x, usable)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (scrubbing) updateFromTouch(event.x, usable)
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (scrubbing) {
                    updateFromTouch(event.x, usable)
                    scrubbing = false
                    listener?.onScrubEnd(progress)
                    performClick()
                }
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                if (scrubbing) {
                    scrubbing = false
                    listener?.onScrubEnd(progress)
                }
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateFromTouch(x: Float, usable: Float) {
        val value = ((x - sidePadding) / usable).coerceIn(0f, 1f)
        progress = value
        listener?.onScrub(value)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
