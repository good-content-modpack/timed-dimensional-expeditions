package com.goodcontent.timedexpeditions.runtime.backend

import com.goodcontent.timedexpeditions.data.CanonicalTargetResolver
import com.goodcontent.timedexpeditions.data.ObeliskDataManager
import com.goodcontent.timedexpeditions.data.ObeliskDefinition
import com.goodcontent.timedexpeditions.registry.ModBlocks
import com.goodcontent.timedexpeditions.runtime.player.FontTravelAuthorization
import com.goodcontent.timedexpeditions.runtime.run.RunRegistry
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.level.TicketType
import net.minecraft.world.entity.Pose
import net.minecraft.world.level.Level
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.block.Blocks
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.phys.Vec3
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

object CanonicalDimensionBackend : RunWorldBackend {
    private const val SPAWN_CLEARANCE = 3
    private val AETHER_FOOTPRINT = ArrivalSiteLayout.floorOffsets().map { AetherArrivalTerrainPolicy.Cell(it.x, it.y, it.z) }
    private const val MAX_SAVED_SITES = 256
    private data class EnteredSite(val siteId: UUID, val runId: UUID)
    private val playerBindings = linkedMapOf<UUID, EnteredSite>()
    private val aetherSearches = linkedMapOf<UUID, AetherPreparation>()
    private val preparationTicket = TicketType.create<UUID>("timed_expeditions_arrival", Comparator.naturalOrder())
    private const val MAX_PREPARATIONS = 4
    private const val PREPARATION_TIMEOUT = 3 * 60 * 20L
    private const val RESULT_TTL = 30 * 20L
    private const val COLUMN_BUDGET = 32
    private const val CENSUS_BUDGET = 2

    override fun validateTemplate(server: MinecraftServer, templateId: String): String? {
        val target = CanonicalTargetResolver.targetLevelKey(templateId) ?: return "target dimension for '$templateId' is unknown"
        if (server.getLevel(target) == null) {
            return "target dimension ${target.location()} is not loaded"
        }
        return null
    }

    override fun requestPreparedSite(
        server: MinecraftServer,
        templateId: String,
        originLevelKey: ResourceKey<Level>?,
        originObeliskPos: BlockPos?
    ): PreparedSiteResult {
        validateTemplate(server, templateId)?.let { return PreparedSiteResult.Rejected(it) }
        val targetKey = CanonicalTargetResolver.targetLevelKey(templateId)
            ?: return PreparedSiteResult.Rejected("target dimension for '$templateId' is unknown")
        val level = server.getLevel(targetKey)
            ?: return PreparedSiteResult.Rejected("target dimension ${targetKey.location()} is not loaded")
        val data = RunSiteSavedData.get(server)
        val config = configFor(templateId)
        val mapped = mapOriginToTarget(config, templateId, originObeliskPos ?: BlockPos.ZERO)
        val provisionalCenter = BlockPos(mapped.x, emergencySpawnY(level), mapped.z)
        val now = gameTime(server)
        val existing = reusableSite(data, templateId, targetKey, originLevelKey, originObeliskPos)
        val targetCenter = existing?.spawnPos ?: provisionalCenter
        if (!horizontalBounds(level).contains(targetCenter.x, targetCenter.z)) {
            return PreparedSiteResult.Rejected("arrival center is outside the target world")
        }
        if (existing == null) {
            data.pruneInactive(MAX_SAVED_SITES - 1)
        }
        val record = existing ?: RunSiteRecord(
            siteId = UUID.randomUUID(),
            templateId = templateId,
            backendLevelKey = targetKey,
            siteCenter = provisionalCenter,
            siteBounds = boundsFor(provisionalCenter, level, config),
            siteIndex = 0L,
            originLevelKey = originLevelKey,
            originObeliskPos = originObeliskPos,
            state = SiteState.PREPARED,
            createdGameTime = now,
            updatedGameTime = now
        )

        record.originLevelKey = originLevelKey
        record.originObeliskPos = originObeliskPos
        record.runId = null
        record.ownerId = null
        record.state = SiteState.PREPARED
        record.updatedGameTime = now
        if (record.spawnPos == null) {
            record.siteCenter = provisionalCenter
            record.siteBounds = boundsFor(provisionalCenter, level, config)
        }

        val prepared = record.issuePreparedReservation()
        if (existing == null) {
            data.upsert(record)
        } else {
            markSiteDirty(server, immediate = true)
        }
        return PreparedSiteResult.Accepted(prepared)
    }

