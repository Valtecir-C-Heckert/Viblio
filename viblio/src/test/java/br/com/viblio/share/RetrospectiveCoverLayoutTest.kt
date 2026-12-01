package br.com.viblio.share

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RetrospectiveCoverLayoutTest {
    @Test
    fun includesAllCoversWithoutTruncationAcrossCounts() {
        val areaWidth = 936f
        for (count in listOf(1, 2, 3, 4, 5, 8, 12, 13, 24, 37, 48)) {
            val plan = RetrospectiveCoverLayout.compute(count, areaWidth, stories = true)
            assertEquals("Expected all $count covers to be laid out", count, plan.slots.size)
            assertEquals((0 until count).toList(), plan.slots.map { it.bookIndex })
            assertTrue("Expected positive layout height for $count", plan.totalHeight > 0f)
            plan.slots.forEach { slot ->
                assertTrue("Left in bounds", slot.left >= -0.5f)
                assertTrue("Right in bounds", slot.right <= areaWidth + 0.5f)
                assertTrue("Positive width", slot.right > slot.left)
                assertTrue("Positive height", slot.bottom > slot.top)
            }
        }
    }

    @Test
    fun selectsHeroForSmallAndMediumAndAdaptiveGridForLargeLibraries() {
        val small = RetrospectiveCoverLayout.compute(4, 936f, stories = true)
        assertTrue(small.usesHero)
        assertTrue(small.slots.first().isHero)

        val medium = RetrospectiveCoverLayout.compute(12, 936f, stories = true)
        assertTrue(medium.usesHero)
        assertEquals(4, medium.gridColumns)

        val grid20 = RetrospectiveCoverLayout.compute(18, 936f, stories = true)
        assertFalse(grid20.usesHero)
        assertEquals(5, grid20.gridColumns)

        val grid24 = RetrospectiveCoverLayout.compute(24, 936f, stories = true)
        assertFalse(grid24.usesHero)
        assertEquals(6, grid24.gridColumns)

        val grid48 = RetrospectiveCoverLayout.compute(48, 936f, stories = true)
        assertFalse(grid48.usesHero)
        assertEquals(7, grid48.gridColumns)
    }

    @Test
    fun emptyBookListReturnsEmptyPlanSafely() {
        val plan = RetrospectiveCoverLayout.compute(0, 936f)
        assertTrue(plan.slots.isEmpty())
        assertFalse(plan.usesHero)
    }
}
