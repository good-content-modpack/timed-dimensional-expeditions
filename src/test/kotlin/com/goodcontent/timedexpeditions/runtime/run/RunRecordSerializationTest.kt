package com.goodcontent.timedexpeditions.runtime.run

import com.goodcontent.timedexpeditions.runtime.backend.SiteBounds
import net.minecraft.core.BlockPos
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith

class RunRecordSerializationTest {
    @Test
    fun savedDataDeclaresSchemaAndRejectsUnknownVersions() {
        val current = net.minecraft.nbt.CompoundTag().apply {
            putInt("schema", RunSavedData.SCHEMA_VERSION)
            put("runs", net.minecraft.nbt.ListTag())
        }
        val first = RunSavedData.load(current)
        val encoded = first.save(net.minecraft.nbt.CompoundTag())
        assertEquals(RunSavedData.SCHEMA_VERSION, encoded.getInt("schema"))
        assertTrue(RunSavedData.load(encoded).values().isEmpty())

        val newer = encoded.copy().apply { putInt("schema", RunSavedData.SCHEMA_VERSION + 1) }
        assertFailsWith<IllegalArgumentException> { RunSavedData.load(newer) }
        assertFailsWith<IllegalArgumentException> { RunSavedData.load(net.minecraft.nbt.CompoundTag()) }
    }

    @Test
    fun roundTripPreservesCoreFields() {
        val record = RunRecord(
            id = java.util.UUID.randomUUID(),
            instanceId = java.util.UUID.randomUUID(),
            obeliskId = java.util.UUID.randomUUID(),
            definitionId = "end",
            instanceTemplateId = "minecraft:the_end",
            originObeliskPos = BlockPos(10, 64, -20),
            backendSiteCenter = BlockPos(30, 80, -40),
            backendSiteBounds = SiteBounds(0, -64, 0, 100, 200, 100),
            spawnPos = BlockPos(30, 81, -40),
            createdGameTime = 100L,
            updatedGameTime = 120L,
            activePlayers = linkedSetOf(java.util.UUID.randomUUID()),
            pendingPlayers = linkedSetOf(java.util.UUID.randomUUID()),
            monstersKilled = 7,
            totalDamageDealt = 42.5f,
            ticksElapsed = 320L,
            rewardsGranted = true,
            state = RunState.ACTIVE
        )

        val serialized = record.toTag()
        val decoded = RunRecord.fromTag(serialized)
        assertNotNull(
            decoded,
            "serialized=$serialized id=${serialized.getString("id")} instance_id=${serialized.getString("instance_id")} obelisk_id=${serialized.getString("obelisk_id")} definition_id=${serialized.getString("definition_id")}"
        )
        assertEquals(record.id, decoded.id)
        assertEquals(record.instanceId, decoded.instanceId)
        assertEquals(record.obeliskId, decoded.obeliskId)
        assertEquals(record.definitionId, decoded.definitionId)
        assertEquals(record.instanceTemplateId, decoded.instanceTemplateId)
        assertEquals(record.originLevelKey, decoded.originLevelKey)
        assertEquals(record.originObeliskPos, decoded.originObeliskPos)
        assertEquals(record.backendLevelKey, decoded.backendLevelKey)
        assertEquals(record.backendSiteCenter, decoded.backendSiteCenter)
        assertEquals(record.backendSiteBounds, decoded.backendSiteBounds)
        assertEquals(record.spawnPos, decoded.spawnPos)
        assertEquals(record.createdGameTime, decoded.createdGameTime)
        assertEquals(record.updatedGameTime, decoded.updatedGameTime)
        assertEquals(record.monstersKilled, decoded.monstersKilled)
        assertEquals(record.totalDamageDealt, decoded.totalDamageDealt)
        assertEquals(record.ticksElapsed, decoded.ticksElapsed)
        assertEquals(record.rewardsGranted, decoded.rewardsGranted)
        assertEquals(record.state, decoded.state)
        assertEquals(record.activePlayers, decoded.activePlayers)
        assertEquals(record.pendingPlayers, decoded.pendingPlayers)
    }

    @Test
    fun consoleSmokeCleanupRequiresExplicitOwnershipAndNoPlayerAssignments() {
        val ordinary = RunRecord(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "end", "end")
        assertFalse(ordinary.mayCleanConsoleSmoke(), "Originless is not synonymous with test-owned")
        val smoke = assertNotNull(RunRecord.fromTag(ordinary.copy(consoleSmoke = true).toTag()))
        assertTrue(smoke.mayCleanConsoleSmoke())
        smoke.pendingPlayers += UUID.randomUUID()
        assertFalse(smoke.mayCleanConsoleSmoke())
        assertFalse(ordinary.copy(consoleSmoke = true, originObeliskPos = BlockPos.ZERO).mayCleanConsoleSmoke())
    }

    @Test
    fun fromTagRejectsInvalidIds() {
        val badTag = net.minecraft.nbt.CompoundTag().apply {
            putString("id", "bad")
            putString("instance_id", java.util.UUID.randomUUID().toString())
            putString("obelisk_id", java.util.UUID.randomUUID().toString())
            putString("definition_id", "end")
        }
        assertNull(RunRecord.fromTag(badTag))
    }

    @Test
    fun zeroArrivalIsDistinctFromUnresolvedAndSurvivesSave() {
        val run = RunRecord(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "nether", "nether")
        assertNull(RunRecord.fromTag(run.toTag())?.spawnPos)
        run.spawnPos = BlockPos.ZERO
        assertEquals(BlockPos.ZERO, RunRecord.fromTag(run.toTag())?.spawnPos)
        assertEquals(BlockPos.ZERO, com.goodcontent.timedexpeditions.runtime.backend.PreparedSiteStatus.Ready(BlockPos.ZERO).spawnPos)
    }

