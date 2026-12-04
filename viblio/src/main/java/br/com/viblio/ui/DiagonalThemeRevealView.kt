package br.com.viblio.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator

internal fun animatorsEnabled(): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.O || ValueAnimator.areAnimatorsEnabled()

/**
 * Transient full-screen overlay that smoothly dissolves the previous global palette into
 * the newly selected current-book palette diagonally from top-left (0, 0) to bottom-right (W, H)
 * using a wide GPU-feathered alpha mask (zero hard diagonal edge, zero per-frame allocations).
 */
class DiagonalThemeRevealView private constructor(
    context: Context,
    private var snapshot: Bitmap?,
    private val accentColor: Int,
) : View(context) {
    private var progress = 0f
    private var animator: ValueAnimator? = null
    private var startRunnable: Runnable? = null
    private val density = context.resources.displayMetrics.density
    private val featherBand = 260f * density // ~184dp perpendicular soft feather width

    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dstRect = RectF()
    private val shaderMatrix = Matrix()
    private var maskShader: LinearGradient? = null
    private var sheenShader: LinearGradient? = null

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        // Dedicated hardware FBO isolates PorterDuff.Mode.DST_IN to this view's snapshot only.
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        dstRect.set(0f, 0f, w.toFloat(), h.toFloat())
        val g = featherBand * 0.5f
        maskShader = LinearGradient(
            0f,
            0f,
            g,
            g,
            intArrayOf(
                Color.TRANSPARENT,
                Color.argb(38, 0, 0, 0),
                Color.argb(128, 0, 0, 0),
                Color.argb(217, 0, 0, 0),
                Color.BLACK,
            ),
            floatArrayOf(0f, 0.25f, 0.50f, 0.75f, 1f),
            Shader.TileMode.CLAMP,
        )
        maskPaint.shader = maskShader

        val r = Color.red(accentColor)
        val gr = Color.green(accentColor)
        val b = Color.blue(accentColor)
        sheenShader = LinearGradient(
            0f,
            0f,
            g,
            g,
            intArrayOf(
                Color.TRANSPARENT,
                Color.argb(14, r, gr, b),
                Color.argb(28, r, gr, b),
                Color.argb(14, r, gr, b),
                Color.TRANSPARENT,
            ),
            floatArrayOf(0f, 0.30f, 0.50f, 0.70f, 1f),
            Shader.TileMode.CLAMP,
        )
        sheenPaint.shader = sheenShader
    }

    private fun scheduleStart(parent: ViewGroup) {
        // Wait 2 vsync frames so the new-palette layout & GPU texture upload settle completely
        // before frame 1 of the wave begins (zero initial stutter/frame drops).
        val launch = Runnable {
            startRunnable = null
            if (!isAttachedToWindow || snapshot == null || snapshot?.isRecycled == true) {
                cleanup(parent)
                return@Runnable
            }
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = WAVE_DURATION_MS
                interpolator = PathInterpolator(0.35f, 0f, 0.15f, 1f)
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
        val waitOneFrame = Runnable {
            startRunnable = launch
            postOnAnimation(launch)
        }
        startRunnable = waitOneFrame
        postOnAnimation(waitOneFrame)
    }

    private fun cleanup(parent: ViewGroup?) {
        startRunnable?.let { removeCallbacks(it) }
        startRunnable = null
        animator = null
        val bmp = snapshot
        snapshot = null
        if (bmp != null && !bmp.isRecycled) bmp.recycle()
        parent?.removeView(this)
    }

    override fun onDetachedFromWindow() {
        startRunnable?.let { removeCallbacks(it) }
        startRunnable = null
        animator?.cancel()
        animator = null
        val bmp = snapshot
        snapshot = null
        if (bmp != null && !bmp.isRecycled) bmp.recycle()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val bmp = snapshot ?: return
        if (bmp.isRecycled || width <= 0 || height <= 0) return

        val w = width.toFloat()
        val h = height.toFloat()
        val maxD = w + h
        val d = progress * (maxD + featherBand) - featherBand * 0.5f
        val shift = (d - featherBand * 0.5f) * 0.5f

        shaderMatrix.setTranslate(shift, shift)
        maskShader?.setLocalMatrix(shaderMatrix)
        sheenShader?.setLocalMatrix(shaderMatrix)

        canvas.drawBitmap(bmp, null, dstRect, bmpPaint)
        canvas.drawRect(0f, 0f, w, h, maskPaint)
        if (progress > 0.005f && progress < 0.995f) {
            canvas.drawRect(0f, 0f, w, h, sheenPaint)
        }
    }

    companion object {
        private const val WAVE_DURATION_MS = 950L
        private const val MAX_SNAPSHOT_DIM = 1440f

        fun captureSnapshot(host: View): Bitmap? {
            if (host.width <= 0 || host.height <= 0 || !animatorsEnabled()) return null
            val maxDim = maxOf(host.width, host.height).toFloat()
            val scale = if (maxDim > MAX_SNAPSHOT_DIM) MAX_SNAPSHOT_DIM / maxDim else 1f
            val bw = (host.width * scale).toInt().coerceAtLeast(1)
            val bh = (host.height * scale).toInt().coerceAtLeast(1)
            return runCatching {
                val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
                val c = Canvas(bmp)
                if (scale != 1f) c.scale(scale, scale)
                host.draw(c)
                bmp
            }.getOrNull()
        }

        fun play(parent: ViewGroup, snapshot: Bitmap?, accentColor: Int) {
            if (snapshot == null || snapshot.isRecycled) return
            if (!animatorsEnabled() || !parent.isAttachedToWindow) {
                snapshot.recycle()
                return
            }
            for (i in parent.childCount - 1 downTo 0) {
                val child = parent.getChildAt(i)
                if (child is DiagonalThemeRevealView) {
                    child.startRunnable?.let { child.removeCallbacks(it) }
                    child.startRunnable = null
                    child.animator?.cancel()
                    child.cleanup(parent)
                }
            }
            val view = DiagonalThemeRevealView(parent.context, snapshot, accentColor)
            parent.addView(view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            view.scheduleStart(parent)
        }
    }
}
