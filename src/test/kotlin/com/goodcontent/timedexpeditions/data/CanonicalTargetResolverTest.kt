package com.goodcontent.timedexpeditions.data

import com.google.gson.Gson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class CanonicalTargetResolverTest {
    @Test
    fun targetIdPrefersExplicitTargetDimension() {
        val definition = ObeliskDefinition(
            id = "test_id",
            displayName = "Test",
            instanceTemplateId = "custom_island",
            targetDimension = "example:custom_island"
        )

        assertEquals("example:custom_island", CanonicalTargetResolver.targetId(definition))
    }

    @Test
    fun targetIdUsesConfiguredValueWithoutAliases() {
        val definition = ObeliskDefinition(
            id = "nether",
            displayName = "Nether",
            instanceTemplateId = ""
        )

        assertEquals("nether", CanonicalTargetResolver.targetId(definition))
    }

    @Test
    fun defaultScalePreservesWorldCoordinatesAndRespectsExplicitOverrides() {
        val definition = ObeliskDefinition(
            id = "nether",
            displayName = "Nether",
            instanceTemplateId = "minecraft:the_nether"
        )

        assertEquals(1.0, CanonicalTargetResolver.coordinateScale(definition))
        assertEquals(1.0, CanonicalTargetResolver.coordinateScale(definition.copy(targetDimension = "minecraft:overworld")))
        assertEquals(0.125, CanonicalTargetResolver.coordinateScale(definition.copy(coordinateScale = 0.125)))
    }

    @Test
    fun bundledFontScalesMatchAcrossDestinations() {
        for (id in listOf("nether", "aether", "bumblezone", "overworld")) {
            val stream = assertNotNull(javaClass.getResourceAsStream("/defaults/fonts/$id.json"))
            val definition = stream.bufferedReader().use { Gson().fromJson(it, ObeliskDefinition::class.java) }
            assertEquals(1.0, definition.coordinateScale, id)
        }
    }

    @Test
    fun resourceLocationParserHandlesInvalidValues() {
        assertNotNull(CanonicalTargetResolver.resourceLocationOrNull("minecraft:overworld"))
        assertNull(CanonicalTargetResolver.resourceLocationOrNull("not a valid id"))
        assertNull(CanonicalTargetResolver.resourceLocationOrNull("bad:value:extra"))
    }
}
