package com.goodcontent.timedexpeditions.mixin;

import com.goodcontent.timedexpeditions.worldgen.IslandSuspension;
import java.util.Set;
import net.minecraft.world.level.chunk.ChunkAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(ChunkAccess.class)
public abstract class SuspendedChunkMixin implements IslandSuspension.Holder {
    @Unique private Set<Long> te$island;
    public Set<Long> te$suspended() { return te$island; }
    public void te$suspended(Set<Long> positions) { te$island = positions; }
}
