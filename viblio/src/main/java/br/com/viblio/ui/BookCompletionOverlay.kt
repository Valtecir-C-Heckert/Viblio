package br.com.viblio.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import br.com.centralcasa.ui.DisplayUi
import kotlin.math.sin

/**
 * Inline Idea A2 ("Marca-página de Seda") book completion animation:
 * plays directly on the book detail screen with zero separate modal and zero generic dots.
 */
object BookCompletionAnimator {
    fun playCoverAndStars(coverView: View, headerStars: View?, hasRating: Boolean) {
        runCatching {
            coverView.performHapticFeedback(
                if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS,
            )
        }
        if (!animatorsEnabled()) return

        // Subtle proud cover settle (1.0 -> 1.035 -> 1.0)
        coverView.animate()
            .scaleX(1.035f)
            .scaleY(1.035f)
            .setDuration(280L)
            .setInterpolator(PathInterpolator(0.22f, 1f, 0.36f, 1f))
            .withEndAction {
                if (coverView.isAttachedToWindow) {
                    coverView.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(460L)
                        .setInterpolator(DecelerateInterpolator(1.8f))
                        .start()
                }
            }
            .start()

        // Gentle single pulse on the header rating stars when the book has not been rated yet
        if (!hasRating && headerStars != null) {
            headerStars.postDelayed({
                if (!headerStars.isAttachedToWindow || !animatorsEnabled()) return@postDelayed
                headerStars.animate()
                    .scaleX(1.22f)
                    .scaleY(1.22f)
                    .setDuration(260L)
                    .setInterpolator(PathInterpolator(0.22f, 1f, 0.36f, 1f))
                    .withEndAction {
                        if (headerStars.isAttachedToWindow) {
                            headerStars.animate()
                                .scaleX(1f)
                                .scaleY(1f)
                                .setDuration(420L)
                                .setInterpolator(DecelerateInterpolator(1.8f))
                                .start()
                        }
                    }
                    .start()
            }, 950L)
        }
    }
}

/**
 * Soft radial aura + single fine rounded-rect geometric halo expanding behind the cover
 * once upon book completion, then removing itself cleanly (~1.5s).
 */
class CompletionCoverAuraView(
    context: Context,
    private val accentColor: Int,
    private val coverWidthPx: Float,
    private val coverHeightPx: Float,
) : View(context) {
    private val density = context.resources.displayMetrics.density
    private val r = Color.red(accentColor)
    private val g = Color.green(accentColor)
    private val b = Color.blue(accentColor)
    private val auraPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
    }
    private val ringRect = RectF()
    private val easeOut = PathInterpolator(0.16f, 1f, 0.3f, 1f)
    private var progress = 0f
    private var animator: ValueAnimator? = null
    private var lastW = 0
    private var lastH = 0

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!animatorsEnabled()) {
            (parent as? ViewGroup)?.removeView(this)
            return
        }
        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1500L
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    (parent as? ViewGroup)?.removeView(this@CompletionCoverAuraView)
                }
            })
            start()
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        val cx = width * 0.5f
        val cy = height * 0.5f
        val t = progress.coerceIn(0f, 1f)
        val env = sin(t * Math.PI).toFloat()

        if (width != lastW || height != lastH) {
            lastW = width
            lastH = height
            val rad = (maxOf(coverWidthPx, coverHeightPx) * 0.82f).coerceAtLeast(100f * density)
            auraPaint.shader = RadialGradient(
                cx + coverWidthPx * 0.14f,
                cy - coverHeightPx * 0.22f,
                rad,
                intArrayOf(
                    Color.argb(115, r, g, b),
                    Color.argb(38, r, g, b),
                    Color.TRANSPARENT,
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        auraPaint.alpha = (env * 255f).toInt().coerceIn(0, 255)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), auraPaint)

        // Single clean geometric halo expanding softly around the cover
        if (t > 0.10f) {
            val rt = ((t - 0.10f) / 0.78f).coerceIn(0f, 1f)
            val eased = easeOut.getInterpolation(rt)
            val scale = 1f + eased * 0.20f
            val alpha = ((1f - rt) * 140f).toInt().coerceIn(0, 255)
            val hw = (coverWidthPx * 0.5f + 5f * density) * scale
            val hh = (coverHeightPx * 0.5f + 5f * density) * scale
            ringRect.set(cx - hw, cy - hh, cx + hw, cy + hh)
            ringPaint.color = Color.argb(alpha, r, g, b)
            val corner = 9f * density * scale
            canvas.drawRoundRect(ringRect, corner, corner, ringPaint)
        }
    }
}

/**
 * Editorial silk bookmark ribbon anchored at the top-right of the book cover:
 * slides down with a subtle damped sway and displays a crisp ✓ mark.
 */
