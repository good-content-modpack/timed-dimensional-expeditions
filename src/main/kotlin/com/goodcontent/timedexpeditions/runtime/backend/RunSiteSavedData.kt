package com.goodcontent.timedexpeditions.runtime.backend

import com.goodcontent.timedexpeditions.runtime.loadOverworldData
import com.goodcontent.timedexpeditions.runtime.optionalBlockPos
import com.goodcontent.timedexpeditions.runtime.optionalSiteBounds
import com.goodcontent.timedexpeditions.runtime.requiredCompoundList
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.Registries
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.Tag
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.world.level.Level
import net.minecraft.world.level.saveddata.SavedData
import java.util.UUID

class RunSiteSavedData private constructor(
    private val records: LinkedHashMap<UUID, RunSiteRecord> = linkedMapOf()
) : SavedData() {

    fun snapshot(): List<RunSiteRecord> = records.values.map { it.deepCopy() }

    fun get(siteId: UUID): RunSiteRecord? = records[siteId]

    fun values(): Collection<RunSiteRecord> = records.values

    fun find(predicate: (RunSiteRecord) -> Boolean): RunSiteRecord? = records.values.firstOrNull(predicate)

    fun upsert(record: RunSiteRecord) {
        records[record.siteId] = record.deepCopy()
        setDirty()
    }

    fun remove(siteId: UUID): Boolean {
        val removed = records.remove(siteId) != null
        if (removed) {
            setDirty()
        }
        return removed
    }

    fun replaceAll(updatedRecords: Collection<RunSiteRecord>) {
        records.clear()
        updatedRecords.forEach { records[it.siteId] = it.deepCopy() }
        setDirty()
    }

    fun pruneInactive(maxRecords: Int) {
        val overflow = (records.size - maxRecords.coerceAtLeast(0)).coerceAtLeast(0)
        if (overflow == 0) return
        records.values
            .filter { it.state != SiteState.ACTIVE }
            .sortedBy { it.updatedGameTime }
            .take(overflow)
            .forEach { records.remove(it.siteId) }
        setDirty()
    }

    override fun save(tag: CompoundTag): CompoundTag {
        tag.putInt("schema", SCHEMA_VERSION)
        val list = ListTag()
        records.values
            .sortedWith(compareBy<RunSiteRecord> { it.backendLevelKey.location().toString() }.thenBy { it.siteIndex })
            .forEach { list.add(it.toTag()) }
        tag.put("sites", list)
        return tag
    }

    companion object {
        private const val DATA_NAME = "timed_expeditions_run_sites"
        const val SCHEMA_VERSION = 1

        fun get(server: MinecraftServer): RunSiteSavedData {
            return loadOverworldData(server, DATA_NAME, ::load, ::RunSiteSavedData)
        }

        fun load(tag: CompoundTag): RunSiteSavedData {
            val schema = if (tag.contains("schema", Tag.TAG_INT.toInt())) tag.getInt("schema") else 0
            require(schema == SCHEMA_VERSION) {
                "Unsupported Timed Dimensional Expeditions run-site schema $schema; expected $SCHEMA_VERSION. Refusing to rewrite world data."
            }
            val loaded = linkedMapOf<UUID, RunSiteRecord>()
            val list = tag.requiredCompoundList("sites")
            for (index in 0 until list.size) {
                val record = requireNotNull(RunSiteRecord.fromTag(list.getCompound(index))) { "Invalid run-site record at index $index" }
                require(loaded.putIfAbsent(record.siteId, record) == null) { "Duplicate run-site ID ${record.siteId}" }
            }
            return RunSiteSavedData(loaded)
        }
    }
}

