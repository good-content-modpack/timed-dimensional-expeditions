package com.goodcontent.timedexpeditions.content

import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.Tag
import kotlin.random.Random

data class ObeliskModifier(
    val stat: ChargeStat,
    val bonusPercent: Int
) {
    fun applyTo(baseValue: Int): Int = (baseValue.toLong() * (100L + bonusPercent) / 100L)
        .coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
    fun applyTo(baseValue: Double): Double = baseValue * (1.0 + bonusPercent / 100.0)
    fun reduce(baseValue: Double): Double = baseValue / (1.0 + bonusPercent / 100.0)

    fun save(tag: CompoundTag) {
        tag.putString("stat", stat.name)
        tag.putInt("bonus_percent", bonusPercent)
    }

    companion object {
        private const val MODIFIERS_PER_FONT = 5
        private const val MAX_BONUS_PERCENT = 50

        fun load(tag: CompoundTag): ObeliskModifier {
            require(tag.contains("stat", Tag.TAG_STRING.toInt()) && tag.contains("bonus_percent", Tag.TAG_INT.toInt())) {
                "Invalid Font modifier fields"
            }
            val bonus = tag.getInt("bonus_percent")
            require(bonus in 0..MAX_BONUS_PERCENT) { "Font modifier bonus out of range: $bonus" }
            return ObeliskModifier(ChargeStat.valueOf(tag.getString("stat")), bonus)
        }

        internal fun loadSaved(tag: CompoundTag): List<ObeliskModifier> = buildList {
            if (!tag.contains("modifier_count", Tag.TAG_INT.toInt())) return@buildList
            repeat(tag.getInt("modifier_count").coerceIn(0, MODIFIERS_PER_FONT)) { index ->
                val key = "modifier_$index"
                if (tag.contains(key, Tag.TAG_COMPOUND.toInt())) {
                    try {
                        add(load(tag.getCompound(key)))
                    } catch (_: IllegalArgumentException) {
                        // Keep the other valid saved modifiers; do not apply invalid bonuses.
                    }
                }
            }
        }

        fun generateModifiers(random: Random = Random.Default): List<ObeliskModifier> = List(MODIFIERS_PER_FONT) {
            ObeliskModifier(
                stat = ChargeStat.entries[random.nextInt(ChargeStat.entries.size)],
                bonusPercent = random.nextInt(0, MAX_BONUS_PERCENT + 1)
            )
        }
    }
}

enum class ChargeStat {
    MAX_CHARGE,
    PASSIVE_REGEN,
    ENTRY_EFFICIENCY,
    BASE_DRAIN_EFFICIENCY,
    PLAYER_DRAIN_EFFICIENCY
}
