package com.goodcontent.timedexpeditions.runtime.run

import com.goodcontent.timedexpeditions.ObeliskConstants
import com.goodcontent.timedexpeditions.api.RunBeginResult
import com.goodcontent.timedexpeditions.api.RunHandle
import com.goodcontent.timedexpeditions.api.RunService
import com.goodcontent.timedexpeditions.api.event.FontAggregateReturnEvent
import com.goodcontent.timedexpeditions.api.event.FontEnterEvent
import com.goodcontent.timedexpeditions.content.ObeliskBlockEntity
import com.goodcontent.timedexpeditions.registry.ModBlocks
import com.goodcontent.timedexpeditions.data.CanonicalTargetResolver
import com.goodcontent.timedexpeditions.data.ObeliskDataManager
import com.goodcontent.timedexpeditions.runtime.backend.ActiveSiteHandle
import com.goodcontent.timedexpeditions.runtime.backend.ActiveSiteResult
import com.goodcontent.timedexpeditions.runtime.backend.EnterRunResult
import com.goodcontent.timedexpeditions.runtime.backend.PreparedSiteResult
import com.goodcontent.timedexpeditions.runtime.backend.PreparedSiteStatus
import com.goodcontent.timedexpeditions.runtime.backend.ReturnRunResult
import com.goodcontent.timedexpeditions.runtime.backend.RunBackendManager
import com.goodcontent.timedexpeditions.runtime.player.FontTravelAuthorization
import com.goodcontent.timedexpeditions.runtime.player.FontCompanions
import com.goodcontent.timedexpeditions.runtime.ui.RunBossBarManager
import com.mojang.logging.LogUtils
import net.minecraft.core.BlockPos
import net.minecraft.resources.ResourceKey
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.Level
import net.minecraftforge.common.MinecraftForge
import net.minecraftforge.event.TickEvent
import net.minecraftforge.event.entity.living.LivingDeathEvent
import net.minecraftforge.event.entity.player.PlayerEvent
import net.minecraftforge.event.server.ServerStartedEvent
import net.minecraftforge.event.server.ServerStoppedEvent
import net.minecraftforge.event.server.ServerStoppingEvent
import net.minecraftforge.eventbus.api.EventPriority
import net.minecraftforge.eventbus.api.SubscribeEvent
import java.util.UUID

internal fun isBoundAetherFall(dimension: String, y: Double, floor: Int, active: Boolean): Boolean =
    active && dimension == "aether:the_aether" && y <= floor

/** Owns dimensional-font sessions, entry charging, active drain, and safe returns. */
object RunRegistry : RunService {
    private const val MAX_ACTIVE_SESSIONS = 128
    private const val UNCLAIMED_ENTRY_TTL = 4 * 60 * 20L
    internal data class FontInteraction(val message: String, val drank: Boolean = false, val preparing: Boolean = false)

    private val logger = LogUtils.getLogger()
    private val backend = RunBackendManager.backend
    private val runs = linkedMapOf<UUID, RunRecord>()
    private val playerRunIds = linkedMapOf<UUID, UUID>()
    private val returningPlayers = linkedSetOf<UUID>()
    private val enteringPlayers = linkedSetOf<UUID>()
    private var totalEntries = 0L
    private var totalReturns = 0L
    private var forcedCleanups = 0L

    override fun getRun(playerId: UUID): RunHandle? = mutableRunForPlayer(playerId)?.toHandle()

    override fun getRunById(runId: UUID): RunHandle? = runs[runId]?.toHandle()

    fun get(runId: UUID): RunRecord? = runs[runId]?.deepCopy()

    fun protectsOrigin(font: ObeliskBlockEntity): Boolean = ownedOriginRun(font) != null

    private fun ownedOriginRun(font: ObeliskBlockEntity): RunRecord? {
        val level = font.level as? ServerLevel ?: return null
        fun matches(run: RunRecord) = run.ownsOrigin(font.obeliskId, level.dimension(), font.blockPos)
        return font.activeRunId?.let(runs::get)?.takeIf(::matches) ?: runs.values.firstOrNull(::matches)
    }

    fun snapshot(): List<RunRecord> = runs.values.map(RunRecord::deepCopy)

    fun currentRuns(): Collection<RunRecord> = runs.values.map(RunRecord::deepCopy)

    internal data class BossBarRun(val id: UUID, val level: ResourceKey<Level>?, val pos: BlockPos?,
                                   val fontId: UUID, val players: List<UUID>)

    internal fun bossBarRuns(): List<BossBarRun> = runs.values.mapNotNull(::bossBarRun)

