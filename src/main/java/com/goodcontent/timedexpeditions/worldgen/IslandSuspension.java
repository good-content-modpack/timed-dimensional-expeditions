package com.goodcontent.timedexpeditions.worldgen;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraftforge.event.level.ChunkDataEvent;
import net.minecraftforge.event.level.ChunkEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Chunk NBT owns membership. Physics workers only read the loaded Overworld index, never load chunks. */
@Mod.EventBusSubscriber(modid = "timed_expeditions")
public final class IslandSuspension {
    private static final String KEY = "timed_expeditions:suspended";
    private static final ConcurrentHashMap<Long, Set<Long>> ACTIVE = new ConcurrentHashMap<>();

    public interface PhysicsDimension {
        ResourceKey<Level> te$world();
    }

    public interface Holder {
        Set<Long> te$suspended();
        void te$suspended(Set<Long> positions);
    }

    public static void mark(ChunkAccess chunk, BlockPos pos) {
        Holder holder = (Holder) chunk;
        Set<Long> positions = holder.te$suspended();
        if (positions == null) {
            positions = ConcurrentHashMap.newKeySet();
            holder.te$suspended(positions);
            if (chunk instanceof LevelChunk full && full.getLevel() instanceof ServerLevel level && tracksDimension(level.dimension()))
                ACTIVE.put(chunk.getPos().toLong(), positions);
        }
        positions.add(pos.asLong());
        chunk.setUnsaved(true);
    }

    public static boolean contains(ResourceKey<Level> world, BlockPos pos) {
        return tracksDimension(world) && contains(pos);
    }

    public static boolean tracksDimension(ResourceKey<Level> world) {
        return world == Level.OVERWORLD;
    }

    public static void forgetReplacement(Set<Long> positions, BlockPos pos, BlockState old, BlockState next) {
        if (positions != null && old != null && !old.is(next.getBlock())) positions.remove(pos.asLong());
    }

    public static boolean contains(BlockPos pos) {
        Set<Long> positions = ACTIVE.get(ChunkPos.asLong(pos));
        return positions != null && positions.contains(pos.asLong());
    }

    @SubscribeEvent
    public static void read(ChunkDataEvent.Load event) {
        if (!event.getData().contains(KEY)) return;
        ChunkAccess chunk = event.getChunk();
        Set<Long> positions = ConcurrentHashMap.newKeySet();
        for (long value : event.getData().getLongArray(KEY)) {
            if (ChunkPos.asLong(BlockPos.of(value)) == chunk.getPos().toLong()) positions.add(value);
        }
        ((Holder) chunk).te$suspended(positions);
    }

    @SubscribeEvent
    public static void write(ChunkDataEvent.Save event) {
        Set<Long> positions = ((Holder) event.getChunk()).te$suspended();
        if (positions != null && !positions.isEmpty())
            event.getData().putLongArray(KEY, positions.stream().mapToLong(Long::longValue).toArray());
    }

    @SubscribeEvent
    public static void load(ChunkEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !tracksDimension(level.dimension())) return;
        Set<Long> positions = ((Holder) event.getChunk()).te$suspended();
        if (positions != null) ACTIVE.put(event.getChunk().getPos().toLong(), positions);
    }

    @SubscribeEvent
    public static void unload(ChunkEvent.Unload event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !tracksDimension(level.dimension())) return;
        Set<Long> positions = ((Holder) event.getChunk()).te$suspended();
        if (positions != null) ACTIVE.remove(event.getChunk().getPos().toLong(), positions);
    }

    @SubscribeEvent
    public static void stop(ServerStoppedEvent event) { ACTIVE.clear(); }
}
