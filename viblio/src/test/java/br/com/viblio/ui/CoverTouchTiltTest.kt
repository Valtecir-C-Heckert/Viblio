package br.com.viblio.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverTouchTiltTest {
    @Test
    fun zeroDragReturnsNeutralPose() {
        val pose = CoverTouchTiltMath.compute(0f, 0f, 180f)
        assertEquals(0f, pose.rotationY, 0.0001f)
        assertEquals(0f, pose.rotationX, 0.0001f)
        assertEquals(0f, pose.shiftXDp, 0.0001f)
        assertEquals(0f, pose.shiftYDp, 0.0001f)
    }

    @Test
    fun dragMapsSymmetricallyAndClampsToSubtleBounds() {
        val right = CoverTouchTiltMath.compute(90f, 0f, 180f)
        val left = CoverTouchTiltMath.compute(-90f, 0f, 180f)
        assertEquals(CoverTouchTiltMath.MAX_ROTATION_Y_DEG * 0.5f, right.rotationY, 0.001f)
        assertEquals(-right.rotationY, left.rotationY, 0.001f)
        assertTrue(right.shiftXDp > 0f && left.shiftXDp < 0f)

        val clamped = CoverTouchTiltMath.compute(999f, -999f, 180f)
        assertEquals(CoverTouchTiltMath.MAX_ROTATION_Y_DEG, clamped.rotationY, 0.001f)
        assertEquals(CoverTouchTiltMath.MAX_ROTATION_X_DEG, clamped.rotationX, 0.001f)
        assertEquals(CoverTouchTiltMath.MAX_SHIFT_X_DP, clamped.shiftXDp, 0.001f)
        assertEquals(-CoverTouchTiltMath.MAX_SHIFT_Y_DP, clamped.shiftYDp, 0.001f)
    }

    @Test
    fun invalidInputsReturnNeutralPoseSafely() {
        val nan = CoverTouchTiltMath.compute(Float.NaN, 10f, 180f)
        assertEquals(0f, nan.rotationY, 0.0001f)
        val zeroMax = CoverTouchTiltMath.compute(50f, 50f, 0f)
        assertEquals(0f, zeroMax.rotationY, 0.0001f)
    }
}
