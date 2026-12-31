package com.deniscerri.ytdl.ui.player

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View

/** Slim gradient progress line for the docked mini player. */
class MiniProgressBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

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

    private val density = resources.displayMetrics.density
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(46, 255, 255, 255) }
    private val bufferPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(72, 255, 255, 255) }
    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val rect = RectF()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        progressPaint.shader = LinearGradient(
            0f, 0f, w.toFloat(), 0f,
            intArrayOf(Color.parseColor("#74F2CE"), Color.parseColor("#7C9BFF"), Color.parseColor("#B68CFF")),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val trackHeight = 3f * density
        val top = (h - trackHeight) / 2f
        val radius = trackHeight / 2f
        rect.set(0f, top, w, top + trackHeight)
        canvas.drawRoundRect(rect, radius, radius, trackPaint)
        if (buffered > 0f) {
            canvas.drawRoundRect(0f, top, w * buffered, top + trackHeight, radius, radius, bufferPaint)
        }
        if (progress > 0f) {
            canvas.drawRoundRect(0f, top, w * progress, top + trackHeight, radius, radius, progressPaint)
        }
        val dotX = (w * progress).coerceIn(4f * density, w - 4f * density)
        canvas.drawCircle(dotX, h / 2f, 4f * density, dotPaint)
    }
}
