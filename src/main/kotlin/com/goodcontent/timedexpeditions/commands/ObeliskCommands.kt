package com.goodcontent.timedexpeditions.commands

import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.logging.LogUtils
import com.goodcontent.timedexpeditions.api.RunBeginResult
import com.goodcontent.timedexpeditions.data.ObeliskDataManager
import com.goodcontent.timedexpeditions.content.ObeliskBlockEntity
import com.goodcontent.timedexpeditions.content.ObeliskBlock
import com.goodcontent.timedexpeditions.registry.ModBlocks
import com.goodcontent.timedexpeditions.runtime.ObeliskRuntimeService
import com.goodcontent.timedexpeditions.runtime.backend.CanonicalDimensionBackend
import com.goodcontent.timedexpeditions.runtime.backend.RunBackendManager
import com.goodcontent.timedexpeditions.runtime.run.RunState
import com.goodcontent.timedexpeditions.runtime.backend.RunSiteSavedData
import com.goodcontent.timedexpeditions.runtime.backend.SiteState
import com.goodcontent.timedexpeditions.runtime.run.RunRegistry
import com.goodcontent.timedexpeditions.runtime.run.RunSavedData
import com.goodcontent.timedexpeditions.trade.FontLocationSavedData
import com.goodcontent.timedexpeditions.worldgen.FontSelector
import net.minecraft.commands.Commands
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.arguments.UuidArgument
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Style
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraftforge.event.RegisterCommandsEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import java.util.UUID
import kotlin.math.sqrt

object ObeliskCommands {
    private val logger = LogUtils.getLogger()

