package com.goodcontent.timedexpeditions.content

import com.goodcontent.timedexpeditions.ObeliskConstants
import com.goodcontent.timedexpeditions.gametest.ObeliskGameTestSupport
import com.goodcontent.timedexpeditions.trade.TestMinecraftBootstrap
import net.minecraft.nbt.CompoundTag
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.StairBlock
import net.minecraft.core.Direction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChargeEconomyTest {
    @Test fun `integer capacity bonuses neither lose exact units nor wrap`() {
        assertEquals(115, ObeliskModifier(ChargeStat.MAX_CHARGE, 15).applyTo(100))
        assertEquals(116, ObeliskModifier(ChargeStat.MAX_CHARGE, 15).applyTo(101))
        assertEquals(Int.MAX_VALUE, ObeliskModifier(ChargeStat.MAX_CHARGE, 50).applyTo(Int.MAX_VALUE))
    }

    @Test fun `regen surplus cannot carry across a complete fill`() {
        assertEquals(ChargeRefill(1, 0.0), planChargeRefill(1, 0.75, 1.0))
        assertEquals(ChargeRefill(0, 0.25), planChargeRefill(1, 0.0, 0.25))
        assertEquals(ChargeRefill(2, 0.25), planChargeRefill(10, 0.75, 1.5))
        assertEquals(ChargeRefill(0, 0.0), planChargeRefill(2, Double.NaN, 0.0))
    }

    @Test fun `dormant passive clock stops dirtying and resumes without retroactive charge`() {
        assertEquals(PassiveChargeTick(null, 0.0), passiveChargeTick(1, 2, 20, 0.0))
        assertEquals(PassiveChargeTick(null, 0.0), passiveChargeTick(null, 1000, 20, 0.0))
        assertEquals(PassiveChargeTick(1000, 0.0), passiveChargeTick(null, 1000, 20, 1.25))
        assertEquals(PassiveChargeTick(1004, 5.0), passiveChargeTick(1000, 1004, 20, 1.25))
        assertEquals(PassiveChargeTick(1004, 0.0), passiveChargeTick(1200, 1004, 20, 1.25))
        assertEquals(PassiveChargeTick(1004, 6.0), passiveChargeTick(1000, 1004, 6, Double.MAX_VALUE))
    }

    @Test fun `a paid drain must cover the full fractional cost and prior carry`() {
        assertNull(planChargeDrain(0, 0.0, 0.25))
        assertNull(planChargeDrain(1, 0.75, 0.5))
        assertNull(planChargeDrain(1, 0.0, 1.5))
        assertNull(planChargeDrain(100, 0.0, Double.POSITIVE_INFINITY))
        assertNull(planChargeDrain(100, 0.0, Double.NaN))
        assertEquals(FontChargeDrain(0, 0.75), planChargeDrain(0, 0.75, 0.0))
        assertEquals(FontChargeDrain(1, 0.0), planChargeDrain(1, 0.75, 0.25))
        assertEquals(FontChargeDrain(0, 0.75), planChargeDrain(1, 0.25, 0.5))
    }

    @Test fun `vanilla transitions restore solid copper and retain stair properties`() {
        TestMinecraftBootstrap.bootstrap()
        assertEquals(Blocks.COPPER_BLOCK, previousWeatheringCopper(Blocks.EXPOSED_COPPER))
        val stair = Blocks.WEATHERED_CUT_COPPER_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.WEST)
        val restored = previousWeatheringCopper(stair.block)?.withPropertiesOf(stair)
        assertEquals(Blocks.EXPOSED_CUT_COPPER_STAIRS, restored?.block)
        assertEquals(Direction.WEST, restored?.getValue(StairBlock.FACING))
        assertNull(previousWeatheringCopper(Blocks.WAXED_EXPOSED_COPPER))
        assertNull(previousWeatheringCopper(Blocks.STONE))
    }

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
