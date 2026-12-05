package br.com.viblio.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClubReadingTrackLayoutTest {
    @Test
    fun fractionClampsWithinBookBounds() {
        assertEquals(0f, ClubReadingTrackLayout.fraction(0, 400), 0.0001f)
        assertEquals(0.5f, ClubReadingTrackLayout.fraction(200, 400), 0.0001f)
        assertEquals(1f, ClubReadingTrackLayout.fraction(600, 400), 0.0001f)
        assertEquals(0f, ClubReadingTrackLayout.fraction(-10, 400), 0.0001f)
        assertEquals(0f, ClubReadingTrackLayout.fraction(50, 0), 0.0001f)
    }

    @Test
    fun placesCurrentUserInUpperLaneAndPeersInLowerLaneWithDistinctClusterSlots() {
        val members = listOf(
            ClubTrackMember("A", 100, isMe = false),
            ClubTrackMember("B", 102, isMe = false),
            ClubTrackMember("V", 101, isMe = true),
            ClubTrackMember("C", 360, isMe = false),
        )
        val placed = ClubReadingTrackLayout.place(members, totalPages = 400)
        assertEquals(4, placed.size)
        // Current user sits in the upper lane (-1), never colliding with peers
        assertEquals(-1, placed[2].second)
        // Clustered peers A (25%) and B (25.5%) get distinct slots in the lower lane
        assertTrue(placed[0].second > 0 && placed[1].second > 0)
        assertNotEquals(placed[0].second, placed[1].second)
        // Distant peer C (90%) starts its own cluster slot
        assertEquals(1, placed[3].second)
        assertEquals(0.9f, placed[3].first, 0.0001f)
    }

    @Test
    fun clustersTiedPeersAndFansWithinTrackBounds() {
        val peers = listOf(
            ClubTrackMember("A", 140, isMe = false),
            ClubTrackMember("M", 142, isMe = false),
            ClubTrackMember("L", 300, isMe = false),
        )
        val clusters = ClubReadingTrackLayout.clusterPeers(peers, totalPages = 320, left = 20f, span = 300f, thresholdPx = 16f)
        assertEquals(2, clusters.size)
        assertEquals(2, clusters[0].members.size)
        assertEquals(1, clusters[1].members.size)

        // Fanning at page 0 stays strictly inside [minX..maxX] without clipping off the left edge
        val edgeCenters = ClubReadingTrackLayout.fanCenters(anchorX = 20f, count = 3, stepPx = 15f, minX = 14f, maxX = 326f)
        assertEquals(3, edgeCenters.size)
        assertEquals(14f, edgeCenters[0], 0.001f)
        assertEquals(29f, edgeCenters[1], 0.001f)
        assertEquals(44f, edgeCenters[2], 0.001f)
    }

    @Test
    fun interpolatedPageMovesOnlyChangedMembers() {
        // Unchanged member remains completely stationary for any t
        assertEquals(120f, ClubReadingTrackLayout.interpolatedPage(120L, 120L, 0f), 0.001f)
        assertEquals(120f, ClubReadingTrackLayout.interpolatedPage(120L, 120L, 0.5f), 0.001f)
        assertEquals(120f, ClubReadingTrackLayout.interpolatedPage(120L, 120L, 1f), 0.001f)

        // Changed member glides smoothly from previousPage -> page
        assertEquals(100f, ClubReadingTrackLayout.interpolatedPage(100L, 180L, 0f), 0.001f)
        assertEquals(140f, ClubReadingTrackLayout.interpolatedPage(100L, 180L, 0.5f), 0.001f)
        assertEquals(180f, ClubReadingTrackLayout.interpolatedPage(100L, 180L, 1f), 0.001f)

        // Backward page correction also interpolates smoothly
        assertEquals(160f, ClubReadingTrackLayout.interpolatedPage(200L, 120L, 0.5f), 0.001f)
    }

    @Test
    fun clusterPeersAtTracksMovingPeerWithoutDisturbingStaticPeer() {
        val staticPeer = ClubTrackMember("S", page = 200, isMe = false, previousPage = 200)
        val movingPeer = ClubTrackMember("M", page = 200, isMe = false, previousPage = 40)
        val atStart = ClubReadingTrackLayout.clusterPeersAt(
            peers = listOf(staticPeer, movingPeer),
            totalPages = 400,
            left = 0f,
            span = 400f,
            thresholdPx = 16f,
        ) { p -> ClubReadingTrackLayout.interpolatedPage(p.previousPage, p.page, 0f) }
        assertEquals(2, atStart.size)
        assertEquals(40f, atStart[0].anchorX, 0.01f)
        assertEquals(200f, atStart[1].anchorX, 0.01f)

        val atEnd = ClubReadingTrackLayout.clusterPeersAt(
            peers = listOf(staticPeer, movingPeer),
            totalPages = 400,
            left = 0f,
            span = 400f,
            thresholdPx = 16f,
        ) { p -> ClubReadingTrackLayout.interpolatedPage(p.previousPage, p.page, 1f) }
        assertEquals(1, atEnd.size)
        assertEquals(2, atEnd[0].members.size)
        assertEquals(200f, atEnd[0].anchorX, 0.01f)
    }
}
