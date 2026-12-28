package com.goodcontent.timedexpeditions.worldgen.structure

import com.mojang.serialization.Codec
import com.goodcontent.timedexpeditions.ObeliskConstants
import com.goodcontent.timedexpeditions.data.ObeliskDataManager
import com.goodcontent.timedexpeditions.registry.ModStructures
import com.goodcontent.timedexpeditions.worldgen.FontSelector
import net.minecraft.core.BlockPos
import net.minecraft.core.QuartPos
import net.minecraft.tags.BiomeTags
import net.minecraft.util.RandomSource
import net.minecraft.world.level.ChunkPos
import net.minecraftforge.common.Tags
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.level.levelgen.structure.Structure
import net.minecraft.world.level.levelgen.structure.StructureType
import java.util.Optional

class DimensionalFontStructure(settings: StructureSettings) : Structure(settings) {
    override fun findGenerationPoint(context: GenerationContext): Optional<GenerationStub> {
        val chunk = context.chunkPos()
        val layoutSeed = FontSelector.layoutSeed(context.seed(), chunk)
        val center = DimensionalFontSiteGenerator.anchorForStartChunk(chunk, RandomSource.create(layoutSeed))
        val definition = FontSelector.select(
            ObeliskDataManager.enabledDimensionDrinks(),
            RandomSource.create(FontSelector.definitionSeed(context.seed(), chunk))
        ) ?: return Optional.empty()
        val limits = context.heightAccessor()
        val heights = mutableListOf<Int>()
        for (dx in -DimensionalFontSiteGenerator.ALTAR_RADIUS..DimensionalFontSiteGenerator.ALTAR_RADIUS) {
            for (dz in -DimensionalFontSiteGenerator.ALTAR_RADIUS..DimensionalFontSiteGenerator.ALTAR_RADIUS) {
                val x = center.x + dx
                val z = center.z + dz
                val firstFree = context.chunkGenerator().getFirstFreeHeight(
                    x,
                    z,
                    Heightmap.Types.WORLD_SURFACE_WG,
                    context.heightAccessor(),
                    context.randomState()
                )
                val groundY = surfaceGround(firstFree, limits.minBuildHeight, limits.maxBuildHeight) ?: return Optional.empty()
                val surfaceState = context.chunkGenerator().getBaseColumn(
                    x,
                    z,
                    context.heightAccessor(),
                    context.randomState()
                ).getBlock(groundY)
                if (surfaceState.isAir || !surfaceState.fluidState.isEmpty) return Optional.empty()
                heights += groundY
            }
        }
        val groundY = heights.maxOrNull() ?: return Optional.empty()
        if (groundY - (heights.minOrNull() ?: groundY) > MAX_ALTAR_SLOPE) return Optional.empty()
        val centerBiome = context.chunkGenerator().biomeSource.getNoiseBiome(
            QuartPos.fromBlock(center.x), QuartPos.fromBlock(groundY), QuartPos.fromBlock(center.z),
            context.randomState().sampler()
        )
        if (centerBiome.`is`(BiomeTags.IS_OCEAN) || centerBiome.`is`(BiomeTags.IS_RIVER) ||
            centerBiome.`is`(Tags.Biomes.IS_WATER)) return Optional.empty()
        val maxCharge = ((definition.maxCharge ?: ObeliskConstants.MAX_CHARGE_STORAGE) * GENERATED_CAPACITY_MULTIPLIER)
            .coerceAtMost(1_000_000.0)
        val position = BlockPos(center.x, groundY, center.z)
        return Optional.of(GenerationStub(position) { pieces ->
            pieces.addPiece(DimensionalFontStructurePiece(position, layoutSeed, definition, maxCharge))
        })
    }

    override fun type(): StructureType<*> = ModStructures.DIMENSIONAL_FONT.get()

    companion object {
        val CODEC: Codec<DimensionalFontStructure> = simpleCodec(::DimensionalFontStructure)
        private const val MAX_ALTAR_SLOPE = 6
        private const val GENERATED_CAPACITY_MULTIPLIER = 1.5

        internal fun surfaceGround(firstFree: Int, minY: Int, maxY: Int): Int? {
            if (firstFree <= minY) return null // an empty column reports the minimum height
            val groundY = firstFree - 1
            return groundY.takeIf { it.toLong() + DimensionalFontSiteGenerator.ALTAR_HEIGHT < maxY.toLong() }
        }

    }
}