    override fun pollPreparedSite(server: MinecraftServer, handle: PreparedSiteHandle): PreparedSiteStatus {
        val record = site(server, handle.siteId)?.takeIf { it.ownsPreparedReservation(handle) }
            ?: return PreparedSiteStatus.Failed("prepared site reservation is no longer valid")
        return PreparedSiteStatus.Ready(record.spawnPos)
    }

    override fun activateRun(server: MinecraftServer, handle: PreparedSiteHandle, runId: UUID, ownerId: UUID?): ActiveSiteResult {
        val record = site(server, handle.siteId) ?: return ActiveSiteResult.Rejected("site record is missing")
        val active = record.activate(handle, runId, ownerId, gameTime(server))
            ?: return ActiveSiteResult.Rejected("prepared site reservation is no longer valid")
        markSiteDirty(server, immediate = true)
        return ActiveSiteResult.Accepted(active, active.spawnPos)
    }

    override fun enterPlayer(player: ServerPlayer, handle: ActiveSiteHandle): EnterRunResult {
        val record = site(player.server, handle.siteId)?.takeIf { it.ownsActiveRun(handle) }
            ?: return EnterRunResult.Rejected("run no longer owns the site")
        val level = player.server.getLevel(record.backendLevelKey)
            ?: return EnterRunResult.Rejected("target dimension ${record.backendLevelKey.location()} is not loaded")
        val cached = record.spawnPos
        val spawn = if (cached != null) {
            if (!validCachedSeal(level, cached)) return EnterRunResult.Rejected("recorded arrival seal is no longer usable")
            cached
        } else {
            val config = configFor(record.templateId)
            val aether = AetherArrivalTerrainPolicy.requiresFirstArrivalCensus(record.backendLevelKey.location().toString(), false)
            val stagedFloor = if (aether) {
                val preparation = aetherSearches[record.siteId] ?: run {
                    if (aetherSearches.size >= MAX_PREPARATIONS) return EnterRunResult.Rejected("Aether preparation queue is full; try again shortly")
                    val desired = record.siteCenter
                    if (!horizontalBounds(level).contains(desired.x, desired.z))
                        return EnterRunResult.Rejected("mapped arrival is outside the world")
                    AetherPreparation(level, handle, config, gameTime(player.server)).also { aetherSearches[record.siteId] = it }
                }
                if (preparation.handle.runId != handle.runId || preparation.config != config ||
                    CanonicalTargetResolver.targetLevelKey(record.templateId) != record.backendLevelKey) {
                    return EnterRunResult.Rejected("arrival settings changed; try again")
                }
                preparation.failure?.let { return EnterRunResult.Preparing("$it Wait for preparation to reset, then drink again.") }
                preparation.floor ?: return EnterRunResult.Preparing("Aether landing preparation is in progress. Drink again shortly.")
            } else null
            try {
                resolveFirstArrival(level, player, record, config, stagedFloor)
                    ?: return EnterRunResult.Rejected("no safe first arrival is available")
            } finally {
                if (aether) removePreparation(handle)
            }
        }
        if (!arrivalLandingIsSafe(level, player, spawn)) {
            return EnterRunResult.Rejected("arrival landing is obstructed or outside the world")
        }
        val target = Vec3.atBottomCenterOf(spawn)
        record.updatedGameTime = gameTime(player.server)
        FontTravelAuthorization.authorize(player, level.dimension()) {
            player.teleportTo(level, target.x, target.y, target.z, player.yRot, player.xRot)
        }
        if (player.serverLevel() !== level || player.position().distanceToSqr(target) > 0.001) {
            return EnterRunResult.Rejected("transport did not reach the configured arrival")
        }
        playEntrySounds(level, spawn)
        playerBindings[player.uuid] = EnteredSite(record.siteId, handle.runId)
        return EnterRunResult.Entered
    }