    internal fun bossBarRun(run: RunRecord): BossBarRun? =
        if (run.state == RunState.ACTIVE && run.activePlayers.isNotEmpty())
            BossBarRun(run.id, run.originLevelKey, run.originObeliskPos, run.obeliskId, run.activePlayers.toList()) else null

    fun isPreparedInstanceReady(templateId: String): Boolean {
        val targetId = CanonicalTargetResolver.targetId(templateId)
        return ObeliskDataManager.allDimensionDrinks().any {
            it.id == templateId || it.instanceTemplateId == templateId || it.targetDimension == templateId ||
                it.instanceTemplateId == targetId || it.targetDimension == targetId
        }
    }

    fun describePreparedInstances(): String =
        "backend=${backend.javaClass.simpleName} sessions=${runs.size} " +
            "active=${runs.values.count { it.state == RunState.ACTIVE }} " +
            "dormant=${runs.values.count { it.state == RunState.WARMING_UP }} " +
            "players=${playerRunIds.size} tickets=${FontChunkTicketManager.activeTicketCount()} " +
            "entries=$totalEntries returns=$totalReturns forcedCleanups=$forcedCleanups"

    /** Test-only unbind without a return teleport: remote-chunk Tele Soak must never
     * re-enter its already visited origin chunk. This cannot be called in production. */
    fun abandonForHarness(player: ServerPlayer): Boolean {
        check(System.getProperty("bc.pack_test.debug") == "true") { "harness Font abandonment is disabled" }
        val record = mutableRunForPlayer(player.uuid) ?: return false
        check(player.uuid in record.activePlayers && record.backendLevelKey == player.serverLevel().dimension()) {
            "harness abandonment requires the player inside the active Font"
        }
        detachPlayer(record, player.uuid, disqualify = true)
        backend.clearPlayer(player.uuid)
        persistOrClose(player.server, record, "harness-remote-chunk-exit")
        return playerRunIds[player.uuid] == null
    }

    fun returnPlayer(player: ServerPlayer, disqualify: Boolean = true): Boolean =
        settleReturn(player, mutableRunForPlayer(player.uuid), disqualify, reportEvent = true, reason = "player-return")

    private fun settleReturn(player: ServerPlayer, record: RunRecord?, disqualify: Boolean, reportEvent: Boolean, reason: String): Boolean {
        if (!returningPlayers.add(player.uuid)) return false
        try {
            val companionSource = player.serverLevel()
            val result = try {
                backend.returnPlayer(player)
            } catch (failure: Exception) {
                logger.error("Font return failed; retaining assignment for player {} and run {}", player.uuid, record?.id, failure)
                ReturnRunResult.Rejected("transport failed")
            }
            val returned = result == ReturnRunResult.Returned
            if (com.goodcontent.timedexpeditions.PlaytestDiagnostics.LOG.enabled("transport")) {
                com.goodcontent.timedexpeditions.PlaytestDiagnostics.LOG.debug("transport", "font.return", playerContext(player),
                    if (returned) "returned" else "rejected",
                    when (result) { ReturnRunResult.Returned -> "native_transport"; ReturnRunResult.NotBound -> "not_bound"; else -> "backend_rejected" },
                    { com.goodcontent.timedexpeditions.diagnostics.PlaytestLog.fields("run", record?.id ?: "none", "binding_retained", !returned && record != null) })
            }
            if (!returned) return false

            val eligible = reportEvent && record != null && player.uuid in record.survivors &&
                player.uuid !in record.disqualifiedPlayers && player.uuid !in record.returnOnlyPlayers
            detachPlayer(record, player.uuid, disqualify)
            if (!playerRunIds.containsKey(player.uuid)) backend.clearPlayer(player.uuid)
            totalReturns++
            player.fallDistance = 0.0f
            if (record != null && runs[record.id] === record) {
                RunSavedData.get(player.server).upsert(record)
            }
            // Transport and durable detachment precede optional companion/event callbacks.
            try {
                FontCompanions.onReturn(player, companionSource)
            } catch (failure: Exception) {
                logger.error("Font companion return callback failed for {}", player.uuid, failure)
            }
            if (eligible && record != null) {
                try {
                    FontEventContextResolver.resolve(record)?.let { postAggregateReturnEvent(player, record, it) }
                } catch (failure: Exception) {
                    logger.error("Font return event failed for run {}", record.id, failure)
                }
            }
            persistOrClose(player.server, record, reason)
            return true
        } finally {
            returningPlayers -= player.uuid
        }
    }

    fun drinkReturnFont(player: ServerPlayer): String = drinkReturnFontInteraction(player).message

