package com.goodcontent.timedexpeditions.runtime

import com.goodcontent.timedexpeditions.runtime.backend.SiteBounds
import net.minecraft.core.BlockPos
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.Tag
import net.minecraft.server.MinecraftServer
import net.minecraft.world.level.saveddata.SavedData
import net.minecraft.world.level.storage.DimensionDataStorage
import net.minecraft.world.level.storage.LevelResource
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

internal fun <T : SavedData> loadOverworldData(
    server: MinecraftServer,
    name: String,
    decode: (CompoundTag) -> T,
    create: () -> T
): T = loadProtectedData(server.overworld().dataStorage, server.getWorldPath(LevelResource.ROOT).resolve("data"), name, decode, create)

internal fun <T : SavedData> loadProtectedData(
    storage: DimensionDataStorage,
    dataDirectory: Path,
    name: String,
    decode: (CompoundTag) -> T,
    create: () -> T
): T {
    // Forge's get() logs decode/IO failures and returns null, just as it does for absent data.
    storage.get(decode, name)?.let { return it }
    val file = dataDirectory.resolve("$name.dat")
    check(Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) {
        "Unable to load Timed Dimensional Expeditions data at $file. Refusing to replace unreadable or unsupported world data."
    }
    return create().also { storage.set(name, it) }
}

internal fun CompoundTag.requiredCompoundList(key: String): ListTag {
    val list = get(key) as? ListTag ?: throw IllegalArgumentException("Missing or invalid $key list")
    require(list.isEmpty() || list.elementType == Tag.TAG_COMPOUND) { "Invalid $key list elements" }
    return list
}

internal fun CompoundTag.optionalBlockPos(key: String): BlockPos? = optionalRecord(key) {
    BlockPos(requiredInt("x", key), requiredInt("y", key), requiredInt("z", key))
}

internal fun CompoundTag.optionalSiteBounds(key: String): SiteBounds? = optionalRecord(key) {
    val minX = requiredInt("min_x", key)
    val minY = requiredInt("min_y", key)
    val minZ = requiredInt("min_z", key)
    val maxX = requiredInt("max_x", key)
    val maxY = requiredInt("max_y", key)
    val maxZ = requiredInt("max_z", key)
    require(minX <= maxX && minY <= maxY && minZ <= maxZ) { "Unordered $key bounds" }
    SiteBounds(minX, minY, minZ, maxX, maxY, maxZ)
}

private fun <T> CompoundTag.optionalRecord(key: String, read: CompoundTag.() -> T): T? {
    if (!contains(key)) return null
    require(contains(key, Tag.TAG_COMPOUND.toInt())) { "Invalid $key compound" }
    return getCompound(key).read()
}

private fun CompoundTag.requiredInt(key: String, record: String): Int {
    require(contains(key, Tag.TAG_INT.toInt())) { "Missing or invalid $record.$key" }
    return getInt(key)
}
