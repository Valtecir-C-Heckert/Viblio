package br.com.viblio.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import br.com.centralcasa.ui.DisplayUi
import br.com.centralcasa.ui.RatingStarsView
import kotlin.math.sin

/** Pure-Kotlin choreography helpers for inline A2 book completion (JVM unit-testable). */
object BookCompletionChoreography {
    const val MIN_TOP_DELAY_MS = 90L
    const val MIN_SCROLL_DELAY_MS = 260L
    const val MAX_SCROLL_DELAY_MS = 400L

    /**
     * Computes when the completion choreography should ignite so the user never misses it
     * while the detail ScrollView glides back to the top cover.
     */
    fun startDelayMs(scrollY: Int, density: Float): Long {
        if (!density.isFinite() || density <= 0f || scrollY <= 0) return MIN_TOP_DELAY_MS
        val scrollDp = scrollY / density
        if (scrollDp <= 24f) return MIN_TOP_DELAY_MS
        val t = ((scrollDp - 24f) / 256f).coerceIn(0f, 1f)
        return (MIN_SCROLL_DELAY_MS + (MAX_SCROLL_DELAY_MS - MIN_SCROLL_DELAY_MS) * t).toLong()
    }

    /**
     * Smooth sequential wave pulse (0..1) for each of the 5 header rating stars.
     * Guarantees 0f at progress <= 0f and progress >= 1f.
     */
    fun starWavePulse(progress: Float, starIndex: Int): Float {
        if (!progress.isFinite() || starIndex !in 0..4) return 0f
        val p = progress.coerceIn(0f, 1f)
        val center = 0.22f + starIndex * 0.14f
        val halfWidth = 0.22f
        val start = center - halfWidth
        val end = center + halfWidth
        if (p <= start || p >= end) return 0f
        val local = (p - start) / (end - start)
        return sin(local * Math.PI).toFloat().coerceIn(0f, 1f)
    }

    /**
     * Natural damped 3-beat pendulum sway in degrees for the silk bookmark entry.
     * Returns 0f cleanly at rest (progress <= 0f or >= 1f).
     */
    fun ribbonSwingDeg(progress: Float): Float {
        if (!progress.isFinite() || progress <= 0f || progress >= 1f) return 0f
        return when {
            progress < 0.42f -> {
                val u = progress / 0.42f
                val ease = 1f - (1f - u) * (1f - u)
                -4.2f * ease
            }
            progress < 0.64f -> {
                val u = (progress - 0.42f) / 0.22f
                val smooth = u * u * (3f - 2f * u)
                -4.2f + (2.4f - (-4.2f)) * smooth
            }
            progress < 0.82f -> {
                val u = (progress - 0.64f) / 0.18f
                val smooth = u * u * (3f - 2f * u)
                2.4f + (-1.0f - 2.4f) * smooth
            }
            else -> {
                val u = (progress - 0.82f) / 0.18f
                val smooth = u * u * (3f - 2f * u)
                -1.0f * (1f - smooth)
            }
        }
    }
}

