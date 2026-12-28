package com.goodcontent.timedexpeditions.gametest

import com.goodcontent.timedexpeditions.runtime.player.CompanionLanding
import com.goodcontent.timedexpeditions.runtime.player.CompanionLanding.Cell
import net.minecraft.core.BlockPos
import net.minecraft.world.phys.AABB
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*

class FixtureSafetyTest {
    @Test fun `filename-only evidence destination resolves to an existing parent path`() {
        val report = ExecutionReporter.reportPath(Path.of("execution.json"))
        assertTrue(report.isAbsolute)
        assertEquals(Path.of("").toAbsolutePath().normalize(), report.parent)
        assertEquals("execution.json", report.fileName.toString())
    }

    @Test fun restoreOnlyOwnedWritesEvenAfterFailure() {
        val root = Files.createTempDirectory("font-config-test")
        val scope = FixtureConfigWrites(root)
        val other = Files.writeString(root.resolve("test_other.json"), "keep")
        val prior = Files.writeString(root.resolve("test_prior.json"), "original")
        val fresh = root.resolve("test_new.json")
        try {
            assertFailsWith<IllegalStateException> {
                scope.write(prior, byteArrayOf(1))
                scope.write(prior, byteArrayOf(2))
                scope.write(fresh, byteArrayOf(3))
                scope.write(root.resolve("../outside.json"), byteArrayOf())
            }
            assertTrue(scope.restore())
            assertFalse(scope.restore())
            assertEquals("original", Files.readString(prior))
            assertEquals("keep", Files.readString(other))
            assertFalse(Files.exists(fresh))
        } finally { root.toFile().deleteRecursively() }
    }

    @Test fun fixtureTeardownRunsEveryReleaseInReverseOrderEvenWhenOneThrows() {
        val teardown = FixtureTeardown()
        val releases = mutableListOf<String>()
        teardown.add { releases += "connection" }
        teardown.add { error("configuration restoration") }
        teardown.add { releases += "run" }
        val failure = assertFailsWith<IllegalStateException> { teardown.close() }
        assertEquals("configuration restoration", failure.suppressed.single().message)
        assertEquals(listOf("run", "connection"), releases)
        teardown.close()
        assertEquals(listOf("run", "connection"), releases)
    }

    @Test fun landingRequiresEntireSupportedFootprintOrSourceWater() {
        val box = AABB(0.25, 64.0, 0.25, 1.25, 65.5, 0.75)
        assertFalse(CompanionLanding.fits(box, false) { if (it.y == 63 && it.x == 0) Cell.SUPPORT else Cell.DRY })
        assertTrue(CompanionLanding.fits(box, false) { if (it.y == 63) Cell.SUPPORT else Cell.DRY })
        assertFalse(CompanionLanding.fits(box, true) { Cell.DRY })
        assertTrue(CompanionLanding.fits(box, true) { Cell.SOURCE_WATER })
        assertNull(CompanionLanding.find(BlockPos.ZERO, 0) { false })
    }
}