    @SubscribeEvent
    fun onRegisterCommands(event: RegisterCommandsEvent) {
        val root = Commands.literal("font").requires { it.hasPermission(2) }

        root.then(
            Commands.literal("audit").executes { ctx ->
                val eligible = FontSelector.eligible(ObeliskDataManager.enabledDimensionDrinks())
                val normalized = FontSelector.normalizedWeights(eligible)
                val weights = normalized.entries.joinToString { "${it.key}=${"%.4f".format(it.value)}" }
                    .ifEmpty { "none" }
                val data = FontLocationSavedData.get(ctx.source.server)
                val indexed = data.snapshot().groupingBy { it.definitionId }.eachCount().toSortedMap()
                val sold = data.salesSnapshot()
                ctx.source.sendSuccess({ Component.literal("Font candidate weights: $weights") }, false)
                ctx.source.sendSuccess({ Component.literal("Indexed natural Fonts: $indexed") }, false)
                ctx.source.sendSuccess({ Component.literal("Font maps sold: $sold") }, false)
                1
            }
        )

        root.then(
            Commands.literal("find").executes { ctx ->
                val definitions = FontSelector.eligible(ObeliskDataManager.enabledDimensionDrinks())
                val found = FontLocationSavedData.get(ctx.source.server)
                    .locationsByDefinition(definitions.mapTo(linkedSetOf()) { it.id })
                ctx.source.sendSuccess({
                    Component.literal("Naturally generated dimensional Fonts indexed in this world (loaded chunks only):")
                }, false)
                definitions.forEach { definition ->
                    val location = found[definition.id]
                    if (location == null) {
                        ctx.source.sendSuccess({
                            Component.literal("${definition.displayName} [${definition.id}]: NOT FOUND — explore more terrain to generate and index a Font")
                        }, false)
                    } else {
                        val pos = location.pos
                        val command = "/execute in ${location.level.location()} run tp @s ${pos.x} ${pos.y + 2} ${pos.z}"
                        val coordinates = Component.literal("${pos.x}, ${pos.y}, ${pos.z}")
                            .setStyle(Style.EMPTY
                                .withClickEvent(ClickEvent(ClickEvent.Action.RUN_COMMAND, command))
                                .withHoverEvent(net.minecraft.network.chat.HoverEvent(
                                    net.minecraft.network.chat.HoverEvent.Action.SHOW_TEXT,
                                    Component.literal("Click to visit this naturally generated Font")
                                )))
                        ctx.source.sendSuccess({
                            Component.literal("${definition.displayName} [${definition.id}] in ${location.level.location()} at ")
                                .append(coordinates)
                        }, false)
                    }
                }
                if (definitions.isEmpty()) {
                    ctx.source.sendFailure(Component.literal("No enabled, positive-weight Font definitions are configured."))
                    0
                } else {
                    if (found.size < definitions.size) {
                        ctx.source.sendFailure(Component.literal("Found ${found.size}/${definitions.size} Font types. The index never generates or loads chunks; explore terrain and run /font find again."))
                        0
                    } else {
                        ctx.source.sendSuccess({ Component.literal("Found all ${definitions.size} configured Font types.") }, false)
                        1
                    }
                }
            }
        )

        root.then(
            Commands.literal("debug_spawn")
                .executes { ctx ->
                    spawnDebugObelisk(ctx.source.playerOrException, null)
                }
                .then(
                    Commands.argument("template", StringArgumentType.word()).executes { ctx ->
                        spawnDebugObelisk(
                            ctx.source.playerOrException,
                            StringArgumentType.getString(ctx, "template")
                        )
                    }
                )
        )

        if (System.getProperty("bc.pack_test.debug") == "true") {
            root.then(
                Commands.literal("harness_enter")
                    .then(Commands.argument("template", StringArgumentType.word()).executes { ctx ->
                        val player = ctx.source.playerOrException
                        val template = StringArgumentType.getString(ctx, "template")
                        var stage = "locate_spawn"
                        var pos: BlockPos? = null
                        try {
                            val spawnPos = checkNotNull(debugSpawnPos(player.serverLevel(), player.blockPosition())) {
                                "harness Font has no safe loaded origin"
                            }
                            pos = spawnPos
                            stage = "spawn_obelisk"
                            if (spawnDebugObelisk(player, template) != 1) return@executes 0
                            stage = "validate_block_entity"
                            val origin = checkNotNull(player.serverLevel().getBlockEntity(spawnPos) as? ObeliskBlockEntity) {
                                "harness Font block entity missing at $spawnPos"
                            }
                            val level = player.serverLevel()
                            val block = level.getBlockState(spawnPos).block
                            stage = "validate_block_state"
                            check(block === ModBlocks.OBELISK.get() && block is ObeliskBlock) { "harness Font block missing at $spawnPos" }
                            stage = "activate_obelisk"
                            val result = block.useAsEmptyHand(level, spawnPos, player, InteractionHand.MAIN_HAND)
                            stage = "validate_interaction"
                            check(result == InteractionResult.CONSUME || result == InteractionResult.SUCCESS) {
                                "harness Font interaction was not consumed: $result"
                            }
                            stage = "validate_active_run"
                            val binding = RunRegistry.getRun(player.uuid)
                            if (template == "aether" && binding == null) {
                                val run = checkNotNull(origin.activeRunId?.let(RunRegistry::get))
                                check(run.state == RunState.ALLOCATED && run.originObeliskPos == spawnPos)
                                check(!CanonicalDimensionBackend.harnessLandingReady(run.instanceId, run.id))
                                logger.info("BC_FONT_HARNESS_PREPARING player={} template=aether run={}", player.gameProfile.name, run.id)
                                return@executes 1
                            }
                            check(binding != null && binding.runId == origin.activeRunId) { "harness Font interaction did not bind the player" }
                            logger.info("BC_FONT_HARNESS_ENTER player={} template={} origin={}", player.gameProfile.name, template, spawnPos)
                            1
                        } catch (failure: Throwable) {
                            logger.error("BC_FONT_HARNESS_ENTER_FAILED player={} template={} stage={} origin={}",
                                player.gameProfile.name, template, stage, pos, failure)
                            throw failure
                        }
                    })
            )
            // First-time Aether travel requires a second drink after the asynchronous terrain census.
            root.then(Commands.literal("harness_continue").then(Commands.argument("runId", UuidArgument.uuid()).executes { ctx ->
                val player = ctx.source.playerOrException
                val id = UuidArgument.getUuid(ctx, "runId")
                try {
                    val run = checkNotNull(RunRegistry.get(id))
                    val level = player.serverLevel()
                    check(run.state == RunState.ALLOCATED && run.definitionId == "aether" && run.originLevelKey == level.dimension())
                    check(RunRegistry.getRun(player.uuid) == null)
                    val pos = checkNotNull(run.originObeliskPos)
                    check(player.blockPosition().offset(2, 0, 2) == pos && level.hasChunkAt(pos))
                    val origin = checkNotNull(level.getBlockEntity(pos) as? ObeliskBlockEntity)
                    check(origin.obeliskId == run.obeliskId && origin.activeRunId == id)
                    if (!CanonicalDimensionBackend.harnessLandingReady(run.instanceId, id)) {
                        logger.info("BC_FONT_HARNESS_PREPARING player={} template=aether run={}", player.gameProfile.name, id)
                        return@executes 1
                    }
                    val block = level.getBlockState(pos).block
                    check(block === ModBlocks.OBELISK.get() && block is ObeliskBlock)
                    val result = block.useAsEmptyHand(level, pos, player, InteractionHand.MAIN_HAND)
                    check(result == InteractionResult.CONSUME || result == InteractionResult.SUCCESS)
                    check(RunRegistry.getRun(player.uuid)?.runId == id) { "Second drink did not bind the original Aether run" }
                    logger.info("BC_FONT_HARNESS_ENTER player={} template=aether origin={}", player.gameProfile.name, pos)
                    1
                } catch (failure: Throwable) {
                    logger.error("BC_FONT_HARNESS_ENTER_FAILED player={} template=aether run={}", player.gameProfile.name, id, failure)
                    throw failure
                }
            }))
            root.then(Commands.literal("harness_abandon").executes { ctx ->
                val player = ctx.source.playerOrException
                check(RunRegistry.abandonForHarness(player)) { "harness Font run could not be closed without return travel" }
                logger.info("BC_FONT_HARNESS_ABANDON player={} dimension={}",
                    player.gameProfile.name, player.serverLevel().dimension().location())
                1
            })
            root.then(Commands.literal("harness_refill").executes { ctx ->
                val player = ctx.source.playerOrException
                val handle = RunRegistry.getRun(player.uuid) ?: error("harness refill requires an active Font run")
                val record = RunRegistry.get(handle.runId) ?: error("harness refill run record is missing")
                check(record.backendLevelKey == player.serverLevel().dimension()) {
                    "harness refill requires the player to remain inside the active Font"
                }
                val origin = requireNotNull(record.originLevelKey?.let(ctx.source.server::getLevel)) {
                    "harness refill origin level is unavailable"
                }
                val pos = requireNotNull(record.originObeliskPos) { "harness refill origin is unavailable" }
                val obelisk = origin.getBlockEntity(pos) as? ObeliskBlockEntity
                    ?: error("harness refill origin Font is missing at $pos")
                check(obelisk.activeRunId == handle.runId) { "harness refill origin Font is not owned by this run" }
                obelisk.fillToCapacity()
                logger.info("BC_FONT_HARNESS_REFILL player={} template={} origin={}", player.gameProfile.name, handle.definitionId, pos)
                1
            })
            root.then(Commands.literal("harness_return").executes { ctx ->
                val player = ctx.source.playerOrException
                val run = RunRegistry.getRun(player.uuid) ?: error("harness return requires an active Font run")
                val record = RunRegistry.get(run.runId) ?: error("harness return run record is missing")
                val level = player.serverLevel()
                logger.info("BC_FONT_HARNESS_RETURN_LOOKUP player={} position={} dimension={} recorded_dimension={} recorded_spawn={}",
                    player.gameProfile.name, player.blockPosition(), level.dimension().location(),
                    record.backendLevelKey?.location(), record.spawnPos)
                check(record.backendLevelKey == level.dimension()) {
                    "harness player is outside the active Font destination"
                }
                val sealPos = record.spawnPos?.below()?.takeIf {
                    level.getBlockState(it).`is`(ModBlocks.RETURN_FONT.get())
                } ?: findLoadedDebugReturnFont(level, player.blockPosition())
                    ?: error("harness return Font missing near ${player.blockPosition()} and recorded site ${record.spawnPos}")
                logger.info("BC_FONT_HARNESS_RETURN_FOUND player={} seal={} state={}",
                    player.gameProfile.name, sealPos, level.getBlockState(sealPos))
                if (player.blockPosition() != sealPos.above()) {
                    logger.info("BC_FONT_HARNESS_RETURN_REPOSITION player={} from={} seal={}",
                        player.gameProfile.name, player.blockPosition(), sealPos)
                    player.teleportTo(sealPos.x + 0.5, sealPos.y + 1.0, sealPos.z + 0.5)
                }
                val block = level.getBlockState(sealPos).block
                check(block === ModBlocks.RETURN_FONT.get() && block is ObeliskBlock) { "harness return Font missing at $sealPos" }
                logger.info("BC_FONT_HARNESS_RETURN_INPUT player={} held={} sneaking={}",
                    player.gameProfile.name, player.mainHandItem, player.isShiftKeyDown)
                logger.info("BC_FONT_HARNESS_RETURN_INTERACT player={} seal={}", player.gameProfile.name, sealPos)
                val result = block.useAsEmptyHand(level, sealPos, player, InteractionHand.MAIN_HAND)
                logger.info("BC_FONT_HARNESS_RETURN_RESULT player={} result={} dimension={} active_run={}",
                    player.gameProfile.name, result, player.serverLevel().dimension().location(), RunRegistry.getRun(player.uuid)?.runId)
                check(result == InteractionResult.CONSUME || result == InteractionResult.SUCCESS) {
                    "harness return Font interaction was not consumed: $result"
                }
                check(RunRegistry.getRun(player.uuid) == null) { "harness return Font did not clear the run" }
                logger.info("BC_FONT_HARNESS_RETURN player={} template={} seal={} destination={}",
                    player.gameProfile.name, run.definitionId, sealPos, player.serverLevel().dimension().location())
                1
            })
        }

        root.then(
            Commands.literal("list_runs").executes { ctx ->
                val runs = RunRegistry.snapshot().sortedBy { it.createdGameTime }
                if (runs.isEmpty()) {
                    ctx.source.sendSuccess({ Component.literal("No active or pending font runs.") }, false)
                } else {
                    ctx.source.sendSuccess({ Component.literal("Runs (${runs.size}):") }, false)
                    runs.forEach { run ->
                        ctx.source.sendSuccess({
                            Component.literal(
                                "${run.id} definition=${run.definitionId} target=${run.instanceTemplateId} site=${run.instanceId} level=${run.backendLevelKey?.location() ?: "missing"} center=${run.backendSiteCenter ?: "missing"} state=${run.state} players=${run.activePlayers.size}/${run.pendingPlayers.size}"
                            )
                        }, false)
                    }
                }
                1
            }
        )

        root.then(
            Commands.literal("return").executes { ctx ->
                val player = ctx.source.playerOrException
                if (RunRegistry.returnPlayer(player)) {
                    ctx.source.sendSuccess({ Component.literal("Returning to origin font.") }, false)
                    1
                } else {
                    val remaining = RunRegistry.getRun(player.uuid)
                    val message = if (remaining == null) "Player is not bound to an active font run."
                    else "Return failed; player remains bound to Font run ${remaining.runId}. Retry when the destination is available."
                    ctx.source.sendFailure(Component.literal(message))
                    0
                }
            }
        )

        root.then(
            Commands.literal("cleanup_run")
                .then(
                    Commands.argument("runId", UuidArgument.uuid()).executes { ctx ->
                        val runId = UuidArgument.getUuid(ctx, "runId")
                        if (RunRegistry.finishRun(ctx.source.server, runId)) {
                            ctx.source.sendSuccess({ Component.literal("Requested cleanup for run $runId") }, true)
                            1
                        } else {
                            ctx.source.sendFailure(Component.literal("Run $runId was not found or is already finishing."))
                            0
                        }
                    }
                )
        )

        root.then(
            Commands.literal("info").executes { ctx ->
                val player = ctx.source.playerOrException
                val handle = RunRegistry.getRun(player.uuid)
                if (handle == null) {
                    ctx.source.sendSuccess({ Component.literal("Player is not assigned to a font run.") }, false)
                    return@executes 1
                }

                val record = RunRegistry.get(handle.runId)
                ctx.source.sendSuccess({
                    Component.literal("Run ${handle.runId} definition=${handle.definitionId} template=${handle.instanceTemplateId} state=${handle.state}")
                }, false)
                ctx.source.sendSuccess({
                    Component.literal("Site=${handle.instanceId} level=${record?.backendLevelKey?.location() ?: "missing"} center=${record?.backendSiteCenter ?: "missing"}")
                }, false)

                if (record != null) {
                    val originPos = record.originObeliskPos
                    val origin = record.originLevelKey?.let(ctx.source.server::getLevel)
                    val obelisk = if (originPos != null && origin != null) {
                        (origin.chunkSource.getChunkNow(originPos.x shr 4, originPos.z shr 4)
                            ?.getBlockEntity(originPos, net.minecraft.world.level.chunk.LevelChunk.EntityCreationType.CHECK) as? ObeliskBlockEntity)
                            ?.takeIf { !it.isRemoved && record.ownsOrigin(it.obeliskId, origin.dimension(), it.blockPos) }
                    } else null
                    if (obelisk != null) {
                        ctx.source.sendSuccess({
                            Component.literal(
                                "Font charge=${obelisk.chargeStored.toInt()}/${obelisk.getMaxCharge().toInt()} cooldown=${obelisk.getCooldownRemainingTicks()} activeRun=${obelisk.activeRunId}"
                            )
                        }, false)
                    }
                }
                1
            }
        )

        root.then(
            Commands.literal("check_modifiers").executes { ctx ->
                val player = ctx.source.playerOrException
                val obelisk = lookedAtObelisk(player)
                if (obelisk == null) {
                    ctx.source.sendFailure(Component.literal("Not looking at a dimensional font."))
                    return@executes 0
                }

                ctx.source.sendSuccess({ Component.literal("Dimensional font ${obelisk.obeliskId} definition=${obelisk.definitionId} template=${obelisk.targetTemplateId}") }, false)
                obelisk.modifiers.forEachIndexed { index, modifier ->
                    ctx.source.sendSuccess({
                        Component.literal("${index + 1}. ${modifier.stat.name} +${modifier.bonusPercent}%")
                    }, false)
                }
                ctx.source.sendSuccess({
                    Component.literal(
                        "charge=${obelisk.chargeStored.toInt()}/${obelisk.getMaxCharge().toInt()} regen=${"%.3f".format(obelisk.getModifiedRegenRate())} baseDrain=${"%.3f".format(obelisk.getModifiedBaseDrain())} playerDrain=${"%.3f".format(obelisk.getModifiedPlayerDrain())}"
                    )
                }, false)
                1
            }
        )

        root.then(
            Commands.literal("locate").executes { ctx ->
                val player = ctx.source.playerOrException
                val nearest = ObeliskRuntimeService.findNearestObelisk(player.serverLevel(), player.blockPosition(), radiusChunks = 8)
                if (nearest == null) {
                    ctx.source.sendFailure(Component.literal("No loaded dimension drink found within 8 chunks."))
                    return@executes 0
                }

                val distance = sqrt(nearest.blockPos.distSqr(player.blockPosition()))
                ctx.source.sendSuccess({
                    Component.literal(
                        "Nearest loaded dimensional font is ${nearest.definitionId} -> ${nearest.targetTemplateId} at ${nearest.blockPos.x}, ${nearest.blockPos.y}, ${nearest.blockPos.z} (${distance.toInt()} blocks)"
                    )
                }, false)
                1
            }
        )

        root.then(
            Commands.literal("reload_data").executes { ctx ->
                try {
                    ObeliskDataManager.reload()
                    ctx.source.sendSuccess({ Component.literal("Reloaded dimensional font definitions, reward tables, and site families.") }, true)
                    1
                } catch (failure: Exception) {
                    ctx.source.sendFailure(Component.literal("Font reload rejected; keeping the previous catalog. ${failure.message}"))
                    0
                }
            }
        )

        val smoke = Commands.literal("smoke").requires { RunRegistry.consoleSmokeEnabled() && it.entity == null }
        smoke.then(
            Commands.literal("status").executes { ctx ->
                val sites = RunSiteSavedData.get(ctx.source.server).snapshot()
                val states = sites.groupingBy { it.state }.eachCount()
                ctx.source.sendSuccess({
                    Component.literal(
                        "FONT_SMOKE STATUS ${RunRegistry.describePreparedInstances()} " +
                            "sites=${sites.size} prepared=${states[SiteState.PREPARED] ?: 0} " +
                            "active=${states[SiteState.ACTIVE] ?: 0}"
                    )
                }, false)
                1
            }
        )
        smoke.then(
            Commands.literal("cleanup").executes { ctx ->
                val runIds = RunRegistry.snapshot().filter { it.mayCleanConsoleSmoke() }.map { it.id }
                val cleaned = runIds.count { RunRegistry.closeConsoleSmokeRun(ctx.source.server, it) }
                ctx.source.sendSuccess({ Component.literal("FONT_SMOKE CLEANUP cleaned=$cleaned") }, true)
                cleaned.coerceAtLeast(1)
            }
        )
        smoke.then(
            Commands.literal("run")
                .executes { ctx -> runConsoleSmoke(ctx.source, defaultSmokeTemplate(ctx.source), 1) }
                .then(
                    Commands.argument("template", StringArgumentType.word())
                        .executes { ctx ->
                            runConsoleSmoke(ctx.source, StringArgumentType.getString(ctx, "template"), 1)
                        }
                        .then(
                            Commands.argument("cycles", IntegerArgumentType.integer(1, 100)).executes { ctx ->
                                runConsoleSmoke(
                                    ctx.source,
                                    StringArgumentType.getString(ctx, "template"),
                                    IntegerArgumentType.getInteger(ctx, "cycles")
                                )
                            }
                        )
                )
        )
        root.then(smoke)

        event.dispatcher.register(root)
    }

