package com.goodcontent.timedexpeditions.worldgen.structure

import com.goodcontent.timedexpeditions.worldgen.IslandSuspension
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.ResourceLocation
import net.minecraft.tags.BlockTags
import net.minecraft.world.level.WorldGenLevel
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.level.levelgen.structure.BoundingBox
import kotlin.math.abs
import kotlin.math.max

/** Fixed, site-relative blueprints. No terrain queries or registry access during construction. */
internal enum class FontLandmark(val id: String) {
    ISLES("aether"), MAW("nether"), COMB("bumblezone");

    companion object {
        fun forId(id: String) = values().firstOrNull { it.id == id }

        fun available(id: String, exists: (String) -> Boolean): FontLandmark? =
            forId(id)?.takeIf { it.required.all(exists) }

        internal fun insetBasinAxis(coordinate: Int): Int = when (Math.floorMod(coordinate, 16)) {
            0 -> coordinate + 1
            15 -> coordinate - 1
            else -> coordinate
        }
    }

    val plan: Map<BlockPos, String> by lazy {
        buildMap {
            when (this@FontLandmark) {
                ISLES -> {
                    // Give the low fragments an air gap even at the edge of a spruce canopy.
                    val isles = buildMap { islands() }
                    for ((pos, id) in isles) put(pos.above(3), id)
                }
                MAW -> spires()
                COMB -> cells()
            }
        }
    }

    private val surfaceId: String get() = when (this) {
        ISLES -> "aether:holystone"
        MAW -> "minecraft:netherrack"
        COMB -> "the_bumblezone:porous_honeycomb_block"
    }

    private val required: Set<String> by lazy {
        plan.values.filterNot { it.endsWith("_flower") || it.endsWith("_leaves") || it == "minecraft:crimson_roots" }
            .toSet() + surfaceId
    }

    private fun MutableMap<BlockPos, String>.islands() {
        fun island(x: Int, y: Int, z: Int, radius: Int) {
            for (dx in -radius..radius) for (dz in -radius..radius) {
                val d = dx * dx + dz * dz
                if (d > radius * radius + 1) continue
                val cap = BlockPos(x + dx, y, z + dz)
                this[cap] = "aether:aether_grass_block"
                val depth = radius + 1 - kotlin.math.sqrt(d.toDouble()).toInt() + Math.floorMod(dx + 3 * dz, 2)
                for (i in 1..depth) this[cap.below(i)] = when {
                    i == 1 && (dx + dz) % 3 != 0 -> "aether:aether_dirt"
                    Math.floorMod(dx + 3 * dz + i, 7) == 0 -> "aether:mossy_holystone"
                    else -> "aether:holystone"
                }
            }
        }
        island(-8, 13, -6, 4)
        island(8, 9, -7, 3)
        island(3, 13, 10, 3)
        island(-12, 8, 6, 2)
        fun crown(origin: BlockPos, radius: Int, leaves: String) {
            for (dy in -1..2) for (dx in -radius..radius) for (dz in -radius..radius) {
                if (dx * dx + dz * dz + 2 * dy * dy <= radius * radius + 1)
                    this[origin.offset(dx, dy, dz)] = "aether:$leaves"
            }
        }
        crown(BlockPos(-10, 18, -6), 3, "golden_oak_leaves")
        crown(BlockPos(-8, 17, -5), 2, "golden_oak_leaves")
        crown(BlockPos(8, 14, -7), 2, "skyroot_leaves")
        crown(BlockPos(10, 12, -6), 2, "skyroot_leaves")
        for (dy in 1..5) {
            this[BlockPos(-10, 13 + dy, -6)] = "aether:skyroot_log"
            this[BlockPos(8, 9 + dy, -7)] = "aether:skyroot_log"
        }
        for ((base, height) in listOf(BlockPos(-6, 14, -7) to 5, BlockPos(-6, 14, -4) to 2,
            BlockPos(2, 14, 10) to 5, BlockPos(5, 14, 10) to 3, BlockPos(-13, 9, 6) to 3)) {
            this[base] = "aether:holystone_bricks"
            for (dy in 1 until height) this[base.above(dy)] = "aether:pillar"
            this[base.above(height)] = "aether:pillar_top"
        }
        for (x in 1..3) this[BlockPos(x, 20, 10)] = "aether:holystone_bricks"
        for (z in -8..-6) this[BlockPos(-6, 20, z)] = "aether:holystone_bricks"
        for (cap in keys.filter { this[it] == "aether:aether_grass_block" }) {
            val flower = Math.floorMod(5 * cap.x + 3 * cap.z, 9)
            if (flower < 3) putIfAbsent(cap.above(), if (flower == 0) "aether:white_flower" else "aether:purple_flower")
        }
        for (pos in listOf(BlockPos(-5, 7, -5), BlockPos(5, 8, -4), BlockPos(-8, 11, 3),
            BlockPos(9, 12, 8), BlockPos(2, 14, 9))) this[pos] = "aether:holystone"
    }