private fun blendRgb(a: Int, b: Int, ratio: Float): Int {
    val t = ratio.coerceIn(0f, 1f)
    val r = (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt().coerceIn(0, 255)
    val g = (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt().coerceIn(0, 255)
    val bl = (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt().coerceIn(0, 255)
    return Color.rgb(r, g, bl)
}

/**
 * Inline Idea A2 v2 ("Marca-página de Seda") book completion choreography:
 * plays directly on the book detail screen with zero separate modal, zero generic dots,
 * and zero radial background oval.
 */
object BookCompletionAnimator {
    fun playCoverAndStars(
        coverView: View,
        headerStars: RatingStarsView?,
        hasRating: Boolean,
        accentColor: Int,
        startDelayMs: Long = BookCompletionChoreography.MIN_TOP_DELAY_MS,
    ) {
        val delay = startDelayMs.coerceAtLeast(0L)
        val density = coverView.resources.displayMetrics.density
        coverView.cameraDistance = 1280f * density

        coverView.postDelayed({
            if (!coverView.isAttachedToWindow) return@postDelayed
            runCatching {
                coverView.performHapticFeedback(
                    if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS,
                )
            }
            if (!animatorsEnabled()) return@postDelayed

            // Dignified hardcover lift and settle (scale 1.0 -> 1.055 -> 1.0, subtle rotationX nod)
            coverView.animate()
                .scaleX(1.055f)
                .scaleY(1.055f)
                .rotationX(4.0f)
                .setDuration(300L)
                .setInterpolator(PathInterpolator(0.22f, 1f, 0.36f, 1f))
                .withEndAction {
                    if (coverView.isAttachedToWindow) {
                        coverView.animate()
                            .scaleX(1f)
                            .scaleY(1f)
                            .rotationX(0f)
                            .setDuration(560L)
                            .setInterpolator(DecelerateInterpolator(1.9f))
                            .start()
                    }
                }
                .start()
        }, delay)

        // Option 3: sequential golden star wave + soft highlight ring on existing header stars when unrated
        if (!hasRating && headerStars != null) {
            headerStars.playCompletionInvite(
                startDelayMs = delay + 1080L,
                accentColor = accentColor,
            )
        }
    }
}

/**
 * Clean rectangular double hairline halo expanding directly from the cover silhouette
 * (no circular/oval background glow), removing itself automatically when finished.
 */
class CompletionCoverAuraView(
    context: Context,
    accentColor: Int,
    private val coverWidthPx: Float,
    private val coverHeightPx: Float,
    private val startDelayMs: Long = 0L,
) : View(context) {
    private val density = context.resources.displayMetrics.density
    private val brightColor = blendRgb(accentColor, Color.rgb(252, 236, 210), 0.35f)
    private val primaryPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
    }
    private val echoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.0f * density
    }
    private val ringRect = RectF()
    private val easeOut = PathInterpolator(0.16f, 1f, 0.3f, 1f)
    private var elapsedMs = -1f
    private var animator: ValueAnimator? = null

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
        val totalMs = 1700f
        animator = ValueAnimator.ofFloat(0f, totalMs).apply {
            startDelay = startDelayMs.coerceAtLeast(0L)
            duration = totalMs.toLong()
            addUpdateListener {
                elapsedMs = it.animatedValue as Float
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

    private fun drawHalo(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        localElapsed: Float,
        durationMs: Float,
        maxScaleDelta: Float,
        maxAlpha: Int,
        color: Int,
        paint: Paint,
    ) {
        if (localElapsed <= 0f || localElapsed >= durationMs) return
        val rt = (localElapsed / durationMs).coerceIn(0f, 1f)
        val eased = easeOut.getInterpolation(rt)
        val fadeIn = (rt / 0.16f).coerceIn(0f, 1f)
        val fadeOut = (1f - rt).coerceIn(0f, 1f)
        val alpha = (fadeIn * fadeOut * maxAlpha).toInt().coerceIn(0, 255)
        if (alpha <= 0) return

        val scale = 1f + eased * maxScaleDelta
        val hw = (coverWidthPx * 0.5f + 4f * density) * scale
        val hh = (coverHeightPx * 0.5f + 4f * density) * scale
        ringRect.set(cx - hw, cy - hh, cx + hw, cy + hh)
        paint.color = Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))
        val corner = 8f * density * scale
        canvas.drawRoundRect(ringRect, corner, corner, paint)
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0 || elapsedMs < 0f) return
        val cx = width * 0.5f
        val cy = height * 0.5f
        drawHalo(canvas, cx, cy, elapsedMs - 80f, 1350f, 0.24f, 200, brightColor, primaryPaint)
        drawHalo(canvas, cx, cy, elapsedMs - 240f, 1450f, 0.32f, 125, brightColor, echoPaint)
    }
}

/**
 * Single warm diagonal satin light sheen sweeping once across the book cover
 * (clipped cleanly to coverCard's rounded outline), removing itself automatically.
 */
