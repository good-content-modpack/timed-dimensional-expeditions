package com.goodcontent.timedexpeditions.commands

import com.goodcontent.timedexpeditions.trade.TestMinecraftBootstrap
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.LiquidBlock
import net.minecraft.world.level.block.SlabBlock
import net.minecraft.world.level.block.state.BlockState
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class DebugFontPlacementTest {
    @BeforeTest fun bootstrap() = TestMinecraftBootstrap.bootstrap()

    @Test
    fun fourBlocksPermitAirAndPlainWaterButNotStructuresLavaOrAFlowingFontCell() {
        val air = Blocks.AIR.defaultBlockState()
        val water = Blocks.WATER.defaultBlockState()
        val flowing = water.setValue(LiquidBlock.LEVEL, 1)
        val waterlogged = Blocks.STONE_SLAB.defaultBlockState().setValue(SlabBlock.WATERLOGGED, true)
        assertTrue(DebugFontPlacement.canFit(listOf(air, air, air, air)))
        assertTrue(DebugFontPlacement.canFit(listOf(water, flowing, water, air)))
        assertFalse(DebugFontPlacement.canFit(listOf(flowing, water, water, air)))
        assertFalse(DebugFontPlacement.canFit(listOf(air, air, waterlogged, air)))
        assertFalse(DebugFontPlacement.canFit(listOf(air, Blocks.LAVA.defaultBlockState(), air, air)))
        assertFalse(DebugFontPlacement.canFit(listOf(air, air, air)))
    }

    @Test
    fun missingBlockEntityRollsBackExactlyOneCellWithoutTouchingItsNeighbors() {
        val original = Blocks.WATER.defaultBlockState()
        val authored = Blocks.STONE.defaultBlockState()
        var cell = original
        val writes = mutableListOf<BlockState>()
        val write: (BlockState) -> Boolean = { writes += it; cell = it; true }
        assertFalse(DebugFontPlacement.install(original, authored, { cell }, write) { false })
        assertSame(original, cell)
        assertEquals(listOf(authored, original), writes)
    }

    @Test
    fun changedTargetIsNotClobberedOnFailedInitialization() {
        val original = Blocks.AIR.defaultBlockState()
        val authored = Blocks.STONE.defaultBlockState()
        val other = Blocks.DEEPSLATE.defaultBlockState()
        var cell = original
        val writes = mutableListOf<BlockState>()
        val write: (BlockState) -> Boolean = { writes += it; cell = it; true }
        assertFalse(DebugFontPlacement.install(original, authored, { cell }, write) { cell = other; false })
        assertSame(other, cell)
        assertEquals(listOf(authored), writes)
    }
}
