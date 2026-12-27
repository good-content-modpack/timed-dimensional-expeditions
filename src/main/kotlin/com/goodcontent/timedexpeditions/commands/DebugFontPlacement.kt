package com.goodcontent.timedexpeditions.commands

import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.LiquidBlock
import net.minecraft.world.level.block.state.BlockState

internal object DebugFontPlacement {
    fun isPlainWater(state: BlockState): Boolean = state.`is`(Blocks.WATER)

    fun canFit(column: List<BlockState>): Boolean = column.size == 4 &&
        column.all { it.isAir || isPlainWater(it) } &&
        (column[0].isAir || column[0].getValue(LiquidBlock.LEVEL) == 0)

    /** Only one approved cell is authored; the rest of the clearance stays untouched. */
    fun install(original: BlockState, font: BlockState, read: () -> BlockState,
                write: (BlockState) -> Boolean, initialize: () -> Boolean): Boolean {
        if (read() !== original) return false
        var committed = false
        try {
            if (!write(font) || read() !== font) return false
            committed = initialize() && read() === font
            return committed
        } finally {
            if (!committed && read() === font) {
                check(write(original) && read() === original) { "Could not restore failed debug Font placement" }
            }
        }
    }
}
