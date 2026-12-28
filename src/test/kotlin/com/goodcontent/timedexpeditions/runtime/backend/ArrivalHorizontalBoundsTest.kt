package com.goodcontent.timedexpeditions.runtime.backend

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ArrivalHorizontalBoundsTest {
    @Test fun skipsNegativeFirstColumnsWithOutOfBorderAnchorCorners() {
        val bounds = ArrivalHorizontalBounds(-10.0, -10.0, 10.0, 10.0)
        val probes = (-12..-2).filter { bounds.contains(it, 0, ArrivalSiteLayout.FLOOR_RADIUS) }
        assertEquals(-8, probes.first())
        assertTrue(bounds.contains(-9, 0))
        assertFalse(bounds.contains(-9, 0, ArrivalSiteLayout.FLOOR_RADIUS))
        assertTrue(bounds.contains(7, 0, ArrivalSiteLayout.FLOOR_RADIUS))
        assertFalse(bounds.contains(8, 0, ArrivalSiteLayout.FLOOR_RADIUS))
    }

    @Test fun checksFractionalBordersAndHardLimitWithoutIntegerWrap() {
        val border = ArrivalHorizontalBounds(-10.25, -3.75, 10.25, 3.75)
        assertTrue(border.contains(-10, -3))
        assertFalse(border.contains(-11, -3))
        assertFalse(border.contains(-10, 3))
        assertFalse(border.contains(-10, -4))

        val hard = ArrivalHorizontalBounds(-1e20, -1e20, 1e20, 1e20)
        assertTrue(hard.contains(-30_000_000, 29_999_999))
        assertFalse(hard.contains(30_000_000, 0))
        assertFalse(hard.contains(-30_000_001, 0))
        assertFalse(hard.contains(Int.MAX_VALUE, 0, 2))
        assertFalse(hard.contains(0, Int.MIN_VALUE, 2))
    }

    @Test fun rejectsCensusChunksOutsideTheBorderWithoutRequiringAlignedEdges() {
        val border = ArrivalHorizontalBounds(-17.5, -16.0, 17.5, 16.0)
        assertTrue(border.intersectsChunk(-2, -1))
        assertTrue(border.intersectsChunk(1, 0))
        assertFalse(border.intersectsChunk(-3, -1))
        assertFalse(border.intersectsChunk(1, 1))
    }
}
