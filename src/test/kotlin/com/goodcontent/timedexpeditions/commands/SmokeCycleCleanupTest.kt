package com.goodcontent.timedexpeditions.commands

import java.util.UUID
import kotlin.test.*

class SmokeCycleCleanupTest {
    @Test fun `cleanup reports unresolved pairs without replacing the original failure`() {
        val alreadyDone = UUID.randomUUID()
        val broken = UUID.randomUUID()
        val refused = UUID.randomUUID()
        val cleanable = UUID.randomUUID()
        val pending = listOf(alreadyDone, broken, refused, cleanable).associateWith { UUID.randomUUID() }
        val original = IllegalArgumentException("original")
        val cleaned = mutableSetOf(alreadyDone)
        val closed = mutableListOf<UUID>()
        val unresolved = cleanupSmokeCycles(pending, original, { run ->
            closed += run
            when (run) {
                broken -> error("backend failure")
                refused -> false
                else -> cleaned.add(run)
            }
        }) { run, site -> site == pending[run] && run in cleaned }

        assertEquals(listOf(broken, refused, cleanable), closed)
        assertEquals(pending.filterKeys { it == broken || it == refused }, unresolved)
        assertEquals("original", original.message)
        assertEquals("backend failure", original.suppressed.single().cause?.message)
    }
}
