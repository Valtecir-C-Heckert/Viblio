package br.com.viblio.ui

import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.text.style.ReplacementSpan
import android.view.View

/** Crisp minimal vector eye / eye-slash icon for the editorial Spoiler UI. */
class EyeSlashDrawable(
    private val color: Int,
    private val slashed: Boolean = true,
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        this.color = this@EyeSlashDrawable.color
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        if (w <= 0f || h <= 0f) return
        val s = minOf(w, h) / 24f
        paint.strokeWidth = (1.85f * s).coerceAtLeast(1.5f)
        canvas.save()
        canvas.translate(b.left + (w - 24f * s) * 0.5f, b.top + (h - 24f * s) * 0.5f)

        val eye = Path().apply {
            moveTo(2f * s, 12f * s)
            quadTo(12f * s, 3.8f * s, 22f * s, 12f * s)
            quadTo(12f * s, 20.2f * s, 2f * s, 12f * s)
        }
        canvas.drawPath(eye, paint)
        canvas.drawCircle(12f * s, 12f * s, 3.1f * s, paint)
        if (slashed) {
            canvas.drawLine(3.2f * s, 20.8f * s, 20.8f * s, 3.2f * s, paint)
        }
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/** Crisp minimal vector trash can icon for the long-press message popup. */
class TrashIconDrawable(private val color: Int) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        this.color = this@TrashIconDrawable.color
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        if (w <= 0f || h <= 0f) return
        val s = minOf(w, h) / 24f
        paint.strokeWidth = (1.85f * s).coerceAtLeast(1.5f)
        canvas.save()
        canvas.translate(b.left + (w - 24f * s) * 0.5f, b.top + (h - 24f * s) * 0.5f)

        // Lid line + handle
        canvas.drawLine(3.5f * s, 6.2f * s, 20.5f * s, 6.2f * s, paint)
        val handle = Path().apply {
            moveTo(9f * s, 6.2f * s)
            lineTo(9f * s, 4.2f * s)
            quadTo(9f * s, 3.2f * s, 10f * s, 3.2f * s)
            lineTo(14f * s, 3.2f * s)
            quadTo(15f * s, 3.2f * s, 15f * s, 4.2f * s)
            lineTo(15f * s, 6.2f * s)
        }
        canvas.drawPath(handle, paint)

        // Bin body
        val body = Path().apply {
            moveTo(5.6f * s, 6.2f * s)
            lineTo(6.8f * s, 19.6f * s)
            quadTo(7f * s, 21f * s, 8.4f * s, 21f * s)
            lineTo(15.6f * s, 21f * s)
            quadTo(17f * s, 21f * s, 17.2f * s, 19.6f * s)
            lineTo(18.4f * s, 6.2f * s)
        }
        canvas.drawPath(body, paint)

        // Inner vertical ribs
        canvas.drawLine(10f * s, 10.5f * s, 10.3f * s, 17f * s, paint)
        canvas.drawLine(14f * s, 10.5f * s, 13.7f * s, 17f * s, paint)
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * Editorial redacted-text veil for whole-message spoilers.
 * Renders subtle organic redacted text bars with a minimal centered `[ eye ] Spoiler` pill.
 */
class SpoilerVeilView(
    context: Context,
    private val surfaceBg: Int,
    private val borderColor: Int,
    private val barColor: Int,
    private val pillBg: Int,
    private val textColor: Int,
    private val cornerDp: Float = 10f,
    private val lineSeed: Long = 0L,
) : View(context) {
    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = surfaceBg }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        color = borderColor
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = barColor }
    private val pillFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pillBg }
    private val pillStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(0.9f)
        color = Color.argb(38, 255, 255, 255)
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textColor
        textSize = 11f * resources.displayMetrics.scaledDensity
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        letterSpacing = 0.04f
    }
    private val eye = EyeSlashDrawable(textColor, slashed = false)
    private val rect = RectF()
    private val barRect = RectF()
    private val pillRect = RectF()

    init {
        isClickable = true
        isFocusable = true
        contentDescription = "Spoiler oculto, tocar para revelar"
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = dp(58f).toInt()
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val rad = dp(cornerDp)
        rect.set(dp(0.5f), dp(0.5f), w - dp(0.5f), h - dp(0.5f))
        canvas.drawRoundRect(rect, rad, rad, bgPaint)
        canvas.drawRoundRect(rect, rad, rad, strokePaint)

        // Three organic redacted paragraph lines
        val padX = dp(12f)
        val avail = (w - padX * 2f).coerceAtLeast(dp(40f))
        val barH = dp(6.5f)
        val gapY = dp(8f)
        val totalBarsH = barH * 3f + gapY * 2f
        val startY = (h - totalBarsH) * 0.5f
        val seedMod = ((lineSeed and 0x7fffffffL) % 3L).toInt()
        val widths = when (seedMod) {
            0 -> floatArrayOf(0.92f, 0.78f, 0.56f)
            1 -> floatArrayOf(0.86f, 0.94f, 0.48f)
            else -> floatArrayOf(0.90f, 0.72f, 0.64f)
        }
        for (i in 0..2) {
            val y = startY + i * (barH + gapY)
            barRect.set(padX, y, padX + avail * widths[i], y + barH)
            canvas.drawRoundRect(barRect, barH * 0.5f, barH * 0.5f, barPaint)
        }

        // Minimal centered `[ eye ] Spoiler` pill
        val label = "Spoiler"
        val iconSz = dp(13f)
        val iconGap = dp(5f)
        val textW = labelPaint.measureText(label)
        val padH = dp(11f)
        val pillW = padH * 2f + iconSz + iconGap + textW
        val pillH = dp(24f)
        val pl = (w - pillW) * 0.5f
        val pt = (h - pillH) * 0.5f
        pillRect.set(pl, pt, pl + pillW, pt + pillH)
        canvas.drawRoundRect(pillRect, pillH * 0.5f, pillH * 0.5f, pillFillPaint)
        canvas.drawRoundRect(pillRect, pillH * 0.5f, pillH * 0.5f, pillStrokePaint)

        val ix = (pl + padH).toInt()
        val iy = (pt + (pillH - iconSz) * 0.5f).toInt()
        eye.setBounds(ix, iy, (ix + iconSz).toInt(), (iy + iconSz).toInt())
        eye.draw(canvas)

        val fm = labelPaint.fontMetrics
        val baseline = pt + pillH * 0.5f - (fm.ascent + fm.descent) * 0.5f
        canvas.drawText(label, pl + padH + iconSz + iconGap, baseline, labelPaint)
    }
}

