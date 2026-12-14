package br.com.viblio.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClubChatPolicyTest {
    @Test
    fun chatOptionsButtonVisibleOnlyForAdminsInActiveRounds() {
        assertTrue(ClubChatPolicy.showChatOptionsButton("admin", "reading"))
        assertTrue(ClubChatPolicy.showChatOptionsButton("admin", "voting"))
        assertFalse(ClubChatPolicy.showChatOptionsButton("admin", "completed"))
        assertFalse(ClubChatPolicy.showChatOptionsButton("member", "reading"))
        assertFalse(ClubChatPolicy.showChatOptionsButton("", "reading"))
    }

    @Test
    fun adminCanEnterAndPostInBlockedOrScheduledStagesWhileMemberCannot() {
        assertTrue(ClubChatPolicy.canEnterStage("admin", isOpen = false))
        assertTrue(ClubChatPolicy.canPostInStage("admin", isOpen = false))
        assertTrue(ClubChatPolicy.canEnterStage("admin", isOpen = true))
        assertTrue(ClubChatPolicy.canPostInStage("admin", isOpen = true))

        assertFalse(ClubChatPolicy.canEnterStage("member", isOpen = false))
        assertFalse(ClubChatPolicy.canPostInStage("member", isOpen = false))
        assertTrue(ClubChatPolicy.canEnterStage("member", isOpen = true))
        assertTrue(ClubChatPolicy.canPostInStage("member", isOpen = true))
    }

    @Test
    fun chatOptionLabelsContainOnlyChatActionsAndToggleLockState() {
        val openMenu = ClubChatPolicy.chatOptionLabels(isOpen = true)
        assertEquals(
            listOf(
                ClubChatPolicy.OPTION_LOCK,
                ClubChatPolicy.OPTION_EDIT_STAGE,
                ClubChatPolicy.OPTION_WHO_REACHED,
                ClubChatPolicy.OPTION_CLEAR_MESSAGES,
                ClubChatPolicy.OPTION_DELETE_STAGE,
            ),
            openMenu,
        )
        assertFalse(openMenu.any { it.contains("clube", ignoreCase = true) || it.contains("Histórico", ignoreCase = true) })

        val lockedMenu = ClubChatPolicy.chatOptionLabels(isOpen = false)
        assertEquals(ClubChatPolicy.OPTION_UNLOCK, lockedMenu.first())
        assertEquals(5, lockedMenu.size)
    }

    @Test
    fun statusSuffixAndBadgeDistinguishOpenLockedAndScheduled() {
        assertEquals(" · ● Ao vivo", ClubChatPolicy.stageStatusSuffix(isOpen = true, isLocked = false))
        assertEquals(" · Bloqueada", ClubChatPolicy.stageStatusSuffix(isOpen = false, isLocked = true))
        assertEquals(" · Agendada", ClubChatPolicy.stageStatusSuffix(isOpen = false, isLocked = false))

        assertEquals("● Aberta", ClubChatPolicy.stageBadgeLabel(isOpen = true, isLocked = false, gallery = true))
        assertEquals("Bloqueada", ClubChatPolicy.stageBadgeLabel(isOpen = false, isLocked = true, gallery = true))
        assertEquals("Agendada", ClubChatPolicy.stageBadgeLabel(isOpen = false, isLocked = false, gallery = true))
    }

    @Test
    fun partitionStageProgressOrdersReachedAndPendingCorrectly() {
        val (reached, pending) = ClubChatPolicy.partitionStageProgress(
            members = listOf(
                "carlos" to 40L,
                "ana" to 120L,
                "bruno" to 100L,
                "diego" to 85L,
            ),
            pageLimit = 100L,
        )
        assertEquals(listOf("ana", "bruno"), reached.map { it.username })
        assertTrue(reached.all { it.reached && it.remainingPages == 0L })

        assertEquals(listOf("diego", "carlos"), pending.map { it.username })
        assertEquals(listOf(15L, 60L), pending.map { it.remainingPages })
    }
}
