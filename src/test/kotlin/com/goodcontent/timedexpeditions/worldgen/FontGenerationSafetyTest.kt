package com.goodcontent.timedexpeditions.worldgen

import com.goodcontent.timedexpeditions.data.CultivationPaletteDefinition
import com.goodcontent.timedexpeditions.data.ObeliskDefinition
import com.goodcontent.timedexpeditions.trade.TestMinecraftBootstrap
import com.goodcontent.timedexpeditions.worldgen.structure.DimensionalFontStructure
import com.goodcontent.timedexpeditions.worldgen.structure.DimensionalFontStructurePiece
import com.goodcontent.timedexpeditions.worldgen.structure.FontLandmark
import com.goodcontent.timedexpeditions.worldgen.structure.FontSitePalette
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.Registries
import net.minecraft.nbt.CompoundTag
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Blocks
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

class FontGenerationSafetyTest {
    @BeforeTest fun initializeRegistries() = TestMinecraftBootstrap.bootstrap()

    @Test fun `only the actual server Overworld key can consult the suspension index`() {
        TestMinecraftBootstrap.bootstrap()
        assertTrue(IslandSuspension.tracksDimension(Level.OVERWORLD))
        assertFalse(IslandSuspension.tracksDimension(null))
        assertFalse(IslandSuspension.tracksDimension(ResourceKey.create(Registries.DIMENSION, ResourceLocation("test:overworld_duplicate"))))
    }

    @Test fun `suspension drops on replacement not same block updates or rejected writes`() {
        TestMinecraftBootstrap.bootstrap()
        val pos = BlockPos(5, 10, 8)
        val marks = mutableSetOf(pos.asLong(), pos.above().asLong())
        val old = Blocks.OAK_LOG.defaultBlockState()
        val replacement = Blocks.GRAVEL.defaultBlockState()
        IslandSuspension.forgetReplacement(marks, pos, null, replacement)
        IslandSuspension.forgetReplacement(marks, pos, old, old.rotate(net.minecraft.world.level.block.Rotation.CLOCKWISE_90))
        assertTrue(pos.asLong() in marks)
        IslandSuspension.forgetReplacement(marks, pos, old, replacement)
        assertEquals(setOf(pos.above().asLong()), marks)
    }

    @Test fun `empty and high surface columns cannot start a Font`() {
        assertNull(DimensionalFontStructure.surfaceGround(-64, -64, 320))
        assertEquals(-64, DimensionalFontStructure.surfaceGround(-63, -64, 320))
        assertEquals(313, DimensionalFontStructure.surfaceGround(314, -64, 320))
        assertNull(DimensionalFontStructure.surfaceGround(315, -64, 320))
        assertNull(DimensionalFontStructure.surfaceGround(320, -64, 320))
    }

    @Test fun `invalid typed or chunk-straddling piece centers fail on load`() {
        val tag = CompoundTag().apply { putInt("CenterX", -10); putInt("CenterY", 60); putInt("CenterZ", 37) }
        assertEquals(BlockPos(-10, 60, 37), DimensionalFontStructurePiece.readCenter(tag))
        assertFailsWith<IllegalArgumentException> { DimensionalFontStructurePiece.readCenter(tag.copy().apply { remove("CenterX") }) }
        assertFailsWith<IllegalArgumentException> { DimensionalFontStructurePiece.readCenter(tag.copy().apply { putLong("CenterY", 60) }) }
        assertFailsWith<IllegalArgumentException> { DimensionalFontStructurePiece.readCenter(tag.copy().apply { putInt("CenterZ", 32) }) }
    }

    @Test fun `terrain placement palette is detached from later edits to the definition`() {
        val authored = mutableListOf("minecraft:gold_block", "test:optional_provider")
        val definition = ObeliskDefinition(id = "test", structureBlocks = listOf("minecraft:stone"),
            decorations = listOf("minecraft:candle"), cultivationPalette = CultivationPaletteDefinition(structureBlocks = authored))
        val site = FontSitePalette.capture(definition)
        val tag = site.save()
        authored.clear()
        assertEquals(listOf("minecraft:gold_block", "test:optional_provider"), site.structures)
        assertEquals(listOf("minecraft:candle"), site.decorations)
        assertEquals(site, FontSitePalette.read(tag.copy()))
        assertFailsWith<IllegalStateException> { FontSitePalette.read(tag.copy().apply { remove("Trophies") }) }
    }

    @Test fun `foundation fill never replaces liquids or block entities`() {
        TestMinecraftBootstrap.bootstrap()
        assertTrue(FontLandmark.MAW.canFillFoundation(Blocks.AIR.defaultBlockState()))
        assertFalse(FontLandmark.MAW.canFillFoundation(Blocks.WATER.defaultBlockState()))
        assertFalse(FontLandmark.COMB.canFillFoundation(Blocks.LAVA.defaultBlockState()))
        assertFalse(FontLandmark.COMB.canFillFoundation(Blocks.CHEST.defaultBlockState()))
    }

    @Test fun `font write must finish initialization or restore prior block without reseeding existing font`() {
        TestMinecraftBootstrap.bootstrap()
        val prior = Blocks.STONE.defaultBlockState()
        val target = Blocks.COPPER_BLOCK.defaultBlockState()
        var state = prior
        val read = { state }
        val write: (net.minecraft.world.level.block.state.BlockState) -> Boolean = { state = it; true }
        assertFalse(GeneratedFontPlacement.install(target, read, { false }, { false }, { fail("rejected write") }))
        assertEquals(prior, state)
        assertFalse(GeneratedFontPlacement.install(target, read, write, { false }, { false }))
        assertEquals(prior, state)
        assertTrue(GeneratedFontPlacement.install(target, read, write, { false }, { true }))
        var charge = 0
        assertTrue(GeneratedFontPlacement.install(target, read, { fail("replayed write") }, { true }, { charge = 100; true }))
        assertEquals(0, charge)
    }
}
