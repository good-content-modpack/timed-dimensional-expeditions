package com.goodcontent.timedexpeditions.data

import com.goodcontent.timedexpeditions.ObeliskConstants
import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import com.mojang.logging.LogUtils
import java.io.IOException
import java.io.Writer
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFileAttributeView
import kotlin.io.path.exists
import kotlin.io.path.inputStream

internal object FontDefinitionMigrations {
    private const val LEGACY_PASSIVE_CHARGE_PER_TICK = 0.25
    private const val MIGRATION_MARKER = ".passive-charge-10-minute-defaults-v1"
    private val builtInFonts = setOf("overworld", "nether", "end", "aether", "bumblezone")
    private val gson = GsonBuilder().setPrettyPrinting().create()
    private val logger = LogUtils.getLogger()

    fun migrateLegacyPassiveChargeDefaults(configRoot: Path, markCompleted: (Path) -> Unit = ::writeMarker) {
        val marker = configRoot.resolve(MIGRATION_MARKER)
        if (marker.exists()) return

        val definitions = configRoot.resolve("fonts")
        builtInFonts.forEach { id ->
            val path = definitions.resolve("$id.json")
            if (!path.exists()) return@forEach
            val definition = try {
                path.inputStream().bufferedReader().use { JsonParser.parseReader(it).asJsonObject }
            } catch (failure: Exception) {
                throw IllegalStateException("Cannot inspect Font default migration in $path: ${failure.message}", failure)
            }
            val declared = definition.get("id")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString?.trim()
            if (declared != id) return@forEach
            val rate = definition.get("passiveChargePerTick") ?: return@forEach
            // Leave null/default and malformed values to the ordinary loader's diagnostics.
            if (!rate.isJsonPrimitive || !rate.asJsonPrimitive.isNumber) return@forEach
            val passiveRate = rate.asDouble
            val migratedRate = migrateLegacyRate(id, passiveRate)
            if (migratedRate != passiveRate) {
                definition.addProperty("passiveChargePerTick", migratedRate)
                replaceAtomically(path) { gson.toJson(definition, it) }
            }
        }

        try {
            markCompleted(marker)
        } catch (failure: IOException) {
            logger.warn("Cannot record completed Font migration at {}; loading definitions without a marker. Make the config directory writable to record completion on the next reload.", marker, failure)
        }
    }

    private fun writeMarker(marker: Path) = replaceAtomically(marker) {
        it.write("Better Dimension Fonts built-in passive Font charge defaults migrated to 10-minute refill rate.\n")
    }

    internal fun replaceAtomically(path: Path, write: (Writer) -> Unit) {
        val absolute = path.toAbsolutePath()
        // Preserve an operator's existing symlink and replace its actual file beside the target.
        val destination = if (absolute.exists()) absolute.toRealPath() else absolute
        val temporary = Files.createTempFile(destination.parent, ".${destination.fileName}.", ".tmp")
        try {
            Files.newBufferedWriter(temporary).use(write)
            Files.getFileAttributeView(destination, PosixFileAttributeView::class.java)
                ?.takeIf { destination.exists() }
                ?.readAttributes()?.permissions()?.let { Files.setPosixFilePermissions(temporary, it) }
            // Do not fall back to a non-atomic overwrite if the filesystem refuses this move.
            Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    internal fun migrateLegacyRate(fontId: String, configuredRate: Double): Double =
        if (fontId in builtInFonts && configuredRate == LEGACY_PASSIVE_CHARGE_PER_TICK) {
            ObeliskConstants.PASSIVE_CHARGE_PER_TICK
        } else {
            configuredRate
        }
}
