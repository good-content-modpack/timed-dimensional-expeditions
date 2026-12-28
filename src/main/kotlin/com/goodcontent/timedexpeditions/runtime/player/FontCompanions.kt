package com.goodcontent.timedexpeditions.runtime.player

import com.mojang.logging.LogUtils
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.core.registries.Registries
import net.minecraft.core.particles.DustParticleOptions
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.level.TicketType
import net.minecraft.world.level.ChunkPos
import net.minecraft.tags.TagKey
import net.minecraft.tags.BlockTags
import net.minecraft.tags.FluidTags
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.OwnableEntity
import net.minecraft.world.entity.boss.enderdragon.EnderDragon
import net.minecraft.world.entity.boss.wither.WitherBoss
import net.minecraft.world.entity.animal.WaterAnimal
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.Vec3
import net.minecraftforge.event.TickEvent
import net.minecraftforge.event.entity.EntityJoinLevelEvent
import net.minecraftforge.event.entity.EntityLeaveLevelEvent
import net.minecraftforge.event.entity.living.AnimalTameEvent
import net.minecraftforge.event.server.ServerStoppingEvent
import net.minecraftforge.event.entity.living.LivingEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import org.joml.Vector3f
import java.util.UUID

internal enum class CompanionTransferResolution { RETIRE_COPY, COMMIT_DESTINATION, RETAIN }

internal fun reconcileCompanionTransfer(sourceSurvives: Boolean, destinationSurvives: Boolean): CompanionTransferResolution = when {
    !destinationSurvives -> CompanionTransferResolution.RETAIN
    sourceSurvives -> CompanionTransferResolution.RETIRE_COPY
    else -> CompanionTransferResolution.COMMIT_DESTINATION
}

/** Font-only travel for marked companions and all owned Bumblezone Beehemoths. */
object FontCompanions {
    private val logger = LogUtils.getLogger()
    private val beehemothId = ResourceLocation("the_bumblezone", "beehemoth")
    private val bumblezoneId = ResourceLocation("the_bumblezone", "the_bumblezone")
    private val bosses = TagKey.create(Registries.ENTITY_TYPE, ResourceLocation("forge", "bosses"))
    private val inFlight = mutableSetOf<UUID>()
    private val returnTicket = TicketType.create<UUID>("timed_expeditions_companion_return", Comparator.naturalOrder())
    private data class LoadAttempt(val source: ServerLevel, val chunk: ChunkPos, val expires: Long)
    private val loads = mutableMapOf<UUID, LoadAttempt>()
    private val parked = mutableSetOf<UUID>()
    private val retryAfter = mutableMapOf<UUID, Long>()
    private const val MAX_RETURN_LOADS = 4
    private const val RETURN_LOAD_TIMEOUT = 100L

    fun shouldPreserveOnRunClose(mob: Mob): Boolean {
        val level = mob.level() as? ServerLevel ?: return false
        val record = CompanionSavedData.get(level.server).get(mob.uuid)
        return record?.tier?.let { it >= 0 && ownerOf(mob, record) == record.ownerId } == true ||
            (isBeehemoth(mob) && nativeOwner(mob) != null)
    }

    fun mark(player: net.minecraft.world.entity.player.Player, target: LivingEntity, tier: Int): Boolean {
        val serverPlayer = player as? ServerPlayer ?: return false
        val mob = target as? Mob ?: return reject(serverPlayer, "Only living mobs can wear a collar.")
        if (!mob.isAlive || mob.isDeadOrDying || mob.level() !== serverPlayer.serverLevel() || mob.uuid in inFlight) return false
        if (tier !in 0..2 || mob is EnderDragon || mob is WitherBoss || mob.type.`is`(bosses)) {
            return reject(serverPlayer, "A boss cannot wear a dimensional collar.")
        }
        if (nativeOwner(mob)?.let { it != player.uuid } == true) {
            return reject(serverPlayer, "This companion belongs to another player.")
        }
        val data = CompanionSavedData.get(serverPlayer.server)
        // Reusing the identical live mark must not debit or replace any other record.
        if (data.get(mob.uuid)?.matchesMark(player.uuid, tier) == true) return false
        track(mob, serverPlayer.serverLevel())
        val present = data.get(mob.uuid)
        if (present != null && present.ownerId != player.uuid) {
            return reject(serverPlayer, "This companion is already marked by another player.")
        }
        data.ownedBy(player.uuid).filter { it.tier == tier && it.entityId != mob.uuid }
            .forEach { previous ->
                if (previous.beehemoth) data.put(previous.copy(tier = -1))
                else data.remove(previous.entityId)
            }
        data.put(CompanionRecord(
            mob.uuid, player.uuid, serverPlayer.serverLevel().dimension(), mob.blockPosition().immutable(),
            isBeehemoth(mob), tier
        ))
        player.displayClientMessage(Component.literal("Companion marked for Font travel."), true)
        return true
    }

