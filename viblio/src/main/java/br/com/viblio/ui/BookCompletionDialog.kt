package br.com.viblio.ui

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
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
import android.view.Window
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import br.com.centralcasa.ui.DisplayUi
import br.com.centralcasa.ui.RatingStarsView
import kotlin.math.sin

/**
 * Concise editorial celebration modal shown when a book transitions to Completed:
 * drawn completion seal, rising book cover with subtle cover-tinted motes,
 * real total reading time (if sessions exist), and quick rating stars.
 */
object BookCompletionDialog {
    fun show(
        activity: Activity,
        palette: DisplayUi,
        title: String,
        author: String,
        coverBitmap: Bitmap?,
        totalDurationText: String?,
        initialRating: Double?,
        onRate: (Double?) -> Unit,
    ): Dialog? {
        if (activity.isFinishing || activity.isDestroyed) return null
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val accent = palette.accent
        val container = FrameLayout(activity).apply {
            background = palette.pillShape(palette.surface, 22, palette.galleryHairline(150))
            clipToOutline = true
        }

        val motesView = CompletionAuraView(activity, accent, palette.surface)
        container.addView(motesView, FrameLayout.LayoutParams(-1, -1))

        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(palette.dp(24), palette.dp(22), palette.dp(24), palette.dp(20))
        }
        container.addView(col, FrameLayout.LayoutParams(-1, -2))

        val seal = CompletionSealView(activity, accent)
        col.addView(seal, LinearLayout.LayoutParams(palette.dp(42), palette.dp(42)).apply { bottomMargin = palette.dp(8) })

        col.addView(
            TextView(activity).apply {
                text = "LEITURA CONCLUÍDA"
                textSize = 10f
                letterSpacing = 0.16f
                setTextColor(accent)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                includeFontPadding = false
            },
            LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = palette.dp(14) },
        )

        val coverFrame = FrameLayout(activity).apply {
            background = palette.pillShape(palette.activeSurface, 7, palette.galleryHairline(160))
            clipToOutline = true
            elevation = palette.dp(10).toFloat()
        }
        if (coverBitmap != null && !coverBitmap.isRecycled) {
            coverFrame.addView(
                ImageView(activity).apply {
                    setImageBitmap(coverBitmap)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                FrameLayout.LayoutParams(-1, -1),
            )
        } else {
            coverFrame.addView(
                TextView(activity).apply {
                    text = title.take(1).uppercase()
                    textSize = 28f
                    gravity = Gravity.CENTER
                    setTextColor(accent)
                    typeface = Typeface.create("serif", Typeface.NORMAL)
                },
                FrameLayout.LayoutParams(-1, -1),
            )
        }
        col.addView(coverFrame, LinearLayout.LayoutParams(palette.dp(88), palette.dp(132)).apply { bottomMargin = palette.dp(14) })

        col.addView(
            TextView(activity).apply {
                text = title
                textSize = 21f
                gravity = Gravity.CENTER
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(palette.text)
                typeface = Typeface.create("serif", Typeface.NORMAL)
                includeFontPadding = false
            },
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = palette.dp(4) },
        )

        if (author.isNotBlank()) {
            col.addView(
                TextView(activity).apply {
                    text = author
                    textSize = 12f
                    gravity = Gravity.CENTER
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setTextColor(palette.muted)
                    includeFontPadding = false
                },
                LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = palette.dp(8) },
            )
        }

        if (!totalDurationText.isNullOrBlank()) {
            col.addView(
                TextView(activity).apply {
                    text = "Tempo para concluir · $totalDurationText"
                    textSize = 12f
                    gravity = Gravity.CENTER
                    fontFeatureSettings = "tnum"
                    setTextColor(palette.text)
                    includeFontPadding = false
                },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = palette.dp(2); bottomMargin = palette.dp(14) },
            )
        } else {
            col.addView(View(activity), LinearLayout.LayoutParams(1, palette.dp(10)))
        }

        val stars = RatingStarsView(activity, initialRating).apply {
            onRatingChanged = { value -> onRate(value) }
        }
        col.addView(stars, LinearLayout.LayoutParams(palette.dp(170), palette.dp(48)).apply { bottomMargin = palette.dp(14) })

        col.addView(
            TextView(activity).apply {
                text = "Continuar"
                textSize = 13f
                gravity = Gravity.CENTER
                setTextColor(palette.background)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(palette.dp(26), palette.dp(10), palette.dp(26), palette.dp(10))
                background = palette.pillRipple(accent, 20, darkRipple = true)
                isFocusable = true
                setOnClickListener { dialog.dismiss() }
            },
            LinearLayout.LayoutParams(-2, -2),
        )

        val maxWidth = (activity.resources.displayMetrics.widthPixels - palette.dp(48)).coerceAtMost(palette.dp(340))
        dialog.setContentView(container)
        dialog.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            setLayout(maxWidth, LinearLayout.LayoutParams.WRAP_CONTENT)
            setDimAmount(0.62f)
        }

        if (ValueAnimator.areAnimatorsEnabled()) {
            coverFrame.alpha = 0f
            coverFrame.translationY = palette.dp(18).toFloat()
            coverFrame.scaleX = 0.92f
            coverFrame.scaleY = 0.92f
            coverFrame.animate()
                .alpha(1f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(420L)
                .setInterpolator(DecelerateInterpolator(2.2f))
                .start()
        }

        dialog.setOnShowListener {
            runCatching {
                col.performHapticFeedback(
                    if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS,
                )
            }
        }
        dialog.show()
        return dialog
    }
}

