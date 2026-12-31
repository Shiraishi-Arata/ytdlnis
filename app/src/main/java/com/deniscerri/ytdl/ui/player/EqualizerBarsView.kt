package com.deniscerri.ytdl.ui.player

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.abs
import kotlin.math.sin

/** Tiny animated equalizer used as the "now playing" marker. */
class EqualizerBarsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var playing = true
    private var phase = 0f
    private var lastMs = 0L
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#7CE7D0") }
    private val rect = RectF()

    fun setPlaying(value: Boolean) {
        if (playing == value) return
        playing = value
        lastMs = 0L
        invalidate()
    }

    fun setColor(color: Int) {
        if (paint.color != color) {
            paint.color = color
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val now = SystemClock.uptimeMillis()
        if (lastMs == 0L) lastMs = now
        if (playing) {
            phase += ((now - lastMs).coerceAtMost(60L)) / 1000f * 6.4f
        }
        lastMs = now

        val gap = w * 0.13f
        val barWidth = (w - gap * 2f) / 3f
        val minHeight = h * 0.24f
        for (i in 0 until 3) {
            val wave = if (playing) {
                0.5f + 0.5f * sin(phase + i * 1.9f)
            } else {
                when (i) {
                    0 -> 0.35f
                    1 -> 0.75f
                    else -> 0.5f
                }
            }
            val barHeight = (minHeight + (h - minHeight) * (0.25f + 0.75f * abs(wave))).coerceIn(minHeight, h)
            val left = i * (barWidth + gap)
            rect.set(left, h - barHeight, left + barWidth, h)
            canvas.drawRoundRect(rect, barWidth / 2f, barWidth / 2f, paint)
        }
        if (playing) postInvalidateOnAnimation()
    }
}