/**
 * Editorial inline spoiler span (`||trecho||`):
 * draws a clean rounded redacted bar matching the real width of the hidden phrase when closed,
 * or reveals the text with a subtle accent highlight when opened.
 */
class RedactedSpoilerSpan(
    private val revealed: Boolean,
    private val hiddenBarColor: Int,
    private val revealedBgColor: Int,
    private val revealedTextColor: Int,
    private val cornerPx: Float,
    private val padHPx: Float,
) : ReplacementSpan() {
    private val rect = RectF()

    override fun getSize(
        paint: Paint,
        text: CharSequence,
        start: Int,
        end: Int,
        fm: Paint.FontMetricsInt?,
    ): Int {
        val textW = paint.measureText(text, start, end)
        return (textW + padHPx * 2f).toInt().coerceAtLeast(16)
    }

    override fun draw(
        canvas: Canvas,
        text: CharSequence,
        start: Int,
        end: Int,
        x: Float,
        top: Int,
        y: Int,
        bottom: Int,
        paint: Paint,
    ) {
        val textW = paint.measureText(text, start, end)
        val totalW = textW + padHPx * 2f
        val origColor = paint.color
        val fm = paint.fontMetrics
        val boxTop = y + fm.ascent - 1f
        val boxBottom = y + fm.descent + 1f
        rect.set(x, boxTop, x + totalW, boxBottom)
        if (!revealed) {
            paint.color = hiddenBarColor
            canvas.drawRoundRect(rect, cornerPx, cornerPx, paint)
        } else {
            paint.color = revealedBgColor
            canvas.drawRoundRect(rect, cornerPx, cornerPx, paint)
            paint.color = revealedTextColor
            canvas.drawText(text, start, end, x + padHPx, y.toFloat(), paint)
        }
        paint.color = origColor
    }
}
