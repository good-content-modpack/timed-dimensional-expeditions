package com.goodcontent.timedexpeditions.worldgen.structure

import com.goodcontent.timedexpeditions.data.ObeliskDefinition
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.StringTag
import net.minecraft.nbt.Tag

/** Only placement inputs, not the live travel/reward configuration for the Font. */
internal data class FontSitePalette(
    val structures: List<String> = emptyList(),
    val decorations: List<String> = emptyList(),
    val trophies: List<String> = emptyList()
) {
    fun save() = CompoundTag().apply {
        put("Structures", strings(structures))
        put("Decorations", strings(decorations))
        put("Trophies", strings(trophies))
    }

    companion object {
        fun capture(definition: ObeliskDefinition): FontSitePalette {
            val configured = definition.cultivationPalette ?: definition.graveyardPalette
            return FontSitePalette(
                (configured?.structureBlocks ?: definition.structureBlocks).orEmpty().toList(),
                (configured?.decorations ?: definition.decorations).orEmpty().toList(),
                (configured?.trophyBlocks ?: definition.trophyBlocks).orEmpty().toList()
            )
        }

        fun read(tag: CompoundTag): FontSitePalette = FontSitePalette(
            readStrings(tag, "Structures"), readStrings(tag, "Decorations"), readStrings(tag, "Trophies")
        )

        private fun readStrings(tag: CompoundTag, name: String): List<String> {
            val list = tag.get(name) as? ListTag ?: error("Missing Font palette list $name")
            require(list.isEmpty() || list.elementType == Tag.TAG_STRING) { "Invalid Font palette list $name" }
            return (0 until list.size).map(list::getString)
        }

        private fun strings(values: List<String>) = ListTag().apply { values.forEach { add(StringTag.valueOf(it)) } }
    }
}