    internal fun drinkReturnFontInteraction(player: ServerPlayer): FontInteraction = if (returnPlayer(player)) {
        FontInteraction("Drinking from return font...", drank = true)
    } else FontInteraction("The return font has nowhere to send you.")

    fun clearPlayerAssignment(server: MinecraftServer, playerId: UUID): Boolean {
        val record = mutableRunForPlayer(playerId) ?: return false
        detachPlayer(record, playerId, disqualify = true)
        backend.clearPlayer(playerId)
        forcedCleanups++
        persistOrClose(server, record, "assignment-cleared")
        return true
    }

    override fun beginRun(server: MinecraftServer, obeliskId: UUID, definitionId: String): RunBeginResult {
        val created = createRun(server, obeliskId, definitionId, null, null, null)
            ?: return RunBeginResult.Rejected("Run is unavailable for ${displayName(definitionId)} right now")
        return RunBeginResult.Accepted(created.toHandle())
    }

    internal fun consoleSmokeEnabled(): Boolean = java.lang.Boolean.getBoolean("bc.pack_test.debug") ||
        java.lang.Boolean.getBoolean("forge.gameTestServer")

    internal fun beginConsoleSmokeRun(server: MinecraftServer, definitionId: String): RunBeginResult {
        check(consoleSmokeEnabled()) { "Console smoke is only available to test fixtures" }
        val created = createRun(server, UUID.randomUUID(), definitionId, null, null, null, consoleSmoke = true)
            ?: return RunBeginResult.Rejected("Run is unavailable for ${displayName(definitionId)} right now")
        return RunBeginResult.Accepted(created.toHandle())
    }

    internal fun closeConsoleSmokeRun(server: MinecraftServer, runId: UUID): Boolean {
        if (!consoleSmokeEnabled() || runs[runId]?.mayCleanConsoleSmoke() != true) return false
        return closeRun(server, runId, "console-smoke", successfulCompletion = false)
    }

    override fun finishRun(server: MinecraftServer, runId: UUID): Boolean =
        closeRun(server, runId, "finished", successfulCompletion = true)

    internal fun recordDamage(playerId: UUID, levelKey: ResourceKey<Level>, amount: Float): Boolean = false

    internal fun recordKill(server: MinecraftServer, playerId: UUID, levelKey: ResourceKey<Level>): Boolean = false

    internal fun recordMonsterDeath(server: MinecraftServer, levelKey: ResourceKey<Level>, pos: BlockPos): Boolean = false

    fun activateObelisk(player: ServerPlayer, obelisk: ObeliskBlockEntity, pos: BlockPos): String? =
        activateInteraction(player, obelisk, pos).message

    internal fun activateInteraction(player: ServerPlayer, obelisk: ObeliskBlockEntity, pos: BlockPos): FontInteraction {
        if (!enteringPlayers.add(player.uuid)) return FontInteraction("Your Font entry is already in progress.")
        try {
            return activateObeliskOnce(player, obelisk, pos)
        } finally {
            enteringPlayers -= player.uuid
        }
    }

    private fun activateObeliskOnce(player: ServerPlayer, obelisk: ObeliskBlockEntity, pos: BlockPos): FontInteraction {
        if (!obelisk.blockState.`is`(ModBlocks.OBELISK.get()) ||
            !obelisk.blockState.getValue(com.goodcontent.timedexpeditions.content.ObeliskBlock.BOUND)) {
            outcome("font.activate", "rejected", "unbound_origin", originId = obelisk.obeliskId)
            return FontInteraction("This harvested font is unbound and cannot open an expedition.")
        }
        val current = mutableRunForPlayer(player.uuid)
        if (current != null) {
            outcome("font.activate", "rejected", "already_bound", current.id, obelisk.obeliskId)
            return if (current.obeliskId == obelisk.obeliskId) {
                FontInteraction("You are already bound to this font.")
            } else {
                FontInteraction("You are already bound to another font.")
            }
        }

        val existing = ownedOriginRun(obelisk)
        if (existing != null) {
            val initial = existing.state == RunState.ALLOCATED
            if (!initial && existing.state != RunState.ACTIVE) {
                outcome("font.join", "deferred", "interrupted_travelers_pending", existing.id, obelisk.obeliskId)
                return FontInteraction("This dimensional font is waiting for interrupted travelers to reconnect.")
            }
            val cost = if (initial) obelisk.getStartChargeCost() else obelisk.getJoinChargeCost()
            if (obelisk.chargeStored < cost) {
                outcome("font.join", "rejected", "insufficient_charge", existing.id, obelisk.obeliskId)
                return FontInteraction("The font needs ${cost.toInt()} charge to admit a traveler.")
            }
            if (obelisk.activeRunId != existing.id) obelisk.setActiveRun(existing.id)
            return attemptEntry(existing, player, obelisk, cost, initial)
        }
        if (obelisk.activeRunId != null) {
            obelisk.setActiveRun(null)
        }

        if (runs.size >= MAX_ACTIVE_SESSIONS) {
            outcome("font.activate", "rejected", "session_limit", originId = obelisk.obeliskId)
            return FontInteraction("Too many dimensional fonts are active right now.")
        }
        val templateId = templateIdForDefinition(obelisk.definitionId)
        backend.validateTemplate(player.server, templateId)?.let {
            outcome("font.activate", "rejected", "invalid_template", originId = obelisk.obeliskId)
            return FontInteraction("Cannot open ${displayName(obelisk.definitionId)}: $it")
        }
        if (obelisk.chargeStored < obelisk.getStartChargeCost()) {
            outcome("font.activate", "rejected", "insufficient_charge", originId = obelisk.obeliskId)
            return FontInteraction("The font needs ${obelisk.getStartChargeCost().toInt()} charge to open.")
        }

        val created = createRun(
            server = player.server,
            obeliskId = obelisk.obeliskId,
            definitionId = obelisk.definitionId,
            originLevelKey = player.serverLevel().dimension(),
            originObeliskPos = pos,
            ownerId = player.uuid
        ) ?: return FontInteraction("Run is unavailable for ${displayName(obelisk.definitionId)} right now")
        obelisk.setActiveRun(created.id)
        return attemptEntry(created, player, obelisk, obelisk.getStartChargeCost(), initial = true)
    }