class CompletionRibbonView(
    context: Context,
    accentColor: Int,
    inkColor: Int,
    private val animateEntry: Boolean,
) : View(context) {
    private val density = context.resources.displayMetrics.density
    private val ribbonW = (22f * density).toInt()
    private val ribbonH = (46f * density).toInt()
    private val ribbonPath = Path()
    private val checkPath = Path()

    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(95, 0, 0, 0)
        style = Paint.Style.FILL
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accentColor
        style = Paint.Style.FILL
    }
    private val checkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = inkColor
        style = Paint.Style.STROKE
        strokeWidth = 2.0f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        pivotX = ribbonW * 0.5f
        pivotY = 0f
        if (animateEntry && animatorsEnabled()) {
            translationY = -ribbonH - 6f * density
            alpha = 0f
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(ribbonW, ribbonH)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!animateEntry || !animatorsEnabled()) {
            translationY = 0f
            rotation = 0f
            alpha = 1f
            return
        }
        alpha = 1f
        animate()
            .translationY(0f)
            .rotation(-3.0f)
            .setDuration(520L)
            .setInterpolator(OvershootInterpolator(1.1f))
            .withEndAction {
                if (!isAttachedToWindow) return@withEndAction
                animate()
                    .rotation(1.8f)
                    .setDuration(320L)
                    .setInterpolator(PathInterpolator(0.4f, 0f, 0.2f, 1f))
                    .withEndAction {
                        if (!isAttachedToWindow) return@withEndAction
                        animate()
                            .rotation(0f)
                            .setDuration(300L)
                            .setInterpolator(DecelerateInterpolator(1.6f))
                            .start()
                    }
                    .start()
            }
            .start()
    }

    override fun onDetachedFromWindow() {
        animate().cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val notchY = h * 0.80f

        ribbonPath.reset()
        ribbonPath.moveTo(0f, 0f)
        ribbonPath.lineTo(w, 0f)
        ribbonPath.lineTo(w, h - 2f * density)
        ribbonPath.lineTo(w * 0.5f, notchY)
        ribbonPath.lineTo(0f, h - 2f * density)
        ribbonPath.close()

        canvas.save()
        canvas.translate(0f, 2f * density)
        canvas.drawPath(ribbonPath, shadowPaint)
        canvas.restore()

        canvas.drawPath(ribbonPath, fillPaint)

        checkPath.reset()
        checkPath.moveTo(w * 0.30f, h * 0.42f)
        checkPath.lineTo(w * 0.45f, h * 0.50f)
        checkPath.lineTo(w * 0.70f, h * 0.34f)
        canvas.drawPath(checkPath, checkPaint)
    }
}

/**
 * Concise inline drawn seal pill shown below the cover during completion celebration
 * ("Leitura concluída" + real total reading duration when sessions exist).
 */
class CompletionSealBadgeView(
    context: Context,
    palette: DisplayUi,
    durationText: String?,
    animateEntry: Boolean,
) : LinearLayout(context) {
    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        tag = "book-completion-badge"
        val accent = palette.accent
        background = palette.pillShape(palette.tint(accent, 38), 20, palette.tint(accent, 118))
        setPadding(palette.dp(11), palette.dp(5), palette.dp(12), palette.dp(5))

        val icon = DrawnCheckIconView(context, accent, animateEntry)
        addView(icon, LayoutParams(palette.dp(14), palette.dp(14)).apply { marginEnd = palette.dp(6) })

        val label = if (!durationText.isNullOrBlank()) "Leitura concluída · $durationText" else "Leitura concluída"
        addView(
            TextView(context).apply {
                text = label
                textSize = 11f
                setTextColor(accent)
                fontFeatureSettings = "tnum"
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                includeFontPadding = false
            },
            LayoutParams(-2, -2),
        )

        if (animateEntry && animatorsEnabled()) {
            alpha = 0f
            translationY = palette.dp(6).toFloat()
            postDelayed({
                if (isAttachedToWindow) {
                    animate()
                        .alpha(1f)
                        .translationY(0f)
                        .setDuration(440L)
                        .setInterpolator(PathInterpolator(0.22f, 1f, 0.36f, 1f))
                        .start()
                }
            }, 340L)
        }
    }
}

private class DrawnCheckIconView(
    context: Context,
    accentColor: Int,
    private val animateEntry: Boolean,
) : View(context) {
    private val density = context.resources.displayMetrics.density
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * density
        strokeCap = Paint.Cap.ROUND
        color = accentColor
    }
    private val checkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = accentColor
    }
    private val oval = RectF()
    private val fullCheck = Path()
    private val partCheck = Path()
    private val measure = PathMeasure()
    private var progress = if (animateEntry && animatorsEnabled()) 0f else 1f
    private var animator: ValueAnimator? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!animateEntry || !animatorsEnabled()) {
            progress = 1f
            return
        }
        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            startDelay = 360L
            duration = 760L
            interpolator = DecelerateInterpolator(1.7f)
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        val pad = 1.2f * density
        oval.set(pad, pad, width - pad, height - pad)

        val ringFrac = (progress / 0.62f).coerceIn(0f, 1f)
        if (ringFrac > 0f) {
            canvas.drawArc(oval, -90f, 360f * ringFrac, false, ringPaint)
        }

        val checkFrac = ((progress - 0.54f) / 0.46f).coerceIn(0f, 1f)
        if (checkFrac > 0f) {
            fullCheck.reset()
            fullCheck.moveTo(width * 0.28f, height * 0.52f)
            fullCheck.lineTo(width * 0.44f, height * 0.66f)
            fullCheck.lineTo(width * 0.72f, height * 0.36f)
            measure.setPath(fullCheck, false)
            partCheck.reset()
            measure.getSegment(0f, measure.length * checkFrac, partCheck, true)
            canvas.drawPath(partCheck, checkPaint)
        }
    }
}
