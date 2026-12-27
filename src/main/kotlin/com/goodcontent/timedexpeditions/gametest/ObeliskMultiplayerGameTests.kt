package com.goodcontent.timedexpeditions.gametest

import net.minecraft.gametest.framework.GameTest
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraftforge.gametest.PrefixGameTestTemplate

@PrefixGameTestTemplate(false)
class ObeliskMultiplayerGameTests {
    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "obelisk_pending_return", timeoutTicks = 1000)
    fun closing_shared_run_preserves_blocked_and_offline_returns(helper: GameTestHelper) {
        ObeliskGameTestSupport.secondPlayerJoinsExistingRunAndBothReturn(helper, closeWhileOffline = true)
    }

    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "obelisk_multiplayer", timeoutTicks = 800)
    fun second_player_joins_existing_run_and_both_return(helper: GameTestHelper) {
        ObeliskGameTestSupport.secondPlayerJoinsExistingRunAndBothReturn(helper)
    }
}
