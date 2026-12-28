package com.goodcontent.timedexpeditions.worldgen.village

import com.mojang.datafixers.util.Either
import com.mojang.serialization.Codec
import com.mojang.serialization.codecs.RecordCodecBuilder
import com.goodcontent.timedexpeditions.registry.ModStructurePoolElements
import net.minecraft.core.Holder
import net.minecraft.resources.ResourceLocation
import net.minecraft.util.RandomSource
import net.minecraft.world.level.WorldGenLevel
import net.minecraft.world.level.StructureManager
import net.minecraft.world.level.block.Rotation
import net.minecraft.world.level.chunk.ChunkGenerator
import net.minecraft.world.level.levelgen.structure.BoundingBox
import net.minecraft.world.level.levelgen.structure.pools.LegacySinglePoolElement
import net.minecraft.world.level.levelgen.structure.pools.StructurePoolElement
import net.minecraft.world.level.levelgen.structure.pools.StructurePoolElementType
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureProcessor
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureProcessorList
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager
import net.minecraft.core.BlockPos
import java.util.IdentityHashMap

class ChanceLegacySinglePoolElement(
    private val location: ResourceLocation,
    val placementChance: Float,
    projection: StructureTemplatePool.Projection
) : LegacySinglePoolElement(Either.left(location), EMPTY_PROCESSORS, projection) {

    override fun place(
        structureTemplateManager: StructureTemplateManager,
        level: WorldGenLevel,
        structureManager: StructureManager,
        chunkGenerator: ChunkGenerator,
        blockPos: BlockPos,
        pivot: BlockPos,
        rotation: Rotation,
        boundingBox: BoundingBox,
        random: RandomSource,
        keepJigsaws: Boolean
    ): Boolean {
        if (!placesLegacyPiece(level.seed, blockPos)) return false
        return super.place(structureTemplateManager, level, structureManager, chunkGenerator, blockPos, pivot, rotation, boundingBox, random, keepJigsaws)
    }

    override fun getType(): StructurePoolElementType<*> = ModStructurePoolElements.CHANCE_LEGACY_SINGLE.get()

    fun matchesLocation(other: ResourceLocation): Boolean = location == other

    // Old saves still carry an undecided probability. Use stable piece identity,
    // never a slice's random stream or mutable state on the shared pool element.
    internal fun placesLegacyPiece(worldSeed: Long, origin: BlockPos): Boolean {
        if (placementChance >= 1.0f) return true
        if (placementChance <= 0.0f) return false
        val seed = worldSeed xor origin.asLong() xor (location.hashCode().toLong() * -7046029254386353131L)
        return RandomSource.create(seed).nextFloat() < placementChance
    }

    private fun acceptForAssembly(random: RandomSource): ChanceLegacySinglePoolElement? = when {
        placementChance >= 1.0f -> this
        placementChance <= 0.0f || random.nextFloat() >= placementChance -> null
        else -> ChanceLegacySinglePoolElement(location, 1.0f, projection)
    }

    companion object {
        @JvmStatic
        fun selectForAssembly(candidates: List<StructurePoolElement>, random: RandomSource): List<StructurePoolElement> {
            if (candidates.none { it is ChanceLegacySinglePoolElement }) return candidates
            val choices = IdentityHashMap<ChanceLegacySinglePoolElement, ChanceLegacySinglePoolElement?>()
            return candidates.mapNotNull { element ->
                if (element !is ChanceLegacySinglePoolElement) return@mapNotNull element
                if (!choices.containsKey(element)) choices[element] = element.acceptForAssembly(random)
                choices[element]
            }
        }

        private val EMPTY_PROCESSORS = Holder.direct(StructureProcessorList(emptyList<StructureProcessor>()))

        val CODEC: Codec<ChanceLegacySinglePoolElement> = RecordCodecBuilder.create { instance ->
            instance.group(
                ResourceLocation.CODEC.fieldOf("location").forGetter { it.location },
                Codec.floatRange(0.0f, 1.0f).fieldOf("placement_chance").forGetter { it.placementChance },
                StructureTemplatePool.Projection.CODEC.fieldOf("projection").forGetter { it.getProjection() }
            ).apply(instance, ::ChanceLegacySinglePoolElement)
        }
    }
}
