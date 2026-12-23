package com.bettercontent.betterdimensionfonts.content

import com.bettercontent.betterdimensionfonts.ObeliskConstants
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChargeEconomyTest {
    @Test
    fun `one pour covers group drain up to tank contents and whole charge units`() {
        assertEquals(5, libationToPour(80 + 4 * 40, 1000))
        assertEquals(312, libationToPour(15000, 4000))
        assertEquals(2, libationToPour(240, 2))
        assertEquals(0, libationToPour(47, 1000))
        assertEquals(1, libationToPour(48, 1000))
        assertEquals(0, libationToPour(240, 0))
    }

    @Test
    fun `standard solo font has a two minute active budget`() {
        val usableCharge = ObeliskConstants.MAX_CHARGE_STORAGE - ObeliskConstants.START_CHARGE_COST
        val soloDrain = ObeliskConstants.BASE_CHARGE_DRAIN_PER_SECOND +
            ObeliskConstants.PER_PLAYER_CHARGE_DRAIN_PER_SECOND

        assertEquals(120.0, usableCharge / soloDrain)
    }

    @Test
    fun `positive efficiency modifiers reduce costs and drains`() {
        val efficiency = ObeliskModifier(ChargeStat.BASE_DRAIN_EFFICIENCY, 25)
        assertTrue(efficiency.reduce(100.0) < 100.0)
        assertEquals(80.0, efficiency.reduce(100.0))
    }
}
