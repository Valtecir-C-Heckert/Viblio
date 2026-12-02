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
    fun cropSpecClampsScaleAndOffsetsToImageBounds() {
        val landscape = AvatarImagePrep.clampCropSpec(
            1000,
            500,
            AvatarImagePrep.AvatarCropSpec(scale = 0.5f, normOffsetX = 3f, normOffsetY = 2f),
        )
        assertEquals(1f, landscape.scale, 1e-4f)
        assertEquals(0.5f, landscape.normOffsetX, 1e-4f)
        assertEquals(0f, landscape.normOffsetY, 1e-4f)

        val zoomed = AvatarImagePrep.clampCropSpec(
            600,
            600,
            AvatarImagePrep.AvatarCropSpec(scale = 10f, normOffsetX = -5f, normOffsetY = 5f),
        )
        assertEquals(4f, zoomed.scale, 1e-4f)
        assertEquals(-1.5f, zoomed.normOffsetX, 1e-4f)
        assertEquals(1.5f, zoomed.normOffsetY, 1e-4f)
    }

    @Test
    fun computeCropRectMatchesExactPanAndZoom() {
        // Default centered landscape
        assertEquals(
            AvatarImagePrep.SquareCrop(left = 250, top = 0, side = 500),
            AvatarImagePrep.computeCropRect(1000, 500, AvatarImagePrep.AvatarCropSpec()),
        )
        // Dragged fully right -> left edge of photo inside circle
        assertEquals(
            AvatarImagePrep.SquareCrop(left = 0, top = 0, side = 500),
            AvatarImagePrep.computeCropRect(1000, 500, AvatarImagePrep.AvatarCropSpec(scale = 1f, normOffsetX = 0.5f)),
        )
        // Dragged fully left -> right edge of photo inside circle
        assertEquals(
            AvatarImagePrep.SquareCrop(left = 500, top = 0, side = 500),
            AvatarImagePrep.computeCropRect(1000, 500, AvatarImagePrep.AvatarCropSpec(scale = 1f, normOffsetX = -0.5f)),
        )
        // 2x zoom centered on 800x800 -> 400x400 centered at (200, 200)
        assertEquals(
            AvatarImagePrep.SquareCrop(left = 200, top = 200, side = 400),
            AvatarImagePrep.computeCropRect(800, 800, AvatarImagePrep.AvatarCropSpec(scale = 2f)),
        )
        // 2x zoom dragged to bottom-right corner -> top-left 400x400 of 800x800
        assertEquals(
            AvatarImagePrep.SquareCrop(left = 0, top = 0, side = 400),
            AvatarImagePrep.computeCropRect(800, 800, AvatarImagePrep.AvatarCropSpec(scale = 2f, normOffsetX = 0.5f, normOffsetY = 0.5f)),
        )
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
