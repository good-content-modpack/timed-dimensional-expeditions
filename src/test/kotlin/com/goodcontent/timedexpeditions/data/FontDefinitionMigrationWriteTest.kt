package com.goodcontent.timedexpeditions.data

import com.google.gson.JsonParser
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class FontDefinitionMigrationWriteTest {
    @TempDir lateinit var root: Path

    @Test
    fun aPartialWriteLeavesOriginalBytesAndNoTemporaryFile() {
        val file = root.resolve("overworld.json")
        val original = "{\"passiveChargePerTick\": 0.25, \"operatorTag\": \"keep\"}\n"
        file.writeText(original)
        assertFailsWith<IOException> {
            FontDefinitionMigrations.replaceAtomically(file) {
                it.write("{\"passiveChargePerTick\":")
                it.flush()
                throw IOException("fixture interrupted after writing a prefix")
            }
        }
        assertEquals(original, file.readText())
        assertEquals(listOf(file), Files.list(root).use { it.toList() })
    }

    @Test
    fun migrationKeepsUnrelatedFieldsAndCanRetryWithoutACompletionMarker() {
        val fonts = Files.createDirectory(root.resolve("fonts"))
        val builtIn = fonts.resolve("overworld.json")
        val custom = fonts.resolve("custom.json")
        val broken = fonts.resolve("nether.json")
        val marker = root.resolve(".passive-charge-10-minute-defaults-v1")
        builtIn.writeText("{\"id\": \"overworld\", \"passiveChargePerTick\": 0.25, \"operatorTag\": \"keep\"}")
        custom.writeText("{\"passiveChargePerTick\": 0.25}")
        broken.writeText("[]")
        assertFailsWith<IllegalStateException> { FontDefinitionMigrations.migrateLegacyPassiveChargeDefaults(root) }
        assertTrue(Files.notExists(marker))
        broken.writeText("{\"passiveChargePerTick\": 0.5}")
        FontDefinitionMigrations.migrateLegacyPassiveChargeDefaults(root)
        val migrated = JsonParser.parseString(builtIn.readText()).asJsonObject
        assertEquals(1.25, migrated.get("passiveChargePerTick").asDouble)
        assertEquals("keep", migrated.get("operatorTag").asString)
        assertEquals("{\"passiveChargePerTick\": 0.25}", custom.readText())
        assertEquals("{\"passiveChargePerTick\": 0.5}", broken.readText())
        assertTrue(Files.size(marker) > 0)
    }

    @Test
    fun alreadyMigratedReadOnlyConfigToleratesFailureToWriteMarker() {
        val fonts = Files.createDirectory(root.resolve("fonts"))
        val builtIn = fonts.resolve("overworld.json")
        val contents = """{"id":"overworld","passiveChargePerTick":1.25}"""
        builtIn.writeText(contents)
        var attempted = false
        FontDefinitionMigrations.migrateLegacyPassiveChargeDefaults(root) { marker ->
            attempted = true
            throw java.nio.file.AccessDeniedException(marker.toString())
        }
        assertTrue(attempted)
        assertEquals(contents, builtIn.readText())
        assertTrue(Files.notExists(root.resolve(".passive-charge-10-minute-defaults-v1")))
        FontDefinitionMigrations.migrateLegacyPassiveChargeDefaults(root)
        assertTrue(Files.exists(root.resolve(".passive-charge-10-minute-defaults-v1")))
    }

    @Test
    fun builtInFilenamesDoNotOverrideDeclaredIdentityOrNullFallback() {
        val fonts = Files.createDirectory(root.resolve("fonts"))
        val reused = fonts.resolve("nether.json")
        val nullable = fonts.resolve("end.json")
        val customized = "{\"id\": \"custom_font\", \"passiveChargePerTick\": 0.25}"
        val fallback = "{\"id\": \"end\", \"passiveChargePerTick\": null}"
        reused.writeText(customized)
        nullable.writeText(fallback)
        val catalog = FontCatalogRepository(root, { true }).snapshot()
        assertEquals(customized, reused.readText())
        assertEquals(fallback, nullable.readText())
        assertEquals(0.25, catalog.fonts.getValue("custom_font").passiveChargePerTick)
        assertEquals(1.25, catalog.fonts.getValue("end").passiveChargePerTick)
        assertTrue(Files.exists(root.resolve(".passive-charge-10-minute-defaults-v1")))
    }
}
