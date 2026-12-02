package br.com.viblio.account

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream

class AvatarImagePrepTest {
    @Test
    fun sampleSizeHalvesUntilWithinTarget() {
        assertEquals(1, AvatarImagePrep.computeSampleSize(800, 600, 1024))
        assertEquals(1, AvatarImagePrep.computeSampleSize(1800, 1200, 1024))
        assertEquals(2, AvatarImagePrep.computeSampleSize(2400, 1600, 1024))
        assertEquals(4, AvatarImagePrep.computeSampleSize(4096, 3072, 1024))
        assertEquals(1, AvatarImagePrep.computeSampleSize(0, 0, 1024))
    }

    @Test
    fun targetDimensionsPreserveAspectRatio() {
        assertEquals(800 to 600, AvatarImagePrep.computeTargetDimensions(800, 600, 1024))
        assertEquals(1024 to 768, AvatarImagePrep.computeTargetDimensions(4000, 3000, 1024))
        assertEquals(512 to 1024, AvatarImagePrep.computeTargetDimensions(2000, 4000, 1024))
    }

    @Test
    fun squareCropCentersSmallerDimension() {
        assertEquals(AvatarImagePrep.SquareCrop(left = 200, top = 0, side = 600), AvatarImagePrep.computeSquareCrop(1000, 600))
        assertEquals(AvatarImagePrep.SquareCrop(left = 0, top = 150, side = 500), AvatarImagePrep.computeSquareCrop(500, 800))
        assertEquals(AvatarImagePrep.SquareCrop(left = 0, top = 0, side = 400), AvatarImagePrep.computeSquareCrop(400, 400))
    }

    @Test
    fun outputSideClampsBetweenMinAndMax() {
        assertEquals(64, AvatarImagePrep.computeOutputSide(10))
        assertEquals(256, AvatarImagePrep.computeOutputSide(256))
        assertEquals(512, AvatarImagePrep.computeOutputSide(1400))
    }

    @Test
    fun boundedReaderRejectsEmptyAndOversizedStreams() {
        assertNull(AvatarImagePrep.readBoundedBytes(ByteArrayInputStream(ByteArray(0)), maxBytes = 1024))
        val exact = ByteArray(128) { it.toByte() }
        assertArrayEquals(exact, AvatarImagePrep.readBoundedBytes(ByteArrayInputStream(exact), maxBytes = 128))
        val over = ByteArray(129) { 1 }
        assertNull(AvatarImagePrep.readBoundedBytes(ByteArrayInputStream(over), maxBytes = 128))
    }
}
