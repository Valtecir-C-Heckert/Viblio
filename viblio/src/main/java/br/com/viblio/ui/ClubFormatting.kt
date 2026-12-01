package br.com.viblio.ui

import kotlin.math.ceil
import kotlin.math.roundToInt

/** Pure club display calculations kept free of Android views for fast JVM verification. */
internal object ClubFormatting {
    const val RHYTHM_TICKS = 24

    fun filledTicks(percent: Int, total: Int = RHYTHM_TICKS): Int {
        val clamped = percent.coerceIn(0, 100)
        return ((clamped * total) / 100f).roundToInt().coerceIn(0, total)
    }

    fun remainingLabel(state: String, remainingMs: Long): String = when {
        state == "completed" -> "Encerrada"
        remainingMs <= 0L -> "Prazo encerrado"
        else -> {
            val days = ceil(remainingMs / 86400000.0).toLong().coerceAtLeast(1L)
            if (days == 1L) "1 dia" else "$days dias"
        }
    }

    fun countLabel(count: Long, singular: String, plural: String): String =
        "$count ${if (count == 1L) singular else plural}"

    fun voteShare(votes: Long, totalVotes: Long): Int =
        if (totalVotes <= 0L || votes <= 0L) 0
        else ((votes * 100.0) / totalVotes).roundToInt().coerceIn(0, 100)

    /** Highlights the latest open stage, or the first scheduled stage if none is open yet. */
    fun activeStageIndex(openFlags: List<Boolean>): Int {
        if (openFlags.isEmpty()) return -1
        val lastOpen = openFlags.indexOfLast { it }
        return if (lastOpen >= 0) lastOpen else 0
    }

    fun monogram(name: String, maxChars: Int = 2): String {
        val clean = name.trim().filter { it.isLetterOrDigit() || it.isWhitespace() }
        if (clean.isBlank()) return "?"
        val words = clean.split(Regex("\\s+")).filter { it.isNotBlank() }
        return if (maxChars >= 2 && words.size >= 2) {
            (words[0].take(1) + words[1].take(1)).uppercase()
        } else {
            words.firstOrNull()?.take(maxChars)?.uppercase() ?: "?"
        }
    }

    /** Pages remaining from [myPage] to the next club stage (or book completion if past all stages). */
    fun nextGoalRemainingPages(myPage: Long, totalPages: Long, stageLimits: List<Long>): Long {
        val current = myPage.coerceAtLeast(0L)
        val bookTotal = totalPages.coerceAtLeast(0L)
        val nextStage = stageLimits.filter { it > current }.minOrNull()
        val target = nextStage ?: bookTotal
        return (target - current).coerceAtLeast(0L)
    }

    /** Concise single-phrase next goal indicator (pages only, no pace or stage suffix). */
    fun nextGoalLabel(myPage: Long, totalPages: Long, stageLimits: List<Long>): String {
        val remaining = nextGoalRemainingPages(myPage, totalPages, stageLimits)
        return when {
            remaining <= 0L -> "Leitura concluída ✓"
            remaining == 1L -> "Falta 1 página"
            else -> "Faltam $remaining páginas"
        }
    }

    fun stageProgressLabel(myPage: Long, pageLimit: Long): String {
        val remaining = (pageLimit - myPage.coerceAtLeast(0L)).coerceAtLeast(0L)
        return when {
            remaining <= 0L -> "✓ chegou"
            remaining == 1L -> "falta 1 pág"
            else -> "faltam $remaining págs"
        }
    }

    /** Formats a discussion timestamp naturally in Portuguese: "03/12 às 23h" or "03/12 às 23h30". */
    fun formatStageSchedule(epochMs: Long, tz: java.util.TimeZone = java.util.TimeZone.getDefault()): String {
        if (epochMs <= 0L) return ""
        val cal = java.util.Calendar.getInstance(tz).apply { timeInMillis = epochMs }
        val day = cal.get(java.util.Calendar.DAY_OF_MONTH)
        val month = cal.get(java.util.Calendar.MONTH) + 1
        val hour = cal.get(java.util.Calendar.HOUR_OF_DAY)
        val minute = cal.get(java.util.Calendar.MINUTE)
        val datePart = "%02d/%02d".format(day, month)
        val timePart = if (minute == 0) "${hour}h" else "%dh%02d".format(hour, minute)
        return "$datePart às $timePart"
    }

    /** Concise comment count placed beside the Conversar action on the active stage. */
    fun stageCommentsSummary(comments: Long, unread: Long): String {
        if (comments <= 0L) return ""
        val base = countLabel(comments, "comentário", "comentários")
        return if (unread > 0L) "$base (${countLabel(unread, "nova", "novas")})" else base
    }

    /** Concise clickable comment link on past stages. */
    fun pastStageCommentsLabel(comments: Long, unread: Long): String {
        if (comments <= 0L) return "Conversa ›"
        return "${stageCommentsSummary(comments, unread)} ›"
    }

    data class SpoilerSegment(val text: String, val isSpoiler: Boolean)

    /**
     * Parses inline ||spoiler|| spans cleanly; ignores empty "||||" and leaves unclosed "||" as plain text.
     */
    fun parseInlineSpoilers(input: String): List<SpoilerSegment> {
        if (input.isEmpty() || !input.contains("||")) return listOf(SpoilerSegment(input, false))
        val out = mutableListOf<SpoilerSegment>()
        var idx = 0
        while (idx < input.length) {
            val open = input.indexOf("||", idx)
            if (open < 0) {
                out.add(SpoilerSegment(input.substring(idx), false))
                break
            }
            val close = input.indexOf("||", open + 2)
            if (close < 0) {
                out.add(SpoilerSegment(input.substring(idx), false))
                break
            }
            if (open > idx) out.add(SpoilerSegment(input.substring(idx, open), false))
            val inner = input.substring(open + 2, close)
            if (inner.isNotBlank()) {
                out.add(SpoilerSegment(inner, true))
            } else {
                out.add(SpoilerSegment(input.substring(open, close + 2), false))
            }
            idx = close + 2
        }
        return out
    }
}

