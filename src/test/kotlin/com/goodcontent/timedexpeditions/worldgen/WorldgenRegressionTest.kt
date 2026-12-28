package com.goodcontent.timedexpeditions.worldgen

import com.goodcontent.timedexpeditions.trade.TestMinecraftBootstrap
import com.goodcontent.timedexpeditions.worldgen.structure.DimensionalFontSiteGenerator
import com.goodcontent.timedexpeditions.worldgen.structure.FontLandmark
import net.minecraft.core.BlockPos
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.levelgen.structure.BoundingBox
import kotlin.test.*

class WorldgenRegressionTest {
    @Test fun partialPotAvailabilityKeepsResolvedIdsAndValuesTogether() {
        assertEquals(listOf("last" to 3), resolveCourtPots(listOf("first", "second", "last")) { if (it == "last") 3 else null })
        assertTrue(resolveCourtPots<Int>(listOf("missing")) { null }.isEmpty())
    }

    @Test fun mirroredOddChunksHaveDifferentRollsInBothDomains() {
        for (seed in listOf(0L, -1L, 493L)) {
            val first = ChunkPos(1, 7)
            val mirrored = ChunkPos(-1, -7)
            assertNotEquals(FontSelector.layoutSeed(seed, first), FontSelector.layoutSeed(seed, mirrored))
            assertNotEquals(FontSelector.definitionSeed(seed, first), FontSelector.definitionSeed(seed, mirrored))
        }
    }

    @Test fun optionalCopperControlsRetainTheirNonCopperFunction() {
        TestMinecraftBootstrap.bootstrap()
        assertEquals(Blocks.LEVER, FontConstructionPalette.controlFallback("weathered_copper_button"))
        assertEquals(Blocks.LIGHT_WEIGHTED_PRESSURE_PLATE, FontConstructionPalette.controlFallback("exposed_copper_pressure_plate"))
        assertEquals(Blocks.CHAIN, FontConstructionPalette.controlFallback("copper_scaffolding"))
        assertNull(FontConstructionPalette.controlFallback("copper_block"))
    }

    @Test fun missingStructuralBlocksRequireFramedFallbackButMissingFlowersDoNot() {
        assertNull(FontLandmark.available("aether") { it != "aether:pillar" })
        assertNull(FontLandmark.available("bumblezone") { it != "the_bumblezone:porous_honeycomb_block" })
        assertEquals(FontLandmark.ISLES, FontLandmark.available("aether") { !it.endsWith("_flower") })
    }

    @Test fun bothRimNeighborsRemainInTheSourceChunkAtEitherSignedEdge() {
        for (coordinate in -64..64) {
            val fitted = FontLandmark.insetBasinAxis(coordinate)
            assertEquals(coordinate shr 4, (fitted - 1) shr 4)
            assertEquals(coordinate shr 4, (fitted + 1) shr 4)
            assertTrue(kotlin.math.abs(fitted - coordinate) <= 1)
        }
    }

    @Test fun arbitraryDecorationSurvivalIsNotProbedAtSliceEdge() {
        val slice = BoundingBox(0, 0, 0, 15, 15, 15)
        assertTrue(DimensionalFontSiteGenerator.sliceContainsNeighbors(slice, BlockPos(14, 14, 14)))
        assertFalse(DimensionalFontSiteGenerator.sliceContainsNeighbors(slice, BlockPos(15, 14, 14)))
        assertFalse(DimensionalFontSiteGenerator.sliceContainsNeighbors(slice, BlockPos(14, 15, 14)))
    }
}
