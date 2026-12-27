package com.goodcontent.timedexpeditions.runtime.run

import com.goodcontent.timedexpeditions.trade.TestMinecraftBootstrap
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.Registries
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import java.util.UUID
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RestoredRunAssignmentsTest {
    @BeforeTest fun bootstrap() = TestMinecraftBootstrap.bootstrap()

    @Test
    fun newerValidRunClaimsBothActiveAndPendingPlayersBeforeEmptyCleanup() {
        val active = UUID.randomUUID()
        val pending = UUID.randomUUID()
        val other = UUID.randomUUID()
        val newest = record(30, active = setOf(active), pending = setOf(pending), state = RunState.FINISHING)
        val older = record(20, active = setOf(pending), pending = setOf(active, other))
        val stale = record(10, active = setOf(active), pending = setOf(pending))
        val unavailableOrigin = record(40, pending = setOf(other), withOrigin = false)
        val plan = restoreRunAssignments(saved(newest, older, stale, unavailableOrigin).values())

        assertEquals(mapOf(active to newest.id, pending to newest.id, other to older.id), plan.byPlayer)
        val current = plan.retained.associateBy { it.id }
        assertEquals(setOf(active, pending), current.getValue(newest.id).pendingPlayers)
        assertEquals(RunState.FINISHING, current.getValue(newest.id).state)
        val olderRestored = current.getValue(older.id)
        assertEquals(setOf(other), olderRestored.pendingPlayers)
        assertEquals(setOf(active, pending), olderRestored.disqualifiedPlayers)
        assertFalse(active in olderRestored.survivors)
        assertEquals(setOf(stale.id, unavailableOrigin.id), plan.empty.map { it.id }.toSet())
        assertTrue(plan.retained.all { it.activePlayers.isEmpty() })
    }

    @Test
    fun neitherNewerEmptyEntriesNorTheAdmissionLimitDropOlderReturnObligations() {
        val pending = (0L..129L).map { record(it, pending = setOf(UUID.randomUUID())) }
        val empties = (130L..257L).map { record(it) }
        val loaded = saved(*(pending + empties).toTypedArray())
        val restored = restoreRunAssignments(loaded.values())
        assertEquals(130, restored.byPlayer.size)
        assertEquals(128, restored.empty.size)
        loaded.replaceAll(restored.retained)
        val roundTrip = RunSavedData.load(loaded.save(CompoundTag()))
        assertEquals(pending.map { it.id }.toSet(), roundTrip.values().map { it.id }.toSet())
        assertEquals(restored.byPlayer, restoreRunAssignments(roundTrip.values()).byPlayer)
    }

    private fun saved(vararg records: RunRecord): RunSavedData = RunSavedData.load(CompoundTag().apply {
        putInt("schema", RunSavedData.SCHEMA_VERSION)
        put("runs", ListTag().apply { records.forEach { add(it.toTag()) } })
    })

    private fun record(time: Long, active: Set<UUID> = emptySet(), pending: Set<UUID> = emptySet(),
                       withOrigin: Boolean = true, state: RunState = RunState.ACTIVE): RunRecord = RunRecord(
        UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "end", "end",
        originLevelKey = if (withOrigin) ResourceKey.create(Registries.DIMENSION, ResourceLocation.fromNamespaceAndPath("minecraft", "overworld")) else null,
        originObeliskPos = if (withOrigin) BlockPos(4, 70, 9) else null,
        createdGameTime = time, state = state,
        activePlayers = active.toMutableSet(), pendingPlayers = pending.toMutableSet(),
        participants = (active + pending).toMutableSet(), survivors = (active + pending).toMutableSet()
    )
}
