package com.goodcontent.timedexpeditions.runtime.run

import com.goodcontent.timedexpeditions.runtime.loadOverworldData
import com.goodcontent.timedexpeditions.runtime.requiredCompoundList
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.Tag
import net.minecraft.server.MinecraftServer
import net.minecraft.world.level.saveddata.SavedData
import java.util.UUID

class RunSavedData private constructor(
    private val records: LinkedHashMap<UUID, RunRecord> = linkedMapOf()
) : SavedData() {

    fun get(runId: UUID): RunRecord? = records[runId]

    fun values(): Collection<RunRecord> = records.values

    fun replaceAll(updatedRecords: Collection<RunRecord>) {
        records.clear()
        updatedRecords.forEach { records[it.id] = it.deepCopy() }
        setDirty()
    }

    fun upsert(record: RunRecord) {
        records[record.id] = record.deepCopy()
        setDirty()
    }

    fun remove(runId: UUID): Boolean {
        val removed = records.remove(runId) != null
        if (removed) {
            setDirty()
        }
        return removed
    }

    fun snapshot(): Collection<RunRecord> = records.values.map { it.deepCopy() }

    override fun save(tag: CompoundTag): CompoundTag {
        tag.putInt("schema", SCHEMA_VERSION)
        val list = ListTag()
        records.values
            .sortedBy { it.createdGameTime }
            .forEach { list.add(it.toTag()) }
        tag.put("runs", list)
        return tag
    }

    companion object {
        private const val DATA_NAME = "timed_expeditions_runs"
        const val SCHEMA_VERSION = 1

        fun get(server: MinecraftServer): RunSavedData {
            return loadOverworldData(server, DATA_NAME, ::load, ::RunSavedData)
        }

        fun load(tag: CompoundTag): RunSavedData {
            val schema = if (tag.contains("schema", Tag.TAG_INT.toInt())) tag.getInt("schema") else 0
            require(schema == SCHEMA_VERSION) {
                "Unsupported Timed Dimensional Expeditions run schema $schema; expected $SCHEMA_VERSION. Refusing to rewrite world data."
            }
            val loaded = linkedMapOf<UUID, RunRecord>()
            val list = tag.requiredCompoundList("runs")
            for (index in 0 until list.size) {
                val record = requireNotNull(RunRecord.fromTag(list.getCompound(index))) { "Invalid run record at index $index" }
                require(loaded.putIfAbsent(record.id, record) == null) { "Duplicate run ID ${record.id}" }
            }
            return RunSavedData(loaded)
        }
    }
}
