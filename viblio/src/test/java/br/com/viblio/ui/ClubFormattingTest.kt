package br.com.viblio.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ClubFormattingTest {
    @Test
    fun filledTicksClampsAndRounds() {
        assertEquals(0, ClubFormatting.filledTicks(-10))
        assertEquals(0, ClubFormatting.filledTicks(0))
        assertEquals(12, ClubFormatting.filledTicks(50))
        assertEquals(24, ClubFormatting.filledTicks(100))
        assertEquals(24, ClubFormatting.filledTicks(150))
    }

    @Test
    fun remainingLabelHandlesStatesAndPluralization() {
        assertEquals("Encerrada", ClubFormatting.remainingLabel("completed", 86400000L * 5))
        assertEquals("Prazo encerrado", ClubFormatting.remainingLabel("reading", 0L))
        assertEquals("Prazo encerrado", ClubFormatting.remainingLabel("reading", -1000L))
        assertEquals("1 dia", ClubFormatting.remainingLabel("reading", 3600_000L))
        assertEquals("3 dias", ClubFormatting.remainingLabel("reading", 86400000L * 2 + 1000L))
    }

    @Test
    fun voteShareAndCounts() {
        assertEquals(0, ClubFormatting.voteShare(0, 0))
        assertEquals(0, ClubFormatting.voteShare(0, 5))
        assertEquals(67, ClubFormatting.voteShare(2, 3))
        assertEquals(100, ClubFormatting.voteShare(5, 5))
        assertEquals("1 nova", ClubFormatting.countLabel(1, "nova", "novas"))
        assertEquals("6 novas", ClubFormatting.countLabel(6, "nova", "novas"))
    }

    @Test
    fun activeStageSelectsLatestOpenOrFirstScheduled() {
        assertEquals(-1, ClubFormatting.activeStageIndex(emptyList()))
        assertEquals(0, ClubFormatting.activeStageIndex(listOf(false, false)))
        assertEquals(1, ClubFormatting.activeStageIndex(listOf(true, true, false)))
        assertEquals(2, ClubFormatting.activeStageIndex(listOf(true, true, true)))
    }

    @Test
    fun monogramHandlesClubNamesAndUsernames() {
        assertEquals("CA", ClubFormatting.monogram("Clube Aurora"))
        assertEquals("A", ClubFormatting.monogram("alice", 1))
        assertEquals("AL", ClubFormatting.monogram("alice", 2))
        assertEquals("?", ClubFormatting.monogram("   "))
    }

    @Test
    fun computesNextGoalRemainingPagesAndConciseLabels() {
        val stages = listOf(100L, 200L, 300L)
        assertEquals(38L, ClubFormatting.nextGoalRemainingPages(62L, 343L, stages))
        assertEquals("Faltam 38 páginas", ClubFormatting.nextGoalLabel(62L, 343L, stages))
        assertEquals("Faltam 100 páginas", ClubFormatting.nextGoalLabel(100L, 343L, stages))
        assertEquals("Falta 1 página", ClubFormatting.nextGoalLabel(199L, 343L, stages))
        // Past last stage falls back to book completion
        assertEquals(33L, ClubFormatting.nextGoalRemainingPages(310L, 343L, stages))
        assertEquals("Faltam 33 páginas", ClubFormatting.nextGoalLabel(310L, 343L, stages))
        // Completed book
        assertEquals("Leitura concluída ✓", ClubFormatting.nextGoalLabel(343L, 343L, stages))
        // No stages defined
        assertEquals("Faltam 213 páginas", ClubFormatting.nextGoalLabel(130L, 343L, emptyList()))
        // Per-stage label
        assertEquals("✓ chegou", ClubFormatting.stageProgressLabel(130L, 100L))
        assertEquals("falta 1 pág", ClubFormatting.stageProgressLabel(199L, 200L))
        assertEquals("faltam 70 págs", ClubFormatting.stageProgressLabel(130L, 200L))
    }

    @Test
    fun formatsStageScheduleAndCommentsNaturallyWithoutDots() {
        val utc = java.util.TimeZone.getTimeZone("UTC")
        val calZero = java.util.Calendar.getInstance(utc).apply {
            clear()
            set(2026, java.util.Calendar.DECEMBER, 3, 23, 0, 0)
        }
        val calHalf = java.util.Calendar.getInstance(utc).apply {
            clear()
            set(2026, java.util.Calendar.DECEMBER, 3, 23, 30, 0)
        }
        assertEquals("03/12 às 23h", ClubFormatting.formatStageSchedule(calZero.timeInMillis, utc))
        assertEquals("03/12 às 23h30", ClubFormatting.formatStageSchedule(calHalf.timeInMillis, utc))
        assertEquals("", ClubFormatting.formatStageSchedule(0L, utc))

        assertEquals("", ClubFormatting.stageCommentsSummary(0L, 0L))
        assertEquals("2 comentários", ClubFormatting.stageCommentsSummary(2L, 0L))
        assertEquals("2 comentários (1 nova)", ClubFormatting.stageCommentsSummary(2L, 1L))
        assertEquals("Conversa ›", ClubFormatting.pastStageCommentsLabel(0L, 0L))
        assertEquals("5 comentários ›", ClubFormatting.pastStageCommentsLabel(5L, 0L))
        assertEquals("5 comentários (2 novas) ›", ClubFormatting.pastStageCommentsLabel(5L, 2L))
    }

    @Test
    fun parsesInlineSpoilersSafely() {
        val plain = ClubFormatting.parseInlineSpoilers("Sem spoiler nenhum")
        assertEquals(1, plain.size)
        assertEquals(false, plain[0].isSpoiler)

        val multi = ClubFormatting.parseInlineSpoilers("Antes ||segredo 1|| meio ||segredo 2|| fim")
        assertEquals(5, multi.size)
        assertEquals(ClubFormatting.SpoilerSegment("Antes ", false), multi[0])
        assertEquals(ClubFormatting.SpoilerSegment("segredo 1", true), multi[1])
        assertEquals(ClubFormatting.SpoilerSegment(" meio ", false), multi[2])
        assertEquals(ClubFormatting.SpoilerSegment("segredo 2", true), multi[3])
        assertEquals(ClubFormatting.SpoilerSegment(" fim", false), multi[4])

        // Empty or unclosed || stays plain text
        val unclosed = ClubFormatting.parseInlineSpoilers("Texto ||sem fechar")
        assertEquals(listOf(ClubFormatting.SpoilerSegment("Texto ||sem fechar", false)), unclosed)

        val empty = ClubFormatting.parseInlineSpoilers("Nada ||  || aqui")
        assertEquals(false, empty.any { it.isSpoiler })
    }
}

