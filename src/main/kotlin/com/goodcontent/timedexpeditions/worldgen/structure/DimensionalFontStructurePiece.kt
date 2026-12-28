package com.goodcontent.timedexpeditions.worldgen.structure

import com.goodcontent.timedexpeditions.registry.ModStructures
import com.goodcontent.timedexpeditions.data.ObeliskDataManager
import com.goodcontent.timedexpeditions.data.ObeliskDefinition
import com.mojang.logging.LogUtils
import net.minecraft.core.BlockPos
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.Tag
import net.minecraft.util.RandomSource
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.Level
import net.minecraft.world.level.StructureManager
import net.minecraft.world.level.WorldGenLevel
import net.minecraft.world.level.chunk.ChunkGenerator
import net.minecraft.world.level.levelgen.structure.BoundingBox
import net.minecraft.world.level.levelgen.structure.StructurePiece
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext

class DimensionalFontStructurePiece private constructor(
    private val center: BlockPos,
    private val siteSeed: Long,
    private val definitionId: String,
    private val maxCharge: Double,
    private val layoutVersion: Int,
    @Volatile private var palette: FontSitePalette?
) : StructurePiece(
    ModStructures.DIMENSIONAL_FONT_PIECE.get(),
    0,
    BoundingBox(
        center.x - DimensionalFontSiteGenerator.SITE_RADIUS,
        -64,
        center.z - DimensionalFontSiteGenerator.SITE_RADIUS,
        center.x + DimensionalFontSiteGenerator.SITE_RADIUS,
        320,
        center.z + DimensionalFontSiteGenerator.SITE_RADIUS
    )
) {
    val fontCenter: BlockPos
        get() = center.immutable()

    val fontDefinitionId: String
        get() = definitionId

    init {
        require(layoutVersion in 4..DimensionalFontSiteGenerator.LAYOUT_VERSION) {
            "Unsupported dimensional font layout version $layoutVersion"
        }
    }

    constructor(center: BlockPos, siteSeed: Long, definitionId: String, maxCharge: Double,
                layoutVersion: Int = DimensionalFontSiteGenerator.LAYOUT_VERSION) : this(
        center, siteSeed, definitionId, maxCharge, layoutVersion,
        ObeliskDataManager.getObelisk(definitionId)?.let(FontSitePalette::capture)
    )

    internal constructor(center: BlockPos, siteSeed: Long, definition: ObeliskDefinition, maxCharge: Double) : this(
        center, siteSeed, definition.id, maxCharge, DimensionalFontSiteGenerator.LAYOUT_VERSION, FontSitePalette.capture(definition)
    )

    constructor(
        @Suppress("UNUSED_PARAMETER") context: StructurePieceSerializationContext,
        tag: CompoundTag
    ) : this(
        readCenter(tag),
        tag.getLong(TAG_SITE_SEED),
        tag.getString(TAG_DEFINITION_ID),
        tag.getDouble(TAG_MAX_CHARGE),
        tag.getInt(TAG_LAYOUT_VERSION),
        tag.get(TAG_PALETTE)?.let { FontSitePalette.read(it as? CompoundTag ?: error("Invalid Font palette")) }
    )

    override fun addAdditionalSaveData(context: StructurePieceSerializationContext, tag: CompoundTag) {
        tag.putInt(TAG_LAYOUT_VERSION, layoutVersion)
        tag.putInt(TAG_CENTER_X, center.x)
        tag.putInt(TAG_CENTER_Y, center.y)
        tag.putInt(TAG_CENTER_Z, center.z)
        tag.putLong(TAG_SITE_SEED, siteSeed)
        tag.putString(TAG_DEFINITION_ID, definitionId)
        tag.putDouble(TAG_MAX_CHARGE, maxCharge)
        palette?.let { tag.put(TAG_PALETTE, it.save()) }
    }

    override fun postProcess(
        level: WorldGenLevel,
        structureManager: StructureManager,
        chunkGenerator: ChunkGenerator,
        random: RandomSource,
        box: BoundingBox,
        chunkPos: ChunkPos,
        pivot: BlockPos
    ) {
        // Structure placement is shared across every dimension with matching biomes.
        // Fonts themselves are a world-generation feature of the Overworld only.
        if (level.level.dimension() != Level.OVERWORLD) return
        if (!DimensionalFontSiteGenerator.place(level, box, center, siteSeed, definitionId, placementPalette(), maxCharge, layoutVersion)) {
            LOGGER.warn("Could not place the generated Dimensional Font '{}' at {}", definitionId, center.above(3))
        }
    }

    private fun placementPalette(): FontSitePalette = palette ?: synchronized(this) {
        palette ?: (ObeliskDataManager.getObelisk(definitionId)?.let(FontSitePalette::capture) ?: FontSitePalette().also {
            LOGGER.warn("Dimensional Font '{}' at {} has no saved palette and its definition is unavailable; finishing with default material without rebinding", definitionId, center)
        }).also { palette = it }
    }

    companion object {
        private val LOGGER = LogUtils.getLogger()
        private const val TAG_LAYOUT_VERSION = "LayoutVersion"
        private const val TAG_PALETTE = "PlacementPalette"
        private const val TAG_CENTER_X = "CenterX"
        private const val TAG_CENTER_Y = "CenterY"
        private const val TAG_CENTER_Z = "CenterZ"
        private const val TAG_SITE_SEED = "SiteSeed"
        private const val TAG_DEFINITION_ID = "DefinitionId"
        private const val TAG_MAX_CHARGE = "MaxCharge"

        internal fun readCenter(tag: CompoundTag): BlockPos {
            require(listOf(TAG_CENTER_X, TAG_CENTER_Y, TAG_CENTER_Z).all { tag.contains(it, Tag.TAG_INT.toInt()) }) {
                "Missing or malformed dimensional Font center coordinates"
            }
            val center = BlockPos(tag.getInt(TAG_CENTER_X), tag.getInt(TAG_CENTER_Y), tag.getInt(TAG_CENTER_Z))
            require(BlockPos.of(center.asLong()) == center && DimensionalFontSiteGenerator.centerFitsStartChunk(center)) {
                "Invalid dimensional Font center $center"
            }
            return center
        }
    }
}