    private fun MutableMap<BlockPos, String>.spires() {
        val teeth = listOf(Triple(-8, -8, 18), Triple(-11, -3, 8), Triple(5, -10, 10),
            Triple(10, -5, 15), Triple(9, 7, 8), Triple(5, 11, 6), Triple(-8, 8, 12))
        for ((x, z, height) in teeth) {
            for (dx in -3..3) for (dz in -3..3) {
                val d = dx * dx + dz * dz
                if (d > 10) continue
                val h = when {
                    d == 0 -> height
                    d == 1 && dx == -x.compareTo(0) -> height - 2
                    else -> max(1, height - (height * kotlin.math.sqrt(d.toDouble()) / 3.4).toInt() -
                        Math.floorMod(dx + 2 * dz, 3))
                }
                for (dy in 0..h) {
                    val pos = BlockPos(x + dx, dy, z + dz)
                    this[pos] = when {
                        d >= 8 && dy == 0 -> "minecraft:netherrack"
                        dy > 0 && d >= 4 && Math.floorMod(x + 3 * dx + dz, 7) == 0 -> "minecraft:magma_block"
                        dy < h / 3 || (dx - dz) % 3 == 1 -> "minecraft:blackstone"
                        else -> "minecraft:basalt"
                    }
                }
            }
        }
        // Broken skirts and branching hot seams merge the teeth into the surrounding terrain.
        for ((x, z) in teeth) {
            for (dx in -5..5) for (dz in -5..5) {
                val pos = BlockPos(x + dx, 0, z + dz)
                val noise = Math.floorMod(7 * pos.x + 13 * pos.z + dx * dz, 11)
                if (abs(pos.x) < 3 || abs(pos.z) < 3 || max(abs(pos.x), abs(pos.z)) > 14 ||
                    pos.x * pos.x + pos.z * pos.z < 40 || dx * dx + dz * dz > 16 + noise) continue
                putIfAbsent(pos, when (noise) {
                    0, 1 -> "minecraft:magma_block"
                    2, 3, 4 -> "minecraft:crimson_nylium"
                    else -> "minecraft:netherrack"
                })
                if (this[pos] == "minecraft:crimson_nylium" && noise == 2)
                    putIfAbsent(pos.above(), "minecraft:crimson_roots")
            }
        }
        for ((x, z) in listOf(-5 to 11, 11 to 3, -12 to 4)) {
            for (dx in -1..1) for (dz in -1..1) {
                val floor = BlockPos(x + dx, 0, z + dz)
                this[floor] = "minecraft:blackstone"
                this[floor.above()] = when {
                    dx == 0 && dz == 0 -> "minecraft:lava"
                    dx == dz -> "minecraft:soul_soil"
                    else -> "minecraft:magma_block"
                }
                if (dx == dz && dx != 0) this[floor.above(2)] = "minecraft:soul_fire"
            }
        }
    }

    private fun MutableMap<BlockPos, String>.cells() {
        // Vertical, open-ended hexagonal tubes, with a shared rim between adjoining cells.
        fun cell(x: Int, y: Int, z: Int, sideways: Boolean = false, length: Int = 2) {
            for (u in -4..4) for (v in -3..3) for (depth in -length..length) {
                // Stepped diagonal rims overlap by a face, rather than touching at a corner.
                if (abs(u) + abs(v) > 5) continue
                val hollow = abs(u) + abs(v) <= 3 && abs(v) < 3
                val pos = if (sideways) BlockPos(x + depth, y + v, z + u) else BlockPos(x + u, y + v, z + depth)
                when {
                    y > 3 && v > 0 && u == 1 && abs(depth) == length -> this[pos] = "minecraft:honey_block"
                    hollow -> putIfAbsent(pos, "minecraft:air")
                    abs(depth) == length || v == -3 -> this[pos] = "the_bumblezone:porous_honeycomb_block"
                    v == 3 && u == 0 -> this[pos] = "minecraft:honey_block"
                    else -> this[pos] = "minecraft:honeycomb_block"
                }
            }
        }
        cell(-7, 3, -9)
        cell(0, 3, -9)
        cell(7, 3, -9)
        cell(-4, 8, -9, length = 3)
        cell(4, 8, -9)
        cell(0, 13, -9, length = 1)
        cell(10, 3, 2, true)
        cell(10, 3, 9, true)
        cell(10, 8, 6, true, 3)
        cell(-10, 3, 6, true, 1)
    }

    private val columns by lazy { plan.entries.groupBy { it.key.x to it.key.z } }
    private val basinCenters by lazy { plan.filterValues { it == "minecraft:lava" }.keys.toList() }

    private fun fittedColumns(center: BlockPos): Map<Pair<Int, Int>, List<Map.Entry<BlockPos, String>>> {
        if (this != MAW) return columns
        val fitted = plan.toMutableMap()
        val basins = basinCenters.map { source ->
            val blocks = plan.filterKeys { abs(it.x - source.x) <= 1 && abs(it.z - source.z) <= 1 && it.y in 0..2 }
            blocks.keys.forEach(fitted::remove)
            val dx = insetBasinAxis(center.x + source.x) - center.x - source.x
            val dz = insetBasinAxis(center.z + source.z) - center.z - source.z
            blocks.mapKeys { (pos, _) -> pos.offset(dx, 0, dz) }
        }
        basins.forEach(fitted::putAll)
        return fitted.entries.groupBy { it.key.x to it.key.z }
    }

