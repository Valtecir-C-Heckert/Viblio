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

/** Pure-Kotlin math for subtle 3D perspective book cover tilt (JVM unit-testable). */
object CoverParallaxMath {
    const val MAX_ROTATION_Y_DEG = 16.5f
    const val MAX_ROTATION_X_DEG = 9.0f
    const val TILT_RANGE_X_MS2 = 3.0f
    const val TILT_RANGE_Y_MS2 = 3.2f
    const val DEAD_ZONE = 0.03f
    const val DAMPING = 0.14f
    const val SETTLE_EPSILON = 0.0025f

    /**
     * Converts a gravity axis reading [value] relative to the holding [baseline]
     * into a smooth normalized tilt in [-1f, 1f] with dead zone and gentle ease-out clamp.
     */
    fun normalizeAxis(value: Float, baseline: Float, rangeMs2: Float = TILT_RANGE_X_MS2): Float {
        if (!value.isFinite() || !baseline.isFinite() || rangeMs2 <= 0f) return 0f
        val raw = (-(value - baseline) / rangeMs2).coerceIn(-1f, 1f)
        val mag = abs(raw)
        if (mag <= DEAD_ZONE) return 0f
        val rescaled = ((mag - DEAD_ZONE) / (1f - DEAD_ZONE)).coerceIn(0f, 1f)
        val curved = 1f - (1f - rescaled) * (1f - rescaled)
        return sign(raw) * curved
    }

    /** Horizontal tilt normalization (portrait X gravity axis -> rotationY). */
    fun normalizeTilt(ax: Float, baselineAx: Float): Float =
        normalizeAxis(ax, baselineAx, TILT_RANGE_X_MS2)

    /** Vertical pitch normalization (portrait Y gravity axis -> rotationX). */
    fun normalizePitch(ay: Float, baselineAy: Float): Float =
        normalizeAxis(ay, baselineAy, TILT_RANGE_Y_MS2)

    /** Low-pass damped step; snaps cleanly to [target] once within [SETTLE_EPSILON] so GPU stops redrawing. */
    fun step(current: Float, target: Float, alpha: Float = DAMPING): Float {
        if (abs(target - current) <= SETTLE_EPSILON) return target
        return current + (target - current) * alpha.coerceIn(0.01f, 1f)
    }

    /** Returns true when either 3D axis still needs another vsync tick to settle. */
    fun needsTick(currentX: Float, targetX: Float, currentY: Float = 0f, targetY: Float = 0f): Boolean =
        abs(targetX - currentX) > SETTLE_EPSILON || abs(targetY - currentY) > SETTLE_EPSILON
}

/**
 * Battery-friendly, sensor-driven 3D perspective tilt for the opened book cover card:
 * - Pivots cleanly in 3D perspective (rotationY / rotationX with crisp 3D cameraDistance,
 *   zero sideways drift and zero artificial sheen).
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
    // 950*density gives crisp, clearly visible 3D card perspective (~25% closer than Android's 1280*density default).
    private val cameraDistancePx = 950f * activity.resources.displayMetrics.density

    private var coverView: View? = null
    private var currentBookKey: String = ""
    private var registered = false
    private var hasBaseline = false
    private var baselineAx = 0f
    private var baselineAy = 0f
    private var filteredAx = 0f
    private var filteredAy = 0f
    private var targetX = 0f
    private var targetY = 0f
    private var currentX = 0f
    private var currentY = 0f
    private var ticking = false

    private val frameTick = object : Runnable {
        override fun run() {
            val view = coverView
            if (view == null || !view.isAttachedToWindow) {
                ticking = false
                return
            }
            currentX = CoverParallaxMath.step(currentX, targetX)
            currentY = CoverParallaxMath.step(currentY, targetY)
            applyTransform(view)
            if (CoverParallaxMath.needsTick(currentX, targetX, currentY, targetY)) {
                view.postOnAnimation(this)
            } else {
                ticking = false
            }
        }
    }

    private val listener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val rawX = event.values.getOrNull(0) ?: return
            val rawY = event.values.getOrNull(1) ?: return
            if (!rawX.isFinite() || !rawY.isFinite()) return
            val ax: Float
            val ay: Float
            if (usesRawAccel) {
                if (!hasBaseline) {
                    filteredAx = rawX
                    filteredAy = rawY
                } else {
                    filteredAx += (rawX - filteredAx) * 0.22f
                    filteredAy += (rawY - filteredAy) * 0.22f
                }
                ax = filteredAx
                ay = filteredAy
            } else {
                ax = rawX
                ay = rawY
            }
            if (!hasBaseline) {
                baselineAx = ax
                baselineAy = ay
                hasBaseline = true
                targetX = 0f
                targetY = 0f
                return
            }
            val nextX = CoverParallaxMath.normalizeTilt(ax, baselineAx)
            val nextY = CoverParallaxMath.normalizePitch(ay, baselineAy)
            if (
                abs(nextX - targetX) > CoverParallaxMath.SETTLE_EPSILON ||
                abs(nextY - targetY) > CoverParallaxMath.SETTLE_EPSILON ||
                CoverParallaxMath.needsTick(currentX, nextX, currentY, nextY)
            ) {
                targetX = nextX
                targetY = nextY
                scheduleTick()
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    private fun applyTransform(view: View) {
        view.translationX = 0f
        view.rotationY = currentX * CoverParallaxMath.MAX_ROTATION_Y_DEG
        view.rotationX = currentY * CoverParallaxMath.MAX_ROTATION_X_DEG
    }

    private fun resetTransform(view: View) {
        view.translationX = 0f
        view.rotationY = 0f
        view.rotationX = 0f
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
            resetTransform(prev)
        }
        coverView = view
        view.cameraDistance = cameraDistancePx
        if (bookKey != currentBookKey) {
            currentBookKey = bookKey
            hasBaseline = false
            targetX = 0f
            targetY = 0f
            currentX = 0f
            currentY = 0f
        }
        applyTransform(view)
        if (active) {
            register()
            if (CoverParallaxMath.needsTick(currentX, targetX, currentY, targetY)) scheduleTick()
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
        coverView?.let {
            it.removeCallbacks(frameTick)
            resetTransform(it)
        }
        targetX = 0f
        targetY = 0f
        currentX = 0f
        currentY = 0f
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
