package br.com.centralcasa.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import br.com.centralcasa.books.halfStarRating
import br.com.viblio.ui.BookCompletionChoreography
import br.com.viblio.ui.animatorsEnabled
import java.util.Locale

/** A horizontal star slider. Preview during dragging, persist only when released. */
class RatingStarsView(context: Context, initial: Double?) : View(context) {
    private var value = initial
    private var beforeGesture = initial
    private var longPressed = false
    private var inviteWaveProgress = -1f
    private var inviteRingAlpha = 0f
    private var inviteAccent = Color.rgb(239, 181, 95)
    private var waveAnimator: ValueAnimator? = null
    private var ringAnimator: ValueAnimator? = null
    private val ringRect = RectF()
    private val ringFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ringStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.1f * context.resources.displayMetrics.density
    }
    var onRatingChanged: (Double) -> Unit = {}
    var onPreviewRating: (Double?) -> Unit = {}
    init { isClickable = true; isFocusable = true; describe() }
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun describe() {
        contentDescription = (value?.let { "Nota ${String.format(Locale("pt", "BR"), "%.1f", it)} de 5" } ?: "Sem nota") + ", arraste para avaliar de meio em meio ponto; segure para remover"
    }
    fun playCompletionInvite(startDelayMs: Long = 0L, accentColor: Int = Color.rgb(239, 181, 95)) {
        cancelCompletionInvite()
        if (!animatorsEnabled()) return
        inviteAccent = accentColor
        val delay = startDelayMs.coerceAtLeast(0L)
        waveAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            startDelay = delay
            duration = 880L
            addUpdateListener {
                inviteWaveProgress = it.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    inviteWaveProgress = -1f
                    invalidate()
                }
            })
            start()
        }
        ringAnimator = ValueAnimator.ofFloat(0f, 3220f).apply {
            startDelay = delay
            duration = 3220L
            addUpdateListener {
                val t = it.animatedValue as Float
                inviteRingAlpha = when {
                    t < 320f -> (t / 320f).coerceIn(0f, 1f)
                    t < 2720f -> 1f
                    else -> ((3220f - t) / 500f).coerceIn(0f, 1f)
                }
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    inviteRingAlpha = 0f
                    invalidate()
                }
            })
            start()
        }
    }
    private fun cancelCompletionInvite() {
        waveAnimator?.cancel(); waveAnimator = null
        ringAnimator?.cancel(); ringAnimator = null
        if (inviteWaveProgress >= 0f || inviteRingAlpha > 0f) {
            inviteWaveProgress = -1f
            inviteRingAlpha = 0f
            invalidate()
        }
    }
    override fun onDetachedFromWindow() {
        cancelCompletionInvite()
        super.onDetachedFromWindow()
    }
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(resolveSize(dp(160), widthMeasureSpec), resolveSize(dp(48), heightMeasureSpec))
    }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val density = resources.displayMetrics.density
        if (inviteRingAlpha > 0.01f && width > 0 && height > 0) {
            val padY = (height - dp(34)).coerceAtLeast(dp(4)) * 0.5f
            val padX = dp(2).toFloat()
            ringRect.set(padX, padY, width - padX, height - padY)
            val r = Color.red(inviteAccent)
            val g = Color.green(inviteAccent)
            val b = Color.blue(inviteAccent)
            val corner = ringRect.height() * 0.5f
            ringFillPaint.color = Color.argb((inviteRingAlpha * 28f).toInt().coerceIn(0, 255), r, g, b)
            ringStrokePaint.color = Color.argb((inviteRingAlpha * 112f).toInt().coerceIn(0, 255), r, g, b)
            canvas.drawRoundRect(ringRect, corner, corner, ringFillPaint)
            canvas.drawRoundRect(ringRect, corner, corner, ringStrokePaint)
        }
        val cell = width / 5f
        val size = minOf(dp(25).toFloat(), cell - dp(4), height.toFloat()).coerceAtLeast(1f)
        repeat(5) { index ->
            val left = (cell * index + (cell - size) / 2).toInt()
            val top = ((height - size) / 2).toInt()
            val actualFraction = ((value ?: 0.0) - index).toFloat()
            val pulse = if (inviteWaveProgress in 0f..1f) BookCompletionChoreography.starWavePulse(inviteWaveProgress, index) else 0f
            val drawable = RatingStarDrawable(maxOf(actualFraction, pulse)).apply {
                setBounds(left, top, left + size.toInt(), top + size.toInt())
            }
            if (pulse > 0.001f) {
                val cx = left + size * 0.5f
                val cy = top + size * 0.5f
                val scale = 1f + pulse * 0.26f
                canvas.save()
                canvas.translate(0f, -2.5f * density * pulse)
                canvas.scale(scale, scale, cx, cy)
                drawable.draw(canvas)
                canvas.restore()
            } else {
                drawable.draw(canvas)
            }
        }
    }
    private fun preview(next: Double) { value = next; describe(); invalidate(); onPreviewRating(next) }
    private fun choose(next: Double) { preview(halfStarRating(next / 5.0)); onRatingChanged(requireNotNull(value)) }
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cancelCompletionInvite()
                beforeGesture = value; longPressed = false; parent?.requestDisallowInterceptTouchEvent(true)
                preview(halfStarRating(event.x / width.coerceAtLeast(1).toDouble()))
            }
            MotionEvent.ACTION_MOVE -> if (!longPressed) preview(halfStarRating(event.x / width.coerceAtLeast(1).toDouble()))
            MotionEvent.ACTION_UP -> {
                super.onTouchEvent(event); parent?.requestDisallowInterceptTouchEvent(false)
                if (!longPressed) onRatingChanged(requireNotNull(value))
                return true
            }
            MotionEvent.ACTION_CANCEL -> { value = beforeGesture; describe(); invalidate(); onPreviewRating(value); parent?.requestDisallowInterceptTouchEvent(false) }
        }
        super.onTouchEvent(event)
        return true
    }
    override fun performClick(): Boolean { super.performClick(); return true }
    override fun performLongClick(): Boolean {
        val handled = super.performLongClick()
        if (handled) { longPressed = true; value = beforeGesture; describe(); invalidate() }
        return handled
    }
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_LEFT -> { choose((value ?: 0.0) - .5); true }
        KeyEvent.KEYCODE_DPAD_RIGHT -> { choose((value ?: 0.0) + .5); true }
        else -> super.onKeyDown(keyCode, event)
    }
    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.SeekBar"
        info.rangeInfo = AccessibilityNodeInfo.RangeInfo.obtain(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_FLOAT, 0f, 5f, (value ?: 0.0).toFloat())
        info.addAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD); info.addAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
        if (Build.VERSION.SDK_INT >= 24) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS)
    }
    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        when (action) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> { choose((value ?: 0.0) + .5); return true }
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> { choose((value ?: 0.0) - .5); return true }
        }
        if (Build.VERSION.SDK_INT >= 24 && action == AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id) {
            val progress = arguments?.getFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE)?.toDouble() ?: return false
            if (!progress.isFinite()) return false
            choose(progress); return true
        }
        return super.performAccessibilityAction(action, arguments)
    }
}