    override fun returnPlayer(player: ServerPlayer): ReturnRunResult {
        val savedRun = RunRegistry.getRun(player.uuid)?.let { RunRegistry.get(it.runId) }
        val transientSite = if (savedRun == null) {
            val entered = playerBindings[player.uuid] ?: return ReturnRunResult.NotBound
            site(player.server, entered.siteId)?.takeIf { it.runId == entered.runId && it.state == SiteState.ACTIVE }
                ?: return ReturnRunResult.Rejected("entered site no longer belongs to the Font run")
        } else null
        val originLevelKey = (savedRun?.originLevelKey ?: transientSite?.originLevelKey)
            ?: return ReturnRunResult.Rejected("origin level is missing")
        val originPos = (savedRun?.originObeliskPos ?: transientSite?.originObeliskPos)
            ?: return ReturnRunResult.Rejected("origin anchor is missing")
        val originLevel = player.server.getLevel(originLevelKey)
            ?: return ReturnRunResult.Rejected("origin level ${originLevelKey.location()} is not loaded")
        val anchorFeet = originPos.above()
        if (!placementFits(originLevel, anchorFeet)) return ReturnRunResult.Rejected("origin anchor is outside the world")
        // Only the recorded chunk may be promoted here; alternate landings never load distant terrain.
        originLevel.getChunk(anchorFeet)
        val feet = ArrivalLandingPolicy.findReturn(anchorFeet) { candidate ->
            if (!placementFits(originLevel, candidate) || !originLevel.hasChunkAt(candidate)) return@findReturn false
            val base = candidate.below()
            val floor = originLevel.getBlockState(base)
            val supported = if (candidate == anchorFeet && floor.`is`(ModBlocks.OBELISK.get())) {
                !floor.getCollisionShape(originLevel, base).isEmpty
            } else floor.isFaceSturdy(originLevel, base, Direction.UP)
            supported && floor.fluidState.isEmpty && !floor.`is`(Blocks.MAGMA_BLOCK) && !floor.`is`(Blocks.CACTUS) &&
                arrivalLandingIsSafe(originLevel, player, candidate, allowWater = false)
        } ?: return ReturnRunResult.Rejected("no safe landing near the recorded origin")
        val target = Vec3.atBottomCenterOf(feet)
        FontTravelAuthorization.authorize(player, originLevel.dimension()) {
            player.teleportTo(originLevel, target.x, target.y, target.z, player.yRot, player.xRot)
        }
        if (player.serverLevel() !== originLevel || player.position().distanceToSqr(target) > 0.001) {
            return ReturnRunResult.Rejected("transport did not reach the recorded origin")
        }
        player.fallDistance = 0.0f
        player.setDeltaMovement(Vec3.ZERO)
        playReturnSounds(originLevel, feet)
        playerBindings.remove(player.uuid)
        return ReturnRunResult.Returned
    }

    override fun destroyRun(server: MinecraftServer, handle: ActiveSiteHandle, reason: String) {
        val record = site(server, handle.siteId) ?: return
        if (!record.retire(handle, gameTime(server))) return
        removePreparation(handle)
        // Canonical expeditions live in shared dimensions. They do not own ambient mobs.
        playerBindings.entries.removeIf { (_, entered) -> entered == EnteredSite(record.siteId, handle.runId) }
        markSiteDirty(server, immediate = true)
    }

    /** Observe the original landing search without advancing, resetting or replacing it. */
    internal fun harnessLandingReady(siteId: UUID, runId: UUID): Boolean {
        val job = checkNotNull(aetherSearches[siteId]) { "Aether landing search missing or expired" }
        check(job.handle.runId == runId) { "Aether landing search belongs to another run" }
        job.failure?.let { error(it) }
        return job.floor != null
    }

