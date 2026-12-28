package com.goodcontent.timedexpeditions.runtime.player

import com.goodcontent.timedexpeditions.trade.TestMinecraftBootstrap
import net.minecraft.core.BlockPos
import net.minecraft.nbt.CompoundTag
import net.minecraft.resources.ResourceKey
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.level.Level
import kotlin.test.Test
import kotlin.test.BeforeTest
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import net.minecraft.nbt.ListTag
import java.util.UUID

class CompanionSavedDataTest {
    @BeforeTest
    fun bootstrap() = TestMinecraftBootstrap.bootstrap()

    @Test
    fun persistsUnlimitedBeehemothsAndPendingReturnsAcrossReload() {
        val data = CompanionSavedData.load(CompoundTag().apply { putInt("schema", 1) })
        val owner = UUID.randomUUID()
        val bumblezone = key("the_bumblezone:the_bumblezone")
        val overworld = Level.OVERWORLD
        repeat(128) { index ->
            data.put(CompanionRecord(UUID.randomUUID(), owner, bumblezone,
                BlockPos(index * 20, 90, index * 20), true, -1, overworld, BlockPos(0, 65, 0)))
        }
        val restored = CompanionSavedData.load(data.save(CompoundTag()))
        assertEquals(128, restored.all().size)
        assertEquals(setOf(owner), restored.all().map { it.ownerId }.toSet())
        assertEquals(setOf(overworld), restored.all().map { it.returnDimension }.toSet())
    }

    @Test
    fun markTierAndPositionSurviveSaveAndMove() {
        val data = CompanionSavedData.load(CompoundTag().apply { putInt("schema", 1) })
        val id = UUID.randomUUID()
        val record = CompanionRecord(id, UUID.randomUUID(), Level.NETHER, BlockPos(4, 70, 9), false, 2)
        data.put(record)
        val moved = record.copy(pos = BlockPos(1000, 72, 1100))
        data.put(moved)
        val restored = CompanionSavedData.load(data.save(CompoundTag()))
        assertEquals(moved, restored.get(id))
        assertEquals(emptyList(), restored.nextReturns(8))
    }

    @Test
    fun malformedLocationsAndTiersNeverGainACollarOrAChunkLoadInstruction() {
        val owner = UUID.randomUUID()
        fun entry(id: UUID, dimension: String) = CompoundTag().apply {
            putUUID("entity", id); putUUID("owner", owner); putString("dimension", dimension)
            putLong("pos", BlockPos.ZERO.asLong()); putInt("tier", 1)
        }
        val valid = UUID.randomUUID()
        val badPosition = UUID.randomUUID()
        val badDimension = UUID.randomUUID()
        val noTier = UUID.randomUUID()
        val bee = UUID.randomUUID()
        val loaded = CompanionSavedData.load(CompoundTag().apply {
            putInt("schema", 1)
            put("companions", ListTag().apply {
                add(entry(valid, "optional:unavailable"))
                add(entry(badPosition, "minecraft:overworld").apply { putString("pos", "zero") })
                add(entry(badDimension, ""))
                add(entry(noTier, "minecraft:overworld").apply { remove("tier") })
                add(entry(bee, "the_bumblezone:the_bumblezone").apply { putInt("tier", 300); putBoolean("beehemoth", true) })
            })
        })
        assertEquals(BlockPos.ZERO, loaded.get(valid)?.pos)
        assertNull(loaded.get(badPosition))
        assertNull(loaded.get(badDimension))
        assertNull(loaded.get(noTier))
        assertEquals(-1, loaded.get(bee)?.tier)
        assertEquals(3, loaded.save(CompoundTag()).getList("unresolved", 10).size)
        assertEquals(setOf(valid, bee), loaded.ownedBy(owner).map { it.entityId }.toSet())
    }

    @Test
    fun ownedReturnQueueRotatesOnlyRequestedRecordsAndUpdatesOwnership() {
        val data = CompanionSavedData.load(CompoundTag().apply { putInt("schema", 1) })
        val owner = UUID.randomUUID(); val other = UUID.randomUUID()
        val positions = List(4) { CompanionRecord(UUID.randomUUID(), owner, Level.NETHER, BlockPos(it, 65, 0), false, 1) }
        positions.forEach { data.put(it.copy(returnDimension = Level.OVERWORLD, returnPos = BlockPos.ZERO)) }
        assertEquals(positions.take(2).map { it.entityId }, data.nextReturns(2).map { it.entityId })
        assertEquals(positions.drop(2).map { it.entityId }, data.nextReturns(2).map { it.entityId })
        data.put(positions.first().copy(ownerId = other))
        assertEquals(3, data.ownedBy(owner).size)
        assertEquals(listOf(positions.first().entityId), data.ownedBy(other).map { it.entityId })
        assertEquals(3, data.nextReturns(10).size)
    }

    @Test
    fun confirmedArrivalClearsBothPendingFieldsAndNeverQueuesAfterMovingAgain() {
        val data = CompanionSavedData.load(CompoundTag().apply { putInt("schema", 1) })
        val owner = UUID.randomUUID()
        val pending = CompanionRecord(UUID.randomUUID(), owner, Level.NETHER, BlockPos.ZERO, false, 1,
            Level.OVERWORLD, BlockPos(0, 73, 0))
        data.put(pending)
        assertEquals(listOf(pending), data.nextReturns(8))
        val arrival = pending.observedAt(Level.OVERWORLD, BlockPos(40, 65, 42))
        data.put(arrival)
        assertNull(arrival.returnPos)
        assertNull(arrival.returnDimension)
        val later = arrival.observedAt(Level.NETHER, BlockPos.ZERO)
        data.put(later)
        assertEquals(emptyList(), data.nextReturns(8))
        assertEquals(later, CompanionSavedData.load(data.save(CompoundTag())).get(later.entityId))
        assertEquals(true, later.matchesMark(owner, 1))
        assertEquals(false, later.matchesMark(owner, 2))
        assertEquals(false, later.matchesMark(UUID.randomUUID(), 1))
    }

    @Test
    fun recoveryChoosesTheActualSurvivingInstanceAfterTransferFailure() {
        assertEquals(CompanionTransferResolution.RETIRE_COPY, reconcileCompanionTransfer(true, true))
        assertEquals(CompanionTransferResolution.COMMIT_DESTINATION, reconcileCompanionTransfer(false, true))
        assertEquals(CompanionTransferResolution.RETAIN, reconcileCompanionTransfer(true, false))
        assertEquals(CompanionTransferResolution.RETAIN, reconcileCompanionTransfer(false, false))
    }

    @Test
    fun refusesUnknownSchema() {
        assertFailsWith<IllegalArgumentException> {
            CompanionSavedData.load(CompoundTag().apply { putInt("schema", 2) })
        }
    }

    private fun key(id: String): ResourceKey<Level> =
        ResourceKey.create(Registries.DIMENSION, ResourceLocation(id))
}
