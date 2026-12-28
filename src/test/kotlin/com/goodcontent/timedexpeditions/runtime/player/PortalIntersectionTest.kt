package com.goodcontent.timedexpeditions.runtime.player

import kotlin.test.*

class PortalIntersectionTest {
    @Test fun positiveOverlapExcludesAnExactlyTouchingNeighbor() {
        assertEquals(listOf(0), overlappedPortalCells(0.25, 1.0).toList())
        assertEquals(listOf(-2, -1), overlappedPortalCells(-1.25, 0.0).toList())
        assertEquals(listOf(0, 1), overlappedPortalCells(0.75, 1.001).toList())
        assertTrue(overlappedPortalCells(4.5, 4.5).isEmpty())
    }
}