    override fun tick(server: MinecraftServer) {
        if (aetherSearches.isEmpty()) return
        val now = gameTime(server)
        for ((id, job) in aetherSearches.toList()) {
            if (job.level.server !== server || site(server, id)?.ownsActiveRun(job.handle) != true ||
                job.resultExpiresAt?.let { now >= it } == true) {
                removePreparation(job.handle)
            } else if (job.resultExpiresAt == null && now - job.startedAt >= PREPARATION_TIMEOUT) {
                job.fail(now, "Aether landing preparation timed out.")
            }
        }
        val job = aetherSearches.values.firstOrNull { it.resultExpiresAt == null } ?: return
        // Global round-robin budget: one preparation can touch terrain each server tick.
        aetherSearches.remove(job.handle.siteId)
        aetherSearches[job.handle.siteId] = job
        try {
            job.advance(now)
        } catch (failure: Exception) {
            com.mojang.logging.LogUtils.getLogger().error("Aether landing preparation failed for {}", job.handle.runId, failure)
            job.fail(now, "Aether landing preparation failed.")
        }
    }

    override fun stop(server: MinecraftServer) {
        aetherSearches.values.filter { it.level.server === server }.toList().forEach { removePreparation(it.handle) }
    }

    private fun removePreparation(handle: ActiveSiteHandle) {
        val job = aetherSearches[handle.siteId] ?: return
        if (job.handle.runId != handle.runId) return
        aetherSearches.remove(handle.siteId)
        job.releaseTickets()
    }

    override fun clearPlayer(playerId: UUID) {
        playerBindings.remove(playerId)
    }

    override fun isPlayerInRun(player: ServerPlayer, handle: ActiveSiteHandle): Boolean {
        return player.serverLevel().dimension() == handle.backendLevelKey
    }

    override fun describeProgress(server: MinecraftServer, handle: PreparedSiteHandle): String {
        val record = site(server, handle.siteId)?.takeIf { it.ownsPreparedReservation(handle) }
            ?: return "prepared site reservation is no longer valid"
        return "ready target=${record.backendLevelKey.location()} arrival=${record.spawnPos ?: record.siteCenter}"
    }

    override fun findActiveHandle(server: MinecraftServer, siteId: UUID): ActiveSiteHandle? = site(server, siteId)?.activeHandle()

    internal fun isChunkLoadedForTests(level: ServerLevel, blockX: Int, blockZ: Int): Boolean {
        return level.chunkSource.getChunkNow(blockX shr 4, blockZ shr 4) != null
    }

    private fun reusableSite(
        data: RunSiteSavedData,
        templateId: String,
        targetKey: ResourceKey<Level>,
        originLevelKey: ResourceKey<Level>?,
        originObeliskPos: BlockPos?
    ): RunSiteRecord? {
        return data.find {
            it.templateId == templateId &&
                it.backendLevelKey == targetKey &&
                it.originLevelKey == originLevelKey &&
                it.originObeliskPos == originObeliskPos &&
                it.state != SiteState.ACTIVE
        }
    }

    private fun validCachedSeal(level: ServerLevel, spawn: BlockPos): Boolean =
        placementFits(level, spawn) && horizontalBounds(level).contains(spawn.x, spawn.z, ArrivalSiteLayout.FLOOR_RADIUS) &&
            level.getBlockState(spawn.below()).`is`(ModBlocks.RETURN_FONT.get())

    private fun placementFits(level: ServerLevel, feet: BlockPos): Boolean =
        level.isInWorldBounds(feet.below()) && level.isInWorldBounds(feet.above()) &&
            horizontalBounds(level).contains(feet.x, feet.z)

    private fun horizontalBounds(level: ServerLevel): ArrivalHorizontalBounds = level.worldBorder.let {
        ArrivalHorizontalBounds(it.minX, it.minZ, it.maxX, it.maxZ)
    }

