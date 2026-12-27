package com.goodcontent.timedexpeditions.gametest

import com.google.gson.JsonParser
import net.minecraft.gametest.framework.GameTestServer
import net.minecraft.server.MinecraftServer
import net.minecraft.world.level.storage.LevelResource
import java.lang.ref.WeakReference
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption

/** The absolute-coordinate terrain probes may only run in the fresh owned source fixture. */
internal object DisposableFontTerrainFixture {
    private val attemptPattern = Regex("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")
    private val levelPattern = Regex("[A-Za-z0-9_][A-Za-z0-9_-]*")
    private var owner: WeakReference<MinecraftServer>? = null

    @Synchronized
    fun requireOwned(server: MinecraftServer) {
        if (owner?.get() === server) return
        check(server is GameTestServer) { "Font terrain probes require a disposable native GameTest server" }
        val attempt = System.getProperty("bc.gametest.timed_expeditions.runId", "")
        val directory = Path.of("").toAbsolutePath().normalize()
        val world = server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize()
        check(directory.toRealPath() == directory && world.toRealPath() == world) { "Redirected Font terrain fixture" }
        val manifest = directory.resolve("source-terrain-fixture.json")
        check(Files.isRegularFile(manifest, LinkOption.NOFOLLOW_LINKS)) { "Missing fresh Font terrain fixture evidence" }
        val evidence = Files.newInputStream(manifest, LinkOption.NOFOLLOW_LINKS).use { it.readNBytes(4097) }
        check(evidence.size <= 4096 && matches(directory, world, attempt, String(evidence, StandardCharsets.UTF_8))) {
            "Font terrain evidence does not attest this exact attempt and world"
        }
        Files.writeString(directory.resolve("terrain-fixture.claimed"), "$attempt\n", StandardOpenOption.CREATE_NEW)
        owner = WeakReference(server)
    }

    internal fun matches(directory: Path, world: Path, attempt: String, evidence: String): Boolean {
        if (!attemptPattern.matches(attempt) || directory.fileName?.toString() != attempt ||
            directory.parent?.fileName?.toString() != "gametest") return false
        return try {
            val manifest = JsonParser.parseString(evidence).asJsonObject
            val absent = manifest.getAsJsonPrimitive("old_world_absent")
            val levelName = manifest.get("level_name").asString
            absent != null && absent.isBoolean && absent.asBoolean &&
                manifest.get("attempt").asString == attempt && manifest.get("directory").asString == directory.toString() &&
                levelPattern.matches(levelName) && directory.resolve(levelName) == world
        } catch (_: RuntimeException) {
            false
        }
    }
}