    private fun defaultSmokeTemplate(source: CommandSourceStack): String {
        return ObeliskDataManager.enabledDimensionDrinks()
            .firstOrNull { RunBackendManager.backend.validateTemplate(source.server, it.instanceTemplateId) == null }
            ?.id ?: "end"
    }

    private fun runConsoleSmoke(source: CommandSourceStack, definitionId: String, cycles: Int): Int {
        val pending = linkedMapOf<UUID, UUID>()
        val usedSiteIds = linkedSetOf<UUID>()
        val started = System.nanoTime()
        return try {
            repeat(cycles) { cycle ->
                val result = RunRegistry.beginConsoleSmokeRun(source.server, definitionId)
                val handle = (result as? RunBeginResult.Accepted)?.run
                    ?: error("cycle ${cycle + 1}: ${(result as RunBeginResult.Rejected).reason}")
                pending[handle.runId] = handle.instanceId
                usedSiteIds += handle.instanceId

                val record = RunRegistry.get(handle.runId) ?: error("cycle ${cycle + 1}: registry record missing")
                check(record.backendLevelKey?.let(source.server::getLevel) != null) {
                    "cycle ${cycle + 1}: target dimension is not loaded"
                }
                check(record.backendSiteBounds != null) { "cycle ${cycle + 1}: site bounds missing" }
                check(RunSavedData.get(source.server).snapshot().any { it.id == handle.runId }) {
                    "cycle ${cycle + 1}: persisted run record missing"
                }
                check(RunSiteSavedData.get(source.server).get(handle.instanceId)?.state == SiteState.ACTIVE) {
                    "cycle ${cycle + 1}: backend site is not active"
                }
                check(RunRegistry.closeConsoleSmokeRun(source.server, handle.runId)) {
                    "cycle ${cycle + 1}: cleanup rejected"
                }
                check(RunRegistry.get(handle.runId) == null) { "cycle ${cycle + 1}: registry leak" }
                check(RunSavedData.get(source.server).snapshot().none { it.id == handle.runId }) {
                    "cycle ${cycle + 1}: saved-data leak"
                }
                check(RunSiteSavedData.get(source.server).get(handle.instanceId)?.state == SiteState.PREPARED) {
                    "cycle ${cycle + 1}: site was not returned to reusable state"
                }
                pending.remove(handle.runId)
            }
            check(usedSiteIds.size == 1) { "site reuse failed: allocated ${usedSiteIds.size} sites" }
            val elapsedMs = (System.nanoTime() - started) / 1_000_000
            source.sendSuccess({
                Component.literal(
                    "FONT_SMOKE PASS template=$definitionId cycles=$cycles site=${usedSiteIds.single()} elapsedMs=$elapsedMs"
                )
            }, true)
            1
        } catch (failure: Throwable) {
            val unresolved = cleanupSmokeCycles(pending, failure, { run ->
                RunRegistry.closeConsoleSmokeRun(source.server, run)
            }) { run, site ->
                RunRegistry.get(run) == null && RunSavedData.get(source.server).snapshot().none { it.id == run } &&
                    RunSiteSavedData.get(source.server).get(site)?.state == SiteState.PREPARED
            }
            logger.error("FONT_SMOKE FAIL template={} cycles={} unresolved={}", definitionId, cycles, unresolved, failure)
            val detail = if (unresolved.isEmpty()) "" else " Unresolved run/site=$unresolved"
            source.sendFailure(Component.literal("FONT_SMOKE FAIL ${failure.message ?: failure.javaClass.simpleName}$detail"))
            0
        }
    }