    private fun resolveFirstArrival(level: ServerLevel, player: ServerPlayer, record: RunSiteRecord,
                                    config: BackendConfig, preparedFloor: BlockPos?): BlockPos? {
        val desired = record.siteCenter
        if (!horizontalBounds(level).contains(desired.x, desired.z)) return null
        val aether = AetherArrivalTerrainPolicy.requiresFirstArrivalCensus(record.backendLevelKey.location().toString(), false)
        val resolvedFloor = if (aether) {
            val floor = preparedFloor ?: return null
            val bounds = horizontalBounds(level)
            if (!bounds.contains(floor.x, floor.z, ArrivalSiteLayout.FLOOR_RADIUS + 1)) return null
            val chunks = AetherArrivalTerrainPolicy.centeredChunks(floor.x, floor.z)
            if (chunks.any { !bounds.intersectsChunk(it.x, it.z) }) return null
            // Revalidate the loaded footprint at the point of use, without a new search or promotion.
            val fresh = chunks.map { key -> countNativeAether(level, key) }
            if (!AetherArrivalTerrainPolicy.qualifies(fresh, 0) || !isCandidateFloor(level, floor) ||
                !AetherArrivalTerrainPolicy.qualifies(fresh, overwrittenNativeAether(level, floor, includeNeighborReserve = true))) return null
            floor
        } else {
            findSafeFloor(level, desired.x, desired.z, config.spawnSearchRadius)
                ?: BlockPos(desired.x, emergencySpawnY(level) - 1, desired.z)
        }
        if (!level.isInWorldBounds(resolvedFloor) ||
            !level.isInWorldBounds(resolvedFloor.above(ArrivalSiteLayout.CLEARANCE_HEIGHT + 1)) ||
            !horizontalBounds(level).contains(resolvedFloor.x, resolvedFloor.z, ArrivalSiteLayout.FLOOR_RADIUS)) return null
        val seal = resolvedFloor.above()
        val submerged = level.getFluidState(seal).`is`(net.minecraft.tags.FluidTags.WATER)
        if (submerged && (!safeSubmergedAnchor(level, resolvedFloor) || !bubbleShaftsReachSurface(level, resolvedFloor))) return null
        ensureArrivalAnchor(level, resolvedFloor)
        if (aether && !AetherArrivalTerrainPolicy.qualifies(
                AetherArrivalTerrainPolicy.centeredChunks(resolvedFloor.x, resolvedFloor.z).map { countNativeAether(level, it) }, 0)) return null
        val spawn = resolvedFloor.above(2).immutable()
        if (!validCachedSeal(level, spawn) || !arrivalLandingIsSafe(level, player, spawn)) return null
        record.spawnPos = spawn
        record.siteCenter = spawn
        record.siteBounds = boundsFor(spawn, level, config)
        markSiteDirty(level.server, immediate = true)
        return spawn
    }

    internal fun ensureArrivalAnchor(level: ServerLevel, floor: BlockPos) {
        val submerged = level.getFluidState(floor.above()).`is`(net.minecraft.tags.FluidTags.WATER)
        ArrivalSiteLayout.floorOffsets().forEach { offset ->
            val floorPos = floor.offset(offset)
            val corner = kotlin.math.abs(offset.x) == ArrivalSiteLayout.FLOOR_RADIUS &&
                kotlin.math.abs(offset.z) == ArrivalSiteLayout.FLOOR_RADIUS
            level.setBlock(floorPos,
                if (submerged && corner) Blocks.SOUL_SAND.defaultBlockState() else Blocks.STONE_BRICKS.defaultBlockState(), 3)
            var supportPos = floorPos.below()
            while (supportPos.y >= level.minBuildHeight && !level.getBlockState(supportPos).isSolid) {
                level.setBlock(supportPos, Blocks.STONE_BRICKS.defaultBlockState(), 3)
                supportPos = supportPos.below()
            }
            if (!submerged) {
                for (dy in 1..ArrivalSiteLayout.CLEARANCE_HEIGHT) {
                    level.setBlock(floorPos.above(dy), Blocks.AIR.defaultBlockState(), 3)
                }
            }
        }
        level.setBlock(floor.above(), ModBlocks.RETURN_FONT.get().defaultBlockState()
            .setValue(com.goodcontent.timedexpeditions.content.ObeliskBlock.WATERLOGGED, submerged), 3)
    }

