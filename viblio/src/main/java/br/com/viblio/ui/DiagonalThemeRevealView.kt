package br.com.viblio.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator

internal fun animatorsEnabled(): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.O || ValueAnimator.areAnimatorsEnabled()

/**
 * Transient full-screen overlay that sweeps the newly selected current-book palette
 * diagonally from top-left (0, 0) to bottom-right (W, H) over a single-frame snapshot
 * of the previous palette, with a soft luminous frontier band.
 */
class DiagonalThemeRevealView private constructor(
    context: Context,
    private var snapshot: Bitmap?,
    private val accentColor: Int,
) : View(context) {
    private var progress = 0f
    private var animator: ValueAnimator? = null
    private val clipPath = Path()
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val frontierPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val density = context.resources.displayMetrics.density

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun start(parent: ViewGroup) {
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 580L
            interpolator = AccelerateDecelerateInterpolator()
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

    private fun cleanup(parent: ViewGroup?) {
        animator = null
        val bmp = snapshot
        snapshot = null
        if (bmp != null && !bmp.isRecycled) bmp.recycle()
        parent?.removeView(this)
    }

    override fun onDetachedFromWindow() {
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
        val band = 42f * density
        // Sweeps x + y = d from -band (nothing revealed) to maxD + band (100% revealed)
        val d = progress * (maxD + band * 2f) - band

        // 1) Draw old-palette snapshot clipped strictly to the unrevealed bottom-right region (x + y >= d)
        if (d < maxD) {
            clipPath.reset()
            if (d <= 0f) {
                clipPath.addRect(0f, 0f, w, h, Path.Direction.CW)
            } else {
                if (d < w) {
                    clipPath.moveTo(d, 0f)
                    clipPath.lineTo(w, 0f)
                } else {
                    clipPath.moveTo(w, d - w)
                }
                clipPath.lineTo(w, h)
                if (d > h) {
                    clipPath.lineTo(d - h, h)
                } else {
                    clipPath.lineTo(0f, h)
                    clipPath.lineTo(0f, d)
                }
                clipPath.close()
            }
            val save = canvas.save()
            canvas.clipPath(clipPath)
            canvas.drawBitmap(bmp, null, android.graphics.RectF(0f, 0f, w, h), bmpPaint)
            canvas.restoreToCount(save)
        }

        // 2) Soft luminous diagonal frontier band in the new book's accent color
        if (d > -band && d < maxD + band) {
            val half = band * 0.5f
            val x0 = (d - half) * 0.5f
            val y0 = x0
            val x1 = (d + half) * 0.5f
            val y1 = x1
            val glowMid = Color.argb(88, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
            val glowSoft = Color.argb(38, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
            frontierPaint.shader = LinearGradient(
                x0,
                y0,
                x1,
                y1,
                intArrayOf(Color.TRANSPARENT, glowSoft, glowMid, glowSoft, Color.TRANSPARENT),
                floatArrayOf(0f, 0.30f, 0.50f, 0.70f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(0f, 0f, w, h, frontierPaint)
        }
    }

    companion object {
        fun captureSnapshot(host: View): Bitmap? {
            if (host.width <= 0 || host.height <= 0 || !animatorsEnabled()) return null
            // Half-scale snapshot uses 4x less RAM and looks seamless during a 580ms diagonal wipe.
            val scale = if (host.width > 720 || host.height > 1280) 0.5f else 1f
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
            // Remove any prior in-flight wave cleanly before starting a new one.
            for (i in parent.childCount - 1 downTo 0) {
                val child = parent.getChildAt(i)
                if (child is DiagonalThemeRevealView) {
                    child.animator?.cancel()
                }
            }
            val view = DiagonalThemeRevealView(parent.context, snapshot, accentColor)
            parent.addView(view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            view.start(parent)
        }
    }
}
