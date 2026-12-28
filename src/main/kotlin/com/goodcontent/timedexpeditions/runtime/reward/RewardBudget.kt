package com.goodcontent.timedexpeditions.runtime.reward

import com.goodcontent.timedexpeditions.data.KillCurrencyDefinition
import com.goodcontent.timedexpeditions.data.MAX_CURRENCY_PER_KILL
import com.goodcontent.timedexpeditions.data.MAX_REWARD_COUNT
import com.goodcontent.timedexpeditions.data.RewardEntryDefinition
import com.goodcontent.timedexpeditions.data.RewardTableDefinition
import net.minecraft.world.item.ItemStack
import kotlin.random.Random

internal object RewardBudget {
    const val MAX_ROLLS = 128
    const val MAX_LOOT_STACKS = 256
    const val MAX_CURRENCY_STACKS = 128

    fun rolls(table: RewardTableDefinition, kills: Int, damage: Float): Int {
        if (!table.enabled) return 0
        val divisor = table.damagePerBonusRoll
        val damageRolls = if (damage.isFinite() && damage > 0 && divisor.isFinite() && divisor > 0) {
            (damage.toDouble() / divisor.toDouble()).coerceAtMost(MAX_ROLLS.toDouble()).toLong()
        } else 0L
        val killRolls = kills.coerceAtLeast(0).toLong() * table.rollsPerKill.coerceAtLeast(0)
        return (table.baseRolls.coerceAtLeast(0).toLong() + killRolls + damageRolls).coerceAtMost(MAX_ROLLS.toLong()).toInt()
    }

    fun currency(table: RewardTableDefinition?, kills: Int): KillCurrencyDefinition? =
        table?.takeIf { it.enabled && kills > 0 }?.killCurrency

    fun currencyCounts(kills: Int, currency: KillCurrencyDefinition, itemLimit: Int): List<Int> = split(
        kills.coerceAtLeast(0).toLong() * currency.perKill.coerceIn(0, MAX_CURRENCY_PER_KILL),
        minOf(itemLimit, currency.burstSize.coerceAtLeast(1)), MAX_CURRENCY_STACKS
    )

    fun chooseEntry(entries: List<RewardEntryDefinition>, random: Random = Random.Default): RewardEntryDefinition? {
        val totalWeight = entries.sumOf { it.weight.coerceAtLeast(0).toLong() }
        if (totalWeight !in 1L..Int.MAX_VALUE.toLong()) return null
        var cursor = random.nextInt(totalWeight.toInt())
        for (entry in entries) {
            cursor -= entry.weight.coerceAtLeast(0)
            if (cursor < 0) return entry
        }
        return null
    }

    fun lootCounts(entry: RewardEntryDefinition, itemLimit: Int, stackBudget: Int, random: Random = Random.Default): List<Int> {
        val min = entry.minCount.coerceIn(1, MAX_REWARD_COUNT)
        val max = entry.maxCount.coerceIn(min, MAX_REWARD_COUNT)
        val count = if (min == max) min else random.nextInt(min, max + 1)
        return split(count.toLong(), itemLimit, stackBudget)
    }

    private fun split(amount: Long, itemLimit: Int, stackBudget: Int): List<Int> {
        // Minecraft 1.20.1 serializes Count as a signed byte.
        val stackSize = itemLimit.coerceIn(1, Byte.MAX_VALUE.toInt())
        val total = amount.coerceIn(0, stackBudget.coerceAtLeast(0).toLong() * stackSize)
        return List(((total + stackSize - 1) / stackSize).toInt()) { index ->
            (total - index.toLong() * stackSize).coerceAtMost(stackSize.toLong()).toInt()
        }
    }

    fun deliverRemainder(stack: ItemStack, inventory: (ItemStack) -> Boolean, overflow: (ItemStack) -> Unit) {
        val remaining = stack.copy()
        inventory(remaining)
        if (!remaining.isEmpty) overflow(remaining)
    }
}