    private fun attemptEntry(record: RunRecord, player: ServerPlayer, font: ObeliskBlockEntity,
                             cost: Double, initial: Boolean): FontInteraction {
        val server = player.server
        if (!FontChunkTicketManager.acquire(server, record)) {
            closeRun(server, record.id, "origin-ticket-unavailable")
            return FontInteraction("The dimensional font could not keep its origin loaded.")
        }
        val result = enterPlayer(server, record, player, font, cost)
        if (initial && !result.drank && !result.preparing && runs[record.id] === record &&
            record.activePlayers.isEmpty() && record.pendingPlayers.isEmpty()) {
            closeRun(server, record.id, "initial-entry-rejected")
        }
        return result
    }

    @SubscribeEvent
    fun onServerStarted(event: ServerStartedEvent) {
        backend.stop(event.server)
        runs.values.toList().forEach { FontChunkTicketManager.release(event.server, it) }
        runs.clear()
        playerRunIds.clear()
        returningPlayers.clear()
        enteringPlayers.clear()
        FontChunkTicketManager.clearRuntimeState()
        val saved = RunSavedData.get(event.server)
        val restored = restoreRunAssignments(saved.values())
        restored.retained.forEach {
            FontEventContextResolver.capture(it)
            runs[it.id] = it
        }
        playerRunIds.putAll(restored.byPlayer)
        saved.replaceAll(runs.values)
        restored.empty.forEach { record ->
            activeHandle(event.server, record)?.let { backend.destroyRun(event.server, it, "empty-restored-run") }
            clearOriginObelisk(event.server, record)
        }
        if (runs.isNotEmpty()) {
            logger.info("Restored {} dimensional font sessions dormant without chunk tickets", runs.size)
        }
    }

    // Aether transfers falling players at the tail of Entity.tick. Extract first, while
    // the traveler and companions are still in the expedition dimension.
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    fun onAetherFall(event: TickEvent.PlayerTickEvent) {
        if (event.phase != TickEvent.Phase.START) return
        val player = event.player as? ServerPlayer ?: return
        val level = player.serverLevel()
        if (player.y > level.minBuildHeight || !player.isAlive || player.isSpectator) return
        val run = mutableRunForPlayer(player.uuid) ?: return
        if (run.backendLevelKey != level.dimension() || player.uuid in returningPlayers) return
        if (isBoundAetherFall(level.dimension().location().toString(), player.y, level.minBuildHeight,
                player.uuid in run.activePlayers)) {
            returnPlayer(player)
        }
    }

    @SubscribeEvent
    fun onServerTick(event: TickEvent.ServerTickEvent) {
        if (event.phase != TickEvent.Phase.END) return
        backend.tick(event.server)
        if (currentGameTime(event.server) % ObeliskConstants.TICKS_PER_SECOND != 0L) return
        val now = currentGameTime(event.server)
        runs.values.toList().forEach { record ->
            if (record.state == RunState.ACTIVE) tickActiveRun(event.server, record)
            else if (record.state == RunState.ALLOCATED && record.activePlayers.isEmpty() && record.pendingPlayers.isEmpty() &&
                now - record.createdGameTime >= UNCLAIMED_ENTRY_TTL) closeRun(event.server, record.id, "unclaimed-entry-timeout")
        }
    }

