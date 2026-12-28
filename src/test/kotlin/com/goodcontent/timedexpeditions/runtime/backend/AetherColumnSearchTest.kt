package com.goodcontent.timedexpeditions.runtime.backend

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AetherColumnSearchTest {
    @Test fun `chunk ordering examines the whole configured square once and retains its cursor`() {
        val search = AetherColumnSearch(-12, 20, 96)
        val visited = linkedSetOf<Pair<Int, Int>>()
        repeat(192 * 192 + 385) {
            val column = checkNotNull(search.column())
            assertEquals(column, search.column(), "waiting for chunks cannot advance the cursor")
            assertTrue(visited.add(column))
            search.advanceColumn()
        }
        assertEquals(193 * 193, visited.size)
        assertEquals(-108 to -76, visited.first())
        assertEquals(84 to 116, visited.last())
        assertNull(search.column())
    }

    @Test fun `below-threshold census can skip a whole chunk without skipping another window`() {
        val search = AetherColumnSearch(0, 0, 17)
        assertEquals(-17 to -17, search.column())
        search.skipChunk()
        assertEquals(-17 to -16, search.column())
        search.advanceColumn()
        assertEquals(-17 to -15, search.column())
        search.skipChunk()
        assertEquals(-17 to 0, search.column())
    }
}
