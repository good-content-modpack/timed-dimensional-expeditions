package com.goodcontent.timedexpeditions.gametest

import net.minecraft.gametest.framework.GameTest
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraftforge.gametest.PrefixGameTestTemplate

@PrefixGameTestTemplate(false)
class ObeliskCommandGameTests {
    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "obelisk_commands_harness", timeoutTicks = 3600)
    fun harness_round_trip_preserves_held_input(helper: GameTestHelper) {
        ObeliskGameTestSupport.chargedObeliskActivatesRunAndReturnsPlayer(helper, simulateHarnessInput = true)
    }

    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "obelisk_commands_spawn", timeoutTicks = 500)
    fun debug_spawn_command_creates_charged_obelisk(helper: GameTestHelper) {
        ObeliskGameTestSupport.commandDebugSpawnCreatesChargedObelisk(helper)
    }

    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "obelisk_commands", timeoutTicks = 500)
    fun cleanup_run_command_removes_active_run(helper: GameTestHelper) {
        ObeliskGameTestSupport.commandCleanupRunRemovesActiveRun(helper)
    }

    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "obelisk_commands", timeoutTicks = 800)
    fun return_command_respects_binding_state(helper: GameTestHelper) {
        ObeliskGameTestSupport.commandReturnValidatesPlayerBinding(helper)
    }
}
