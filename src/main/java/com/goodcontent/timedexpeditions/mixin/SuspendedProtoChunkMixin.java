package com.goodcontent.timedexpeditions.mixin;

import com.goodcontent.timedexpeditions.worldgen.IslandSuspension;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ProtoChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ProtoChunk.class)
abstract class SuspendedProtoChunkMixin {
    @Inject(method = "setBlockState", at = @At("RETURN"))
    private void te$forget(BlockPos pos, BlockState next, boolean moving, CallbackInfoReturnable<BlockState> ci) {
        IslandSuspension.forgetReplacement(((IslandSuspension.Holder) this).te$suspended(), pos, ci.getReturnValue(), next);
    }
}
