package com.goodcontent.timedexpeditions.runtime.reward

import com.goodcontent.timedexpeditions.data.KillCurrencyDefinition
import com.goodcontent.timedexpeditions.data.RewardEntryDefinition
import com.goodcontent.timedexpeditions.data.RewardTableDefinition
import com.goodcontent.timedexpeditions.trade.TestMinecraftBootstrap
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import kotlin.random.Random
import kotlin.test.*

class RewardBudgetTest {
    @Test fun `tiny divisors and wide kill products stop at the budget`() {
        val normal = RewardTableDefinition(baseRolls = 0, rollsPerKill = 0)
        assertEquals(2, RewardBudget.rolls(normal, 0, 45f))
        assertEquals(0, RewardBudget.rolls(normal.copy(damagePerBonusRoll = 0f), 0, 45f))
        assertEquals(128, RewardBudget.rolls(normal.copy(damagePerBonusRoll = Float.MIN_VALUE), 0, 45f))
        assertEquals(128, RewardBudget.rolls(normal.copy(baseRolls = Int.MAX_VALUE, rollsPerKill = Int.MAX_VALUE), Int.MAX_VALUE, 45f))
        assertEquals(0, RewardBudget.rolls(normal, 0, Float.NaN))
    }

    @Test fun `disabled rewards cannot generate ordinary rolls or kill currency`() {
        val currency = KillCurrencyDefinition(item = "minecraft:emerald")
        val disabled = RewardTableDefinition(enabled = false, baseRolls = 3, killCurrency = currency)
        assertEquals(0, RewardBudget.rolls(disabled, 4, 100f))
        assertNull(RewardBudget.currency(disabled, 4))
        assertSame(currency, RewardBudget.currency(disabled.copy(enabled = true), 4))
    }

    @Test fun `currency uses wide products and emits only bounded legal stacks`() {
        val currency = KillCurrencyDefinition(perKill = 3, burstSize = 4)
        assertEquals(listOf(4, 4, 1), RewardBudget.currencyCounts(3, currency, 64))
        assertEquals(listOf(2, 2, 2, 2, 1), RewardBudget.currencyCounts(3, currency, 2))
        val huge = RewardBudget.currencyCounts(Int.MAX_VALUE, currency.copy(perKill = Int.MAX_VALUE, burstSize = 1), 64)
        assertEquals(128, huge.size)
        assertTrue(huge.all { it == 1 })
    }

    @Test fun `loot counts are bounded split exactly and never create an oversized persisted stack`() {
        val entry = RewardEntryDefinition(minCount = 34, maxCount = 34)
        val counts = RewardBudget.lootCounts(entry, 16, 10)
        assertEquals(listOf(16, 16, 2), counts)
        assertEquals(34, counts.sum())
        assertEquals(listOf(16, 16), RewardBudget.lootCounts(entry, 16, 2))
        val range = entry.copy(minCount = 1, maxCount = Int.MAX_VALUE)
        repeat(50) { assertTrue(RewardBudget.lootCounts(range, 16, 10, Random(it)).sum() in 1..64) }
    }

    @Test fun `maximum legal weight stays selectable and extreme combined weights fail closed`() {
        val entry = RewardEntryDefinition(item = "minecraft:stick", weight = Int.MAX_VALUE)
        assertSame(entry, RewardBudget.chooseEntry(listOf(entry.copy(weight = 0), entry)))
        assertNull(RewardBudget.chooseEntry(listOf(entry, entry.copy(weight = 1))))
    }

    @Test fun `partial inventory success still forwards its exact remainder`() {
        TestMinecraftBootstrap.bootstrap()
        val reward = ItemStack(Items.IRON_INGOT, 4)
        var inInventory = 0
        var inOverflow = 0
        RewardBudget.deliverRemainder(reward, { stack ->
            stack.shrink(1)
            inInventory++
            true
        }, { inOverflow += it.count })
        assertEquals(1, inInventory)
        assertEquals(3, inOverflow)
        assertEquals(reward.count, inInventory + inOverflow)
        RewardBudget.deliverRemainder(reward, { it.count = 0; true }, { fail("No remainder was left") })
    }
}
