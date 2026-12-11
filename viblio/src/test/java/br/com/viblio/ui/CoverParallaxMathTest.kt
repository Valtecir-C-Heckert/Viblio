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
        assertEquals(0f, CoverParallaxMath.normalizePitch(6.95f, 6.90f), 0.0001f)
    }

    @Test
    fun tiltingRightAndLeftAndPitchingMapCleanlyWithinBounds() {
        val rightTilt = CoverParallaxMath.normalizeTilt(-2.0f, 0f)
        assertTrue("Expected positive Y tilt when tilting right, got $rightTilt", rightTilt > 0.3f && rightTilt <= 1f)

        val leftTilt = CoverParallaxMath.normalizeTilt(2.0f, 0f)
        assertTrue("Expected negative Y tilt when tilting left, got $leftTilt", leftTilt < -0.3f && leftTilt >= -1f)

        val pitchBack = CoverParallaxMath.normalizePitch(4.5f, 7.0f)
        assertTrue("Expected positive X pitch when tilting top back, got $pitchBack", pitchBack > 0.3f && pitchBack <= 1f)

        assertEquals(1f, CoverParallaxMath.normalizeTilt(-9.8f, 0f), 0.0001f)
        assertEquals(-1f, CoverParallaxMath.normalizeTilt(9.8f, 0f), 0.0001f)
    }

    @Test
    fun baselineCalibrationCentersAtArbitraryHoldingAngle() {
        assertEquals(0f, CoverParallaxMath.normalizeTilt(-2.5f, -2.5f), 0.0001f)
        assertEquals(0f, CoverParallaxMath.normalizePitch(5.0f, 5.0f), 0.0001f)
        val delta = CoverParallaxMath.normalizeTilt(-4.5f, -2.5f)
        assertTrue("Relative tilt from angled baseline should tilt right, got $delta", delta > 0.3f)
    }

    @Test
    fun dampingConvergesAndStopsTickingWhenSettled() {
        var cx = 0f
        var cy = 0f
        val tx = 0.8f
        val ty = -0.5f
        repeat(120) {
            cx = CoverParallaxMath.step(cx, tx)
            cy = CoverParallaxMath.step(cy, ty)
        }
        assertEquals(tx, cx, 0.0001f)
        assertEquals(ty, cy, 0.0001f)
        assertFalse(CoverParallaxMath.needsTick(cx, tx, cy, ty))
    }

    @Test
    fun nonFiniteSensorValuesReturnZeroSafely() {
        assertEquals(0f, CoverParallaxMath.normalizeTilt(Float.NaN, 0f), 0.0001f)
        assertEquals(0f, CoverParallaxMath.normalizePitch(Float.POSITIVE_INFINITY, 0f), 0.0001f)
    }
}
