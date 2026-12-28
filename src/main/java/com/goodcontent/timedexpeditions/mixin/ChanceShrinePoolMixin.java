package com.goodcontent.timedexpeditions.mixin;

import com.goodcontent.timedexpeditions.worldgen.village.ChanceLegacySinglePoolElement;
import java.util.List;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.structure.pools.StructurePoolElement;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(StructureTemplatePool.class)
abstract class ChanceShrinePoolMixin {
    @Inject(method = "getShuffledTemplates", at = @At("RETURN"), cancellable = true)
    private void te$resolveCandidateChance(RandomSource random, CallbackInfoReturnable<List<StructurePoolElement>> ci) {
        List<StructurePoolElement> candidates = ci.getReturnValue();
        List<StructurePoolElement> accepted = ChanceLegacySinglePoolElement.selectForAssembly(candidates, random);
        if (accepted != candidates) ci.setReturnValue(accepted);
    }
}
