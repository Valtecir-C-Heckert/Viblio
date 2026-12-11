package br.com.viblio.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverParallaxMathTest {
    @Test
    fun deadZoneIgnoresTinyMicroJitterAroundBaseline() {
        assertEquals(0f, CoverParallaxMath.normalizeTilt(1.20f, 1.20f), 0.0001f)
        assertEquals(0f, CoverParallaxMath.normalizeTilt(1.28f, 1.20f), 0.0001f)
        assertEquals(0f, CoverParallaxMath.normalizeTilt(1.12f, 1.20f), 0.0001f)
    }

    @Test
    fun tiltingRightShiftsPositiveAndTiltingLeftShiftsNegativeWithinBounds() {
        // Tilting right edge down yields negative ax relative to baseline -> positive shift right
        val rightShift = CoverParallaxMath.normalizeTilt(-2.0f, 0f)
        assertTrue("Expected positive shift when tilting right, got $rightShift", rightShift > 0.3f && rightShift <= 1f)

        // Tilting left edge down yields positive ax relative to baseline -> negative shift left
        val leftShift = CoverParallaxMath.normalizeTilt(2.0f, 0f)
        assertTrue("Expected negative shift when tilting left, got $leftShift", leftShift < -0.3f && leftShift >= -1f)

        // Extreme tilt clamps cleanly to [-1, 1]
        assertEquals(1f, CoverParallaxMath.normalizeTilt(-9.8f, 0f), 0.0001f)
        assertEquals(-1f, CoverParallaxMath.normalizeTilt(9.8f, 0f), 0.0001f)
    }

    @Test
    fun baselineCalibrationCentersAtArbitraryHoldingAngle() {
        // Holding phone tilted at ax = -2.5 (e.g. lying on side) is centered at 0
        assertEquals(0f, CoverParallaxMath.normalizeTilt(-2.5f, -2.5f), 0.0001f)
        val delta = CoverParallaxMath.normalizeTilt(-4.5f, -2.5f)
        assertTrue("Relative tilt from angled baseline should shift right, got $delta", delta > 0.3f)
    }

    @Test
    fun dampingConvergesAndStopsTickingWhenSettled() {
        var cur = 0f
        val target = 0.8f
        repeat(120) { cur = CoverParallaxMath.step(cur, target) }
        assertEquals(target, cur, 0.0001f)
        assertFalse(CoverParallaxMath.needsTick(cur, target))
    }

    @Test
    fun nonFiniteSensorValuesReturnZeroSafely() {
        assertEquals(0f, CoverParallaxMath.normalizeTilt(Float.NaN, 0f), 0.0001f)
        assertEquals(0f, CoverParallaxMath.normalizeTilt(Float.POSITIVE_INFINITY, 0f), 0.0001f)
    }
}