    fun onEnter(player: ServerPlayer, source: ServerLevel, sourcePos: Vec3) {
        val data = CompanionSavedData.get(player.server)
        val target = player.serverLevel()
        data.ownedBy(player.uuid).filter { it.tier >= 0 && it.dimension == source.dimension() }
            .forEachIndexed { index, record ->
                val mob = source.getEntity(record.entityId) as? Mob ?: return@forEachIndexed
                if (mob.distanceToSqr(sourcePos) <= 64.0) transfer(mob, target, player.blockPosition(), index, data, record.ownerId)
            }
    }

    fun onReturn(player: ServerPlayer, source: ServerLevel) {
        val data = CompanionSavedData.get(player.server)
        data.ownedBy(player.uuid).forEach { indexed ->
            try { (source.getEntity(indexed.entityId) as? Mob)?.let { track(it, source) } }
            catch (failure: Exception) { logger.warn("Could not refresh Font companion {}", indexed.entityId, failure) }
        }
        val origin = player.serverLevel()
        if (origin === source) return
        val destination = player.blockPosition().immutable()
        data.ownedBy(player.uuid).filter { record ->
            record.dimension == source.dimension() &&
                (record.tier >= 0 || (record.beehemoth && source.dimension().location() == bumblezoneId))
        }.forEach { record ->
            data.put(record.copy(returnDimension = origin.dimension(), returnPos = destination))
            parked.remove(record.entityId)
            retryAfter.remove(record.entityId)
        }
    }

    @SubscribeEvent
    fun onJoin(event: EntityJoinLevelEvent) {
        val entity = event.entity as? Mob ?: return
        val level = event.level as? ServerLevel ?: return
        if (entity.uuid in inFlight) return
        parked.remove(entity.uuid)
        retryAfter.remove(entity.uuid)
        track(entity, level)
    }

    @SubscribeEvent
    fun onLeave(event: EntityLeaveLevelEvent) {
        val entity = event.entity as? Mob ?: return
        val level = event.level as? ServerLevel ?: return
        if (entity.uuid in inFlight) return
        if (entity.removalReason == Entity.RemovalReason.DISCARDED ||
            entity.removalReason == Entity.RemovalReason.KILLED) {
            CompanionSavedData.get(level.server).remove(entity.uuid)
            releaseLoad(entity.uuid)
            parked.remove(entity.uuid)
            retryAfter.remove(entity.uuid)
            return
        }
        if (!entity.isAlive) return
        track(entity, level)
    }

    @SubscribeEvent
    fun onLivingTick(event: LivingEvent.LivingTickEvent) {
        val mob = event.entity as? Mob ?: return
        val level = mob.level() as? ServerLevel ?: return
        if (!mob.isAlive || mob.isDeadOrDying || mob.tickCount % 20 != 0) return
        track(mob, level)
        val tier = CompanionSavedData.get(level.server).get(mob.uuid)?.tier ?: -1
        if (tier >= 0) {
            val color = when (tier) {
                0 -> Vector3f(0.83f, 0.68f, 0.42f)
                1 -> Vector3f(0.76f, 0.82f, 0.88f)
                else -> Vector3f(0.45f, 0.85f, 1.0f)
            }
            level.sendParticles(DustParticleOptions(color, 1.0f), mob.x, mob.y + mob.bbHeight + 0.3,
                mob.z, 2, 0.2, 0.05, 0.2, 0.0)
        }
    }

    @SubscribeEvent
    fun onTame(event: AnimalTameEvent) {
        // LivingTick observes the actual owner after the cancellable tame operation commits.
        parked.remove(event.animal.uuid)
    }

    @SubscribeEvent
    fun onServerTick(event: TickEvent.ServerTickEvent) {
        if (event.phase != TickEvent.Phase.END || event.server.tickCount % 5 != 0) return
        processReturns(event.server)
    }

    @SubscribeEvent
    fun onServerStopping(event: ServerStoppingEvent) {
        loads.filterValues { it.source.server === event.server }.keys.toList().forEach(::releaseLoad)
        parked.clear()
        retryAfter.clear()
    }

