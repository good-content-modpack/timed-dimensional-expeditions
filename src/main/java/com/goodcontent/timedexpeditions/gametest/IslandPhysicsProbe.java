package com.goodcontent.timedexpeditions.gametest;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import xbigellx.rbp.internal.level.RBPLevel;
import xbigellx.rbp.internal.physics.*;
import xbigellx.realisticphysics.RealisticPhysics;

/** Separate class so the storage fixture also runs without the optional RBP classes. */
public final class IslandPhysicsProbe {
    public static void check(GameTestHelper helper, BlockPos pos, boolean suspended) {
        var handler = RealisticPhysics.physicsManager().findPhysicsHandler(BlockPhysicsHandler.class, helper.getLevel()).orElseThrow();
        var level = (RBPLevel) handler.getLevel();
        var verdict = level.physics().physicsEngine().processBlock(level, level.getBlockContext(pos),
                new BlockProcessingOptions(BlockProcessingDetail.NORMAL), ignored -> {});
        helper.assertTrue(verdict == (suspended ? ProcessedBlockOperation.NONE : ProcessedBlockOperation.FALL),
                "Unexpected RBP operation for suspended=" + suspended + " at " + pos + ": " + verdict);
    }
}