    internal fun canFillFoundation(state: net.minecraft.world.level.block.state.BlockState): Boolean =
        state.block !is net.minecraft.world.level.block.LiquidBlock && state.fluidState.isEmpty &&
            !state.hasBlockEntity() && state.canBeReplaced()

    fun place(level: WorldGenLevel, box: BoundingBox, center: BlockPos, seed: Long, fitBasins: Boolean) {
        if (!box.intersects(center.x - 15, center.z - 15, center.x + 15, center.z + 15)) return
        val palette = mutableMapOf<String, Block>()
        fun resolve(id: String) = palette.getOrPut(id) { BuiltInRegistries.BLOCK.get(ResourceLocation(id)) }
        val surface = resolve(surfaceId)
        if (surface == Blocks.AIR) return
        val placement = if (fitBasins) fittedColumns(center) else columns
        val lava = mutableListOf<BlockPos>()
        val heightmap = if (level is net.minecraft.server.level.ServerLevel) Heightmap.Types.OCEAN_FLOOR else Heightmap.Types.OCEAN_FLOOR_WG
        for (dx in -14..14) for (dz in -14..14) {
            val base = center.offset(dx, 0, dz)
            if (!box.isInside(base)) continue
            val column = placement[dx to dz]
            // Structures precede trees. Break up plantable soil just outside the court,
            // tapering the native apron into the outer ring without removing existing trees.
            val distance = dx * dx + dz * dz
            val noise = DimensionalFontSiteGenerator.coordinateHash(seed, dx, dz)
            val apron = distance in 26..(53 + (noise and 31L).toInt())
            val scatter = distance in 81..196 && abs(dx) > 2 && abs(dz) > 2 && (noise and 7L) == 0L
            val dress = (apron || scatter) && (this == ISLES || column == null)
            if (column == null && !dress) continue
            val ground = BlockPos(base.x, level.getHeight(heightmap, base.x, base.z) - 1, base.z)
            if (dress && box.isInside(ground) && level.getBlockState(ground).`is`(BlockTags.DIRT)) {
                val stone = when {
                    !apron || (noise ushr 8) % 3 != 0L -> surface
                    this == ISLES -> resolve("aether:mossy_holystone")
                    this == MAW -> Blocks.BLACKSTONE
                    else -> Blocks.HONEYCOMB_BLOCK
                }
                if (stone != Blocks.AIR) level.setBlock(ground, stone.defaultBlockState(), Block.UPDATE_CLIENTS)
            }
            if (column == null) continue
            if (this != ISLES) {
                if (abs(ground.y - base.y) > 5 || !box.isInside(ground)) continue
                val bottom = column.minOf { it.key.y }
                if (bottom <= 1) {
                    for (y in ground.y + 1 until base.y + bottom) {
                        val pos = BlockPos(base.x, y, base.z)
                        if (!box.isInside(pos) || level.isOutsideBuildHeight(pos)) continue
                        if (canFillFoundation(level.getBlockState(pos)))
                            level.setBlock(pos, surface.defaultBlockState(), Block.UPDATE_CLIENTS)
                    }
                }
            }
            for ((offset, id) in column) {
                val pos = center.offset(offset)
                if (!box.isInside(pos) || level.isOutsideBuildHeight(pos)) continue
                val old = level.getBlockState(pos)
                if (old.hasBlockEntity() || !old.fluidState.isEmpty) continue
                if (!old.canBeReplaced() && !old.`is`(BlockTags.LEAVES) && (this == ISLES ||
                    !(old.`is`(BlockTags.DIRT) || old.`is`(BlockTags.BASE_STONE_OVERWORLD) || old.`is`(BlockTags.SAND)))) continue
                val block = resolve(id)
                if (block == Blocks.AIR && id != "minecraft:air") continue
                if (block == Blocks.LAVA) {
                    lava.add(pos)
                    continue
                }
                var state = block.defaultBlockState()
                if (state.hasProperty(BlockStateProperties.PERSISTENT)) state = state.setValue(BlockStateProperties.PERSISTENT, true)
                if (level.setBlock(pos, state, Block.UPDATE_CLIENTS) && this == ISLES)
                    IslandSuspension.mark(level.getChunk(pos), pos)
            }
        }
        // Do not spill into a cave or across a slice boundary if a basin failed to generate.
        for (pos in lava) {
            if (box.isInside(pos.below()) && level.getBlockState(pos.below()).`is`(Blocks.BLACKSTONE) &&
                Direction.Plane.HORIZONTAL.all { direction ->
                    val rim = pos.relative(direction)
                    box.isInside(rim) && level.getBlockState(rim).`is`(Blocks.MAGMA_BLOCK)
                }) level.setBlock(pos, Blocks.LAVA.defaultBlockState(), Block.UPDATE_CLIENTS)
        }
    }
}