    @Test
    fun bossBarProjectionSkipsInactiveAndEmptyRunsAndOwnsItsPlayerSnapshot() {
        val run = RunRecord(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "nether", "nether")
        val player = UUID.randomUUID()
        run.activePlayers += player
        assertNull(RunRegistry.bossBarRun(run))
        run.state = RunState.ACTIVE
        val presentation = assertNotNull(RunRegistry.bossBarRun(run))
        assertEquals(run.obeliskId, presentation.fontId)
        run.activePlayers.clear()
        assertEquals(listOf(player), presentation.players)
        assertNull(RunRegistry.bossBarRun(run))
    }

    @Test
    fun deepCopyDetachesPlayerSets() {
        val run = RunRecord(
            id = java.util.UUID.randomUUID(),
            instanceId = java.util.UUID.randomUUID(),
            obeliskId = java.util.UUID.randomUUID(),
            definitionId = "end",
            instanceTemplateId = "minecraft:the_end",
            activePlayers = linkedSetOf(java.util.UUID.randomUUID()),
            pendingPlayers = linkedSetOf(java.util.UUID.randomUUID())
        )
        val copy = run.deepCopy()
        run.activePlayers.clear()
        run.pendingPlayers.clear()
        assertTrue(copy.activePlayers.isNotEmpty())
        assertTrue(copy.pendingPlayers.isNotEmpty())
    }

    @Test
    fun closingRunPreservesPendingReturnsAcrossSaveAndRestart() {
        val online = java.util.UUID.randomUUID()
        val offline = java.util.UUID.randomUUID()
        val run = RunRecord(java.util.UUID.randomUUID(), java.util.UUID.randomUUID(), java.util.UUID.randomUUID(),
            "end", "end", originObeliskPos = BlockPos(1, 70, 2), activePlayers = linkedSetOf(online),
            pendingPlayers = linkedSetOf(offline), participants = linkedSetOf(online, offline), state = RunState.ACTIVE)
        run.beginClosing(reportReturn = true)
        val restored = assertNotNull(RunRecord.fromTag(run.toTag())).restoredDormantCopy()
        assertEquals(RunState.FINISHING, restored.state)
        assertEquals(setOf(online, offline), restored.pendingPlayers)
        assertTrue(restored.activePlayers.isEmpty())
        assertTrue(restored.survivors.isEmpty(), "An explicitly empty survivor set must not be inferred from participants")
        assertTrue(restored.reportReturnOnClose)
        assertEquals(run.originObeliskPos, restored.originObeliskPos)
    }

    @Test
    fun unpaidArrivalsRemainReturnOnlyAfterRestartWithoutChangingThePaidParty() {
        val paid = java.util.UUID.randomUUID()
        val unpaid = java.util.UUID.randomUUID()
        val run = RunRecord(java.util.UUID.randomUUID(), java.util.UUID.randomUUID(), java.util.UUID.randomUUID(),
            "end", "end", activePlayers = linkedSetOf(paid), participants = linkedSetOf(paid),
            survivors = linkedSetOf(paid), state = RunState.ACTIVE)
        run.retainUnpaidArrival(unpaid)
        assertEquals(setOf(paid), run.activePlayers)
        assertEquals(setOf(paid), run.survivors)
        assertEquals(setOf(paid), run.participants)
        val saved = assertNotNull(RunRecord.fromTag(run.toTag())).restoredDormantCopy()
        assertEquals(setOf(paid, unpaid), saved.pendingPlayers)
        assertEquals(setOf(unpaid), saved.disqualifiedPlayers)
        assertEquals(setOf(unpaid), saved.returnOnlyPlayers)
        val missingPending = run.toTag().apply { remove("pending_players") }
        assertFailsWith<IllegalArgumentException> { RunRecord.fromTag(missingPending) }
    }

    @Test
    fun missingLegacySurvivorsExcludeDisqualifiedButExplicitEmptyIsStillEmpty() {
        val paid = java.util.UUID.randomUUID()
        val disqualified = java.util.UUID.randomUUID()
        val run = RunRecord(java.util.UUID.randomUUID(), java.util.UUID.randomUUID(), java.util.UUID.randomUUID(),
            "end", "end", participants = linkedSetOf(paid, disqualified),
            disqualifiedPlayers = linkedSetOf(disqualified))
        val present = run.toTag()
        assertTrue(assertNotNull(RunRecord.fromTag(present)).survivors.isEmpty())
        val absent = present.copy().apply { remove("survivors") }
        assertEquals(setOf(paid), assertNotNull(RunRecord.fromTag(absent)).survivors)
    }

    @Test
    fun interruptedRunRestoresDormantWithEveryParticipantPending() {
        val activePlayer = java.util.UUID.randomUUID()
        val pendingPlayer = java.util.UUID.randomUUID()
        val run = RunRecord(
            id = java.util.UUID.randomUUID(),
            instanceId = java.util.UUID.randomUUID(),
            obeliskId = java.util.UUID.randomUUID(),
            definitionId = "end",
            instanceTemplateId = "end",
            activePlayers = linkedSetOf(activePlayer),
            pendingPlayers = linkedSetOf(pendingPlayer),
            state = RunState.ACTIVE
        )

        val restored = run.restoredDormantCopy()

        assertEquals(RunState.WARMING_UP, restored.state)
        assertTrue(restored.activePlayers.isEmpty())
        assertEquals(linkedSetOf(pendingPlayer, activePlayer), restored.pendingPlayers)
        assertEquals(linkedSetOf(activePlayer), run.activePlayers)
    }
}
