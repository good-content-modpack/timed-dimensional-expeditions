package com.goodcontent.timedexpeditions.mixin;

import com.goodcontent.timedexpeditions.worldgen.IslandSuspension.PhysicsDimension;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import xbigellx.rbp.internal.level.RBPLevelPhysics;
import xbigellx.realisticphysics.internal.level.RPLevelAccessor;

/** Capture actual world identity before this wrapper is published to physics workers. */
@Pseudo
@Mixin(targets = "xbigellx.rbp.internal.level.RBPLevel", remap = false)
abstract class SuspendedRBPLevelMixin implements PhysicsDimension {
    @Unique private ResourceKey<Level> te$world;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void te$captureWorld(Level level, RPLevelAccessor delegate, RBPLevelPhysics physics, CallbackInfo ci) {
        te$world = level instanceof ServerLevel server ? server.dimension() : null;
    }

    @Override public ResourceKey<Level> te$world() { return te$world; }
}
