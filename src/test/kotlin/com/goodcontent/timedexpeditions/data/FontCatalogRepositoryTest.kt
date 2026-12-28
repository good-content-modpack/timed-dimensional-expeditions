package com.goodcontent.timedexpeditions.data

import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.*

class FontCatalogRepositoryTest {
    @TempDir lateinit var root: Path
    private val catalog by lazy { FontCatalogRepository(root, { true }) }

    private fun file(folder: String, name: String, text: String): Path =
        Files.createDirectories(root.resolve(folder)).resolve(name).also { it.writeText(text) }

    @Test fun `file loader uses declared defaults without changing explicit false and zero`() {
        file("fonts", "plain.json", """{"id":"plain"}""")
        file("fonts", "off.json", """{"id":"off","enabled":false,"worldgenWeight":0}""")
        file("site_families", "altar.json", """{"id":"altar"}""")
        file("site_families", "disabled.json", """{"id":"disabled","enabled":false}""")
        file("rewards", "default.json", """{"id":"default","killCurrency":{"item":"minecraft:iron_nugget"},
            "pools":[{"id":"normal","entries":[{"item":"minecraft:stick"}]},
            {"id":"none","chance":0,"entries":[{"item":"minecraft:stick","weight":0}]}]}""")
        val loaded = catalog.snapshot()
        assertTrue(loaded.fonts.getValue("plain").enabled)
        assertEquals(1.0, loaded.fonts.getValue("plain").worldgenWeight)
        assertFalse(loaded.fonts.getValue("off").enabled)
        assertEquals(0.0, loaded.fonts.getValue("off").worldgenWeight)
        assertTrue(loaded.families.getValue("altar").enabled)
        assertFalse(loaded.families.getValue("disabled").enabled)
        val table = assertNotNull(loaded.rewardForFont("plain"))
        assertTrue(table.enabled)
        assertEquals(1, table.rollsPerKill)
        assertEquals(20.0f, table.damagePerBonusRoll)
        assertEquals(4, table.killCurrency?.burstSize)
        assertEquals(1.0, table.pools[0].chance)
        assertEquals(1, table.pools[0].entries.single().weight)
        assertEquals(0.0, table.pools[1].chance)
        assertEquals(0, table.pools[1].entries.single().weight)
    }

    @Test fun `a bad generation never replaces any previously published catalog`() {
        val font = file("fonts", "plain.json", """{"id":"plain","rewardTableId":"old"}""")
        val family = file("site_families", "altar.json", """{"id":"altar","siteShape":"old"}""")
        val reward = file("rewards", "table.json", """{"id":"old"}""")
        val prior = catalog.snapshot()
        font.writeText("""{"id":"plain","rewardTableId":"fresh"}""")
        family.writeText("""{"id":"altar","siteShape":"fresh"}""")
        val badSamples = listOf(
            """{"id":"fresh","pools":[null]}""" to "null pool",
            """{"id":"fresh","pools":[{"id":"p","entries":[null,{"item":"minecraft:stick"}]}]}""" to "null entry",
            """{"id":"fresh","pools":[{"id":"p","chance":1e999}]}""" to "chance",
            "" to "JSON object", "null" to "JSON object", "[]" to "JSON object", "{" to "configuration"
        )
        for ((json, expected) in badSamples) {
            reward.writeText(json)
            val failure = assertFailsWith<IllegalArgumentException> { catalog.reload() }
            assertTrue(failure.message.orEmpty().contains(reward.toString()))
            assertTrue(failure.message.orEmpty().contains(expected))
            assertSame(prior, catalog.snapshot())
            assertEquals("old", prior.rewardForFont("plain")?.id)
            assertEquals("old", prior.families.getValue("altar").siteShape)
        }
        reward.writeText("""{"id":"fresh"}""")
        val next = catalog.reload()
        assertNotSame(prior, next)
        assertEquals("fresh", next.rewardForFont("plain")?.id)
        assertEquals("fresh", next.families.getValue("altar").siteShape)
    }

    @Test fun `bad scaled costs and rates fail with field and exact file at initialization`() {
        for (field in listOf("coordinateScale", "startChargeCost", "passiveChargePerTick", "worldgenWeight")) {
            val path = file("fonts", "plain.json", """{"id":"plain","$field":1e999}""")
            val failure = assertFailsWith<IllegalArgumentException> { catalog.snapshot() }
            assertTrue(failure.message.orEmpty().contains(field))
            assertTrue(failure.message.orEmpty().contains(path.toString()))
        }
    }

    @Test fun `active reward config requires a positive finite divisor and bounded counts and weights`() {
        val reward = file("rewards", "table.json", """{"id":"r","pools":[]}""")
        val original = catalog.snapshot()
        val validEntry = """{"item":"minecraft:stick","maxCount":64,"weight":2147483647}"""
        val tooHeavy = """{"item":"minecraft:stick","weight":1}"""
        fun pool(entries: String): String = """{"id":"r","pools":[{"id":"p","entries":[$entries]}]}"""
        for ((json, field) in listOf(
            """{"id":"r","damagePerBonusRoll":0,"rollsPerKill":0,"pools":[{"id":"p","entries":[$validEntry]}]}""" to "damagePerBonusRoll",
            """{"id":"r","damagePerBonusRoll":1e999}""" to "damagePerBonusRoll",
            """{"id":"r","damagePerBonusRoll":-1}""" to "damagePerBonusRoll",
            """{"id":"r","killCurrency":{"item":"minecraft:emerald","perKill":2147483647}}""" to "perKill",
            pool(validEntry.replace("64", "2147483647")) to "count",
            pool("$validEntry,$tooHeavy") to "total weight"
        )) {
            reward.writeText(json)
            val failure = assertFailsWith<IllegalArgumentException> { catalog.reload() }
            assertTrue(failure.message.orEmpty().contains(field), failure.message)
            assertSame(original, catalog.snapshot())
        }
        reward.writeText(pool(validEntry))
        val table = catalog.reload().rewards.getValue("r")
        assertEquals(64, table.pools.single().entries.single().maxCount)
        assertEquals(Int.MAX_VALUE, table.pools.single().entries.single().weight)
        reward.writeText("""{"id":"r","damagePerBonusRoll":1e-30}""")
        assertTrue(catalog.reload().rewards.getValue("r").damagePerBonusRoll > 0f)
    }

    @Test fun `empty legacy reward table cannot break startup`() {
        file("rewards", "no_bonus.json", """{"id":"no_bonus","damagePerBonusRoll":0,"rollsPerKill":0,"pools":[]}""")
        val table = catalog.snapshot().rewards.getValue("no_bonus")
        assertEquals(20f, table.damagePerBonusRoll)
        assertTrue(table.pools.isEmpty())
        assertNull(table.killCurrency)
    }

    @Test fun `default installation rejects partial publication and preserves a racing creator`() {
        val target = root.resolve("font.json")
        assertFailsWith<IOException> {
            installDefaultIfAbsent(target) { output ->
                output.write("prefix".toByteArray())
                throw IOException("fixture write interrupted")
            }
        }
        assertTrue(Files.notExists(target))
        assertTrue(Files.list(root).use { it.count() } == 0L)
        installDefaultIfAbsent(target) { output ->
            output.write("bundled".toByteArray())
            target.writeText("created by owner")
        }
        assertEquals("created by owner", target.readText())
        assertEquals(1L, Files.list(root).use { it.count() })
        val clean = root.resolve("new.json")
        installDefaultIfAbsent(clean) { it.write("complete".toByteArray()) }
        assertEquals("complete", clean.readText())
    }
}
