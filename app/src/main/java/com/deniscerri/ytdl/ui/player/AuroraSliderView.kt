package com.deniscerri.ytdl.ui.player

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.roundToInt

/** Custom glassy gradient slider used for speed and volume instead of the stock widgets. */
class AuroraSliderView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var minValue: Float = 0f
    var maxValue: Float = 1f
    var step: Float = 0.01f
    var value: Float = 0f
        set(v) {
            val snapped = snap(v)
            if (field != snapped) {
                field = snapped
                invalidate()
            }
        }

    var onValueChanged: ((Float, Boolean) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(40, 255, 255, 255) }
    private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val knobPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = Color.parseColor("#7CE7D0")
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var activeShader: Shader? = null
    private var dragging = false
    private val touchPadding = 14f * density

    init {
        isClickable = true
        isFocusable = true
    }

    private fun snap(v: Float): Float {
        val clamped = v.coerceIn(minValue, maxValue)
        if (step <= 0f) return clamped
        return ((clamped - minValue) / step).roundToInt() * step + minValue
    }

    private fun fraction(): Float {
        val span = maxValue - minValue
        if (span <= 0f) return 0f
        return ((value - minValue) / span).coerceIn(0f, 1f)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        activeShader = LinearGradient(
            touchPadding, 0f, (w - touchPadding).coerceAtLeast(touchPadding + 1f), 0f,
            intArrayOf(Color.parseColor("#74F2CE"), Color.parseColor("#7C9BFF"), Color.parseColor("#B68CFF")),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cy = h / 2f
        val trackHeight = 5f * density
        val left = touchPadding
        val right = w - touchPadding
        val radius = trackHeight / 2f
        rect.set(left, cy - trackHeight / 2f, right, cy + trackHeight / 2f)
        canvas.drawRoundRect(rect, radius, radius, trackPaint)

        val x = left + (right - left) * fraction()
        if (x > left) {
            rect.set(left, cy - trackHeight / 2f, x, cy + trackHeight / 2f)
            activePaint.shader = activeShader
            canvas.drawRoundRect(rect, radius, radius, activePaint)
        }

        val knobRadius = (if (dragging) 10f else 8f) * density
        glowPaint.shader = RadialGradient(
            x, cy, 22f * density,
            intArrayOf(Color.argb(110, 124, 231, 208), Color.TRANSPARENT),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(x, cy, 22f * density, glowPaint)
        canvas.drawCircle(x, cy, knobRadius, knobPaint)
        canvas.drawCircle(x, cy, knobRadius + 2.5f * density, ringPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragging = true
                parent?.requestDisallowInterceptTouchEvent(true)
                updateFromTouch(event.x)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragging) updateFromTouch(event.x)
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (dragging) {
                    updateFromTouch(event.x)
                    dragging = false
                    onValueChanged?.invoke(value, true)
                    performClick()
                    invalidate()
                }
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                if (dragging) {
                    dragging = false
                    onValueChanged?.invoke(value, true)
                    invalidate()
                }
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateFromTouch(x: Float) {
        val left = touchPadding
        val right = width - touchPadding
        if (right <= left) return
        val fraction = ((x - left) / (right - left)).coerceIn(0f, 1f)
        val newValue = snap(minValue + (maxValue - minValue) * fraction)
        if (newValue != value) {
            value = newValue
            onValueChanged?.invoke(value, false)
        }
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
