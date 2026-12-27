package com.goodcontent.timedexpeditions.runtime.run

import java.util.UUID

internal data class RestoredRunAssignments(
    val retained: List<RunRecord>,
    val empty: List<RunRecord>,
    val byPlayer: Map<UUID, UUID>
)

/** Admission limits apply to new expeditions, never existing return obligations. */
internal fun restoreRunAssignments(saved: Collection<RunRecord>): RestoredRunAssignments {
    val retained = mutableListOf<RunRecord>()
    val empty = mutableListOf<RunRecord>()
    val byPlayer = linkedMapOf<UUID, UUID>()
    val candidates = saved.filter { it.state != RunState.FINISHED && it.state != RunState.FAILED }
        // Prefer an actual return origin if a duplicate newer record has none. Unknown or
        // temporarily unavailable levels are not grounds to erase a traveler's only record.
        .sortedWith(compareByDescending<RunRecord> { it.originLevelKey != null && it.originObeliskPos != null }
            .thenByDescending { it.updatedGameTime }
            .thenByDescending { it.createdGameTime }
            .thenBy { it.id })
    for (candidate in candidates) {
        val record = candidate.restoredDormantCopy()
        val players = record.pendingPlayers.iterator()
        while (players.hasNext()) {
            val player = players.next()
            if (byPlayer.putIfAbsent(player, record.id) != null) {
                players.remove()
                record.returnOnlyPlayers.remove(player)
                record.survivors.remove(player)
                record.disqualifiedPlayers += player
            }
        }
        if (record.pendingPlayers.isEmpty()) empty += record else retained += record
    }
    return RestoredRunAssignments(retained, empty, byPlayer)
}
