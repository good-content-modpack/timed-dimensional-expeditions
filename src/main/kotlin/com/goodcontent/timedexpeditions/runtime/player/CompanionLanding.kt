package com.goodcontent.timedexpeditions.runtime.player

import net.minecraft.core.BlockPos
import net.minecraft.world.phys.AABB
import kotlin.math.ceil
import kotlin.math.floor

internal object CompanionLanding {
    enum class Cell { DRY, SUPPORT, SOURCE_WATER, UNSAFE }

    private val offsets = listOf(
        1 to 0, 1 to 1, 0 to 1, -1 to 1, -1 to 0, -1 to -1, 0 to -1, 1 to -1,
        2 to 1, 1 to 2, -1 to 2, -2 to 1, -2 to -1, -1 to -2, 1 to -2, 2 to -1,
        3 to 0, 3 to 3, 0 to 3, -3 to 3, -3 to 0, -3 to -3, 0 to -3, 3 to -3
    )
    private val heights = intArrayOf(0, 1, -1, 2, -2)

    fun find(around: BlockPos, rotation: Int, accepts: (BlockPos) -> Boolean): BlockPos? {
        val turn = Math.floorMod(rotation, 8)
        for (ring in 0..2) {
            for (height in heights) {
                for (step in 0..7) {
                    val (dx, dz) = offsets[ring * 8 + (turn + step) % 8]
                    val feet = around.offset(dx, height, dz)
                    if (accepts(feet)) return feet
                }
            }
        }
        return null
    }

    fun fits(box: AABB, aquatic: Boolean, cellAt: (BlockPos) -> Cell): Boolean {
        val lowestY = floor(box.minY).toInt()
        for (x in floor(box.minX).toInt() until ceil(box.maxX).toInt()) {
            for (z in floor(box.minZ).toInt() until ceil(box.maxZ).toInt()) {
                if (!aquatic && cellAt(BlockPos(x, lowestY - 1, z)) != Cell.SUPPORT) return false
                for (y in lowestY until ceil(box.maxY).toInt()) {
                    val cell = cellAt(BlockPos(x, y, z))
                    if (aquatic && cell != Cell.SOURCE_WATER) return false
                    if (!aquatic && cell != Cell.DRY) return false
                }
            }
        }
        return true
    }
}
