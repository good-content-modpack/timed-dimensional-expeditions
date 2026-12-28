package com.goodcontent.timedexpeditions.worldgen

import com.goodcontent.timedexpeditions.content.ObeliskBlock
import com.goodcontent.timedexpeditions.content.ObeliskBlockEntity
import com.goodcontent.timedexpeditions.registry.ModBlocks
import net.minecraft.core.BlockPos
import net.minecraft.world.level.LevelAccessor
import net.minecraft.world.level.WorldGenLevel
import net.minecraft.world.level.block.state.BlockState

internal object GeneratedFontPlacement {
    fun place(level: LevelAccessor, pos: BlockPos, id: String, maxCharge: Double, flags: Int): Boolean {
        if (level.isOutsideBuildHeight(pos) || level is WorldGenLevel && !level.ensureCanWrite(pos)) return false
        val desired = ModBlocks.OBELISK.get().defaultBlockState().setValue(ObeliskBlock.BOUND, true)
        return install(desired, { level.getBlockState(pos) }, { level.setBlock(pos, it, flags) },
            existing = { (level.getBlockEntity(pos) as? ObeliskBlockEntity)?.matchesGeneratedFont(id) == true },
            initialize = {
                val entity = level.getBlockEntity(pos) as? ObeliskBlockEntity ?: return@install false
                entity.initializeGeneratedFont(id, maxCharge)
                entity.matchesGeneratedFont(id)
            })
    }

    internal fun install(
        desired: BlockState,
        read: () -> BlockState,
        write: (BlockState) -> Boolean,
        existing: () -> Boolean,
        initialize: () -> Boolean
    ): Boolean {
        val previous = read()
        if (previous == desired) return existing() // no rebind or refill on replay
        if (previous.hasBlockEntity()) return false
        var placed = false
        try {
            placed = write(desired) && read() == desired && initialize()
            return placed
        } finally {
            if (!placed && read() == desired) {
                write(previous)
                check(read() == previous) { "Could not restore the block after failed generated Font placement" }
            }
        }
    }
}
