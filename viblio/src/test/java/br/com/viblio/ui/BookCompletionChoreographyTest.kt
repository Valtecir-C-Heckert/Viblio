package br.com.viblio.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BookCompletionChoreographyTest {
    @Test
    fun startDelayIsShortWhenAlreadyNearTopAndBoundedWhenScrolledDown() {
        assertEquals(BookCompletionChoreography.MIN_TOP_DELAY_MS, BookCompletionChoreography.startDelayMs(0, 3f))
        assertEquals(BookCompletionChoreography.MIN_TOP_DELAY_MS, BookCompletionChoreography.startDelayMs(-20, 3f))
        assertEquals(BookCompletionChoreography.MIN_TOP_DELAY_MS, BookCompletionChoreography.startDelayMs(72, 3f)) // 24dp
        assertEquals(BookCompletionChoreography.MIN_TOP_DELAY_MS, BookCompletionChoreography.startDelayMs(200, Float.NaN))

        val mid = BookCompletionChoreography.startDelayMs(450, 3f) // 150dp
        assertTrue(mid in BookCompletionChoreography.MIN_SCROLL_DELAY_MS..BookCompletionChoreography.MAX_SCROLL_DELAY_MS)

        val far = BookCompletionChoreography.startDelayMs(4000, 3f)
        assertEquals(BookCompletionChoreography.MAX_SCROLL_DELAY_MS, far)
        assertTrue(far >= mid)
    }

    @Test
    fun starWavePulseSweepsLeftToRightAndRestsAtZero() {
        for (i in 0..4) {
            assertEquals(0f, BookCompletionChoreography.starWavePulse(0f, i), 1e-4f)
            assertEquals(0f, BookCompletionChoreography.starWavePulse(1f, i), 1e-4f)
            assertEquals(0f, BookCompletionChoreography.starWavePulse(Float.NaN, i), 1e-4f)
        }
        // Star 0 peaks before Star 2 which peaks before Star 4
        assertTrue(BookCompletionChoreography.starWavePulse(0.22f, 0) > 0.95f)
        assertEquals(0f, BookCompletionChoreography.starWavePulse(0.22f, 4), 1e-4f)

        assertTrue(BookCompletionChoreography.starWavePulse(0.50f, 2) > 0.95f)
        assertTrue(BookCompletionChoreography.starWavePulse(0.78f, 4) > 0.95f)
        assertEquals(0f, BookCompletionChoreography.starWavePulse(0.78f, 0), 1e-4f)

        // Out-of-range star index stays safely 0
        assertEquals(0f, BookCompletionChoreography.starWavePulse(0.5f, -1), 1e-4f)
        assertEquals(0f, BookCompletionChoreography.starWavePulse(0.5f, 5), 1e-4f)
    }

    @Test
    fun ribbonSwingDampsAndReturnsToZero() {
        assertEquals(0f, BookCompletionChoreography.ribbonSwingDeg(0f), 1e-4f)
        assertEquals(0f, BookCompletionChoreography.ribbonSwingDeg(1f), 1e-4f)
        assertEquals(0f, BookCompletionChoreography.ribbonSwingDeg(Float.NaN), 1e-4f)

        val peak1 = BookCompletionChoreography.ribbonSwingDeg(0.42f)
        val peak2 = BookCompletionChoreography.ribbonSwingDeg(0.64f)
        val peak3 = BookCompletionChoreography.ribbonSwingDeg(0.82f)
        assertTrue(peak1 < -4.0f)
        assertTrue(peak2 > 2.0f)
        assertTrue(peak3 < -0.8f)
        assertTrue(kotlin.math.abs(peak1) > kotlin.math.abs(peak2))
        assertTrue(kotlin.math.abs(peak2) > kotlin.math.abs(peak3))
    }
}
