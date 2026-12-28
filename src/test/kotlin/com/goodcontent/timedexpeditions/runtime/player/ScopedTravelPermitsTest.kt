package com.goodcontent.timedexpeditions.runtime.player

import net.minecraft.resources.ResourceLocation
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScopedTravelPermitsTest {
    @Test fun `only the first matching destination for the authorized player passes`() {
        val permits = ScopedTravelPermits<String, String>()
        permits.authorize("traveler", "end") {
            assertFalse(permits.consume("visitor", "end"))
            assertFalse(permits.consume("traveler", "overworld"))
            assertTrue(permits.consume("traveler", "end"))
            assertFalse(permits.consume("traveler", "end"))
            assertFailsWith<IllegalStateException> { permits.authorize("traveler", "end") { } }
        }
        assertFalse(permits.consume("traveler", "end"))
        assertTrue(permits.isEmpty())
    }

    @Test fun `invalidation cannot reopen a nested permit and failure leaves no authorization`() {
        val permits = ScopedTravelPermits<String, String>()
        assertFailsWith<IllegalArgumentException> {
            permits.authorize("traveler", "overworld") {
                permits.invalidate("traveler")
                assertFalse(permits.consume("traveler", "overworld"))
                assertFailsWith<IllegalStateException> { permits.authorize("traveler", "overworld") { } }
                throw IllegalArgumentException("veto during travel")
            }
        }
        assertTrue(permits.isEmpty())
        permits.authorize("traveler", "overworld") { assertTrue(permits.consume("traveler", "overworld")) }
    }

    @Test fun `known portal identities exclude decorative lookalikes`() {
        assertTrue(isSupportedPortalId(ResourceLocation("minecraft", "end_gateway")))
        assertTrue(isSupportedPortalId(ResourceLocation("aether", "aether_portal")))
        assertFalse(isSupportedPortalId(ResourceLocation("example", "gateway_arch")))
        assertFalse(isSupportedPortalId(ResourceLocation("example", "end_gateway")))
    }
}
