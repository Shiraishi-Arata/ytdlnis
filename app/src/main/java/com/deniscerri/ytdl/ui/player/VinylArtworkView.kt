package com.deniscerri.ytdl.ui.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.min

/** Spinning vinyl disc with album artwork, grooves, highlight sweep and a crafted fallback record. */
class VinylArtworkView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var artwork: Bitmap? = null
    private var playing = false
    private var angle = -18f
    private var lastFrameMs = 0L

    private val density = resources.displayMetrics.density
    private val discPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val artPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * density
        color = Color.argb(46, 255, 255, 255)
    }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = Color.argb(80, 255, 255, 255)
    }
    private val holePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#05070F") }
    private val holeRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = Color.parseColor("#7CE7D0")
    }
    private val notePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.argb(230, 255, 255, 255)
    }
    private val noteHeadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(230, 255, 255, 255)
    }
    private val glossPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clipPath = Path()
    private val sourceRect = Rect()
    private val destRect = RectF()

    fun setArtwork(bitmap: Bitmap?) {
        artwork = bitmap
        if (bitmap == null) invalidate()
        else invalidate()
    }

    fun setPlaying(isPlaying: Boolean) {
        if (playing == isPlaying) return
        playing = isPlaying
        lastFrameMs = 0L
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cx = w / 2f
        val cy = h / 2f
        val radius = min(w, h) / 2f - 3f * density

        val now = SystemClock.uptimeMillis()
        if (lastFrameMs == 0L) lastFrameMs = now
        if (playing) {
            val dt = (now - lastFrameMs).coerceAtMost(60L) / 1000f
            angle = (angle + dt * 22f) % 360f
        }
        lastFrameMs = now

        // Outer soft rim
        discPaint.shader = null
        discPaint.color = Color.parseColor("#0B0E1A")
        canvas.drawCircle(cx, cy, radius, discPaint)

        canvas.save()
        canvas.rotate(angle, cx, cy)
        clipPath.reset()
        clipPath.addCircle(cx, cy, radius - 2f * density, Path.Direction.CW)
        canvas.clipPath(clipPath)

        val bitmap = artwork
        if (bitmap != null && !bitmap.isRecycled) {
            val size = min(bitmap.width, bitmap.height)
            val left = (bitmap.width - size) / 2
            val top = (bitmap.height - size) / 2
            sourceRect.set(left, top, left + size, top + size)
            destRect.set(cx - radius, cy - radius, cx + radius, cy + radius)
            canvas.drawBitmap(bitmap, sourceRect, destRect, artPaint)
            // darken edges a little, like a record label fading into the grooves
            val vignette = RadialGradient(
                cx, cy, radius,
                intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.argb(120, 4, 6, 14)),
                floatArrayOf(0f, 0.72f, 1f),
                Shader.TileMode.CLAMP
            )
            discPaint.shader = vignette
            canvas.drawCircle(cx, cy, radius, discPaint)
        } else {
            discPaint.shader = LinearGradient(
                cx - radius, cy - radius, cx + radius, cy + radius,
                intArrayOf(
                    Color.parseColor("#74F2CE"),
                    Color.parseColor("#7C9BFF"),
                    Color.parseColor("#B68CFF")
                ),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, radius, discPaint)
            // stylised double note on the fallback record
            val r = radius
            canvas.drawLine(cx - r * 0.14f, cy + r * 0.18f, cx - r * 0.14f, cy - r * 0.26f, notePaint)
            canvas.drawLine(cx - r * 0.14f, cy - r * 0.26f, cx + r * 0.22f, cy - r * 0.36f, notePaint)
            canvas.drawLine(cx + r * 0.22f, cy - r * 0.36f, cx + r * 0.22f, cy + r * 0.08f, notePaint)
            canvas.drawOval(
                cx - r * 0.30f, cy + r * 0.12f, cx - r * 0.08f, cy + r * 0.26f,
                noteHeadPaint
            )
            canvas.drawOval(
                cx + r * 0.06f, cy + r * 0.02f, cx + r * 0.28f, cy + r * 0.16f,
                noteHeadPaint
            )
        }

        // Grooves
        for (i in 0 until 6) {
            val grooveRadius = radius * (0.62f + i * 0.055f)
            if (grooveRadius < radius - 3f * density) {
                canvas.drawCircle(cx, cy, grooveRadius, ringPaint)
            }
        }
        canvas.restore()

        // Rotating light sweep
        glossPaint.shader = LinearGradient(
            cx - radius, cy - radius, cx + radius, cy + radius,
            intArrayOf(Color.argb(36, 255, 255, 255), Color.TRANSPARENT, Color.argb(20, 255, 255, 255)),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, radius, glossPaint)

        clamp()

        // Outer rim + center label/hole
        canvas.drawCircle(cx, cy, radius, rimPaint)
        val holeOuter = radius * 0.145f
        discPaint.shader = null
        discPaint.color = Color.parseColor("#080B15")
        canvas.drawCircle(cx, cy, holeOuter, discPaint)
        canvas.drawCircle(cx, cy, holeOuter * 0.82f, holeRingPaint)
        canvas.drawCircle(cx, cy, radius * 0.047f, holePaint)

        if (playing) postInvalidateOnAnimation()
    }

    private fun clamp() {
        if (angle >= 360f) angle %= 360f
        if (angle < 0f) angle = (angle % 360f + 360f) % 360f
    }
}
