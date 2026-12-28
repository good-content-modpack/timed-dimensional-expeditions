package com.goodcontent.timedexpeditions.runtime.run

import com.goodcontent.timedexpeditions.runtime.validFontQueryRadius
import com.goodcontent.timedexpeditions.trade.TestMinecraftBootstrap
import net.minecraft.core.BlockPos
import net.minecraft.world.level.Level
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FontOriginTest {
    @Test fun `copied and replaced fonts cannot claim a pending return`() {
        TestMinecraftBootstrap.bootstrap()
        val font = UUID.randomUUID()
        val position = BlockPos(8, 68, 12)
        val run = RunRecord(UUID.randomUUID(), UUID.randomUUID(), font, "nether", "nether",
            Level.OVERWORLD, position, state = RunState.FINISHING,
            pendingPlayers = linkedSetOf(UUID.randomUUID()))
        assertTrue(run.ownsOrigin(font, Level.OVERWORLD, position))
        assertFalse(run.ownsOrigin(font, Level.NETHER, position))
        assertFalse(run.ownsOrigin(font, Level.OVERWORLD, position.east()))
        assertFalse(run.ownsOrigin(UUID.randomUUID(), Level.OVERWORLD, position))
        run.state = RunState.FINISHED
        assertFalse(run.ownsOrigin(font, Level.OVERWORLD, position))
    }

    @Test fun `loaded font searches reject extreme and negative radii`() {
        assertTrue(validFontQueryRadius(0))
        assertTrue(validFontQueryRadius(32))
        assertFalse(validFontQueryRadius(33))
        assertFalse(validFontQueryRadius(-1))
        assertFalse(validFontQueryRadius(Int.MIN_VALUE))
        assertFalse(validFontQueryRadius(Int.MAX_VALUE))
    }
}