    @SubscribeEvent
    fun onPlayerLoggedIn(event: PlayerEvent.PlayerLoggedInEvent) {
        val player = event.entity as? ServerPlayer ?: return
        val record = mutableRunForPlayer(player.uuid) ?: return
        if (record.state == RunState.FINISHING || player.uuid in record.returnOnlyPlayers) {
            if (!settleReturn(player, record, disqualify = false, reportEvent = record.reportReturnOnClose, reason = "reconnect-return")) {
                notifyPendingReturn(player)
            }
            return
        }
        if (activeHandle(player.server, record) == null) {
            closeRun(player.server, record.id, "site-unavailable")
            if (playerRunIds[player.uuid] == record.id) notifyPendingReturn(player)
            return
        }
        if (player.uuid in record.pendingPlayers) {
            val origin = getOriginObelisk(player.server, record)
            if (origin == null || !FontChunkTicketManager.acquire(player.server, record)) {
                closeRun(player.server, record.id, "origin-ticket-unavailable")
                if (playerRunIds[player.uuid] == record.id) notifyPendingReturn(player)
                return
            }
            record.pendingPlayers -= player.uuid
            record.activePlayers += player.uuid
            record.state = RunState.ACTIVE
            record.updatedGameTime = currentGameTime(player.server)
            origin.setActiveRun(record.id)
            RunSavedData.get(player.server).upsert(record)
        }
    }

