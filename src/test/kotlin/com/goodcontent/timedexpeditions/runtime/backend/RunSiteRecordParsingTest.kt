package com.goodcontent.timedexpeditions.runtime.backend

import com.goodcontent.timedexpeditions.trade.TestMinecraftBootstrap
import net.minecraft.core.BlockPos
import net.minecraft.nbt.CompoundTag
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.core.registries.Registries
import java.util.UUID
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class RunSiteRecordParsingTest {
    @BeforeTest fun bootstrap() = TestMinecraftBootstrap.bootstrap()

    @Test
    fun savedDataDeclaresSchemaAndRejectsUnknownVersions() {
        val current = CompoundTag().apply {
            putInt("schema", RunSiteSavedData.SCHEMA_VERSION)
            put("sites", net.minecraft.nbt.ListTag())
        }
        val first = RunSiteSavedData.load(current)
        val encoded = first.save(CompoundTag())
        assertEquals(RunSiteSavedData.SCHEMA_VERSION, encoded.getInt("schema"))
        assertTrue(RunSiteSavedData.load(encoded).values().isEmpty())

        val newer = encoded.copy().apply { putInt("schema", RunSiteSavedData.SCHEMA_VERSION + 1) }
        assertFailsWith<IllegalArgumentException> { RunSiteSavedData.load(newer) }
        assertFailsWith<IllegalArgumentException> { RunSiteSavedData.load(CompoundTag()) }
    }

    @Test
    fun oldActiveHandleCannotActOnTheNextOwnerOfTheSameSite() {
        val level = ResourceKey.create(Registries.DIMENSION, ResourceLocation("minecraft", "the_end"))
        val site = RunSiteRecord(UUID.randomUUID(), "end", level, BlockPos.ZERO,
            SiteBounds(-1, -1, -1, 1, 1, 1), 0L, null, null, SiteState.ACTIVE, UUID.randomUUID())
        val first = requireNotNull(site.activeHandle())
        assertTrue(site.ownsActiveRun(first))
        site.state = SiteState.PREPARED
        assertNull(site.activeHandle())
        kotlin.test.assertFalse(site.ownsActiveRun(first))
        site.state = SiteState.ACTIVE
        site.runId = UUID.randomUUID()
        kotlin.test.assertFalse(site.ownsActiveRun(first))
        assertTrue(site.ownsActiveRun(requireNotNull(site.activeHandle())))
    }

    @Test
    fun preparedAndActiveReservationsCannotBeReplayedAfterSameTickReassignmentOrReload() {
        val site = RunSiteRecord(UUID.randomUUID(), "end", net.minecraft.world.level.Level.END, BlockPos.ZERO,
            SiteBounds(-1, -1, -1, 1, 1, 1), 0L, null, null, SiteState.PREPARED)
        val original = site.issuePreparedReservation()
        val superseding = site.issuePreparedReservation()
        assertFalse(site.ownsPreparedReservation(original))
        assertNull(site.activate(original, UUID.randomUUID(), null, 100))
        assertNull(site.activate(superseding.copy(templateId = "nether"), UUID.randomUUID(), null, 100))
        val first = assertNotNull(site.activate(superseding, UUID.randomUUID(), null, 100))
        assertFalse(site.ownsPreparedReservation(superseding))
        assertTrue(site.retire(first, 100))
        val preparedAgain = site.issuePreparedReservation()
        val second = assertNotNull(site.activate(preparedAgain, UUID.randomUUID(), null, 100))
        assertFalse(site.retire(first, 100))
        assertTrue(site.ownsActiveRun(second))
        assertTrue(site.retire(second, 100))
        val beforeShutdown = site.issuePreparedReservation()
        val reloaded = assertNotNull(RunSiteRecord.fromTag(site.toTag()))
        assertFalse(reloaded.ownsPreparedReservation(beforeShutdown))
        assertNull(reloaded.activate(beforeShutdown, UUID.randomUUID(), null, 100))
        assertTrue(reloaded.ownsPreparedReservation(reloaded.issuePreparedReservation()))
    }

    @Test
    fun fromTagRejectsMissingSiteId() {
        val tag = CompoundTag().apply {
            putString("template_id", "minecraft:the_end")
            putString("backend_level_key", "minecraft:the_end")
        }

        assertNull(RunSiteRecord.fromTag(tag))
    }

    @Test
    fun fromTagRejectsBlankTemplateId() {
        val tag = CompoundTag().apply {
            putString("site_id", java.util.UUID.randomUUID().toString())
            putString("template_id", "")
        }

        assertNull(RunSiteRecord.fromTag(tag))
    }
}