    private fun landingCell(level: ServerLevel, pos: BlockPos): ArrivalLandingPolicy.Cell {
        val state = level.getBlockState(pos)
        return when {
            state.isAir -> ArrivalLandingPolicy.Cell.AIR
            state.`is`(Blocks.WATER) || state.`is`(Blocks.BUBBLE_COLUMN) -> ArrivalLandingPolicy.Cell.WATER
            else -> ArrivalLandingPolicy.Cell.OBSTRUCTION
        }
    }

    private fun safeSubmergedAnchor(level: ServerLevel, floor: BlockPos): Boolean =
        ArrivalLandingPolicy.submergedAnchor { landingCell(level, floor.above(it)) }

    private fun arrivalLandingIsSafe(level: ServerLevel, player: ServerPlayer, feet: BlockPos, allowWater: Boolean = true): Boolean {
        if (!placementFits(level, feet)) return false
        val target = Vec3.atBottomCenterOf(feet)
        val box = player.getDimensions(Pose.STANDING).makeBoundingBox(target)
        val border = level.worldBorder
        if (box.minX < border.minX || box.maxX > border.maxX || box.minZ < border.minZ || box.maxZ > border.maxZ ||
            box.minY < level.minBuildHeight || box.maxY > level.maxBuildHeight) return false
        if (!ArrivalLandingPolicy.safeBody(landingCell(level, feet), landingCell(level, feet.above()), allowWater)) return false
        return !level.getBlockCollisions(player, box).iterator().hasNext()
    }

    private fun blockOrNull(id: String): net.minecraft.world.level.block.Block? {
        val location = ResourceLocation.tryParse(id) ?: return null
        val block = BuiltInRegistries.BLOCK.get(location)
        return block.takeUnless { it == Blocks.AIR }
    }

    private fun playEntrySounds(level: ServerLevel, at: BlockPos) {
        level.playSound(null, at, SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.55f, 1.25f)
        level.playSound(null, at, SoundEvents.RESPAWN_ANCHOR_CHARGE, SoundSource.PLAYERS, 0.45f, 1.65f)
    }

    private fun playReturnSounds(level: ServerLevel, at: BlockPos) {
        level.playSound(null, at, SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.65f, 0.85f)
        level.playSound(null, at, SoundEvents.BEACON_DEACTIVATE, SoundSource.PLAYERS, 0.45f, 1.3f)
    }

    private fun mapOriginToTarget(config: BackendConfig, templateId: String, origin: BlockPos): BlockPos {
        val scale = config.coordinateScale ?: CanonicalTargetResolver.coordinateScale(templateId)
        return BlockPos((origin.x * scale).roundToInt(), origin.y, (origin.z * scale).roundToInt())
    }

    private fun findSafeFloor(level: ServerLevel, x: Int, z: Int, searchRadius: Int): BlockPos? {
        val radius = searchRadius.coerceAtLeast(0)
        for (dx in -radius..radius) {
            for (dz in -radius..radius) {
                val columnX = AetherArrivalTerrainPolicy.offsetColumn(x, dx) ?: continue
                val columnZ = AetherArrivalTerrainPolicy.offsetColumn(z, dz) ?: continue
                val floor = findSafeFloor(level, columnX, columnZ)
                if (floor != null) return floor
            }
        }
        return null
    }

