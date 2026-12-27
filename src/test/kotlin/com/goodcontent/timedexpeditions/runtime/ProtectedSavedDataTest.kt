package com.goodcontent.timedexpeditions.runtime

import com.goodcontent.timedexpeditions.runtime.backend.RunSiteRecord
import com.goodcontent.timedexpeditions.runtime.backend.RunSiteSavedData
import com.goodcontent.timedexpeditions.runtime.backend.SiteBounds
import com.goodcontent.timedexpeditions.runtime.backend.SiteState
import com.goodcontent.timedexpeditions.runtime.run.RunRecord
import com.goodcontent.timedexpeditions.runtime.run.RunSavedData
import com.goodcontent.timedexpeditions.trade.TestMinecraftBootstrap
import net.minecraft.SharedConstants
import net.minecraft.core.BlockPos
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.NbtIo
import net.minecraft.nbt.StringTag
import net.minecraft.util.datafix.DataFixers
import net.minecraft.world.level.Level
import net.minecraft.world.level.storage.DimensionDataStorage
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

class ProtectedSavedDataTest {
    @TempDir
    lateinit var directory: Path

    @BeforeTest
    fun bootstrap() = TestMinecraftBootstrap.bootstrap()

    private val run by lazy {
        RunRecord(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "end", "end",
            originLevelKey = Level.OVERWORLD, originObeliskPos = BlockPos.ZERO)
    }
    private val site by lazy {
        RunSiteRecord(UUID.randomUUID(), "end", Level.END, BlockPos.ZERO,
            SiteBounds(-1, -1, -1, 1, 1, 1), 0L, null, null, SiteState.PREPARED)
    }

    private fun storage(): DimensionDataStorage {
        SharedConstants.tryDetectVersion()
        return DimensionDataStorage(directory.toFile(), DataFixers.getDataFixer())
    }

    private fun payload(key: String, vararg records: CompoundTag): CompoundTag = CompoundTag().apply {
        putInt("schema", 1)
        put(key, ListTag().apply { records.forEach { add(it) } })
    }

    private fun writeRunFile(payload: CompoundTag): Path {
        SharedConstants.tryDetectVersion()
        val file = directory.resolve("runs.dat")
        val root = CompoundTag().apply {
            putInt("DataVersion", SharedConstants.getCurrentVersion().dataVersion.version)
            put("data", payload)
        }
        NbtIo.writeCompressed(root, file.toFile())
        return file
    }

    @Test
    fun `unsupported or unreadable Forge data never creates a writable replacement`() {
        val valid = payload("runs", run.toTag())
        val variants = listOf(
            valid.copy().apply { putInt("schema", 900) },
            valid.copy().apply { put("runs", ListTag().apply { add(StringTag.valueOf("not a compound")) }) },
            payload("runs", run.toTag(), CompoundTag()),
            payload("runs", run.toTag(), run.toTag()),
            payload("runs", run.toTag().apply { getCompound("origin_obelisk_pos").remove("x") })
        )
        for (malformed in variants) {
            val file = writeRunFile(malformed)
            verifyFileIsProtected(file)
        }
        val file = directory.resolve("runs.dat")
        Files.write(file, byteArrayOf(31, -117, 0))
        verifyFileIsProtected(file)
    }

    private fun verifyFileIsProtected(file: Path) {
        val original = Files.readAllBytes(file)
        val storage = storage()
        repeat(2) {
            assertFailsWith<IllegalStateException> {
                loadProtectedData(storage, directory, "runs", RunSavedData::load) {
                    error("empty factory must not run for an existing file")
                }
            }.also { failure -> check(failure.message?.contains(file.toString()) == true) }
            storage.save()
            assertContentEquals(original, Files.readAllBytes(file))
        }
    }

    @Test
    fun `absent Forge data can be created and a valid file round trips without fallback`() {
        val storage = storage()
        val newData = loadProtectedData(storage, directory, "runs", RunSavedData::load) { RunSavedData.load(payload("runs")) }
        newData.upsert(run)
        assertSame(newData, loadProtectedData(storage, directory, "runs", RunSavedData::load) { error("data is cached") })
        storage.save()
        val restored = loadProtectedData(storage(), directory, "runs", RunSavedData::load) { error("data exists") }
        assertEquals(run, restored.get(run.id))
    }

    @Test
    fun `site store rejects missing lists invalid positions inverted bounds and duplicate records`() {
        val validTag = site.toTag()
        assertEquals(site, RunSiteSavedData.load(payload("sites", validTag)).get(site.siteId))
        val variants = listOf(
            CompoundTag().apply { putInt("schema", 1) },
            payload("sites", validTag, CompoundTag()),
            payload("sites", validTag, validTag.copy()),
            payload("sites", validTag.copy().apply { putString("site_center", "wrong type") }),
            payload("sites", validTag.copy().apply { getCompound("site_center").remove("x") }),
            payload("sites", validTag.copy().apply { getCompound("site_bounds").putInt("min_y", 2) })
        )
        variants.forEach { assertFailsWith<IllegalArgumentException> { RunSiteSavedData.load(it) } }
    }
}
