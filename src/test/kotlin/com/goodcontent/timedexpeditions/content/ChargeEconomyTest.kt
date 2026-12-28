package com.goodcontent.timedexpeditions.content

import com.goodcontent.timedexpeditions.ObeliskConstants
import com.goodcontent.timedexpeditions.gametest.ObeliskGameTestSupport
import net.minecraft.nbt.CompoundTag
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ChargeEconomyTest {
    @Test
    fun `rollback fixture stays paid even with maximum generated entry discounts`() {
        val discount = ObeliskModifier(ChargeStat.ENTRY_EFFICIENCY, 50)
        val rolls = ObeliskModifier.generateModifiers().size
        fun discounted(cost: Double) = (1..rolls).fold(cost) { value, _ -> discount.reduce(value) }
        assertTrue(discounted(1.0) < 1.0)
        assertTrue(discounted(ObeliskGameTestSupport.PENDING_JOIN_COST) >= 1.0)
    }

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
    fun `saved modifiers bound scan and preserve only generated bonus values`() {
        val max = ObeliskModifier(ChargeStat.MAX_CHARGE, 50)
        val min = ObeliskModifier(ChargeStat.PASSIVE_REGEN, 0)
        val saved = CompoundTag().apply {
            putInt("modifier_count", Int.MAX_VALUE)
            put("modifier_0", CompoundTag().also(max::save))
            put("modifier_1", CompoundTag().also(min::save))
            put("modifier_2", CompoundTag().also { ObeliskModifier(ChargeStat.MAX_CHARGE, -101).save(it) })
            put("modifier_3", CompoundTag().also { ObeliskModifier(ChargeStat.ENTRY_EFFICIENCY, 51).save(it) })
            put("modifier_4", CompoundTag().also { it.putString("stat", "MAX_CHARGE") })
            put("modifier_5", CompoundTag().also(max::save))
        }
        assertEquals(listOf(max, min), ObeliskModifier.loadSaved(saved))
        assertFailsWith<IllegalArgumentException> {
            ObeliskModifier.load(CompoundTag().apply {
                putString("stat", "MAX_CHARGE")
                putString("bonus_percent", "0")
            })
        }
    }

    @Test
    fun `positive efficiency modifiers reduce costs and drains`() {
        val efficiency = ObeliskModifier(ChargeStat.BASE_DRAIN_EFFICIENCY, 25)
        assertTrue(efficiency.reduce(100.0) < 100.0)
        assertEquals(80.0, efficiency.reduce(100.0))
    }
}
