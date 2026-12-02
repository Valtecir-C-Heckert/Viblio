package br.com.viblio.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClubMessageGestureTest {
    @Test
    fun horizontalLockPrefersRightwardSwipeOverVerticalScroll() {
        val slop = 24f
        assertTrue(ClubMessageGestureMath.shouldLockHorizontalSwipe(dx = 40f, dy = 8f, touchSlop = slop))
        assertFalse(ClubMessageGestureMath.shouldLockHorizontalSwipe(dx = -40f, dy = 0f, touchSlop = slop))
        assertFalse(ClubMessageGestureMath.shouldLockHorizontalSwipe(dx = 15f, dy = 2f, touchSlop = slop))
        assertFalse(ClubMessageGestureMath.shouldLockHorizontalSwipe(dx = 32f, dy = 30f, touchSlop = slop))
    }

    @Test
    fun dampedTranslationCapsAtMaxDragAndReportsProgress() {
        val maxDrag = 180f
        val trigger = 120f
        assertEquals(0f, ClubMessageGestureMath.dampedTranslation(-10f, maxDrag), 0.001f)
        val mid = ClubMessageGestureMath.dampedTranslation(100f, maxDrag)
        assertTrue(mid > 0f && mid < maxDrag)
        val huge = ClubMessageGestureMath.dampedTranslation(900f, maxDrag)
        assertEquals(maxDrag, huge, 0.001f)
        assertTrue(ClubMessageGestureMath.crossedTrigger(huge, trigger))
        assertEquals(1f, ClubMessageGestureMath.replyProgress(huge, trigger), 0.001f)
        assertFalse(ClubMessageGestureMath.crossedTrigger(trigger - 1f, trigger))
    }

    @Test
    fun clubReactionOrderHasAll16DistinctEmojis() {
        assertEquals(16, FeedGrouping.CLUB_REACTION_ORDER.size)
        assertEquals(16, FeedGrouping.CLUB_REACTION_ORDER.distinct().size)
        val rendered = FeedGrouping.CLUB_REACTION_ORDER.map(FeedGrouping::reactionEmoji)
        assertEquals(16, rendered.distinct().size)
    }
}
