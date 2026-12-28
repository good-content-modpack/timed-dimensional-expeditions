package com.goodcontent.timedexpeditions.mixin;

import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.StructureManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(StructureManager.class)
interface FontStructureManagerAccessor {
    @Accessor("level") LevelAccessor timedExpeditions$level();
}