    private fun track(entity: Mob, level: ServerLevel) {
        if (!entity.isAlive || entity.isDeadOrDying || entity.uuid in inFlight) return
        val data = CompanionSavedData.get(level.server)
        val existing = data.get(entity.uuid)
        val bee = isBeehemoth(entity)
        val nativeOwner = nativeOwner(entity)
        if (!bee && existing == null) return
        if (existing == null && nativeOwner == null) return
        if (existing != null && !bee && existing.tier < 0) {
            data.remove(entity.uuid)
            return
        }
        val owner = existing?.ownerId ?: nativeOwner ?: return
        // A changed native owner invalidates the prior player's mark.
        if (nativeOwner != null && existing != null && nativeOwner != existing.ownerId) {
            if (bee) data.put(CompanionRecord(entity.uuid, nativeOwner, level.dimension(), entity.blockPosition(), true))
            else data.remove(entity.uuid)
            releaseLoad(entity.uuid)
            retryAfter.remove(entity.uuid)
            parked.remove(entity.uuid)
            return
        }
        val observed = (existing ?: CompanionRecord(entity.uuid, owner, level.dimension(), entity.blockPosition(), bee))
            .observedAt(level.dimension(), entity.blockPosition(), bee)
        data.put(observed)
        if (existing?.returnDimension != null && observed.returnDimension == null) {
            releaseLoad(entity.uuid)
            retryAfter.remove(entity.uuid)
            parked.remove(entity.uuid)
        }
    }

    private fun releaseLoad(id: UUID) {
        val load = loads.remove(id) ?: return
        load.source.chunkSource.removeRegionTicket(returnTicket, load.chunk, 1, id)
    }

    private fun processReturns(server: net.minecraft.server.MinecraftServer) {
        val data = CompanionSavedData.get(server)
        val now = server.overworld().gameTime
        for ((id, load) in loads.toList()) {
            if (load.source.server !== server || data.get(id)?.returnDimension == null) releaseLoad(id)
            else if (now >= load.expires) { releaseLoad(id); parked.add(id) }
        }
        data.nextReturns(8).forEachIndexed { index, record ->
            val id = record.entityId
            try {
                val source = server.getLevel(record.dimension) ?: return@forEachIndexed
                val target = record.returnDimension?.let(server::getLevel) ?: return@forEachIndexed
                val destination = record.returnPos ?: return@forEachIndexed
                val existing = source.getEntity(id) as? Mob
                if (existing != null) {
                    releaseLoad(id)
                    parked.remove(id)
                    if (!existing.isAlive || existing.isDeadOrDying) return@forEachIndexed
                    if (ownerOf(existing, record) != record.ownerId || source === target) track(existing, source)
                    else if (now >= (retryAfter[id] ?: Long.MIN_VALUE)) {
                        if (transfer(existing, target, destination, index, data, record.ownerId)) retryAfter.remove(id)
                        else retryAfter[id] = now + 100L
                    }
                    return@forEachIndexed
                }
                if (id in parked || !source.isInWorldBounds(record.pos)) return@forEachIndexed
                val chunk = ChunkPos(record.pos)
                if (source.areEntitiesLoaded(chunk.toLong())) {
                    releaseLoad(id)
                    parked.add(id) // do not keep reloading a stale UUID; EntityJoin wakes it
                } else if (id !in loads && loads.size < MAX_RETURN_LOADS) {
                    source.chunkSource.addRegionTicket(returnTicket, chunk, 1, id)
                    loads[id] = LoadAttempt(source, chunk, now + RETURN_LOAD_TIMEOUT)
                }
            } catch (failure: Exception) {
                releaseLoad(id)
                parked.add(id)
                logger.warn("Deferring unresolved Font companion {}", id, failure)
            }
        }
    }

    private fun nativeOwner(entity: Mob): UUID? = (entity as? OwnableEntity)?.ownerUUID

    private fun ownerOf(entity: Mob, record: CompanionRecord): UUID? =
        nativeOwner(entity) ?: record.ownerId.takeIf { record.tier in 0..2 }

