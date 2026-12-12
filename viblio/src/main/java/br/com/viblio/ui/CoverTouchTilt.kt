package br.com.viblio.ui

import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.OvershootInterpolator
import kotlin.math.abs

/** Pure-Kotlin math for very subtle touch-only book cover tilt (JVM unit-testable). */
object CoverTouchTiltMath {
    const val MAX_ROTATION_Y_DEG = 5.5f
    const val MAX_ROTATION_X_DEG = 3.5f
    const val MAX_SHIFT_X_DP = 3.0f
    const val MAX_SHIFT_Y_DP = 1.5f

    data class Pose(
        val rotationY: Float,
        val rotationX: Float,
        val shiftXDp: Float,
        val shiftYDp: Float,
    )

    fun compute(dxPx: Float, dyPx: Float, maxDragPx: Float): Pose {
        if (!dxPx.isFinite() || !dyPx.isFinite() || !maxDragPx.isFinite() || maxDragPx <= 0f) {
            return Pose(0f, 0f, 0f, 0f)
        }
        val nx = (dxPx / maxDragPx).coerceIn(-1f, 1f)
        val ny = (dyPx / maxDragPx).coerceIn(-1f, 1f)
        return Pose(
            rotationY = nx * MAX_ROTATION_Y_DEG,
            rotationX = -ny * MAX_ROTATION_X_DEG,
            shiftXDp = nx * MAX_SHIFT_X_DP,
            shiftYDp = ny * MAX_SHIFT_Y_DP,
        )
    }
}

/**
 * Lightweight touch-only cover interaction (zero phone sensors, zero battery overhead):
 * - Stays 100% still until the user gently touches and drags on the cover itself.
 * - Preserves long-press (personal cover swap) when held still and lets vertical ScrollView
 *   scroll uninterrupted when the gesture is predominantly vertical.
 * - Springs smoothly back to rest on release.
 */
object CoverTouchTilt {
    fun attach(view: View, onLongPress: (() -> Unit)? = null) {
        val density = view.resources.displayMetrics.density
        val touchSlop = ViewConfiguration.get(view.context).scaledTouchSlop.toFloat()
        val longPressTimeout = ViewConfiguration.getLongPressTimeout().toLong()
        val maxDragPx = 64f * density
        view.cameraDistance = 1280f * density

        var downX = 0f
        var downY = 0f
        var activeDrag = false
        var yieldedToScroll = false
        var longPressed = false

        val longPressTask = Runnable {
            if (!activeDrag && !yieldedToScroll && view.isAttachedToWindow) {
                longPressed = true
                onLongPress?.invoke()
            }
        }

        fun springBack() {
            view.removeCallbacks(longPressTask)
            view.parent?.requestDisallowInterceptTouchEvent(false)
            if (!animatorsEnabled()) {
                view.rotationY = 0f
                view.rotationX = 0f
                view.translationX = 0f
                view.translationY = 0f
                return
            }
            view.animate()
                .rotationY(0f)
                .rotationX(0f)
                .translationX(0f)
                .translationY(0f)
                .setDuration(380L)
                .setInterpolator(OvershootInterpolator(1.2f))
                .start()
        }

        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    activeDrag = false
                    yieldedToScroll = false
                    longPressed = false
                    v.animate().cancel()
                    if (onLongPress != null) {
                        v.removeCallbacks(longPressTask)
                        v.postDelayed(longPressTask, longPressTimeout)
                    }
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (longPressed || yieldedToScroll) return@setOnTouchListener false
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (!activeDrag) {
                        if (abs(dx) < touchSlop && abs(dy) < touchSlop) return@setOnTouchListener true
                        v.removeCallbacks(longPressTask)
                        // Let parent ScrollView handle clearly vertical scrolling gestures
                        if (abs(dy) > abs(dx) * 1.6f) {
                            yieldedToScroll = true
                            v.parent?.requestDisallowInterceptTouchEvent(false)
                            return@setOnTouchListener false
                        }
                        activeDrag = true
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    if (animatorsEnabled()) {
                        val pose = CoverTouchTiltMath.compute(dx, dy, maxDragPx)
                        v.rotationY = pose.rotationY
                        v.rotationX = pose.rotationX
                        v.translationX = pose.shiftXDp * density
                        v.translationY = pose.shiftYDp * density
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (activeDrag) {
                        springBack()
                    } else {
                        v.removeCallbacks(longPressTask)
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                    }
                    activeDrag = false
                    yieldedToScroll = false
                    true
                }
                else -> false
            }
        }
    }
}
