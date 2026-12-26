package com.goodcontent.timedexpeditions.mixin;

import com.goodcontent.timedexpeditions.worldgen.IslandSuspension;
import java.util.function.Consumer;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import xbigellx.rbp.internal.level.RBPLevel;
import xbigellx.rbp.internal.physics.*;
import xbigellx.realisticphysics.internal.level.block.RPBlockContext;

@Pseudo
@Mixin(targets = "xbigellx.rbp.internal.physics.engine.RuleBasedPhysicsEngine", remap = false)
public abstract class SuspendedIslandPhysicsMixin {
    @Inject(method = "processBlock", at = @At("RETURN"), cancellable = true)
    private void te$keepIsland(RBPLevel level, RPBlockContext block, BlockProcessingOptions options,
                               Consumer<ProcessedBlock> processed, CallbackInfoReturnable<ProcessedBlockOperation> ci) {
        if (ci.getReturnValue() == ProcessedBlockOperation.FALL && Level.OVERWORLD.location().equals(level.dimensionType().location())
                && IslandSuspension.contains(block.pos())) ci.setReturnValue(ProcessedBlockOperation.NONE);
    }
}
