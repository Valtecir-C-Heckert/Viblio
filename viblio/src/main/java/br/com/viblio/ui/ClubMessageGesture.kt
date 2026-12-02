package br.com.viblio.ui

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewParent
import android.widget.FrameLayout
import kotlin.math.abs

/** Pure JVM-testable swipe-to-reply gesture math. */
object ClubMessageGestureMath {
    /** Returns true when horizontal rightward motion clearly dominates vertical scroll. */
    fun shouldLockHorizontalSwipe(dx: Float, dy: Float, touchSlop: Float): Boolean {
        return dx > touchSlop && dx > abs(dy) * 1.35f
    }

    /** Soft damped translation capped at maxDragPx so swiping feels smooth and elastic. */
    fun dampedTranslation(dx: Float, maxDragPx: Float): Float {
        if (dx <= 0f || maxDragPx <= 0f) return 0f
        val linear = dx * 0.72f
        return if (linear <= maxDragPx * 0.75f) {
            linear
        } else {
            val extra = linear - maxDragPx * 0.75f
            (maxDragPx * 0.75f + extra * 0.28f).coerceAtMost(maxDragPx)
        }
    }

    /** Normalized 0..1 progress toward the reply trigger threshold. */
    fun replyProgress(translationX: Float, triggerPx: Float): Float {
        if (triggerPx <= 0f) return 0f
        return (translationX / triggerPx).coerceIn(0f, 1f)
    }

    fun crossedTrigger(translationX: Float, triggerPx: Float): Boolean = translationX >= triggerPx
}

/**
 * WhatsApp-grade FrameLayout container for club discussion messages:
 * - Intercepts rightward horizontal drag even when started over clickable children (spoilers/pills)
 *   to slide [contentView], reveal [replyIcon], and fire [onReply] on release past threshold.
 * - Detects stationary long-press across the whole message to open [onLongPress] (reactions + trash)
 *   while cancelling child press states so releasing never fires an accidental click.
 * - Releases vertical drags immediately to the parent ScrollView and passes short taps through.
 */
class SwipeMessageFrameLayout(context: Context) : FrameLayout(context) {
    var contentView: View? = null
    var replyIcon: View? = null
    var canSwipeReply: Boolean = false
    var canLongPress: Boolean = false
    var onReply: (() -> Unit)? = null
    var onLongPress: (() -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val longPressTimeout = ViewConfiguration.getLongPressTimeout().toLong().coerceIn(320L, 550L)
    private val triggerPx = 46f * density
    private val maxDragPx = 66f * density
    private val mainHandler = Handler(Looper.getMainLooper())

    private var downX = 0f
    private var downY = 0f
    private var swiping = false
    private var crossed = false
    private var longPressed = false
    private var movedBeyondSlop = false

    private val longPressTask = Runnable {
        if (!swiping && !movedBeyondSlop && canLongPress) {
            longPressed = true
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            onLongPress?.invoke()
        }
    }

    private fun resetVisuals() {
        contentView?.animate()?.translationX(0f)?.setDuration(160L)?.start()
        replyIcon?.animate()?.alpha(0f)?.scaleX(0.6f)?.scaleY(0.6f)?.setDuration(140L)?.start()
    }

    private fun disallowParent(disallow: Boolean) {
        var p: ViewParent? = parent
        while (p != null) {
            p.requestDisallowInterceptTouchEvent(disallow)
            p = p.parent
        }
    }

    override fun onDetachedFromWindow() {
        mainHandler.removeCallbacks(longPressTask)
        super.onDetachedFromWindow()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.rawX
                downY = ev.rawY
                swiping = false
                crossed = false
                longPressed = false
                movedBeyondSlop = false
                mainHandler.removeCallbacks(longPressTask)
                if (canLongPress) mainHandler.postDelayed(longPressTask, longPressTimeout)
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.rawX - downX
                val dy = ev.rawY - downY
                if (!movedBeyondSlop && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                    movedBeyondSlop = true
                    mainHandler.removeCallbacks(longPressTask)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                mainHandler.removeCallbacks(longPressTask)
                if (longPressed) {
                    val cancel = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
                    super.dispatchTouchEvent(cancel)
                    cancel.recycle()
                    longPressed = false
                    return true
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (longPressed) return true
        if (ev.actionMasked == MotionEvent.ACTION_MOVE && canSwipeReply && !swiping) {
            val dx = ev.rawX - downX
            val dy = ev.rawY - downY
            if (ClubMessageGestureMath.shouldLockHorizontalSwipe(dx, dy, touchSlop)) {
                swiping = true
                mainHandler.removeCallbacks(longPressTask)
                disallowParent(true)
                return true
            }
        }
        return super.onInterceptTouchEvent(ev)
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> return canSwipeReply || canLongPress
            MotionEvent.ACTION_MOVE -> {
                if (longPressed) return true
                val dx = ev.rawX - downX
                val dy = ev.rawY - downY
                if (!swiping && canSwipeReply && ClubMessageGestureMath.shouldLockHorizontalSwipe(dx, dy, touchSlop)) {
                    swiping = true
                    mainHandler.removeCallbacks(longPressTask)
                    disallowParent(true)
                }
                if (swiping) {
                    val tx = ClubMessageGestureMath.dampedTranslation(dx, maxDragPx)
                    contentView?.translationX = tx
                    val p = ClubMessageGestureMath.replyProgress(tx, triggerPx)
                    replyIcon?.let { icon ->
                        icon.alpha = p
                        val sc = 0.65f + 0.35f * p
                        icon.scaleX = sc
                        icon.scaleY = sc
                    }
                    val nowCrossed = ClubMessageGestureMath.crossedTrigger(tx, triggerPx)
                    if (nowCrossed && !crossed) {
                        crossed = true
                        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    } else if (!nowCrossed) {
                        crossed = false
                    }
                    return true
                }
                return false
            }
            MotionEvent.ACTION_UP -> {
                mainHandler.removeCallbacks(longPressTask)
                disallowParent(false)
                if (swiping) {
                    val trigger = crossed
                    swiping = false
                    crossed = false
                    resetVisuals()
                    if (trigger) onReply?.invoke()
                    return true
                }
                return longPressed
            }
            MotionEvent.ACTION_CANCEL -> {
                mainHandler.removeCallbacks(longPressTask)
                disallowParent(false)
                if (swiping) {
                    swiping = false
                    crossed = false
                    resetVisuals()
                }
                longPressed = false
                return false
            }
        }
        return super.onTouchEvent(ev)
    }
}
