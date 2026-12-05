package br.com.viblio.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class OrganicWaveGeometryTest {
    @Test
    fun outerRadiusStartsBeforeScreenAndCoversBottomRightAtCompletion() {
        val w = 1080f
        val h = 2400f
        val diag = hypot(w.toDouble(), h.toDouble()).toFloat()

        // At t = 0 the leading wave edge has not swept into the screen yet
        val r0 = OrganicWaveGeometry.outerRadius(w, h, 0.78f, 0f)
        assertTrue("Expected wave to start behind origin, got $r0", r0 <= 0f)

        // At t = 1 the leading edge has cleared the entire screen diagonal
        val r1 = OrganicWaveGeometry.outerRadius(w, h, 0.78f, 1f)
        assertTrue("Expected wave to cover diagonal $diag, got $r1", r1 > diag * 1.15f)
    }

    @Test
    fun waveFrontUndulatesAcrossAnglesInsteadOfBeingAStraightLine() {
        val w = 1080f
        val h = 2400f
        val samples = (0..12).map { i ->
            val theta = (i / 12f) * (Math.PI * 0.5).toFloat()
            OrganicWaveGeometry.outerRadius(w, h, theta, 0.5f)
        }
        val spread = samples.max() - samples.min()
        assertTrue("Expected noticeable organic wave undulation (> 60px), got $spread", spread > 60f)
    }

    @Test
    fun alphaEnvelopeStartsAndEndsAtZeroAndPeaksInMiddle() {
        assertEquals(0f, OrganicWaveGeometry.alphaEnvelope(0f), 0.0001f)
        assertEquals(1f, OrganicWaveGeometry.alphaEnvelope(0.5f), 0.0001f)
        assertEquals(0f, OrganicWaveGeometry.alphaEnvelope(1f), 0.0001f)
    }

    @Test
    fun socialCacheTrackPagesFirstReadIsNullAndEvictsOldestBeyondBound() {
        assertNull(SocialCache.readTrackPagesFrom(null, "club1:round1"))

        var root = SocialCache.writeTrackPagesTo(null, "c1:r1", mapOf("ana" to 40L, "bruno" to 90L), maxKeys = 2)
        assertEquals(mapOf("ana" to 40L, "bruno" to 90L), SocialCache.readTrackPagesFrom(root, "c1:r1"))

        root = SocialCache.writeTrackPagesTo(root, "c2:r1", mapOf("ana" to 10L), maxKeys = 2)
        root = SocialCache.writeTrackPagesTo(root, "c3:r1", mapOf("ana" to 20L), maxKeys = 2)

        assertNull("Oldest track key should be evicted when maxKeys is exceeded", SocialCache.readTrackPagesFrom(root, "c1:r1"))
        assertEquals(mapOf("ana" to 10L), SocialCache.readTrackPagesFrom(root, "c2:r1"))
        assertEquals(mapOf("ana" to 20L), SocialCache.readTrackPagesFrom(root, "c3:r1"))
    }
}
