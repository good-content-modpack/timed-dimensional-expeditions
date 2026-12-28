package com.goodcontent.timedexpeditions.gametest

import com.goodcontent.timedexpeditions.data.ObeliskDataManager
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.gametest.framework.GameTestRegistry
import net.minecraftforge.event.server.ServerStoppingEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import net.minecraftforge.fml.common.Mod
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** Write/restore only files explicitly owned by this test, never a prefix-discovered set. */
internal class FixtureConfigWrites(root: Path) {
    private val root = root.toAbsolutePath().normalize()
    private val originals = linkedMapOf<Path, ByteArray?>()

    fun write(path: Path, bytes: ByteArray) {
        val destination = checked(path)
        if (destination !in originals) {
            originals[destination] = if (Files.notExists(destination, NOFOLLOW_LINKS)) null else {
                check(Files.isRegularFile(destination, NOFOLLOW_LINKS)) { "Not a regular fixture config: $destination" }
                Files.readAllBytes(destination)
            }
        }
        Files.createDirectories(destination.parent)
        replace(destination, bytes)
    }

    fun restore(): Boolean {
        val changed = originals.isNotEmpty()
        var error: IllegalStateException? = null
        for ((path, bytes) in originals.toList().asReversed()) {
            try {
                checked(path)
                if (bytes == null) Files.deleteIfExists(path) else replace(path, bytes)
                originals.remove(path)
            } catch (failure: Exception) {
                val aggregated = error ?: IllegalStateException("Could not restore exact Font fixture config files").also { error = it }
                aggregated.addSuppressed(failure)
            }
        }
        error?.let { throw it }
        return changed
    }

    private fun checked(path: Path): Path {
        val normalized = path.toAbsolutePath().normalize()
        check(normalized != root && normalized.startsWith(root) && normalized.toFile().canonicalFile.toPath() == normalized) {
            "Redirected or out-of-scope Font fixture config: $path"
        }
        return normalized
    }

    private fun replace(destination: Path, bytes: ByteArray) {
        val temp = Files.createTempFile(destination.parent, ".font-fixture-", ".tmp")
        try {
            Files.write(temp, bytes)
            Files.move(temp, destination, ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temp)
        }
    }
}

/** Idempotent and independent: one bad resource must not prevent the other releases. */
internal class FixtureTeardown {
    private val actions = ArrayDeque<() -> Unit>()
    fun add(action: () -> Unit) { actions.addFirst(action) }
    fun close() {
        var error: Throwable? = null
        while (actions.isNotEmpty()) {
            try { actions.removeFirst().invoke() } catch (failure: Throwable) {
                val aggregate = error ?: IllegalStateException("Font fixture resource cleanup failed").also { error = it }
                aggregate.addSuppressed(failure)
            }
        }
        error?.let { throw it }
    }
}

/** The reporter closes this lease after the last callback, including timeout and failed setup. */
@Mod.EventBusSubscriber(modid = "timed_expeditions")
object ObeliskFixtureConfigScope {
    private data class Lease(val batch: String, val writes: FixtureConfigWrites, val teardown: FixtureTeardown = FixtureTeardown(),
                             var needsReload: Boolean = false)
    private var active: Lease? = null

    internal fun begin(helper: GameTestHelper, batch: String) {
        check(active == null) { "Previous Font config fixture is still active" }
        check(GameTestRegistry.getAllTestFunctions().count { it.batchName == batch } == 1) {
            "Font config fixture needs an exclusive GameTest batch: $batch"
        }
        check(!System.getProperty("bc.gametest.timed_expeditions.report").isNullOrBlank()) { "Missing Font fixture cleanup reporter" }
        DisposableFontTerrainFixture.requireOwned(helper.level.server)
        val root = ObeliskDataManager.configRootPath().toAbsolutePath().normalize()
        val expected = Path.of("config", "timed_expeditions").toAbsolutePath().normalize()
        check(root == expected && root.toFile().canonicalFile.toPath() == root) { "Config fixture is not under this native run" }
        active = Lease(batch, FixtureConfigWrites(root))
    }

    internal fun write(path: Path, json: String) {
        checkNotNull(active) { "No Font config fixture owns $path" }.writes.write(path, json.encodeToByteArray())
    }

    internal fun restoreWrites() { active?.let { if (it.writes.restore()) it.needsReload = true } }

    internal fun defer(action: () -> Unit) { checkNotNull(active).teardown.add(action) }

    @JvmStatic
    fun finish(batch: String) {
        val lease = active?.takeIf { it.batch == batch } ?: return
        var error: Throwable? = null
        try {
            lease.teardown.close()
        } catch (failure: Throwable) { error = failure }
        try {
            if (lease.writes.restore()) lease.needsReload = true
            if (lease.needsReload) ObeliskDataManager.reload()
            active = null
        } catch (failure: Throwable) {
            if (error == null) error = failure else error.addSuppressed(failure)
        }
        error?.let { throw it }
    }

    @JvmStatic
    @SubscribeEvent
    fun onServerStopping(event: ServerStoppingEvent) {
        ObeliskGameTestSupport.forgetMemoryChannel(event.server)
        val batch = active?.batch ?: return
        try { finish(batch) } catch (failure: Throwable) {
            com.mojang.logging.LogUtils.getLogger().error("Could not complete Font fixture shutdown cleanup for {}", batch, failure)
        }
    }
}
