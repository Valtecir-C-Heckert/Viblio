package br.com.viblio.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.RectF
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

internal fun animatorsEnabled(): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.O || ValueAnimator.areAnimatorsEnabled()

/** Pure-Kotlin geometry for the flowing curved liquid wave (JVM unit-testable). */
object OrganicWaveGeometry {
    fun origin(w: Float, h: Float): Pair<Float, Float> = (-0.08f * w) to (-0.08f * h)

    fun maxRadius(w: Float, h: Float): Float = hypot(w.toDouble(), h.toDouble()).toFloat() * 1.18f

    fun bandThickness(w: Float, h: Float): Float = minOf(w, h) * 0.44f

    /**
     * Curved, undulating outer wave radius at angle [theta] (radians, spanning top-right to bottom-left)
     * and normalized [progress] in [0, 1]. Uses two traveling harmonics so the crest visibly ripples
     * as it glides from top-left toward bottom-right instead of moving as a straight line.
     */
    fun outerRadius(w: Float, h: Float, theta: Float, progress: Float): Float {
        val t = progress.coerceIn(0f, 1f)
        val band = bandThickness(w, h)
        val maxR = maxRadius(w, h)
        val base = -band * 0.15f + t * (maxR + band * 1.15f)
        val envelope = sin(Math.PI * t).toFloat()
        val amp = minOf(w, h) * 0.085f * envelope
        val phase = t * 4.2f
        val ripple = 0.62f * sin(3.0 * theta + phase).toFloat() + 0.38f * sin(5.0 * theta - 1.35 * phase).toFloat()
        return base + amp * ripple
    }

    /** Trailing inner edge of the translucent liquid ribbon with a subtle phase lag so the ribbon breathes. */
    fun innerRadius(w: Float, h: Float, theta: Float, progress: Float): Float {
        val t = progress.coerceIn(0f, 1f)
        val band = bandThickness(w, h)
        val maxR = maxRadius(w, h)
        val base = -band * 1.15f + t * (maxR + band * 1.15f)
        val envelope = sin(Math.PI * t).toFloat()
        val amp = minOf(w, h) * 0.065f * envelope
        val phase = t * 4.2f - 0.85f
        val ripple = 0.60f * sin(3.0 * theta + phase).toFloat() + 0.40f * sin(5.0 * theta - 1.25 * phase).toFloat()
        return (base + amp * ripple).coerceAtLeast(0f)
    }

    /** Smooth overall opacity envelope so the wave blooms out of top-left and dissolves cleanly at bottom-right. */
    fun alphaEnvelope(progress: Float): Float {
        val t = progress.coerceIn(0f, 1f)
        val fadeIn = (t / 0.14f).coerceIn(0f, 1f)
        val fadeOut = ((1f - t) / 0.26f).coerceIn(0f, 1f)
        val smoothIn = fadeIn * fadeIn * (3f - 2f * fadeIn)
        val smoothOut = fadeOut * fadeOut * (3f - 2f * fadeOut)
        return smoothIn * smoothOut
    }
}

/**
 * Transient overlay triggered exclusively on "Tornar livro atual":
 * paints a silky, curved, undulating liquid wave of the book's accent color flowing from
 * top-left (0, 0) to bottom-right (W, H) via a lightweight GPU-upscaled soft mask (~200 KB),
 * with zero straight-line cut and zero flicker to the previous book's palette.
 */
