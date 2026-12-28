package com.goodcontent.timedexpeditions.runtime.backend

import net.minecraft.core.BlockPos

internal object ArrivalLandingPolicy {
    enum class Cell { AIR, WATER, OBSTRUCTION }

    /** floor+1 receives the seal. A standing traveler occupies floor+2 and floor+3. */
    fun submergedAnchor(read: (heightAboveFloor: Int) -> Cell): Boolean =
        read(1) == Cell.WATER && safeBody(read(2), read(3), allowWater = true)

    fun safeBody(feet: Cell, head: Cell, allowWater: Boolean): Boolean =
        listOf(feet, head).all { it == Cell.AIR || (allowWater && it == Cell.WATER) }

    // Stay near the recorded anchor and at its arrival height. An obstruction
    // at the intended feet is not permission to stand on top of that obstruction.
    private val returnOffsets = buildList {
        for (dx in -2..2) for (dz in -2..2) add(BlockPos(dx, 0, dz))
    }.sortedBy { it.x * it.x + it.z * it.z }

    fun findReturn(anchorFeet: BlockPos, safe: (BlockPos) -> Boolean): BlockPos? =
        returnOffsets.asSequence().map(anchorFeet::offset).firstOrNull(safe)
}