data class RunSiteRecord(
    val siteId: UUID,
    val templateId: String,
    val backendLevelKey: ResourceKey<Level>,
    var siteCenter: BlockPos,
    var siteBounds: SiteBounds,
    val siteIndex: Long,
    var originLevelKey: ResourceKey<Level>?,
    var originObeliskPos: BlockPos?,
    var state: SiteState,
    var runId: UUID? = null,
    var ownerId: UUID? = null,
    var spawnPos: BlockPos? = null,
    var createdGameTime: Long = 0L,
    var updatedGameTime: Long = createdGameTime,
    var cooldownUntilGameTime: Long = 0L,
    // Prepared reservations are server-lifetime capabilities, not saved terrain identity.
    private var preparedReservation: UUID? = null
) {
    internal fun issuePreparedReservation(): PreparedSiteHandle {
        check(state == SiteState.PREPARED && runId == null)
        val reservationId = UUID.randomUUID()
        preparedReservation = reservationId
        return PreparedSiteHandle(siteId, templateId, backendLevelKey, siteCenter, siteBounds, reservationId)
    }

    internal fun ownsPreparedReservation(handle: PreparedSiteHandle): Boolean = state == SiteState.PREPARED &&
        runId == null && preparedReservation == handle.reservationId && siteId == handle.siteId &&
        templateId == handle.templateId && backendLevelKey == handle.backendLevelKey &&
        siteCenter == handle.siteCenter && siteBounds == handle.siteBounds

    internal fun activate(handle: PreparedSiteHandle, runId: UUID, ownerId: UUID?, gameTime: Long): ActiveSiteHandle? {
        if (!ownsPreparedReservation(handle)) return null
        preparedReservation = null
        state = SiteState.ACTIVE
        this.runId = runId
        this.ownerId = ownerId
        updatedGameTime = gameTime
        return activeHandle()
    }

    fun activeHandle(): ActiveSiteHandle? {
        if (state != SiteState.ACTIVE) return null
        val activeRunId = runId ?: return null
        return ActiveSiteHandle(
            siteId = siteId,
            runId = activeRunId,
            templateId = templateId,
            backendLevelKey = backendLevelKey,
            siteCenter = siteCenter,
            siteBounds = siteBounds,
            spawnPos = spawnPos
        )
    }

    internal fun ownsActiveRun(handle: ActiveSiteHandle): Boolean = state == SiteState.ACTIVE &&
        siteId == handle.siteId && runId == handle.runId && templateId == handle.templateId && backendLevelKey == handle.backendLevelKey

    internal fun retire(handle: ActiveSiteHandle, gameTime: Long): Boolean {
        if (!ownsActiveRun(handle)) return false
        state = SiteState.PREPARED
        runId = null
        ownerId = null
        updatedGameTime = gameTime
        return true
    }

    fun deepCopy(): RunSiteRecord = copy()

    fun toTag(): CompoundTag = CompoundTag().apply {
        putString("site_id", siteId.toString())
        putString("template_id", templateId)
        putString("backend_level_key", backendLevelKey.location().toString())
        put("site_center", encodeBlockPos(siteCenter))
        put("site_bounds", encodeBounds(siteBounds))
        putLong("site_index", siteIndex)
        originLevelKey?.location()?.toString()?.let { putString("origin_level_key", it) }
        originObeliskPos?.let { put("origin_obelisk_pos", encodeBlockPos(it)) }
        putString("state", state.name)
        runId?.let { putString("run_id", it.toString()) }
        ownerId?.let { putString("owner_id", it.toString()) }
        spawnPos?.let { put("spawn_pos", encodeBlockPos(it)) }
        putLong("created_game_time", createdGameTime)
        putLong("updated_game_time", updatedGameTime)
        putLong("cooldown_until_game_time", cooldownUntilGameTime)
    }

    companion object {
        fun fromTag(tag: CompoundTag): RunSiteRecord? {
            val siteId = parseUuid(tag.getString("site_id")) ?: return null
            val templateId = tag.getString("template_id").takeIf { it.isNotBlank() } ?: return null
            val backendLevelKey = parseLevelKey(tag.getString("backend_level_key")) ?: return null
            val siteCenter = tag.optionalBlockPos("site_center") ?: return null
            val siteBounds = tag.optionalSiteBounds("site_bounds") ?: return null
            if (!tag.contains("site_index", Tag.TAG_LONG.toInt())) return null
            val state = SiteState.entries.firstOrNull { it.name == tag.getString("state") } ?: return null
            val runId = tag.optionalUuid("run_id")
            require((state == SiteState.ACTIVE) == (runId != null)) { "Inconsistent ownership on run site $siteId" }
            return RunSiteRecord(
                siteId = siteId,
                templateId = templateId,
                backendLevelKey = backendLevelKey,
                siteCenter = siteCenter,
                siteBounds = siteBounds,
                siteIndex = tag.getLong("site_index"),
                originLevelKey = tag.optionalLevelKey("origin_level_key"),
                originObeliskPos = tag.optionalBlockPos("origin_obelisk_pos"),
                state = state,
                runId = runId,
                ownerId = tag.optionalUuid("owner_id"),
                spawnPos = tag.optionalBlockPos("spawn_pos"),
                createdGameTime = tag.getLong("created_game_time"),
                updatedGameTime = tag.getLong("updated_game_time"),
                cooldownUntilGameTime = tag.getLong("cooldown_until_game_time")
            )
        }

        private fun encodeBlockPos(pos: BlockPos): CompoundTag = CompoundTag().apply {
            putInt("x", pos.x)
            putInt("y", pos.y)
            putInt("z", pos.z)
        }

        private fun encodeBounds(bounds: SiteBounds): CompoundTag = CompoundTag().apply {
            putInt("min_x", bounds.minX)
            putInt("min_y", bounds.minY)
            putInt("min_z", bounds.minZ)
            putInt("max_x", bounds.maxX)
            putInt("max_y", bounds.maxY)
            putInt("max_z", bounds.maxZ)
        }

        private fun parseLevelKey(raw: String): ResourceKey<Level>? {
            if (raw.isBlank()) return null
            val location = ResourceLocation.tryParse(raw)?.takeIf { it.path.isNotBlank() } ?: return null
            return ResourceKey.create(Registries.DIMENSION, location)
        }

        private fun CompoundTag.optionalLevelKey(key: String): ResourceKey<Level>? =
            if (contains(key)) requireNotNull(parseLevelKey(getString(key))) { "Invalid $key dimension" } else null

        private fun CompoundTag.optionalUuid(key: String): UUID? =
            if (contains(key)) requireNotNull(parseUuid(getString(key))) { "Invalid $key ID" } else null

        private fun parseUuid(raw: String): UUID? {
            if (raw.isBlank()) return null
            return runCatching { UUID.fromString(raw) }.getOrNull()
        }
    }
}

enum class SiteState {
    PREPARING,
    PREPARED,
    ACTIVE,
    SCARRED
}