class DiagonalThemeRevealView private constructor(
    context: Context,
    private val accentColor: Int,
) : View(context) {
    private var progress = 0f
    private var animator: ValueAnimator? = null
    private var startRunnable: Runnable? = null

    private var waveBitmap: Bitmap? = null
    private var waveCanvas: Canvas? = null
    private val dstRect = RectF()
    private val drawPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val ribbonPath = Path()
    private val corePath = Path()

    private val outerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        maskFilter = BlurMaskFilter(15f, BlurMaskFilter.Blur.NORMAL)
    }
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        maskFilter = BlurMaskFilter(9f, BlurMaskFilter.Blur.NORMAL)
    }

    private val accentR = Color.red(accentColor)
    private val accentG = Color.green(accentColor)
    private val accentB = Color.blue(accentColor)
    private val highlightR = ((accentR * 0.72f) + 255f * 0.28f).toInt().coerceIn(0, 255)
    private val highlightG = ((accentG * 0.72f) + 255f * 0.28f).toInt().coerceIn(0, 255)
    private val highlightB = ((accentB * 0.72f) + 255f * 0.28f).toInt().coerceIn(0, 255)

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        dstRect.set(0f, 0f, w.toFloat(), h.toFloat())
        if (w <= 0 || h <= 0) return
        val mw = MASK_LONG_SIDE.coerceAtMost(w).let { target ->
            if (w >= h) target else (target.toFloat() * w / h).toInt().coerceIn(96, MASK_LONG_SIDE)
        }
        val mh = MASK_LONG_SIDE.coerceAtMost(h).let { target ->
            if (h >= w) target else (target.toFloat() * h / w).toInt().coerceIn(96, MASK_LONG_SIDE)
        }
        val prev = waveBitmap
        if (prev != null && !prev.isRecycled && prev.width == mw && prev.height == mh) return
        if (prev != null && !prev.isRecycled) prev.recycle()
        waveBitmap = Bitmap.createBitmap(mw, mh, Bitmap.Config.ARGB_8888)
        waveCanvas = Canvas(waveBitmap!!)
    }

    private fun scheduleStart(parent: ViewGroup) {
        val launch = Runnable {
            startRunnable = null
            if (!isAttachedToWindow) {
                cleanup(parent)
                return@Runnable
            }
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = WAVE_DURATION_MS
                interpolator = PathInterpolator(0.28f, 0.05f, 0.18f, 1f)
                addUpdateListener {
                    progress = it.animatedValue as Float
                    invalidate()
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) = cleanup(parent)
                    override fun onAnimationCancel(animation: Animator) = cleanup(parent)
                })
                start()
            }
        }
        startRunnable = launch
        postOnAnimation(launch)
    }

    private fun cleanup(parent: ViewGroup?) {
        startRunnable?.let { removeCallbacks(it) }
        startRunnable = null
        animator = null
        val bmp = waveBitmap
        waveBitmap = null
        waveCanvas = null
        if (bmp != null && !bmp.isRecycled) bmp.recycle()
        parent?.removeView(this)
    }

    override fun onDetachedFromWindow() {
        startRunnable?.let { removeCallbacks(it) }
        startRunnable = null
        animator?.cancel()
        animator = null
        val bmp = waveBitmap
        waveBitmap = null
        waveCanvas = null
        if (bmp != null && !bmp.isRecycled) bmp.recycle()
        super.onDetachedFromWindow()
    }

    private fun buildCrescentPath(
        path: Path,
        mw: Float,
        mh: Float,
        t: Float,
        innerShrinkFraction: Float,
    ) {
        path.reset()
        val (ox, oy) = OrganicWaveGeometry.origin(mw, mh)
        val steps = ANGLE_STEPS
        val thetaStart = -0.18f
        val thetaEnd = (Math.PI * 0.5).toFloat() + 0.18f
        val dTheta = (thetaEnd - thetaStart) / steps

        for (i in 0..steps) {
            val theta = thetaStart + i * dTheta
            val r = OrganicWaveGeometry.outerRadius(mw, mh, theta, t).coerceAtLeast(0f)
            val x = ox + r * cos(theta.toDouble()).toFloat()
            val y = oy + r * sin(theta.toDouble()).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        for (i in steps downTo 0) {
            val theta = thetaStart + i * dTheta
            val rOut = OrganicWaveGeometry.outerRadius(mw, mh, theta, t).coerceAtLeast(0f)
            val rInBase = OrganicWaveGeometry.innerRadius(mw, mh, theta, t)
            val rIn = (rOut - (rOut - rInBase) * innerShrinkFraction).coerceAtLeast(0f)
            val x = ox + rIn * cos(theta.toDouble()).toFloat()
            val y = oy + rIn * sin(theta.toDouble()).toFloat()
            path.lineTo(x, y)
        }
        path.close()
    }

    override fun onDraw(canvas: Canvas) {
        val bmp = waveBitmap ?: return
        val wc = waveCanvas ?: return
        if (bmp.isRecycled || width <= 0 || height <= 0) return

        val env = OrganicWaveGeometry.alphaEnvelope(progress)
        if (env <= 0.004f) return

        val mw = bmp.width.toFloat()
        val mh = bmp.height.toFloat()
        wc.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)

        // Wide velvety outer liquid wash
        buildCrescentPath(ribbonPath, mw, mh, progress, innerShrinkFraction = 1.0f)
        outerPaint.color = Color.argb((84f * env).toInt().coerceIn(0, 255), accentR, accentG, accentB)
        wc.drawPath(ribbonPath, outerPaint)

        // Brighter leading liquid crest near the outer edge
        buildCrescentPath(corePath, mw, mh, progress, innerShrinkFraction = 0.34f)
        corePaint.color = Color.argb((62f * env).toInt().coerceIn(0, 255), highlightR, highlightG, highlightB)
        wc.drawPath(corePath, corePaint)

        canvas.drawBitmap(bmp, null, dstRect, drawPaint)
    }

    companion object {
        private const val WAVE_DURATION_MS = 950L
        private const val MASK_LONG_SIDE = 280
        private const val ANGLE_STEPS = 28

        fun play(parent: ViewGroup, accentColor: Int) {
            if (!animatorsEnabled() || !parent.isAttachedToWindow) return
            for (i in parent.childCount - 1 downTo 0) {
                val child = parent.getChildAt(i)
                if (child is DiagonalThemeRevealView) {
                    child.startRunnable?.let { child.removeCallbacks(it) }
                    child.startRunnable = null
                    child.animator?.cancel()
                    child.cleanup(parent)
                }
            }
            val view = DiagonalThemeRevealView(parent.context, accentColor)
            parent.addView(view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            view.scheduleStart(parent)
        }
    }
}
