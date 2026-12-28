package com.goodcontent.timedexpeditions.runtime.run

import com.goodcontent.timedexpeditions.api.RunHandle
import com.goodcontent.timedexpeditions.runtime.optionalBlockPos
import com.goodcontent.timedexpeditions.runtime.optionalSiteBounds
import net.minecraft.core.BlockPos
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.Tag
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.level.Level
import java.util.UUID

data class RunRecord(
    val id: UUID,
    val instanceId: UUID,
    val obeliskId: UUID,
    val definitionId: String,
    val instanceTemplateId: String,
    val originLevelKey: ResourceKey<Level>? = null,
    val originObeliskPos: BlockPos? = null,
    var backendLevelKey: ResourceKey<Level>? = null,
    var backendSiteCenter: BlockPos? = null,
    var backendSiteBounds: com.goodcontent.timedexpeditions.runtime.backend.SiteBounds? = null,
    var spawnPos: BlockPos? = null,
    val createdGameTime: Long = 0L,
    var updatedGameTime: Long = createdGameTime,
    val activePlayers: MutableSet<UUID> = linkedSetOf(),
    val pendingPlayers: MutableSet<UUID> = linkedSetOf(),
    val participants: MutableSet<UUID> = linkedSetOf(),
    val survivors: MutableSet<UUID> = linkedSetOf(),
    val disqualifiedPlayers: MutableSet<UUID> = linkedSetOf(),
    var monstersKilled: Int = 0,
    var totalDamageDealt: Float = 0f,
    var ticksElapsed: Long = 0L,
    var rewardsGranted: Boolean = false,
    var state: RunState = RunState.ALLOCATED,
    var reportReturnOnClose: Boolean = false,
    val returnOnlyPlayers: MutableSet<UUID> = linkedSetOf(),
    var eventContextCaptured: Boolean = false,
    var eventAggregate: ResourceLocation? = null,
    val consoleSmoke: Boolean = false
) {
    internal fun mayCleanConsoleSmoke(): Boolean = consoleSmoke && originLevelKey == null && originObeliskPos == null &&
        activePlayers.isEmpty() && pendingPlayers.isEmpty() && participants.isEmpty()

    fun toHandle(): RunHandle = RunHandle(
        runId = id,
        instanceId = instanceId,
        obeliskId = obeliskId,
        definitionId = definitionId,
        instanceTemplateId = instanceTemplateId,
        state = state.name
    )

    fun deepCopy(): RunRecord = copy(
        activePlayers = LinkedHashSet(activePlayers),
        pendingPlayers = LinkedHashSet(pendingPlayers),
        participants = LinkedHashSet(participants),
        survivors = LinkedHashSet(survivors),
        disqualifiedPlayers = LinkedHashSet(disqualifiedPlayers),
        returnOnlyPlayers = LinkedHashSet(returnOnlyPlayers)
    )

    internal fun retainUnpaidArrival(playerId: UUID) {
        activePlayers -= playerId
        pendingPlayers += playerId
        returnOnlyPlayers += playerId
        survivors -= playerId
        disqualifiedPlayers += playerId
    }

    internal fun beginClosing(reportReturn: Boolean) {
        state = RunState.FINISHING
        reportReturnOnClose = reportReturn
        suspendPlayers()
    }

    internal fun suspendPlayers() {
        pendingPlayers += activePlayers
        activePlayers.clear()
        if (state != RunState.FINISHING) state = RunState.WARMING_UP
    }

    internal fun restoredDormantCopy(): RunRecord = deepCopy().apply { suspendPlayers() }

    internal fun ownsOrigin(fontId: UUID, levelKey: ResourceKey<Level>, pos: BlockPos): Boolean =
        obeliskId == fontId && originLevelKey == levelKey && originObeliskPos == pos &&
            state != RunState.FINISHED && state != RunState.FAILED

    fun toTag(): CompoundTag = CompoundTag().apply {
        putString("id", this@RunRecord.id.toString())
        putString("instance_id", instanceId.toString())
        putString("obelisk_id", obeliskId.toString())
        putString("definition_id", definitionId)
        putString("instance_template_id", instanceTemplateId)
        putString("state", state.name)
        putLong("created_game_time", createdGameTime)
        putLong("updated_game_time", updatedGameTime)
        putInt("monsters_killed", monstersKilled)
        putFloat("total_damage_dealt", totalDamageDealt)
        putLong("ticks_elapsed", ticksElapsed)
        putBoolean("rewards_granted", rewardsGranted)
        if (state == RunState.FINISHING) putBoolean("report_return_on_close", reportReturnOnClose)
        if (consoleSmoke) putBoolean("console_smoke", true)
        if (eventContextCaptured) {
            putBoolean("event_context_captured", true)
            eventAggregate?.let { putString("event_aggregate", it.toString()) }
        }
        originLevelKey?.location()?.toString()?.let { putString("origin_level_key", it) }
        originObeliskPos?.let { put("origin_obelisk_pos", encodeBlockPos(it)) }
        backendLevelKey?.location()?.toString()?.let { putString("backend_level_key", it) }
        backendSiteCenter?.let { put("backend_site_center", encodeBlockPos(it)) }
        backendSiteBounds?.let { put("backend_site_bounds", encodeBounds(it)) }
        spawnPos?.let { put("spawn_pos", encodeBlockPos(it)) }
        put("active_players", encodeUuids(activePlayers))
        put("pending_players", encodeUuids(pendingPlayers))
        if (returnOnlyPlayers.isNotEmpty()) put("return_only_players", encodeUuids(returnOnlyPlayers))
        put("participants", encodeUuids(participants))
        put("survivors", encodeUuids(survivors))
        put("disqualified_players", encodeUuids(disqualifiedPlayers))
    }

    companion object {
        fun fromTag(tag: CompoundTag): RunRecord? {
            val id = parseUuid(tag.getString("id")) ?: return null
            val instanceId = parseUuid(tag.getString("instance_id")) ?: return null
            val obeliskId = parseUuid(tag.getString("obelisk_id")) ?: return null
            val definitionId = when {
                tag.contains("definition_id") -> tag.getString("definition_id")
                tag.contains("template_id") -> tag.getString("template_id")
                else -> return null
            }.takeIf { it.isNotBlank() } ?: return null
            val instanceTemplateId = if (tag.contains("instance_template_id")) {
                tag.getString("instance_template_id").takeIf { it.isNotBlank() } ?: return null
            } else definitionId
            val state = if (tag.contains("state")) {
                RunState.entries.firstOrNull { it.name == tag.getString("state") } ?: return null
            } else RunState.ALLOCATED
            val players = tag.decodePlayerIds("active_players") ?: linkedSetOf()
            val pendingPlayers = tag.decodePlayerIds("pending_players") ?: linkedSetOf()
            val participants = tag.decodePlayerIds("participants") ?: (players + pendingPlayers).toCollection(linkedSetOf())
            val disqualifiedPlayers = tag.decodePlayerIds("disqualified_players") ?: linkedSetOf()
            val returnOnlyPlayers = tag.decodePlayerIds("return_only_players") ?: linkedSetOf()
            require(pendingPlayers.containsAll(returnOnlyPlayers) && returnOnlyPlayers.none { it in players }) {
                "Return-only Font assignment is not exclusively pending"
            }
            val survivors = tag.decodePlayerIds("survivors") ?: LinkedHashSet(participants - disqualifiedPlayers - returnOnlyPlayers)

            return RunRecord(
                id = id,
                instanceId = instanceId,
                obeliskId = obeliskId,
                definitionId = definitionId,
                instanceTemplateId = instanceTemplateId,
                originLevelKey = tag.optionalLevelKey("origin_level_key"),
                originObeliskPos = tag.optionalBlockPos("origin_obelisk_pos"),
                backendLevelKey = tag.optionalLevelKey("backend_level_key"),
                backendSiteCenter = tag.optionalBlockPos("backend_site_center"),
                backendSiteBounds = tag.optionalSiteBounds("backend_site_bounds"),
                spawnPos = tag.optionalBlockPos("spawn_pos"),
                createdGameTime = tag.getLong("created_game_time"),
                updatedGameTime = tag.getLong("updated_game_time"),
                activePlayers = players,
                pendingPlayers = pendingPlayers,
                participants = participants,
                survivors = survivors,
                disqualifiedPlayers = disqualifiedPlayers,
                monstersKilled = if (tag.contains("monsters_killed")) tag.getInt("monsters_killed") else 0,
                totalDamageDealt = if (tag.contains("total_damage_dealt")) tag.getFloat("total_damage_dealt") else 0f,
                ticksElapsed = tag.getLong("ticks_elapsed"),
                rewardsGranted = tag.contains("rewards_granted") && tag.getBoolean("rewards_granted"),
                state = state,
                reportReturnOnClose = state == RunState.FINISHING && tag.getBoolean("report_return_on_close"),
                returnOnlyPlayers = returnOnlyPlayers,
                eventContextCaptured = tag.contains("event_context_captured"),
                eventAggregate = ResourceLocation.tryParse(tag.getString("event_aggregate"))?.takeIf { it.path.isNotBlank() },
                consoleSmoke = tag.contains("console_smoke", Tag.TAG_BYTE.toInt()) && tag.getBoolean("console_smoke")
            )
        }

        private fun encodeUuids(values: Set<UUID>): CompoundTag = CompoundTag().also { tag ->
            values.forEachIndexed { index, playerId ->
                tag.putString(index.toString(), playerId.toString())
            }
        }

        private fun encodeBlockPos(pos: BlockPos): CompoundTag = CompoundTag().apply {
            putInt("x", pos.x)
            putInt("y", pos.y)
            putInt("z", pos.z)
        }

        private fun encodeBounds(bounds: com.goodcontent.timedexpeditions.runtime.backend.SiteBounds): CompoundTag = CompoundTag().apply {
            putInt("min_x", bounds.minX)
            putInt("min_y", bounds.minY)
            putInt("min_z", bounds.minZ)
            putInt("max_x", bounds.maxX)
            putInt("max_y", bounds.maxY)
            putInt("max_z", bounds.maxZ)
        }

        private fun CompoundTag.decodePlayerIds(field: String): LinkedHashSet<UUID>? {
            if (!contains(field)) return null
            require(contains(field, Tag.TAG_COMPOUND.toInt())) { "Invalid $field compound" }
            val players = getCompound(field)
            val values = linkedSetOf<UUID>()
            for (key in players.allKeys.sortedBy { it.toIntOrNull() ?: Int.MAX_VALUE }) {
                val id = requireNotNull(parseUuid(players.getString(key))) { "Invalid $field player ID at $key" }
                require(values.add(id)) { "Duplicate $field player ID $id" }
            }
            return values
        }

        private fun CompoundTag.optionalLevelKey(field: String): ResourceKey<Level>? {
            if (!contains(field)) return null
            val raw = getString(field)
            val location = requireNotNull(ResourceLocation.tryParse(raw)?.takeIf { raw.isNotBlank() && it.path.isNotBlank() }) {
                "Invalid $field dimension"
            }
            return ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION, location)
        }

        private fun parseUuid(raw: String): UUID? {
            if (raw.isBlank()) {
                return null
            }
            return runCatching { UUID.fromString(raw) }.getOrNull()
        }
    }
}
