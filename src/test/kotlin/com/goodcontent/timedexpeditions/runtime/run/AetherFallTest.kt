package com.goodcontent.timedexpeditions.runtime.run

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AetherFallTest {
    @Test fun onlyActiveAetherTravelersAtOrBelowTheDimensionFloorExtract() {
        val aether = "aether:the_aether"
        assertTrue(isBoundAetherFall(aether, 0.0, 0, true))
        assertTrue(isBoundAetherFall(aether, -65.0, -64, true))
        assertFalse(isBoundAetherFall(aether, -63.99, -64, true))
        assertFalse(isBoundAetherFall(aether, -1.0, 0, false))
        assertFalse(isBoundAetherFall("minecraft:the_end", -1.0, 0, true))
        assertFalse(isBoundAetherFall("minecraft:overworld", -65.0, -64, true))
    }
}
