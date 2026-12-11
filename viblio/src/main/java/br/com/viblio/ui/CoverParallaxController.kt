package br.com.viblio.ui

import android.app.Activity
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.PowerManager
import android.view.View
import kotlin.math.abs
import kotlin.math.sign

/** Pure-Kotlin math for flat, upright horizontal cover parallax (JVM unit-testable). */
object CoverParallaxMath {
    const val MAX_SHIFT_DP = 7f
    const val TILT_RANGE_MS2 = 3.6f
    const val DEAD_ZONE = 0.04f
    const val DAMPING = 0.085f
    const val SETTLE_EPSILON = 0.0025f

    /**
     * Converts horizontal gravity reading [ax] relative to the holding baseline [baselineAx]
     * into a smooth normalized horizontal offset in [-1f, 1f] with dead zone and gentle soft-clamp.
     * In Android portrait coordinates, tilting the right edge down makes ax negative -> positive shift right.
     */
    fun normalizeTilt(ax: Float, baselineAx: Float): Float {
        if (!ax.isFinite() || !baselineAx.isFinite()) return 0f
        val raw = (-(ax - baselineAx) / TILT_RANGE_MS2).coerceIn(-1f, 1f)
        val mag = abs(raw)
        if (mag <= DEAD_ZONE) return 0f
        val rescaled = ((mag - DEAD_ZONE) / (1f - DEAD_ZONE)).coerceIn(0f, 1f)
        // Gentle ease-out curve so movement slows gracefully near the ±MAX_SHIFT_DP edges
        val curved = 1f - (1f - rescaled) * (1f - rescaled)
        return sign(raw) * curved
    }

    /** Low-pass damped step; snaps cleanly to [target] once within [SETTLE_EPSILON] so GPU stops redrawing. */
    fun step(current: Float, target: Float, alpha: Float = DAMPING): Float {
        if (abs(target - current) <= SETTLE_EPSILON) return target
        return current + (target - current) * alpha.coerceIn(0.01f, 1f)
    }

    /** Returns true when the cover still needs another vsync tick to settle. */
    fun needsTick(current: Float, target: Float): Boolean =
        abs(target - current) > SETTLE_EPSILON
}

/**
 * Battery-friendly, sensor-driven horizontal parallax for the opened book cover card:
 * - Moves the cover flat and upright (translationX only — zero 3D skew/rotation, zero sheen).
 * - Uses TYPE_GRAVITY (fallback TYPE_ACCELEROMETER) at SENSOR_DELAY_UI — never uses magnetometer.
 * - Calibrates to the user's holding angle when each book is opened.
 * - Automatically disables under Android Power Save Mode or when system animations are disabled.
 * - Immediately unregisters the sensor on pause/stop/non-detail navigation and stops GPU ticks when still.
 */
class CoverParallaxController(private val activity: Activity) {
    private val sensorManager = activity.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val powerManager = activity.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private val gravitySensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
    private val fallbackAccel = if (gravitySensor == null) sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) else null
    private val activeSensor = gravitySensor ?: fallbackAccel
    private val usesRawAccel = gravitySensor == null && fallbackAccel != null
    private val maxShiftPx = CoverParallaxMath.MAX_SHIFT_DP * activity.resources.displayMetrics.density

    private var coverView: View? = null
    private var currentBookKey: String = ""
    private var registered = false
    private var hasBaseline = false
    private var baselineAx = 0f
    private var filteredAccelX = 0f
    private var targetNorm = 0f
    private var currentNorm = 0f
    private var ticking = false

    private val frameTick = object : Runnable {
        override fun run() {
            val view = coverView
            if (view == null || !view.isAttachedToWindow) {
                ticking = false
                return
            }
            currentNorm = CoverParallaxMath.step(currentNorm, targetNorm)
            view.translationX = currentNorm * maxShiftPx
            if (CoverParallaxMath.needsTick(currentNorm, targetNorm)) {
                view.postOnAnimation(this)
            } else {
                ticking = false
            }
        }
    }

    private val listener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val rawX = event.values.getOrNull(0) ?: return
            if (!rawX.isFinite()) return
            val ax = if (usesRawAccel) {
                filteredAccelX = if (!hasBaseline) rawX else filteredAccelX + (rawX - filteredAccelX) * 0.22f
                filteredAccelX
            } else {
                rawX
            }
            if (!hasBaseline) {
                baselineAx = ax
                hasBaseline = true
                targetNorm = 0f
                return
            }
            val nextTarget = CoverParallaxMath.normalizeTilt(ax, baselineAx)
            if (abs(nextTarget - targetNorm) > CoverParallaxMath.SETTLE_EPSILON || CoverParallaxMath.needsTick(currentNorm, nextTarget)) {
                targetNorm = nextTarget
                scheduleTick()
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    private fun isAllowed(): Boolean {
        if (activeSensor == null || !animatorsEnabled()) return false
        if (Build.VERSION.SDK_INT >= 21 && powerManager?.isPowerSaveMode == true) return false
        return true
    }

    private fun scheduleTick() {
        val view = coverView ?: return
        if (!ticking && view.isAttachedToWindow) {
            ticking = true
            view.postOnAnimation(frameTick)
        }
    }

    fun attach(view: View, bookKey: String, active: Boolean) {
        val prev = coverView
        if (prev != null && prev !== view) {
            prev.removeCallbacks(frameTick)
            prev.translationX = 0f
        }
        coverView = view
        if (bookKey != currentBookKey) {
            currentBookKey = bookKey
            hasBaseline = false
            targetNorm = 0f
            currentNorm = 0f
        }
        view.translationX = currentNorm * maxShiftPx
        if (active) {
            register()
            if (CoverParallaxMath.needsTick(currentNorm, targetNorm)) scheduleTick()
        } else {
            unregister()
        }
    }

    fun resume() {
        if (coverView != null) {
            hasBaseline = false
            register()
        }
    }

    fun pause() {
        unregister()
        ticking = false
        coverView?.removeCallbacks(frameTick)
        coverView?.translationX = 0f
        targetNorm = 0f
        currentNorm = 0f
        hasBaseline = false
    }

    fun stop() {
        pause()
        coverView = null
        currentBookKey = ""
    }

    private fun register() {
        if (registered || !isAllowed()) return
        val mgr = sensorManager ?: return
        val sensor = activeSensor ?: return
        registered = runCatching {
            mgr.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        }.getOrDefault(false)
    }

    private fun unregister() {
        if (!registered) return
        registered = false
        runCatching { sensorManager?.unregisterListener(listener) }
    }
}