private class CompletionSealView(context: Context, accentColor: Int) : View(context) {
    private val density = context.resources.displayMetrics.density
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
        strokeCap = Paint.Cap.ROUND
        color = accentColor
    }
    private val checkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.0f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = accentColor
    }
    private val oval = RectF()
    private val checkFull = Path()
    private val checkPart = Path()
    private val measure = PathMeasure()
    private var progress = if (ValueAnimator.areAnimatorsEnabled()) 0f else 1f
    private var animator: ValueAnimator? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!ValueAnimator.areAnimatorsEnabled()) {
            progress = 1f
            return
        }
        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 680L
            interpolator = DecelerateInterpolator(1.8f)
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
        val pad = 2.5f * density
        oval.set(pad, pad, width - pad, height - pad)

        val ringFrac = (progress / 0.65f).coerceIn(0f, 1f)
        if (ringFrac > 0f) {
            canvas.drawArc(oval, -90f, 360f * ringFrac, false, ringPaint)
        }

        val checkFrac = ((progress - 0.55f) / 0.45f).coerceIn(0f, 1f)
        if (checkFrac > 0f) {
            checkFull.reset()
            checkFull.moveTo(width * 0.30f, height * 0.52f)
            checkFull.lineTo(width * 0.44f, height * 0.65f)
            checkFull.lineTo(width * 0.70f, height * 0.38f)
            measure.setPath(checkFull, false)
            checkPart.reset()
            measure.getSegment(0f, measure.length * checkFrac, checkPart, true)
            canvas.drawPath(checkPart, checkPaint)
        }
    }
}

private class CompletionAuraView(
    context: Context,
    private val accentColor: Int,
    private val surfaceColor: Int,
) : View(context) {
    private val density = context.resources.displayMetrics.density
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val motePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var phase = 0f
    private var animator: ValueAnimator? = null
    private var lastW = 0
    private var lastH = 0

    // Deterministic delicate light motes floating slowly upward behind the cover
    private val motes = listOf(
        Triple(0.18f, 0.52f, 0.00f),
        Triple(0.30f, 0.42f, 0.18f),
        Triple(0.42f, 0.56f, 0.36f),
        Triple(0.58f, 0.46f, 0.52f),
        Triple(0.71f, 0.54f, 0.70f),
        Triple(0.82f, 0.40f, 0.86f),
        Triple(0.25f, 0.32f, 0.42f),
        Triple(0.66f, 0.34f, 0.12f),
        Triple(0.50f, 0.38f, 0.64f),
    )

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!ValueAnimator.areAnimatorsEnabled()) return
        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 3200L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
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
        val w = width.toFloat()
        val h = height.toFloat()
        if (width != lastW || height != lastH) {
            lastW = width
            lastH = height
            val topGlow = Color.argb(62, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
            val midGlow = Color.argb(20, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
            glowPaint.shader = RadialGradient(
                w * 0.5f,
                h * 0.24f,
                (w * 0.72f).coerceAtLeast(120f * density),
                intArrayOf(topGlow, midGlow, Color.TRANSPARENT),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawColor(surfaceColor)
        canvas.drawRect(0f, 0f, w, h, glowPaint)

        if (!ValueAnimator.areAnimatorsEnabled()) return
        val r = Color.red(accentColor)
        val g = Color.green(accentColor)
        val b = Color.blue(accentColor)
        motes.forEachIndexed { idx, (fx, fy, offset) ->
            val t = (phase + offset) % 1f
            val alpha = (sin(t * Math.PI) * 165.0).toInt().coerceIn(0, 165)
            val cx = w * fx + sin((t * 2.0 + idx) * Math.PI).toFloat() * 4f * density
            val cy = h * fy - t * 44f * density
            val rad = (1.4f + (idx % 3) * 0.65f) * density
            motePaint.color = Color.argb(alpha, r, g, b)
            canvas.drawCircle(cx, cy, rad, motePaint)
        }
    }
}