    private fun transfer(entity: Mob, target: ServerLevel, around: BlockPos, index: Int,
                         data: CompanionSavedData, owner: UUID): Boolean {
        val source = entity.level() as? ServerLevel ?: return false
        val id = entity.uuid
        if (source === target || !inFlight.add(id)) return false
        var copy: Mob? = null
        try {
            val record = data.get(id) ?: return false
            if (record.ownerId != owner || ownerOf(entity, record) != owner || !entity.isAlive || entity.isDeadOrDying ||
                source.getEntity(id) !== entity || target.getEntity(id) != null) return false
            val created = entity.type.create(target) as? Mob ?: return false
            copy = created
            val tag = CompoundTag()
            entity.saveWithoutId(tag)
            created.load(tag)
            if (created.uuid != id) return false
            val landing = CompanionLanding.find(around, index) { feet ->
                val point = Vec3.atBottomCenterOf(feet)
                created.moveTo(point.x, point.y, point.z, entity.yRot, entity.xRot)
                safeLanding(created, target)
            } ?: return false
            val destination = Vec3.atBottomCenterOf(landing)
            created.setDeltaMovement(Vec3.ZERO)
            created.fallDistance = 0f
            if (!target.addFreshEntity(created)) return false
            if (!created.isAlive || target.getEntity(id) !== created || created.position().distanceToSqr(destination) > 0.001 ||
                !safeLanding(created, target) || source.getEntity(id) !== entity || !entity.isAlive || entity.isDeadOrDying ||
                data.get(id)?.ownerId != owner || ownerOf(entity, record) != owner || ownerOf(created, record) != owner) return false
            entity.discard()
            return target.getEntity(id) === created && entity.isRemoved
        } catch (failure: Exception) {
            logger.warn("Could not transport Font companion {}", id, failure)
            return false
        } finally {
            try {
                val destination = copy?.takeIf { (it.level() as? ServerLevel)?.getEntity(id) === it && !it.isRemoved }
                val decision = reconcileCompanionTransfer(source.getEntity(id) === entity && !entity.isRemoved,
                    destination != null)
                when (decision) {
                    CompanionTransferResolution.RETIRE_COPY -> destination?.discard()
                    CompanionTransferResolution.COMMIT_DESTINATION -> {
                        val record = data.get(id)?.takeIf { it.ownerId == owner }
                        if (record != null && destination != null) {
                            data.put(record.copy(dimension = destination.level().dimension(), pos = destination.blockPosition().immutable(),
                                returnDimension = null, returnPos = null))
                        }
                    }
                    CompanionTransferResolution.RETAIN -> Unit
                }
            } catch (failure: Exception) {
                logger.error("Could not reconcile Font companion {} after transport", id, failure)
            } finally {
                inFlight -= id
            }
        }
    }

    private fun safeLanding(mob: Mob, level: ServerLevel): Boolean {
        val box = mob.boundingBox
        val border = level.worldBorder
        if (box.minX < border.minX || box.maxX > border.maxX || box.minZ < border.minZ || box.maxZ > border.maxZ) return false
        return CompanionLanding.fits(box, mob is WaterAnimal) { pos ->
            if (!level.isInWorldBounds(pos) || level.chunkSource.getChunkNow(pos.x shr 4, pos.z shr 4) == null) {
                return@fits CompanionLanding.Cell.UNSAFE
            }
            val state = level.getBlockState(pos)
            if (state.`is`(BlockTags.FIRE) || state.`is`(Blocks.MAGMA_BLOCK) || state.`is`(BlockTags.CAMPFIRES) ||
                state.`is`(Blocks.POWDER_SNOW) || state.`is`(Blocks.CACTUS) || state.`is`(Blocks.SWEET_BERRY_BUSH) ||
                state.`is`(Blocks.WITHER_ROSE) || state.`is`(Blocks.POINTED_DRIPSTONE) ||
                state.`is`(Blocks.NETHER_PORTAL) || state.`is`(Blocks.END_PORTAL) || state.`is`(Blocks.END_GATEWAY)) {
                return@fits CompanionLanding.Cell.UNSAFE
            }
            val fluid = state.fluidState
            when {
                fluid.`is`(FluidTags.WATER) && fluid.isSource -> CompanionLanding.Cell.SOURCE_WATER
                !fluid.isEmpty -> CompanionLanding.Cell.UNSAFE
                state.isFaceSturdy(level, pos, Direction.UP) -> CompanionLanding.Cell.SUPPORT
                else -> CompanionLanding.Cell.DRY
            }
        } && level.noCollision(mob)
    }

    private fun isBeehemoth(entity: Entity): Boolean = BuiltInRegistries.ENTITY_TYPE.getKey(entity.type) == beehemothId

    private fun reject(player: ServerPlayer, message: String): Boolean {
        player.displayClientMessage(Component.literal(message), true)
        return false
    }
}
