package com.goodcontent.timedexpeditions.runtime

import java.util.UUID
import kotlin.test.*

class LoadedFontIndexTest {
    private data class Owner(val name: String)
    private data class Font(val x: Int, val z: Int)

    @Test fun `far fonts list without a spawn scan and owners remain identity scoped`() {
        val index = LoadedFontIndex<Owner, Font>()
        val one = Owner("same")
        val two = Owner("same")
        val id = UUID.randomUUID()
        val far = Font(2048, -2048)
        val other = Font(0, 0)
        index.add(one, id, far)
        index.add(two, id, other)
        assertSame(far, index.get(one, id))
        assertEquals(listOf(far), index.entries(one).toList())
        assertSame(other, index.get(two, id))
        index.forget(one)
        assertTrue(index.entries(one).isEmpty())
        assertEquals(listOf(other), index.entries(two).toList())
    }

    @Test fun `late unload of equal old instance cannot evict replacement`() {
        val index = LoadedFontIndex<Owner, Font>()
        val server = Owner("fixture")
        val id = UUID.randomUUID()
        val old = Font(5, 6)
        val current = Font(5, 6)
        index.add(server, id, old)
        index.add(server, id, current)
        index.remove(server, id, old)
        assertSame(current, index.get(server, id))
        index.remove(server, id, current)
        assertNull(index.get(server, id))
        assertTrue(index.entries(server).isEmpty())
    }
}