    private class AetherPreparation(val level: ServerLevel, val handle: ActiveSiteHandle, val config: BackendConfig,
                                    val startedAt: Long) {
        private val search = AetherColumnSearch(handle.siteCenter.x, handle.siteCenter.z, config.spawnSearchRadius)
        private var window: List<AetherArrivalTerrainPolicy.Chunk> = emptyList()
        private val counts = mutableListOf<Long?>()
        private var floors: Iterator<BlockPos>? = null
        var resultExpiresAt: Long? = null
            private set
        var floor: BlockPos? = null
            private set
        var failure: String? = null
            private set

        fun releaseTickets() {
            window.forEach { level.chunkSource.removeRegionTicket(preparationTicket, ChunkPos(it.x, it.z), 0, handle.runId) }
            window = emptyList()
            counts.clear()
            floors = null
        }

        fun fail(now: Long, reason: String) {
            releaseTickets()
            failure = reason
            resultExpiresAt = now + RESULT_TTL
        }

        fun advance(now: Long) {
            val bounds = horizontalBounds(level)
            val columns = minOf(COLUMN_BUDGET, (4096 / level.height.coerceAtLeast(1)).coerceAtLeast(1))
            repeat(columns) {
                val (x, z) = search.column() ?: return fail(now, "No safe Aether landing was found.")
                if (!bounds.contains(x, z, ArrivalSiteLayout.FLOOR_RADIUS)) {
                    search.advanceColumn()
                    floors = null
                    return@repeat
                }
                val chunks = AetherArrivalTerrainPolicy.centeredChunks(x, z)
                if (chunks.any { !bounds.intersectsChunk(it.x, it.z) }) {
                    search.skipChunk()
                    floors = null
                    return@repeat
                }
                if (chunks != window) {
                    releaseTickets()
                    window = chunks
                    // Region tickets request full chunks without the synchronous getChunkFuture path.
                    window.forEach { level.chunkSource.addRegionTicket(preparationTicket, ChunkPos(it.x, it.z), 0, handle.runId) }
                    return
                }
                if (window.any { level.chunkSource.getChunkNow(it.x, it.z) == null }) return
                if (counts.size < window.size) {
                    repeat(minOf(CENSUS_BUDGET, window.size - counts.size)) {
                        counts += countNativeAether(level, window[counts.size])
                    }
                    if (counts.size < window.size) return
                }
                if (!AetherArrivalTerrainPolicy.qualifies(counts, 0)) {
                    search.skipChunk()
                    floors = null
                    return@repeat
                }
                val candidates = floors ?: candidateFloors(level, x, z).iterator().also { floors = it }
                if (candidates.hasNext()) {
                    val candidate = candidates.next()
                    if (AetherArrivalTerrainPolicy.qualifies(counts, overwrittenNativeAether(level, candidate))) {
                        floor = candidate
                        resultExpiresAt = now + RESULT_TTL
                    }
                    return // projecting a foundation's overwritten cells can be expensive
                }
                floors = null
                search.advanceColumn()
            }
        }
    }

    private fun countNativeAether(level: ServerLevel, key: AetherArrivalTerrainPolicy.Chunk): Long? {
        val chunk = level.chunkSource.getChunkNow(key.x, key.z) ?: return null
        var count: Long? = 0L
        for (section in chunk.sections) {
            section.states.count { state, amount ->
                count = AetherArrivalTerrainPolicy.addPaletteCount(
                    count, BuiltInRegistries.BLOCK.getKey(state.block).namespace, amount.toLong())
            }
        }
        return count
    }

    private fun overwrittenNativeAether(level: ServerLevel, floor: BlockPos, includeNeighborReserve: Boolean = false): Long {
        val submerged = level.getFluidState(floor.above()).`is`(net.minecraft.tags.FluidTags.WATER)
        val mutable = BlockPos.MutableBlockPos()
        return AetherArrivalTerrainPolicy.overwriteLoss(
            AetherArrivalTerrainPolicy.Cell(floor.x, floor.y, floor.z),
            AETHER_FOOTPRINT, ArrivalSiteLayout.CLEARANCE_HEIGHT, level.minBuildHeight, submerged, includeNeighborReserve,
        ) { cell ->
            val state = level.getBlockState(mutable.set(cell.x, cell.y, cell.z))
            AetherArrivalTerrainPolicy.Samples(state.isSolid, !state.isAir && BuiltInRegistries.BLOCK.getKey(state.block).namespace == "aether")
        }
    }

