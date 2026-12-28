package com.goodcontent.timedexpeditions.runtime

import com.goodcontent.timedexpeditions.api.ObeliskModifierState
import com.goodcontent.timedexpeditions.api.ObeliskDefinitionState
import com.goodcontent.timedexpeditions.api.ObeliskService
import com.goodcontent.timedexpeditions.api.ObeliskState
import com.goodcontent.timedexpeditions.content.ObeliskBlockEntity
import com.goodcontent.timedexpeditions.data.ObeliskDataManager
import net.minecraft.core.BlockPos
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraftforge.event.server.ServerStoppedEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import net.minecraftforge.fml.common.Mod
import java.util.IdentityHashMap
import java.util.UUID

internal const val MAX_FONT_QUERY_RADIUS_CHUNKS = 32
internal fun validFontQueryRadius(radius: Int): Boolean = radius in 0..MAX_FONT_QUERY_RADIUS_CHUNKS

/** Owner and tracked value are compared by identity; a late unload cannot evict a replacement. */
internal class LoadedFontIndex<S : Any, F : Any> {
    private val byServer = IdentityHashMap<S, MutableMap<UUID, F>>()

    fun add(server: S, id: UUID, font: F) { byServer.getOrPut(server) { linkedMapOf() }[id] = font }
    fun remove(server: S, id: UUID, font: F) {
        val fonts = byServer[server] ?: return
        if (fonts[id] === font) fonts.remove(id)
        if (fonts.isEmpty()) byServer.remove(server)
    }
    fun get(server: S, id: UUID): F? = byServer[server]?.get(id)
    fun entries(server: S): Collection<F> = byServer[server]?.values.orEmpty()
    fun forget(server: S) { byServer.remove(server) }
}

@Mod.EventBusSubscriber(modid = "timed_expeditions")
object ObeliskRuntimeService : ObeliskService {
    private val loadedDimensionDrinks = LoadedFontIndex<MinecraftServer, ObeliskBlockEntity>()

    override fun getState(server: MinecraftServer, obeliskId: UUID): ObeliskState? {
        return findObelisk(server, obeliskId)?.toState()
    }

    override fun listLoaded(server: MinecraftServer): List<ObeliskState> =
        loadedDimensionDrinks.entries(server).mapNotNull { font ->
            liveLevel(server, font)?.let { font.toState(it) }
        }

    fun findObelisk(server: MinecraftServer, obeliskId: UUID): ObeliskBlockEntity? =
        loadedDimensionDrinks.get(server, obeliskId)?.takeIf { liveLevel(server, it) != null }

    private fun liveLevel(server: MinecraftServer, font: ObeliskBlockEntity): ServerLevel? {
        val level = font.level as? ServerLevel ?: return null
        return level.takeIf { !font.isRemoved && it.server === server && server.getLevel(it.dimension()) === it }
    }

    override fun findNearest(level: ServerLevel, center: BlockPos, radiusChunks: Int): ObeliskState? {
        return findNearestObelisk(level, center, radiusChunks)?.toState()
    }

    override fun getDefinition(definitionId: String): ObeliskDefinitionState? {
        return ObeliskDataManager.getObelisk(definitionId)?.let { definition ->
            ObeliskDefinitionState(
                id = definition.id,
                displayName = definition.displayName,
                targetDimension = definition.targetDimension ?: definition.instanceTemplateId,
                instanceTemplateId = definition.instanceTemplateId,
                rewardTableId = definition.rewardTableId,
                enabled = definition.enabled
            )
        }
    }

    override fun listDefinitions(): List<ObeliskDefinitionState> {
        return ObeliskDataManager.allDimensionDrinks().map { definition ->
            ObeliskDefinitionState(
                id = definition.id,
                displayName = definition.displayName,
                targetDimension = definition.targetDimension ?: definition.instanceTemplateId,
                instanceTemplateId = definition.instanceTemplateId,
                rewardTableId = definition.rewardTableId,
                enabled = definition.enabled
            )
        }
    }

    fun findNearestObelisk(level: ServerLevel, center: BlockPos, radiusChunks: Int): ObeliskBlockEntity? {
        if (!validFontQueryRadius(radiusChunks)) return null
        val centerChunkX = center.x shr 4
        val centerChunkZ = center.z shr 4
        var nearest: ObeliskBlockEntity? = null
        var nearestDistance = Double.MAX_VALUE

        for (chunkX in (centerChunkX - radiusChunks)..(centerChunkX + radiusChunks)) {
            for (chunkZ in (centerChunkZ - radiusChunks)..(centerChunkZ + radiusChunks)) {
                val chunk = level.chunkSource.getChunkNow(chunkX, chunkZ) ?: continue
                chunk.blockEntities.values
                    .asSequence()
                    .filterIsInstance<ObeliskBlockEntity>()
                    .forEach { obelisk ->
                        val pos = obelisk.blockPos
                        val dx = pos.x.toDouble() - center.x
                        val dy = pos.y.toDouble() - center.y
                        val dz = pos.z.toDouble() - center.z
                        val distance = dx * dx + dy * dy + dz * dz
                        if (distance < nearestDistance) {
                            nearestDistance = distance
                            nearest = obelisk
                        }
                    }
            }
        }

        return nearest
    }

    fun registerLoaded(obelisk: ObeliskBlockEntity) {
        val level = obelisk.level as? ServerLevel ?: return
        loadedDimensionDrinks.add(level.server, obelisk.obeliskId, obelisk)
    }

    fun unregisterLoaded(obelisk: ObeliskBlockEntity) {
        val level = obelisk.level as? ServerLevel ?: return
        loadedDimensionDrinks.remove(level.server, obelisk.obeliskId, obelisk)
    }

    @JvmStatic
    @SubscribeEvent
    fun onServerStopped(event: ServerStoppedEvent) { loadedDimensionDrinks.forget(event.server) }

    internal fun ObeliskBlockEntity.toState(level: ServerLevel = this.level as ServerLevel): ObeliskState {
        return ObeliskState(
            obeliskId = obeliskId,
            definitionId = definitionId,
            targetTemplateId = targetTemplateId,
            activeRunId = activeRunId,
            levelKey = level.dimension(),
            blockPos = blockPos.immutable(),
            chargeStored = getChargeStored(),
            maxChargeStored = getMaxChargeStored(),
            cooldownTicksRemaining = getCooldownRemainingTicks().toInt(),
            beamVisible = shouldShowBeam(),
            modifiers = modifiers.map { ObeliskModifierState(it.stat.name, it.bonusPercent) }
        )
    }
}