    @SubscribeEvent
    fun onPlayerLoggedOut(event: PlayerEvent.PlayerLoggedOutEvent) {
        val player = event.entity as? ServerPlayer ?: return
        val record = mutableRunForPlayer(player.uuid) ?: return
        record.activePlayers -= player.uuid
        record.pendingPlayers += player.uuid
        backend.clearPlayer(player.uuid)
        persistOrClose(player.server, record, "player-logout")
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    fun onLivingDeath(event: LivingDeathEvent) {
        // LOWEST observes the final event result after revival/zero-heart integrations have had
        // their chance to cancel it. A canceled lethal crossing must retain its Font binding.
        if (event.isCanceled) return
        val player = event.entity as? ServerPlayer ?: return
        FontTravelAuthorization.clear(player.uuid)
        val record = mutableRunForPlayer(player.uuid) ?: return
        detachPlayer(record, player.uuid, disqualify = true)
        backend.clearPlayer(player.uuid)
        forcedCleanups++
        persistOrClose(player.server, record, "player-death")
    }

    @SubscribeEvent
    fun onPlayerChangedDimension(event: PlayerEvent.PlayerChangedDimensionEvent) {
        // Dimension travel does not consume an active Font. The return Font and
        // charge expiry still use the recorded origin for their return transport.
    }

    // Kept as a source-compatible no-op for older GameTests; death cleanup is immediate now.
    fun onPlayerRespawn(event: PlayerEvent.PlayerRespawnEvent) {
        FontTravelAuthorization.clear(event.entity.uuid)
    }

    @SubscribeEvent
    fun onServerStopping(event: ServerStoppingEvent) {
        backend.stop(event.server)
        // A clean restart is a pause, not an extraction. Save every participant as
        // pending and release runtime tickets without destroying the recorded site.
        runs.values.forEach { record ->
            record.activePlayers.forEach { backend.clearPlayer(it) }
            record.suspendPlayers()
            record.updatedGameTime = currentGameTime(event.server)
            RunBossBarManager.removeBossBar(record.id)
            FontChunkTicketManager.release(event.server, record)
        }
        RunSavedData.get(event.server).replaceAll(runs.values)
    }

    @SubscribeEvent
    fun onServerStopped(@Suppress("UNUSED_PARAMETER") event: ServerStoppedEvent) {
        runs.clear()
        playerRunIds.clear()
        returningPlayers.clear()
        enteringPlayers.clear()
        FontChunkTicketManager.clearRuntimeState()
    }

    fun restoreFromSavedData(server: MinecraftServer) {
        onServerStarted(ServerStartedEvent(server))
    }

    private fun createRun(
        server: MinecraftServer,
        obeliskId: UUID,
        definitionId: String,
        originLevelKey: ResourceKey<Level>?,
        originObeliskPos: BlockPos?,
        ownerId: UUID?,
        consoleSmoke: Boolean = false
    ): RunRecord? {
        if (runs.size >= MAX_ACTIVE_SESSIONS) return null
        val runId = UUID.randomUUID()
        val templateId = templateIdForDefinition(definitionId)
        val prepared = when (val result = backend.requestPreparedSite(server, templateId, originLevelKey, originObeliskPos)) {
            is PreparedSiteResult.Accepted -> result.handle
            is PreparedSiteResult.Rejected -> {
                outcome("font.prepare", "rejected", "backend_rejected", runId, obeliskId)
                return null
            }
        }
        val ready = backend.pollPreparedSite(server, prepared) as? PreparedSiteStatus.Ready ?: run {
            outcome("font.prepare", "deferred", "site_not_ready", runId, obeliskId)
            return null
        }
        val active = when (val result = backend.activateRun(server, prepared, runId, ownerId)) {
            is ActiveSiteResult.Accepted -> result
            is ActiveSiteResult.Rejected -> {
                outcome("font.activate", "rejected", "backend_rejected", runId, obeliskId)
                return null
            }
        }
        val now = currentGameTime(server)
        return RunRecord(
            id = runId,
            instanceId = prepared.siteId,
            obeliskId = obeliskId,
            definitionId = definitionId,
            instanceTemplateId = templateId,
            originLevelKey = originLevelKey,
            originObeliskPos = originObeliskPos,
            backendLevelKey = active.handle.backendLevelKey,
            backendSiteCenter = active.handle.siteCenter,
            backendSiteBounds = active.handle.siteBounds,
            spawnPos = (active.spawnPos ?: ready.spawnPos)?.immutable(),
            createdGameTime = now,
            updatedGameTime = now,
            state = RunState.ALLOCATED,
            consoleSmoke = consoleSmoke
        ).also {
            runs[it.id] = it
            RunSavedData.get(server).upsert(it)
        }
    }

    private fun enterPlayer(
        server: MinecraftServer,
        record: RunRecord,
        player: ServerPlayer,
        chargeSource: ObeliskBlockEntity,
        entryCost: Double
    ): FontInteraction {
        val handle = activeHandle(server, record) ?: run {
            outcome("font.entry", "rejected", "destination_unavailable", record.id, record.obeliskId)
            return FontInteraction("The dimensional font destination is unavailable.")
        }
        val companionSource = player.serverLevel()
        val companionSourcePos = player.position()
        return when (val result = backend.enterPlayer(player, handle)) {
            EnterRunResult.Entered -> {
                if (!chargeSource.drainCharge(entryCost)) {
                    // Transport already succeeded. Own the pending return before asking the
                    // backend to undo it; no debit means no active membership or reward.
                    record.retainUnpaidArrival(player.uuid)
                    record.updatedGameTime = currentGameTime(server)
                    playerRunIds[player.uuid] = record.id
                    RunSavedData.get(server).upsert(record)
                    outcome("font.entry", "rollback_requested", "charge_changed", record.id, record.obeliskId)
                    if (settleReturn(player, record, disqualify = true, reportEvent = false, reason = "unpaid-entry-return")) {
                        return FontInteraction("The font no longer has enough charge. You were returned to its origin.")
                    }
                    persistOrClose(server, record, "unpaid-entry-pending")
                    return FontInteraction("The font no longer has enough charge. Your return is saved; use /font return when the origin is available.")
                }
                record.activePlayers += player.uuid
                record.participants += player.uuid
                record.survivors += player.uuid
                record.disqualifiedPlayers -= player.uuid
                record.state = RunState.ACTIVE
                record.updatedGameTime = currentGameTime(server)
                playerRunIds[player.uuid] = record.id
                refreshSpawnPos(server, record)
                FontEventContextResolver.capture(record)
                RunSavedData.get(server).upsert(record)
                totalEntries++
                if (com.goodcontent.timedexpeditions.PlaytestDiagnostics.LOG.enabled("lifecycle"))
                    com.goodcontent.timedexpeditions.diagnostics.FeatureTelemetry.entry(com.goodcontent.timedexpeditions.PlaytestDiagnostics.LOG, playerContext(player), record.id, true)
                try {
                    FontCompanions.onEnter(player, companionSource, companionSourcePos)
                } catch (failure: Exception) {
                    logger.error("Companions failed to join committed Font run {}", record.id, failure)
                }
                try {
                    postFontEnterEvent(player, record)
                } catch (failure: Exception) {
                    logger.error("Post-entry event failed for committed Font run {}", record.id, failure)
                }
                FontInteraction("Drinking from ${displayName(record.definitionId)}...", drank = true)
            }
            is EnterRunResult.Preparing -> FontInteraction(result.detail, preparing = true)
            is EnterRunResult.Rejected -> {
                if (com.goodcontent.timedexpeditions.PlaytestDiagnostics.LOG.enabled("lifecycle"))
                    com.goodcontent.timedexpeditions.diagnostics.FeatureTelemetry.entry(com.goodcontent.timedexpeditions.PlaytestDiagnostics.LOG, playerContext(player), record.id, false)
                FontInteraction("The dimensional font destination is unavailable: ${result.reason}")
            }
        }
    }

    private fun closeRun(
        server: MinecraftServer,
        runId: UUID,
        reason: String,
        successfulCompletion: Boolean = false,
        extraction: Boolean = false
    ): Boolean {
        val record = runs[runId] ?: return false
        if (record.state == RunState.FINISHING || record.state == RunState.FINISHED) return false
        // Keep the origin and every unreturned traveler in the saved record, even if nobody
        // is online or the destination currently cannot accept a return.
        record.beginClosing(successfulCompletion || extraction)
        record.updatedGameTime = currentGameTime(server)
        RunSavedData.get(server).upsert(record)
        RunBossBarManager.removeBossBar(runId)
        try {
            for (playerId in record.pendingPlayers.toList()) {
                if (runs[runId] !== record || playerRunIds[playerId] != runId) continue
                val player = server.playerList.getPlayer(playerId) ?: continue
                if (!settleReturn(player, record, disqualify = false, reportEvent = record.reportReturnOnClose, reason = reason)) {
                    notifyPendingReturn(player)
                }
            }
        } finally {
            if (runs[runId] === record) {
                finishClosedRun(server, record, reason)
                FontChunkTicketManager.release(server, record)
            }
        }
        return true
    }

    private fun finishClosedRun(server: MinecraftServer, record: RunRecord, reason: String) {
        if (runs[record.id] !== record || record.state != RunState.FINISHING || record.pendingPlayers.isNotEmpty()) return
        FontChunkTicketManager.release(server, record)
        clearOriginObelisk(server, record)
        activeHandle(server, record)?.let { backend.destroyRun(server, it, reason) }
        runs.remove(record.id)
        RunSavedData.get(server).remove(record.id)
        outcome("font.close", "bindings_cleared", reason, record.id, record.obeliskId)
    }

    private fun notifyPendingReturn(player: ServerPlayer) {
        player.sendSystemMessage(net.minecraft.network.chat.Component.literal(
            "The Font could not return you. Your return is still saved; use /font return when the origin is available."))
    }

    private fun playerContext(player: ServerPlayer) = com.goodcontent.timedexpeditions.diagnostics.PlaytestLog.Context(
        "server", player.serverLevel().dimension().location().toString(), player.serverLevel().gameTime, player.uuid.toString(), "")

    private fun outcome(event: String, result: String, reason: String, runId: UUID? = null, originId: UUID? = null) {
        val log = com.goodcontent.timedexpeditions.PlaytestDiagnostics.LOG
        // These callbacks may hold only cached run/origin identities; do not resolve a world solely for logging.
        if (log.enabled("lifecycle")) log.event("lifecycle", event, "server", result, reason,
            { com.goodcontent.timedexpeditions.diagnostics.PlaytestLog.fields("run", runId ?: "UNKNOWN", "origin", originId ?: "UNKNOWN") })
    }

    private fun persistOrClose(server: MinecraftServer, record: RunRecord?, reason: String) {
        if (record == null || runs[record.id] !== record) return
        if (record.state == RunState.FINISHING) {
            if (record.pendingPlayers.isEmpty()) {
                finishClosedRun(server, record, reason)
            } else {
                record.updatedGameTime = currentGameTime(server)
                RunSavedData.get(server).upsert(record)
            }
            return
        }
        if (record.activePlayers.isEmpty() && record.pendingPlayers.isEmpty()) {
            closeRun(server, record.id, reason)
        } else {
            if (record.activePlayers.isEmpty()) {
                record.state = RunState.WARMING_UP
                RunBossBarManager.removeBossBar(record.id)
                FontChunkTicketManager.release(server, record)
            } else {
                record.state = RunState.ACTIVE
                if (!FontChunkTicketManager.acquire(server, record)) {
                    closeRun(server, record.id, "origin-ticket-unavailable")
                    return
                }
            }
            record.updatedGameTime = currentGameTime(server)
            RunSavedData.get(server).upsert(record)
        }
    }

    private fun detachPlayer(record: RunRecord?, playerId: UUID, disqualify: Boolean) {
        if (record == null) return
        playerRunIds.remove(playerId, record.id)
        record.activePlayers.remove(playerId)
        record.pendingPlayers.remove(playerId)
        record.returnOnlyPlayers.remove(playerId)
        if (disqualify) {
            record.survivors.remove(playerId)
            record.disqualifiedPlayers += playerId
        }
    }

    private fun mutableRunForPlayer(playerId: UUID): RunRecord? {
        val runId = playerRunIds[playerId] ?: return null
        return runs[runId] ?: run {
            playerRunIds.remove(playerId)
            null
        }
    }

    private fun activeHandle(server: MinecraftServer, record: RunRecord): ActiveSiteHandle? {
        return backend.findActiveHandle(server, record.instanceId)?.takeIf {
            it.runId == record.id && it.templateId == record.instanceTemplateId && it.backendLevelKey == record.backendLevelKey
        }
    }

    private fun refreshSpawnPos(server: MinecraftServer, record: RunRecord) {
        val handle = activeHandle(server, record) ?: return
        record.backendSiteCenter = handle.siteCenter.immutable()
        record.backendSiteBounds = handle.siteBounds
        handle.spawnPos?.let { record.spawnPos = it.immutable() }
    }

    private fun postFontEnterEvent(player: ServerPlayer, record: RunRecord) {
        val context = FontEventContextResolver.resolve(record) ?: return
        MinecraftForge.EVENT_BUS.post(
            FontEnterEvent(
                player = player,
                runId = record.id,
                definitionId = context.definitionId,
                targetDimension = context.targetDimension,
                aggregateId = context.aggregateId
            )
        )
    }

    private fun postAggregateReturnEvent(
        player: ServerPlayer,
        record: RunRecord,
        context: FontEventContext
    ) {
        MinecraftForge.EVENT_BUS.post(
            FontAggregateReturnEvent(
                player = player,
                runId = record.id,
                definitionId = context.definitionId,
                targetDimension = context.targetDimension,
                aggregateId = context.aggregateId
            )
        )
    }

    private fun tickActiveRun(server: MinecraftServer, record: RunRecord) {
        val handle = activeHandle(server, record)
        record.activePlayers.toList().forEach { playerId ->
            val player = server.playerList.getPlayer(playerId)
            if (player == null) {
                record.activePlayers -= playerId
                record.pendingPlayers += playerId
            } else if (handle == null) {
                closeRun(server, record.id, "site-unavailable")
                return
            } else if (backend.isPlayerInRun(player, handle)) {
                // A player reaches this branch only while still in the active Font dimension.
                // This is an admitted immediate-risk window, so it may stop
                // Sleeping Overhaul's accelerated sleep without changing ordinary simulation.
                FontSleepDangerAdmission.interrupt(player, record.state == RunState.ACTIVE, stillInWindow = true)
            }
        }
        if (runs[record.id] !== record) return
        if (record.activePlayers.isEmpty()) {
            persistOrClose(server, record, "no-active-players")
            return
        }

        val obelisk = getOriginObelisk(server, record)
        if (obelisk == null) {
            closeRun(server, record.id, "origin-font-unavailable")
            return
        }
        record.ticksElapsed += ObeliskConstants.TICKS_PER_SECOND
        record.updatedGameTime = currentGameTime(server)
        // A session keeps its configured solo duration. Joining or leaving travelers must not
        // shorten the remaining time for everyone already in the Font.
        val drain = obelisk.getModifiedBaseDrain()
        if (!obelisk.drainCharge(drain)) {
            record.state = RunState.FAILED
            closeRun(server, record.id, "charge-depleted", extraction = true)
            return
        }
        RunSavedData.get(server).upsert(record)
    }

    private fun getOriginObelisk(server: MinecraftServer, record: RunRecord): ObeliskBlockEntity? {
        val level = record.originLevelKey?.let(server::getLevel) ?: return null
        val pos = record.originObeliskPos ?: return null
        level.getChunk(pos.x shr 4, pos.z shr 4)
        return (level.getBlockEntity(pos) as? ObeliskBlockEntity)?.takeIf {
            it.obeliskId == record.obeliskId && (it.activeRunId == null || it.activeRunId == record.id)
        }
    }

    private fun clearOriginObelisk(server: MinecraftServer, record: RunRecord) {
        val level = record.originLevelKey?.let(server::getLevel) ?: return
        val obelisk = record.originObeliskPos?.let(level::getBlockEntity) as? ObeliskBlockEntity ?: return
        if (obelisk.obeliskId == record.obeliskId && obelisk.activeRunId == record.id) obelisk.setActiveRun(null)
    }

    private fun templateIdForDefinition(definitionId: String): String =
        ObeliskDataManager.getObelisk(definitionId)?.instanceTemplateId ?: definitionId

    private fun displayName(definitionId: String): String =
        ObeliskDataManager.getObelisk(definitionId)?.displayName ?: definitionId

    private fun currentGameTime(server: MinecraftServer): Long = server.overworld().gameTime
}