class CompletionCoverSheenView(
    context: Context,
    accentColor: Int,
    private val startDelayMs: Long = 0L,
) : View(context) {
    private val sheenTint = blendRgb(accentColor, Color.rgb(255, 244, 224), 0.72f)
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var progress = -1f
    private var animator: ValueAnimator? = null
    private var lastW = 0
    private var lastH = 0
    private var bandWidth = 0f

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
            startDelay = (startDelayMs + 140L).coerceAtLeast(0L)
            duration = 760L
            interpolator = PathInterpolator(0.25f, 0.8f, 0.3f, 1f)
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    (parent as? ViewGroup)?.removeView(this@CompletionCoverSheenView)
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
        if (width <= 0 || height <= 0 || progress < 0f || progress > 1f) return
        val w = width.toFloat()
        val h = height.toFloat()
        if (width != lastW || height != lastH) {
            lastW = width
            lastH = height
            bandWidth = w * 0.75f
            val r = Color.red(sheenTint)
            val g = Color.green(sheenTint)
            val b = Color.blue(sheenTint)
            sheenPaint.shader = LinearGradient(
                0f,
                0f,
                bandWidth,
                0f,
                intArrayOf(
                    Color.TRANSPARENT,
                    Color.argb(56, r, g, b),
                    Color.argb(96, r, g, b),
                    Color.argb(38, r, g, b),
                    Color.TRANSPARENT,
                ),
                floatArrayOf(0f, 0.34f, 0.50f, 0.66f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        val env = when {
            progress < 0.18f -> progress / 0.18f
            progress > 0.82f -> (1f - progress) / 0.18f
            else -> 1f
        }.coerceIn(0f, 1f)
        sheenPaint.alpha = (env * 255f).toInt().coerceIn(0, 255)

        val travel = w + h * 0.6f + bandWidth
        val offsetX = -bandWidth - h * 0.3f + travel * progress

        canvas.save()
        canvas.translate(offsetX, 0f)
        canvas.skew(-0.32f, 0f)
        canvas.drawRect(0f, -h * 0.15f, bandWidth, h * 1.15f, sheenPaint)
        canvas.restore()
    }
}

/**
 * Editorial satin silk bookmark ribbon anchored at the top-right of the book cover:
 * - Vertical satin gradient, top crease shadow (tucked under the cover seam), woven side stitches.
 * - Full celebratory mode (`compactResting = false`): slides down with damped 3-beat pendulum sway,
 *   satin sheen glide, and progressive drawn ✓ mark.
 * - Discreet permanent resting mode (`compactResting = true`): calm 24×46dp bookmark on already-completed books.
 */
class CompletionRibbonView(
    context: Context,
    private val accentColor: Int,
    inkColor: Int,
    private val animateEntry: Boolean,
    private val startDelayMs: Long = 0L,
    compactResting: Boolean = false,
) : View(context) {
    private val density = context.resources.displayMetrics.density
    private val ribbonW = ((if (compactResting) 24f else 28f) * density).toInt()
    private val ribbonH = ((if (compactResting) 46f else 60f) * density).toInt()

    private val ribbonPath = Path()
    private val fullCheckPath = Path()
    private val partCheckPath = Path()
    private val checkMeasure = PathMeasure()

    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(115, 0, 0, 0)
        style = Paint.Style.FILL
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val topFoldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val stitchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(102, 255, 244, 226)
        style = Paint.Style.STROKE
        strokeWidth = 0.8f * density
    }
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(115, 255, 248, 236)
        style = Paint.Style.FILL
    }
    private val checkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = inkColor
        style = Paint.Style.STROKE
        strokeWidth = (if (compactResting) 1.9f else 2.15f) * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private var lastW = 0
    private var lastH = 0
    private var checkProgress = if (animateEntry && animatorsEnabled()) 0f else 1f
    private var sheenProgress = -1f
    private var entryAnimator: ValueAnimator? = null
    private var checkAnimator: ValueAnimator? = null
    private var sheenAnimator: ValueAnimator? = null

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
            checkProgress = 1f
            sheenProgress = -1f
            return
        }
        val baseDelay = startDelayMs.coerceAtLeast(0L)
        val hiddenY = -ribbonH - 6f * density
        val overshootY = 3f * density

        entryAnimator?.cancel()
        entryAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            startDelay = baseDelay + 200L
            duration = 1280L
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                alpha = 1f
                translationY = when {
                    t < 0.42f -> {
                        val u = t / 0.42f
                        val ease = 1f - (1f - u) * (1f - u) * (1f - u)
                        hiddenY + (overshootY - hiddenY) * ease
                    }
                    t < 0.64f -> {
                        val u = (t - 0.42f) / 0.22f
                        val smooth = u * u * (3f - 2f * u)
                        overshootY * (1f - smooth)
                    }
                    else -> 0f
                }
                rotation = BookCompletionChoreography.ribbonSwingDeg(t)
            }
            start()
        }

        sheenAnimator?.cancel()
        sheenAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            startDelay = baseDelay + 620L
            duration = 650L
            interpolator = DecelerateInterpolator(1.5f)
            addUpdateListener { anim ->
                sheenProgress = anim.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    sheenProgress = -1f
                    invalidate()
                }
            })
            start()
        }

        checkAnimator?.cancel()
        checkAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            startDelay = baseDelay + 860L
            duration = 420L
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { anim ->
                checkProgress = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        entryAnimator?.cancel(); entryAnimator = null
        sheenAnimator?.cancel(); sheenAnimator = null
        checkAnimator?.cancel(); checkAnimator = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        if (width != lastW || height != lastH) {
            lastW = width
            lastH = height
            val topDeep = blendRgb(accentColor, Color.BLACK, 0.14f)
            val topHighlight = blendRgb(accentColor, Color.rgb(255, 240, 214), 0.36f)
            val tailDeep = blendRgb(accentColor, Color.BLACK, 0.20f)
            fillPaint.shader = LinearGradient(
                0f,
                0f,
                0f,
                h,
                intArrayOf(topDeep, topHighlight, accentColor, tailDeep),
                floatArrayOf(0f, 0.14f, 0.48f, 1f),
                Shader.TileMode.CLAMP,
            )
            topFoldPaint.shader = LinearGradient(
                0f,
                0f,
                0f,
                9f * density,
                intArrayOf(Color.argb(110, 0, 0, 0), Color.TRANSPARENT),
                null,
                Shader.TileMode.CLAMP,
            )
        }

        val notchY = h * 0.79f
        ribbonPath.reset()
        ribbonPath.moveTo(0f, 0f)
        ribbonPath.lineTo(w, 0f)
        ribbonPath.lineTo(w, h - 2f * density)
        ribbonPath.lineTo(w * 0.5f, notchY)
        ribbonPath.lineTo(0f, h - 2f * density)
        ribbonPath.close()

        // Soft drop shadow onto the book cover
        canvas.save()
        canvas.translate(0f, 2.5f * density)
        canvas.drawPath(ribbonPath, shadowPaint)
        canvas.restore()

        // Clipped silk body: satin gradient + top tuck crease + woven side stitches + optional sheen
        canvas.save()
        canvas.clipPath(ribbonPath)
        canvas.drawPath(ribbonPath, fillPaint)
        canvas.drawRect(0f, 0f, w, 9f * density, topFoldPaint)

        val inset = 3f * density
        canvas.drawLine(inset, 0f, inset, h, stitchPaint)
        canvas.drawLine(w - inset, 0f, w - inset, h, stitchPaint)

        if (sheenProgress in 0f..1f) {
            val sheenEnv = sin(sheenProgress * Math.PI).toFloat().coerceIn(0f, 1f)
            sheenPaint.alpha = (sheenEnv * 115f).toInt().coerceIn(0, 255)
            val bandH = 20f * density
            val y = -bandH + (h + bandH * 1.4f) * sheenProgress
            canvas.save()
            canvas.skew(0f, -0.22f)
            canvas.drawRect(-4f * density, y, w + 4f * density, y + bandH, sheenPaint)
            canvas.restore()
        }
        canvas.restore()

        // Crisp drawn ✓ mark on silk
        if (checkProgress > 0f) {
            fullCheckPath.reset()
            fullCheckPath.moveTo(w * 0.30f, h * 0.43f)
            fullCheckPath.lineTo(w * 0.45f, h * 0.51f)
            fullCheckPath.lineTo(w * 0.70f, h * 0.36f)
            if (checkProgress >= 0.999f) {
                canvas.drawPath(fullCheckPath, checkPaint)
            } else {
                checkMeasure.setPath(fullCheckPath, false)
                partCheckPath.reset()
                checkMeasure.getSegment(0f, checkMeasure.length * checkProgress, partCheckPath, true)
                canvas.drawPath(partCheckPath, checkPaint)
            }
        }
    }
}

