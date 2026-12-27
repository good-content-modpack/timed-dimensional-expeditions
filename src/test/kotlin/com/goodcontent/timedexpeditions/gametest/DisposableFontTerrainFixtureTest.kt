package com.goodcontent.timedexpeditions.gametest

import com.google.gson.JsonObject
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DisposableFontTerrainFixtureTest {
    private val attempt = "12345678-1111-4444-abcd-999999abcdef"
    private val directory = Path.of("build", "gametest", attempt).toAbsolutePath().normalize()
    private val world = directory.resolve("other-level")

    private fun manifest() = JsonObject().apply {
        addProperty("attempt", attempt)
        addProperty("directory", directory.toString())
        addProperty("level_name", world.fileName.toString())
        addProperty("old_world_absent", true)
    }

    @Test
    fun acceptsOnlyTheExactAttemptAndEffectiveWorld() {
        val evidence = manifest().toString()
        assertTrue(DisposableFontTerrainFixture.matches(directory, world, attempt, evidence))
        assertFalse(DisposableFontTerrainFixture.matches(directory, directory.resolve("world"), attempt, evidence))
        assertFalse(DisposableFontTerrainFixture.matches(directory, world, "", evidence))
        assertFalse(DisposableFontTerrainFixture.matches(directory, directory.parent.resolve("other-level"), attempt, evidence))
    }

    @Test
    fun rejectsReusedOrMalformedTerrainEvidence() {
        val evidence = manifest()
        evidence.addProperty("old_world_absent", false)
        assertFalse(DisposableFontTerrainFixture.matches(directory, world, attempt, evidence.toString()))
        evidence.addProperty("old_world_absent", "true")
        assertFalse(DisposableFontTerrainFixture.matches(directory, world, attempt, evidence.toString()))
        evidence.addProperty("old_world_absent", true)
        evidence.addProperty("level_name", "../other-level")
        assertFalse(DisposableFontTerrainFixture.matches(directory, directory.parent.resolve("other-level"), attempt, evidence.toString()))
        assertFalse(DisposableFontTerrainFixture.matches(directory, world, attempt, "{}"))
    }
}