    internal fun findSafeFloor(level: ServerLevel, x: Int, z: Int): BlockPos? {
        // This includes corner shafts and support reads, not just the column itself.
        if (!horizontalBounds(level).contains(x, z, ArrivalSiteLayout.FLOOR_RADIUS)) return null
        level.getChunk(BlockPos(x, level.minBuildHeight, z))
        return candidateFloors(level, x, z).firstOrNull()
    }

    private fun candidateFloors(level: ServerLevel, x: Int, z: Int): Sequence<BlockPos> = sequence {
        val highestFeetY = level.maxBuildHeight - SPAWN_CLEARANCE - 1
        for (y in highestFeetY downTo level.minBuildHeight + 1) {
            val floor = BlockPos(x, y - 1, z)
            if (isCandidateFloor(level, floor)) yield(floor)
        }
    }

    private fun isCandidateFloor(level: ServerLevel, floor: BlockPos): Boolean {
        val state = level.getBlockState(floor)
        if (!state.isSolid || state.`is`(Blocks.BEDROCK) || !state.fluidState.isEmpty) return false
        val feet = floor.above()
        val head = floor.above(2)
        if (level.getBlockState(feet).isAir && level.getBlockState(head).isAir &&
            level.getFluidState(feet).isEmpty && level.getFluidState(head).isEmpty) return true
        return safeSubmergedAnchor(level, floor) && bubbleShaftsReachSurface(level, floor)
    }

    private fun bubbleShaftsReachSurface(level: ServerLevel, floor: BlockPos): Boolean =
        listOf(-ArrivalSiteLayout.FLOOR_RADIUS, ArrivalSiteLayout.FLOOR_RADIUS).all { dx ->
            listOf(-ArrivalSiteLayout.FLOOR_RADIUS, ArrivalSiteLayout.FLOOR_RADIUS).all shaft@{ dz ->
                var sawWater = false
                for (y in floor.y + 1 until level.maxBuildHeight) {
                    val pos = BlockPos(floor.x + dx, y, floor.z + dz)
                    val state = level.getBlockState(pos)
                    if (state.`is`(Blocks.WATER) && level.getFluidState(pos).isSource) {
                        sawWater = true
                    } else {
                        if (!state.isAir) return@shaft false
                        break
                    }
                }
                sawWater
            }
        }

    private fun emergencySpawnY(level: ServerLevel): Int {
        return max(level.minBuildHeight + 80, 72).coerceAtMost(level.maxBuildHeight - 4)
    }

    private fun boundsFor(center: BlockPos, level: ServerLevel, config: BackendConfig): SiteBounds {
        return SiteBounds(
            minX = center.x - config.runRadius,
            minY = level.minBuildHeight,
            minZ = center.z - config.runRadius,
            maxX = center.x + config.runRadius,
            maxY = level.maxBuildHeight - 1,
            maxZ = center.z + config.runRadius
        )
    }

    private fun site(server: MinecraftServer, siteId: UUID): RunSiteRecord? {
        return RunSiteSavedData.get(server).get(siteId)
    }

    private fun markSiteDirty(server: MinecraftServer, @Suppress("UNUSED_PARAMETER") immediate: Boolean = false) {
        RunSiteSavedData.get(server).setDirty()
    }

    private fun gameTime(server: MinecraftServer): Long = server.overworld().gameTime

    private fun configFor(templateId: String): BackendConfig {
        val definition = ObeliskDataManager.getObelisk(templateId)
            ?: ObeliskDataManager.allDimensionDrinks().firstOrNull {
                it.instanceTemplateId == templateId || it.targetDimension == templateId
            }
        return BackendConfig.from(definition, templateId)
    }

    private data class BackendConfig(
        val coordinateScale: Double?,
        val runRadius: Int,
        val spawnSearchRadius: Int
    ) {
        companion object {
            fun from(definition: ObeliskDefinition?, templateId: String): BackendConfig {
                return BackendConfig(
                    coordinateScale = definition?.coordinateScale ?: CanonicalTargetResolver.coordinateScale(templateId),
                    runRadius = definition?.runRadius ?: 96,
                    spawnSearchRadius = definition?.spawnSearchRadius ?: 16
                )
            }
        }
    }
}
