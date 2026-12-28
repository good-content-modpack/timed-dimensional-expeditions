package com.goodcontent.timedexpeditions.trade

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.StringTag
import net.minecraft.world.item.Items
import net.minecraft.world.item.ItemStack

class DimensionalFontMapTradeResourcesTest {
    @Test
    fun fontMapsDoNotRetainTheRemoteStructureSearchTag() {
        assertTrue(
            javaClass.classLoader.getResource("data/timed_expeditions/tags/worldgen/structure/on_dimensional_font_maps.json") == null,
            "Font maps must query the no-load discovery index instead of locating remote structures"
        )
    }

    @Test
    fun fontMapNameAndDestinationAreLocalized() {
        val language = kotlin.test.assertNotNull(
            javaClass.classLoader.getResource("assets/timed_expeditions/lang/en_us.json")
        ).readText()

        assertTrue(language.contains("item.timed_expeditions.dimensional_font_map"))
        assertTrue(language.contains("item.timed_expeditions.dimensional_font_map.destination"))
    }

    @Test
    fun wanderingTraderFactoryExposesTheFontListing() {
        assertIs<DimensionalFontMapListing>(DimensionalFontMapTrades.wanderingTraderListing(0))
    }

    @Test
    fun soldFontCycleResetsOnlyAfterEveryEligibleType() {
        val eligible = linkedSetOf("overworld", "nether", "end")

        assertEquals(
            linkedSetOf("overworld", "nether"),
            DimensionalFontMapTrades.advanceSoldTypes(setOf("overworld"), "nether", eligible)
        )
        assertEquals(
            emptySet(),
            DimensionalFontMapTrades.advanceSoldTypes(setOf("overworld", "nether"), "end", eligible)
        )
    }

    @Test
    fun publicSellerRotationApiReadsPersistedSoldTypes() {
        val sellerData = CompoundTag().apply {
            put("timed_expeditions:font_map_sold_types", ListTag().apply {
                add(StringTag.valueOf("overworld"))
                add(StringTag.valueOf("nether"))
            })
        }

        assertEquals(
            linkedSetOf("overworld", "nether"),
            DimensionalFontMapTrades.soldDefinitionIds(sellerData)
        )
    }

    @Test
    fun changingSellerThemePrunesPreviouslySoldTypesOutsideTheNewTheme() {
        val sellerData = CompoundTag().apply {
            put("timed_expeditions:font_map_sold_types", ListTag().apply {
                add(StringTag.valueOf("overworld"))
                add(StringTag.valueOf("nether"))
            })
        }

        DimensionalFontMapTrades.setSellerDefinitionIds(sellerData, setOf("nether", "end"))

        assertEquals(setOf("nether"), DimensionalFontMapTrades.soldDefinitionIds(sellerData))
        assertEquals(
            emptySet(),
            DimensionalFontMapTrades.advanceSoldTypes(
                DimensionalFontMapTrades.soldDefinitionIds(sellerData), "end", setOf("nether", "end")
            )
        )
    }

    @Test fun explicitEmptyThemeIsNotUnrestrictedAndNarrowedCyclesRestart() {
        val seller = CompoundTag()
        val all = setOf("nether", "end")
        assertEquals(all, DimensionalFontMapTrades.configuredTypes(seller, all))
        DimensionalFontMapTrades.setSellerDefinitionIds(seller, emptySet())
        assertEquals(emptySet(), DimensionalFontMapTrades.configuredTypes(seller.copy(), all))
        seller.put("timed_expeditions:font_map_sold_types", ListTag().apply { add(StringTag.valueOf("nether")) })
        DimensionalFontMapTrades.setSellerDefinitionIds(seller, setOf("nether"))
        assertEquals(emptySet(), DimensionalFontMapTrades.soldDefinitionIds(seller.copy()))
    }

    @Test fun knownMapIdentityIgnoresUnrelatedItemsAndUnavailableDefinitions() {
        TestMinecraftBootstrap.bootstrap()
        fun item(type: net.minecraft.world.item.Item, definition: String) = ItemStack(type).apply {
            orCreateTag.putString(DimensionalFontMapListing.DEFINITION_TAG, definition)
            orCreateTag.putInt("map", 0)
        }
        assertNull(DimensionalFontMapTrades.authoredDefinitionId(item(Items.STICK, "nether")) { it == "nether" })
        assertNull(DimensionalFontMapTrades.authoredDefinitionId(item(Items.FILLED_MAP, "ghost")) { it == "nether" })
        val actual = item(Items.FILLED_MAP, "nether")
        assertEquals("nether", DimensionalFontMapTrades.authoredDefinitionId(actual) { it == "nether" })
        actual.orCreateTag.remove("map")
        assertNull(DimensionalFontMapTrades.authoredDefinitionId(actual) { it == "nether" })
    }

    @Test fun repeatsIndexedDestinationOnlyWhenNoUnsoldOneExistsAndRetainsOfferUses() {
        val defined = setOf("nether", "end")
        val sold = DimensionalFontMapTrades.advanceSoldTypes(emptySet(), "nether", defined)
        var indexed = listOf("nether")
        fun find(excluded: Set<String>) = indexed.firstOrNull { it !in excluded }
        assertEquals("nether" to emptySet(), DimensionalFontMapTrades.nextInCycle(sold, ::find))
        indexed = listOf("nether", "end")
        assertEquals("end" to setOf("nether"), DimensionalFontMapTrades.nextInCycle(sold, ::find))
        TestMinecraftBootstrap.bootstrap()
        val original = ItemStack(Items.FILLED_MAP).also { it.orCreateTag.putInt("map", 4) }
        val next = ItemStack(Items.FILLED_MAP).also { it.orCreateTag.putInt("map", 5) }
        val offer = DimensionalFontMapListing.createOffer(original, 0, Items.AMETHYST_SHARD)
        offer.increaseUses()
        DimensionalFontMapTrades.replaceOfferResult(offer, next)
        assertEquals(1, offer.uses)
        assertEquals(DimensionalFontMapListing.MAX_USES, offer.maxUses)
        assertEquals(5, offer.result.tag?.getInt("map"))
    }

    @Test
    fun authoredOfferUsesTheSellerSuppliedCurrencyAndKeepsFontIdentity() {
        TestMinecraftBootstrap.bootstrap()
        val currency = Items.AMETHYST_SHARD
        val map = ItemStack(Items.FILLED_MAP).apply {
            getOrCreateTag().putString(DimensionalFontMapListing.DEFINITION_TAG, "nether")
        }

        val offer = DimensionalFontMapListing.createOffer(map, 3, currency)

        assertSame(currency, offer.baseCostA.item)
        assertEquals(DimensionalFontMapListing.COST, offer.baseCostA.count)
        assertEquals("nether", offer.result.tag?.getString(DimensionalFontMapListing.DEFINITION_TAG))
        assertEquals(DimensionalFontMapListing.MAX_USES, offer.maxUses)
        assertEquals(3, offer.xp)
    }
}
