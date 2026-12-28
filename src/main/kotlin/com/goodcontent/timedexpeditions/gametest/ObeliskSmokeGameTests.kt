package com.goodcontent.timedexpeditions.gametest

import com.goodcontent.timedexpeditions.api.RunBeginResult
import com.goodcontent.timedexpeditions.runtime.run.RunRegistry
import java.util.UUID
import net.minecraft.gametest.framework.GameTest
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraftforge.gametest.PrefixGameTestTemplate

@PrefixGameTestTemplate(false)
class ObeliskSmokeGameTests {
    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "font_smoke", timeoutTicks = 1200)
    fun headless_player_round_trip(helper: GameTestHelper) {
        ObeliskGameTestSupport.smokeHeadlessRoundTrip(helper)
    }

    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "font_smoke_font_only", timeoutTicks = 1600)
    fun bumblezone_font_authorizes_player_round_trip(helper: GameTestHelper) {
        ObeliskGameTestSupport.smokeHeadlessFontOnlyRoundTrip(helper, "bumblezone")
    }

    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "font_smoke", timeoutTicks = 1200)
    fun entry_cost_and_active_drain_close_dry_run(helper: GameTestHelper) {
        ObeliskGameTestSupport.smokeEntryCostAndActiveDrainCloseDryRun(helper)
    }

    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "font_smoke", timeoutTicks = 2400)
    fun repeated_round_trips_reuse_site_without_session_leaks(helper: GameTestHelper) {
        ObeliskGameTestSupport.smokeRepeatedRoundTrips(helper)
    }

    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "font_smoke", timeoutTicks = 1200)
    fun external_dimension_change_preserves_session(helper: GameTestHelper) {
        ObeliskGameTestSupport.smokeExternalDimensionCleanup(helper)
    }

    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "font_smoke", timeoutTicks = 1200)
    fun same_dimension_bounds_escape_preserves_session(helper: GameTestHelper) {
        ObeliskGameTestSupport.smokeSameDimensionBoundsEscapeCleanup(helper)
    }

    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "font_smoke_bossbar", timeoutTicks = 1200)
    fun low_charge_boss_bar_tracks_remaining_charge_and_clears(helper: GameTestHelper) {
        ObeliskGameTestSupport.smokeChargeBossBarLifecycle(helper)
    }

    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "font_smoke", timeoutTicks = 1200)
    fun shared_run_closes_only_after_final_player_returns(helper: GameTestHelper) {
        ObeliskGameTestSupport.secondPlayerJoinsExistingRunAndBothReturn(helper)
    }

    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "font_smoke", timeoutTicks = 1200)
    fun final_player_logout_preserves_session(helper: GameTestHelper) {
        ObeliskGameTestSupport.smokeLogoutCleanup(helper)
    }

    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "font_smoke", timeoutTicks = 1200)
    fun final_player_death_cleans_session(helper: GameTestHelper) {
        ObeliskGameTestSupport.smokeDeathCleanup(helper)
    }

    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "font_smoke_console", timeoutTicks = 600)
    fun server_console_smoke_command(helper: GameTestHelper) {
        val server = helper.level.server
        val result = server.commands.performPrefixedCommand(server.createCommandSourceStack(), "font smoke run end 12")
        helper.assertTrue(result == 1, "Expected console smoke command to pass")
        val statusResult = server.commands.performPrefixedCommand(server.createCommandSourceStack(), "font smoke status")
        helper.assertTrue(statusResult == 1, "Expected console smoke status command to pass")
        val ordinary = (RunRegistry.beginRun(server, UUID.randomUUID(), "end") as? RunBeginResult.Accepted)?.run
            ?: error("Cannot start independent ownership-control run")
        try {
            val cleanupResult = server.commands.performPrefixedCommand(server.createCommandSourceStack(), "font smoke cleanup")
            helper.assertTrue(cleanupResult >= 1, "Expected console smoke cleanup command to pass")
            helper.assertTrue(RunRegistry.get(ordinary.runId) != null, "Smoke cleanup finished an unrelated run")
            helper.assertTrue(RunRegistry.snapshot().none { it.consoleSmoke }, "Expected no synthetic smoke run")
        } finally {
            RunRegistry.finishRun(server, ordinary.runId)
        }
        helper.succeed()
    }

    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "font_smoke_restore", timeoutTicks = 1200)
    fun interrupted_run_restores_dormant_and_validates_reconnect(helper: GameTestHelper) {
        ObeliskGameTestSupport.smokeInterruptedRunRestoration(helper)
    }
}
