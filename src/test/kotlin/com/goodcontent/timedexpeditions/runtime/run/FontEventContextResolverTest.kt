package com.goodcontent.timedexpeditions.runtime.run

import com.goodcontent.timedexpeditions.trade.TestMinecraftBootstrap
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.level.Level
import java.util.UUID
import kotlin.test.assertNotNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FontEventContextResolverTest {
    @Test fun `captured custom aggregate and captured absence survive a reload`() {
        TestMinecraftBootstrap.bootstrap()
        val target: ResourceKey<Level> = ResourceKey.create(Registries.DIMENSION, ResourceLocation("example:test"))
        fun run(definition: String = "test") = RunRecord(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
            definition, "example:test", backendLevelKey = target)
        val configured = ResourceLocation("example:before")
        val changed = ResourceLocation("example:after")
        val captured = run().also { FontEventContextResolver.capture(it) { configured } }
        val absent = run().also { FontEventContextResolver.capture(it) { null } }
        val afterReload = assertNotNull(RunRecord.fromTag(captured.toTag()))
        val stillAbsent = assertNotNull(RunRecord.fromTag(absent.toTag()))
        assertEquals(configured, FontEventContextResolver.resolve(afterReload) { changed }?.aggregateId)
        assertNull(FontEventContextResolver.resolve(stillAbsent) { changed })
        assertEquals(changed, FontEventContextResolver.resolve(run()) { changed }?.aggregateId) // legacy fallback
        assertNull(FontEventContextResolver.resolve(run("Bad Identifier")) { changed })
        assertNull(FontEventContextResolver.resolve(run("example:")) { changed })
    }

    @Test
    fun canonicalFontDestinationsResolveTheirMatchingAggregate() {
        val expected = mapOf(
            "minecraft:the_nether" to "minecraft:netherrack",
            "aether:the_aether" to "aether:holystone",
            "the_bumblezone:the_bumblezone" to "the_bumblezone:pollen_puff",
            "minecraft:the_end" to "minecraft:end_stone",
            "minecraft:overworld" to "minecraft:stone"
        )

        expected.forEach { (destination, aggregate) ->
            assertEquals(
                ResourceLocation(aggregate),
                FontEventContextResolver.aggregateFor(ResourceLocation(destination)),
                "Expected $destination to report $aggregate"
            )
        }
    }

    @Test
    fun unknownDestinationDoesNotInventAnAggregate() {
        assertNull(FontEventContextResolver.aggregateFor(ResourceLocation("example:unknown")))
    }
}