    private fun spawnDebugObelisk(player: ServerPlayer, requestedTemplate: String?): Int {
        val template = requestedTemplate?.takeIf { ObeliskDataManager.getObelisk(it) != null }
            ?: requestedTemplate?.let {
                player.sendSystemMessage(Component.literal("Unknown dimensional font definition '$it'."))
                return 0
            }
            ?: ObeliskDataManager.enabledDimensionDrinks()
                .firstOrNull { RunBackendManager.backend.validateTemplate(player.server, it.instanceTemplateId) == null }
                ?.id
            ?: return 0

        val level = player.serverLevel()
        val pos = debugSpawnPos(level, player.blockPosition()) ?: run {
            player.sendSystemMessage(Component.literal("Debug Font requires a safe, loaded column with four clear blocks above solid ground."))
            return 0
        }
        val original = level.getBlockState(pos)
        val state = ModBlocks.OBELISK.get().defaultBlockState().setValue(ObeliskBlock.BOUND, true)
            .setValue(ObeliskBlock.WATERLOGGED, DebugFontPlacement.isPlainWater(original))
        val placed = try {
            DebugFontPlacement.install(original, state, { level.getBlockState(pos) },
                { level.setBlock(pos, it, Block.UPDATE_KNOWN_SHAPE) }) {
                val obelisk = level.getBlockEntity(pos) as? ObeliskBlockEntity ?: return@install false
                obelisk.setTargetTemplate(template)
                obelisk.fillToCapacity()
                obelisk.setActiveRun(null)
                level.getBlockEntity(pos) === obelisk
            }
        } catch (failure: Exception) {
            logger.error("Could not initialize debug Font at {}", pos, failure)
            false
        }
        if (!placed) {
            player.sendSystemMessage(Component.literal("Failed to place debug dimensional font at $pos"))
            return 0
        }
        level.markAndNotifyBlock(pos, level.getChunkAt(pos), original, state, Block.UPDATE_ALL, 512)
        player.sendSystemMessage(Component.literal("Spawned filled $template dimensional font at $pos"))
        return 1
    }

