package com.deniscerri.ytdl.ui.player

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.ColorUtils
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Animated midnight-aurora backdrop. The palette follows the current album artwork so every track
 * feels like it has its own lighting, while a dark vignette keeps the controls readable.
 */
class AuroraBackgroundView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val blobPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val vignettePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val matrix = Matrix()
    private val timeMatrix = Matrix()

    private var colorOne = Color.parseColor("#7CE7D0")
    private var colorTwo = Color.parseColor("#8B8CFF")
    private var colorThree = Color.parseColor("#FF7AA8")

    private var baseShader: LinearGradient? = null
    private var blobOne: RadialGradient? = null
    private var blobTwo: RadialGradient? = null
    private var blobThree: RadialGradient? = null
    private var vignetteShader: RadialGradient? = null
    private var lastWidth = 0
    private var lastHeight = 0

    private var playing = false
    private var phase = 0f
    private var lastFrameMs = 0L

    var paletteA: Int = colorOne
        private set
    var paletteB: Int = colorTwo
        private set

    fun setPalette(primary: Int, secondary: Int) {
        paletteA = normalize(primary, 0.58f)
        paletteB = normalize(secondary, 0.56f)
        colorOne = paletteA
        colorTwo = paletteB
        colorThree = blend(paletteA, paletteB, 0.5f)
        rebuildShaders()
        invalidate()
    }

    fun setDefaultPalette() {
        paletteA = Color.parseColor("#7CE7D0")
        paletteB = Color.parseColor("#8B8CFF")
        colorOne = paletteA
        colorTwo = paletteB
        colorThree = Color.parseColor("#FF7AA8")
        rebuildShaders()
        invalidate()
    }

    fun setPlaying(isPlaying: Boolean) {
        if (playing == isPlaying) return
        playing = isPlaying
        lastFrameMs = SystemClock.uptimeMillis()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        lastWidth = w
        lastHeight = h
        rebuildShaders()
    }

    private fun rebuildShaders() {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return
        val radius = max(w, h) * 0.72f
        baseShader = LinearGradient(
            0f, 0f, w.toFloat(), h.toFloat(),
            intArrayOf(
                Color.parseColor("#05070F"),
                darken(colorOne, 0.68f),
                darken(colorTwo, 0.72f),
                Color.parseColor("#05070F")
            ),
            floatArrayOf(0f, 0.35f, 0.68f, 1f),
            Shader.TileMode.CLAMP
        )
        blobOne = RadialGradient(
            0f, 0f, radius,
            intArrayOf(withAlpha(colorOne, 150), withAlpha(colorOne, 45), Color.TRANSPARENT),
            floatArrayOf(0f, 0.48f, 1f),
            Shader.TileMode.CLAMP
        )
        blobTwo = RadialGradient(
            0f, 0f, radius * 0.9f,
            intArrayOf(withAlpha(colorTwo, 145), withAlpha(colorTwo, 40), Color.TRANSPARENT),
            floatArrayOf(0f, 0.46f, 1f),
            Shader.TileMode.CLAMP
        )
        blobThree = RadialGradient(
            0f, 0f, radius * 0.8f,
            intArrayOf(withAlpha(colorThree, 110), withAlpha(colorThree, 28), Color.TRANSPARENT),
            floatArrayOf(0f, 0.44f, 1f),
            Shader.TileMode.CLAMP
        )
        vignetteShader = RadialGradient(
            w / 2f, h * 0.46f, max(w, h) * 0.78f,
            intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.parseColor("#B005070F")),
            floatArrayOf(0f, 0.58f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val now = SystemClock.uptimeMillis()
        if (lastFrameMs == 0L) lastFrameMs = now
        if (playing) {
            val delta = (now - lastFrameMs).coerceAtMost(80L) / 1000f
            phase += delta * 0.36f
        }
        lastFrameMs = now

        canvas.drawColor(Color.parseColor("#05070F"))
        basePaint.shader = baseShader
        canvas.drawRect(0f, 0f, w, h, basePaint)

        drawBlob(canvas, blobOne, w * (0.20f + 0.10f * sin(phase * 0.81f)), h * (0.24f + 0.08f * cos(phase * 0.67f)))
        drawBlob(canvas, blobTwo, w * (0.82f + 0.08f * cos(phase * 0.59f)), h * (0.30f + 0.10f * sin(phase * 0.73f)))
        drawBlob(canvas, blobThree, w * (0.55f + 0.12f * sin(phase * 0.49f + 1f)), h * (0.82f + 0.07f * cos(phase * 0.55f)))

        vignettePaint.shader = vignetteShader
        canvas.drawRect(0f, 0f, w, h, vignettePaint)

        if (playing) postInvalidateDelayed(33)
    }

    private fun drawBlob(canvas: Canvas, shader: RadialGradient?, x: Float, y: Float) {
        if (shader == null) return
        matrix.setTranslate(x, y)
        timeMatrix.setScale(0.85f + 0.18f * sin(phase * 0.4f), 0.85f + 0.18f * cos(phase * 0.37f))
        matrix.postConcat(timeMatrix)
        shader.setLocalMatrix(matrix)
        blobPaint.shader = shader
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), blobPaint)
    }

    private fun normalize(color: Int, lightness: Float): Int {
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(color, hsl)
        hsl[1] = hsl[1].coerceAtLeast(0.52f)
        hsl[2] = lightness
        return ColorUtils.HSLToColor(hsl)
    }

    private fun darken(color: Int, factor: Float): Int {
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(color, hsl)
        hsl[1] = (hsl[1] * 0.72f).coerceAtLeast(0.2f)
        hsl[2] = (hsl[2] * factor).coerceIn(0.1f, 0.42f)
        return ColorUtils.HSLToColor(hsl)
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))

    private fun blend(a: Int, b: Int, ratio: Float): Int {
        val r = (Color.red(a) * (1 - ratio) + Color.red(b) * ratio).toInt()
        val g = (Color.green(a) * (1 - ratio) + Color.green(b) * ratio).toInt()
        val bl = (Color.blue(a) * (1 - ratio) + Color.blue(b) * ratio).toInt()
        return Color.rgb(r, g, bl)
    }
}