/**
 * Concise inline editorial seal pill shown below the cover during completion celebration
 * ("Leitura concluída" + real total reading duration when sessions exist), with a single
 * soft horizontal shimmer sweep on entry.
 */
class CompletionSealBadgeView(
    context: Context,
    palette: DisplayUi,
    durationText: String?,
    private val animateEntry: Boolean,
    private val startDelayMs: Long = 0L,
) : LinearLayout(context) {
    private val density = context.resources.displayMetrics.density
    private val shimmerPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clipPath = Path()
    private val clipRect = RectF()
    private var shimmerProgress = -1f
    private var shimmerAnimator: ValueAnimator? = null
    private var lastW = 0

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        tag = "book-completion-badge"
        val accent = palette.accent
        val luminous = blendRgb(accent, Color.rgb(255, 240, 214), 0.25f)
        background = palette.pillShape(palette.tint(accent, 40), 20, palette.tint(accent, 130))
        setPadding(palette.dp(11), palette.dp(6), palette.dp(13), palette.dp(6))

        val icon = DrawnCheckIconView(context, luminous, animateEntry, startDelayMs)
        addView(icon, LayoutParams(palette.dp(15), palette.dp(15)).apply { marginEnd = palette.dp(7) })

        val label = if (!durationText.isNullOrBlank()) "Leitura concluída · $durationText" else "Leitura concluída"
        addView(
            TextView(context).apply {
                text = label
                textSize = 11.5f
                setTextColor(luminous)
                fontFeatureSettings = "tnum"
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                includeFontPadding = false
            },
            LayoutParams(-2, -2),
        )

        if (animateEntry && animatorsEnabled()) {
            alpha = 0f
            translationY = palette.dp(8).toFloat()
            scaleX = 0.94f
            scaleY = 0.94f
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!animateEntry || !animatorsEnabled()) {
            alpha = 1f
            translationY = 0f
            scaleX = 1f
            scaleY = 1f
            return
        }
        val baseDelay = startDelayMs.coerceAtLeast(0L)
        postDelayed({
            if (isAttachedToWindow) {
                animate()
                    .alpha(1f)
                    .translationY(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(520L)
                    .setInterpolator(PathInterpolator(0.22f, 1f, 0.36f, 1f))
                    .start()
            }
        }, baseDelay + 560L)

        shimmerAnimator?.cancel()
        shimmerAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            startDelay = baseDelay + 1050L
            duration = 720L
            interpolator = DecelerateInterpolator(1.4f)
            addUpdateListener { anim ->
                shimmerProgress = anim.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    shimmerProgress = -1f
                    invalidate()
                }
            })
            start()
        }
    }

    override fun onDetachedFromWindow() {
        animate().cancel()
        shimmerAnimator?.cancel()
        shimmerAnimator = null
        super.onDetachedFromWindow()
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (shimmerProgress !in 0f..1f || width <= 0 || height <= 0) return
        val w = width.toFloat()
        val h = height.toFloat()
        val bandW = w * 0.45f
        if (width != lastW) {
            lastW = width
            shimmerPaint.shader = LinearGradient(
                0f,
                0f,
                bandW,
                0f,
                intArrayOf(
                    Color.TRANSPARENT,
                    Color.argb(72, 255, 242, 218),
                    Color.TRANSPARENT,
                ),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        clipRect.set(0f, 0f, w, h)
        clipPath.reset()
        clipPath.addRoundRect(clipRect, 20f * density, 20f * density, Path.Direction.CW)
        val x = -bandW + (w + bandW * 2f) * shimmerProgress
        canvas.save()
        canvas.clipPath(clipPath)
        canvas.translate(x, 0f)
        canvas.skew(-0.26f, 0f)
        canvas.drawRect(0f, 0f, bandW, h, shimmerPaint)
        canvas.restore()
    }
}

private class DrawnCheckIconView(
    context: Context,
    accentColor: Int,
    private val animateEntry: Boolean,
    private val startDelayMs: Long = 0L,
) : View(context) {
    private val density = context.resources.displayMetrics.density
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.45f * density
        strokeCap = Paint.Cap.ROUND
        color = accentColor
    }
    private val checkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.65f * density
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
            startDelay = startDelayMs.coerceAtLeast(0L) + 640L
            duration = 720L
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
        val pad = 1.3f * density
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
