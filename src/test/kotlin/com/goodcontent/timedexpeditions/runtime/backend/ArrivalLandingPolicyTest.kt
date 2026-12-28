package com.goodcontent.timedexpeditions.runtime.backend

import com.goodcontent.timedexpeditions.runtime.backend.ArrivalLandingPolicy.Cell
import net.minecraft.core.BlockPos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ArrivalLandingPolicyTest {
    @Test fun `a submerged anchor must fit both standing body cells and the actual water seal`() {
        assertTrue(ArrivalLandingPolicy.submergedAnchor { Cell.WATER })
        assertTrue(ArrivalLandingPolicy.submergedAnchor { if (it == 3) Cell.AIR else Cell.WATER })
        for (obstructed in 1..3) {
            assertFalse(ArrivalLandingPolicy.submergedAnchor { if (it == obstructed) Cell.OBSTRUCTION else Cell.WATER })
        }
    }

    @Test fun `return finds a nearby valid landing or leaves the obligation pending`() {
        val anchor = BlockPos(-14, 68, 26)
        val probes = mutableListOf<BlockPos>()
        assertEquals(anchor.east(), ArrivalLandingPolicy.findReturn(anchor) { pos ->
            probes += pos
            pos == anchor.east() || pos == anchor.east(2)
        })
        assertEquals(anchor, probes.first())
        assertTrue(probes.all { it.y == anchor.y })
        probes.clear()
        assertNull(ArrivalLandingPolicy.findReturn(anchor) { probes.add(it); false })
        assertEquals(25, probes.toSet().size)
    }

    @Test fun `dry fallback does not accept water or a solid ceiling`() {
        assertTrue(ArrivalLandingPolicy.safeBody(Cell.AIR, Cell.AIR, allowWater = false))
        assertFalse(ArrivalLandingPolicy.safeBody(Cell.AIR, Cell.OBSTRUCTION, allowWater = false))
        assertFalse(ArrivalLandingPolicy.safeBody(Cell.WATER, Cell.AIR, allowWater = false))
    }
}
