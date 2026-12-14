package br.com.viblio.ui

/**
 * Pure-Kotlin policy and formatting helpers for club stage chats (JVM unit-testable).
 * Keeps admin-only chat menu options, lock/early-entry permissions, and stage-progress
 * sorting deterministic and separate from Android View code.
 */
object ClubChatPolicy {
    const val OPTION_LOCK = "Bloquear conversa"
    const val OPTION_UNLOCK = "Liberar conversa"
    const val OPTION_EDIT_STAGE = "Editar etapa"
    const val OPTION_WHO_REACHED = "Quem chegou nesta etapa"
    const val OPTION_CLEAR_MESSAGES = "Limpar mensagens deste chat"
    const val OPTION_DELETE_STAGE = "Excluir etapa"

    data class MemberStageProgress(
        val username: String,
        val page: Long,
        val remainingPages: Long,
        val reached: Boolean,
    )

    fun isAdmin(role: String): Boolean = role == "admin"

    /** The chat `⋯` menu contains only admin chat controls and is hidden for normal members or completed rounds. */
    fun showChatOptionsButton(role: String, roundState: String): Boolean =
        isAdmin(role) && roundState != "completed"

    /** Admins can enter locked or future-scheduled chats before members; normal members require the stage to be open. */
    fun canEnterStage(role: String, isOpen: Boolean): Boolean =
        isOpen || isAdmin(role)

    /** Admins can prepare/send messages even while the stage is locked or scheduled; normal members require open. */
    fun canPostInStage(role: String, isOpen: Boolean): Boolean =
        isOpen || isAdmin(role)

    /** Chat-only menu options shown to club admins inside a stage discussion. */
    fun chatOptionLabels(isOpen: Boolean): List<String> = listOf(
        if (isOpen) OPTION_LOCK else OPTION_UNLOCK,
        OPTION_EDIT_STAGE,
        OPTION_WHO_REACHED,
        OPTION_CLEAR_MESSAGES,
        OPTION_DELETE_STAGE,
    )

    fun stageStatusSuffix(isOpen: Boolean, isLocked: Boolean): String = when {
        isOpen -> " · ● Ao vivo"
        isLocked -> " · Bloqueada"
        else -> " · Agendada"
    }

    fun stageBadgeLabel(isOpen: Boolean, isLocked: Boolean, gallery: Boolean): String = when {
        isOpen -> if (gallery) "● Aberta" else "Conversa aberta"
        isLocked -> "Bloqueada"
        else -> "Agendada"
    }

    /**
     * Sorts active club members into (reached, pending) for the "Quem chegou nesta etapa" dialog:
     * - Reached members ordered by highest page first, then username alphabetically.
     * - Pending members ordered by highest page first (closest to reaching), then username alphabetically.
     */
    fun partitionStageProgress(
        members: List<Pair<String, Long>>,
        pageLimit: Long,
    ): Pair<List<MemberStageProgress>, List<MemberStageProgress>> {
        val target = pageLimit.coerceAtLeast(1L)
        val mapped = members.map { (username, rawPage) ->
            val page = rawPage.coerceAtLeast(0L)
            val remaining = (target - page).coerceAtLeast(0L)
            MemberStageProgress(
                username = username,
                page = page,
                remainingPages = remaining,
                reached = remaining == 0L,
            )
        }
        val comparator = compareByDescending<MemberStageProgress> { it.page }
            .thenBy { it.username.lowercase() }
        val reached = mapped.filter { it.reached }.sortedWith(comparator)
        val pending = mapped.filterNot { it.reached }.sortedWith(comparator)
        return reached to pending
    }
}