    private fun debugSpawnPos(level: ServerLevel, origin: BlockPos): BlockPos? {
        val x = origin.x + 2
        val z = origin.z + 2
        val column = level.chunkSource.getChunkNow(x shr 4, z shr 4) ?: return null
        if (!level.worldBorder.isWithinBounds(BlockPos(x, origin.y, z))) return null
        for (y in (level.maxBuildHeight - 1) downTo level.minBuildHeight) {
            val floor = BlockPos(x, y, z)
            val state = column.getBlockState(floor)
            if (state.isAir || DebugFontPlacement.isPlainWater(state)) continue
            // Waterlogging does not turn a built block into clearable water. The floor is
            // never written; a non-sturdy top (including lava) is not an anchor.
            if (!state.isFaceSturdy(level, floor, Direction.UP)) return null
            val pos = floor.above()
            val clearance = (0..3).map(pos::above)
            if (clearance.any { !level.isInWorldBounds(it) || !level.worldBorder.isWithinBounds(it) }) return null
            if (!DebugFontPlacement.canFit(clearance.map(column::getBlockState))) return null
            if (clearance.any { column.blockEntities.containsKey(it) || column.getBlockEntityNbt(it) != null }) return null
            return pos
        }
        return null
    }

    private fun findLoadedDebugReturnFont(level: ServerLevel, center: BlockPos): BlockPos? {
        val mutable = BlockPos.MutableBlockPos()
        for (chunkZ in (center.z shr 4) - 1..(center.z shr 4) + 1) {
            for (chunkX in (center.x shr 4) - 1..(center.x shr 4) + 1) {
                val chunk = level.chunkSource.getChunkNow(chunkX, chunkZ) ?: continue
                for (y in level.minBuildHeight until level.maxBuildHeight) {
                    for (z in (chunkZ shl 4) until ((chunkZ + 1) shl 4)) {
                        for (x in (chunkX shl 4) until ((chunkX + 1) shl 4)) {
                            mutable.set(x, y, z)
                            if (chunk.getBlockState(mutable).block === ModBlocks.RETURN_FONT.get()) {
                                return mutable.immutable()
                            }
                        }
                    }
                }
            }
        }
        return null
    }

    private fun lookedAtObelisk(player: ServerPlayer): ObeliskBlockEntity? {
        val hit = player.pick(5.0, 0.0f, false) as? net.minecraft.world.phys.BlockHitResult ?: return null
        return player.serverLevel().getBlockEntity(hit.blockPos) as? ObeliskBlockEntity
    }
}
