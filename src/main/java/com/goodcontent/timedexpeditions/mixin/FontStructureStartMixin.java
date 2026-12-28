package com.goodcontent.timedexpeditions.mixin;

import com.goodcontent.timedexpeditions.worldgen.structure.DimensionalFontStructure;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ChunkGenerator.class)
abstract class FontStructureStartMixin {
    @Inject(method = "tryGenerateStructure", at = @At("HEAD"), cancellable = true)
    private void timedExpeditions$onlyOverworld(StructureSet.StructureSelectionEntry entry, StructureManager manager,
                                               RegistryAccess registries, RandomState random, StructureTemplateManager templates,
                                               long seed, ChunkAccess chunk, ChunkPos pos, SectionPos section,
                                               CallbackInfoReturnable<Boolean> callback) {
        if (!(entry.structure().value() instanceof DimensionalFontStructure)) return;
        var accessor = ((FontStructureManagerAccessor) manager).timedExpeditions$level();
        ServerLevel level = accessor instanceof ServerLevel server ? server
                : accessor instanceof WorldGenRegion region ? region.getLevel() : null;
        if (level == null || level.dimension() != Level.OVERWORLD) callback.setReturnValue(false);
    }
}
