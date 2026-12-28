package com.goodcontent.timedexpeditions.runtime.player

import com.goodcontent.timedexpeditions.runtime.loadOverworldData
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

data class CompanionRecord(
    val entityId: UUID,
    val ownerId: UUID,
    val dimension: ResourceKey<Level>,
    val pos: BlockPos,
    val beehemoth: Boolean,
    val tier: Int = -1,
    val returnDimension: ResourceKey<Level>? = null,
    val returnPos: BlockPos? = null
)

internal fun CompanionRecord.observedAt(dimension: ResourceKey<Level>, pos: BlockPos, beehemoth: Boolean = this.beehemoth): CompanionRecord =
    copy(dimension = dimension, pos = pos.immutable(), beehemoth = beehemoth,
        returnDimension = returnDimension.takeUnless { it == dimension },
        returnPos = returnPos.takeUnless { returnDimension == dimension })

internal fun CompanionRecord.matchesMark(owner: UUID, tier: Int): Boolean = ownerId == owner && this.tier == tier

/** Persistent location index; a chunk can be loaded only for a recorded owned mob. */
class CompanionSavedData private constructor(
    private val records: LinkedHashMap<UUID, CompanionRecord> = linkedMapOf(),
    private val unresolved: List<CompoundTag> = emptyList()
) : SavedData() {
    private val owners = mutableMapOf<UUID, MutableSet<UUID>>()
    private val pending = linkedSetOf<UUID>()

    init { records.values.forEach(::index) }

    private fun index(record: CompanionRecord) {
        owners.getOrPut(record.ownerId, ::linkedSetOf).add(record.entityId)
        if (record.returnDimension != null && record.returnPos != null) pending.add(record.entityId)
        else pending.remove(record.entityId)
    }

    private fun removeOwner(owner: UUID, entity: UUID) {
        owners[owner]?.let { ids -> if (ids.remove(entity) && ids.isEmpty()) owners.remove(owner) }
    }
    fun get(id: UUID): CompanionRecord? = records[id]
    fun all(): List<CompanionRecord> = records.values.toList()
    fun ownedBy(owner: UUID): List<CompanionRecord> = owners[owner].orEmpty().mapNotNull(records::get)

    /** Rotate only the selected IDs, without scanning the full saved population. */
    internal fun nextReturns(limit: Int): List<CompanionRecord> = buildList {
        repeat(minOf(limit, pending.size)) {
            val id = pending.first()
            pending.remove(id)
            pending.add(id)
            records[id]?.let(::add)
        }
    }

    fun put(record: CompanionRecord) {
        val old = records.put(record.entityId, record)
        if (old == record) return
        if (old != null && old.ownerId != record.ownerId) removeOwner(old.ownerId, old.entityId)
        index(record)
        setDirty()
    }

    fun remove(id: UUID) {
        val previous = records.remove(id) ?: return
        removeOwner(previous.ownerId, id)
        pending.remove(id)
        setDirty()
    }

    override fun save(tag: CompoundTag): CompoundTag {
        tag.putInt("schema", 1)
        val list = ListTag()
        records.values.forEach { record ->
            list.add(CompoundTag().apply {
                putUUID("entity", record.entityId)
                putUUID("owner", record.ownerId)
                putString("dimension", record.dimension.location().toString())
                putLong("pos", record.pos.asLong())
                putBoolean("beehemoth", record.beehemoth)
                putInt("tier", record.tier)
                record.returnDimension?.let { putString("return_dimension", it.location().toString()) }
                record.returnPos?.let { putLong("return_pos", it.asLong()) }
            })
        }
        tag.put("companions", list)
        if (unresolved.isNotEmpty()) tag.put("unresolved", ListTag().apply { unresolved.forEach { add(it.copy()) } })
        return tag
    }

    companion object {
        private const val DATA_NAME = "timed_expeditions_companions"

        fun get(server: MinecraftServer): CompanionSavedData =
            loadOverworldData(server, DATA_NAME, ::load, ::CompanionSavedData)

        fun load(tag: CompoundTag): CompanionSavedData {
            require(tag.getInt("schema") == 1) { "Unsupported Font companion data schema" }
            val records = linkedMapOf<UUID, CompanionRecord>()
            val list = tag.getList("companions", Tag.TAG_COMPOUND.toInt())
            val unresolved = tag.getList("unresolved", Tag.TAG_COMPOUND.toInt()).map { (it as CompoundTag).copy() }.toMutableList()
            for (index in 0 until list.size) {
                val entry = list.getCompound(index)
                val record = readRecord(entry)
                if (record == null || records.putIfAbsent(record.entityId, record) != null) unresolved.add(entry.copy())
            }
            return CompanionSavedData(records, unresolved)
        }

        private fun readRecord(entry: CompoundTag): CompanionRecord? {
            if (!entry.hasUUID("entity") || !entry.hasUUID("owner") || !entry.contains("pos", Tag.TAG_LONG.toInt())) return null
            val dimension = dimension(entry, "dimension") ?: return null
            val beehemoth = entry.getBoolean("beehemoth")
            val tier = entry.getInt("tier").takeIf { entry.contains("tier", Tag.TAG_INT.toInt()) && it in -1..2 }
                ?: if (beehemoth) -1 else return null
            if (tier < 0 && !beehemoth) return null
            val hasReturn = entry.contains("return_dimension") || entry.contains("return_pos")
            val returnDimension = if (hasReturn) dimension(entry, "return_dimension") ?: return null else null
            val returnPos = if (hasReturn) {
                if (!entry.contains("return_pos", Tag.TAG_LONG.toInt())) return null
                BlockPos.of(entry.getLong("return_pos"))
            } else null
            return CompanionRecord(entry.getUUID("entity"), entry.getUUID("owner"), dimension,
                BlockPos.of(entry.getLong("pos")), beehemoth, tier, returnDimension, returnPos)
        }

        private fun dimension(entry: CompoundTag, field: String): ResourceKey<Level>? {
            if (!entry.contains(field, Tag.TAG_STRING.toInt())) return null
            val parsed = ResourceLocation.tryParse(entry.getString(field))?.takeIf { it.path.isNotBlank() } ?: return null
            return ResourceKey.create(Registries.DIMENSION, parsed)
        }
    }
}
