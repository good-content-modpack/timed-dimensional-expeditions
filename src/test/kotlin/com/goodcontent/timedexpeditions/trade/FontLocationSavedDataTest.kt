package com.goodcontent.timedexpeditions.trade

import net.minecraft.core.BlockPos
import net.minecraft.nbt.CompoundTag
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class FontLocationSavedDataTest {
    @Test
    fun nearestUsesDistanceThenStableDefinitionTieBreak() {
        val origin = BlockPos.ZERO
        val nearest = FontLocationSavedData.selectNearest(
            listOf(
                BlockPos(5, 0, 0) to "nether",
                BlockPos(-5, 0, 0) to "aether",
                BlockPos(20, 0, 0) to "bumblezone"
            ),
            origin,
            Pair<BlockPos, String>::first,
            Pair<BlockPos, String>::second
        )
        assertEquals("aether", nearest?.second)
    }

    @Test
    fun newWorldSchemaRejectsUnknownVersions() {
        val tag = CompoundTag().apply { putInt("schema", 2) }
        assertFailsWith<IllegalArgumentException> { FontLocationSavedData.load(tag) }
    }

    @Test fun absentOrMistypedPositionsCannotClaimTheLegitimateZeroPosition() {
        TestMinecraftBootstrap.bootstrap()
        val tags = net.minecraft.nbt.ListTag()
        fun row(id: String, position: (CompoundTag) -> Unit) = CompoundTag().also {
            it.putString("level", "minecraft:overworld")
            it.putString("definition", id)
            position(it)
        }
        tags.add(row("valid") { it.putLong("pos", 0L) })
        tags.add(row("missing") {})
        tags.add(row("text") { it.putString("pos", "zero") })
        tags.add(row("wrong_number_type") { it.putInt("pos", 0) })
        val data = FontLocationSavedData.load(CompoundTag().apply { putInt("schema", 1); put("locations", tags) })
        assertEquals(listOf(FontLocation(net.minecraft.world.level.Level.OVERWORLD, BlockPos.ZERO, "valid")), data.snapshot())
    }

    @Test fun zeroRadiusOnlyValidatesExactIndexedCell() {
        TestMinecraftBootstrap.bootstrap()
        val level = net.minecraft.world.level.Level.OVERWORLD
        val rows = net.minecraft.nbt.ListTag()
        for (x in -10..10) rows.add(CompoundTag().apply {
            putString("level", "minecraft:overworld")
            putString("definition", "aether")
            putLong("pos", BlockPos(x, 0, 0).asLong())
        })
        val index = FontLocationSavedData.load(CompoundTag().apply { putInt("schema", 1); put("locations", rows) })
        val visited = mutableListOf<BlockPos>()
        assertEquals(BlockPos.ZERO, index.nearestInRadius(level, BlockPos.ZERO, 0) { visited.add(it.pos); true }?.pos)
        assertEquals(listOf(BlockPos.ZERO), visited)
        kotlin.test.assertNull(index.nearestInRadius(level, BlockPos(0, 2, 0), 0) { error("Unexpected validation") })
    }

    @Test
    fun mapSalesAccumulateAndPersistByDefinition() {
        val data = FontLocationSavedData.load(CompoundTag().apply { putInt("schema", 1) })
        data.recordMapSale("nether")
        data.recordMapSale("nether")
        data.recordMapSale("aether")
        assertEquals(mapOf("aether" to 1L, "nether" to 2L), data.salesSnapshot())

        val saved = data.save(CompoundTag())
        assertEquals(2L, saved.getCompound("maps_sold").getLong("nether"))
    }

    @Test
    fun fontFinderReturnsOneStableLocationPerEnabledTypeWithoutInventingMissingTypes() {
        data class Candidate(val id: String, val order: Int, val pos: BlockPos)
        val candidates = listOf(
            Candidate("nether", 8, BlockPos(8, 70, 8)),
            Candidate("nether", 2, BlockPos(2, 70, 2)),
            Candidate("aether", 4, BlockPos(4, 70, 4))
        )

        val selected = FontLocationSavedData.onePerDefinition(
            candidates,
            setOf("aether", "nether", "bumblezone"),
            Candidate::id,
            compareBy(Candidate::order)
        )

        assertEquals(setOf("aether", "nether"), selected.keys)
        assertEquals(BlockPos(4, 70, 4), selected["aether"]?.pos)
        assertEquals(BlockPos(2, 70, 2), selected["nether"]?.pos)
    }
}
