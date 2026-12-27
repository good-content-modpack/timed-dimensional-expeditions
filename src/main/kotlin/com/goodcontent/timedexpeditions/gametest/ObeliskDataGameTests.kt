package com.goodcontent.timedexpeditions.gametest

import com.goodcontent.timedexpeditions.worldgen.pickCourtPotBlock
import com.goodcontent.timedexpeditions.worldgen.IslandSuspension
import net.minecraft.nbt.CompoundTag
import net.minecraft.world.level.chunk.ChunkStatus
import net.minecraftforge.event.level.ChunkDataEvent
import net.minecraftforge.event.level.ChunkEvent
import com.goodcontent.timedexpeditions.data.ObeliskDataManager
import com.goodcontent.timedexpeditions.trade.DimensionalFontMapListing
import com.goodcontent.timedexpeditions.trade.DimensionalFontMapTrades
import com.goodcontent.timedexpeditions.trade.FontLocationSavedData
import com.goodcontent.timedexpeditions.content.ChargeStat
import com.goodcontent.timedexpeditions.content.ObeliskBlockEntity
import com.goodcontent.timedexpeditions.content.ObeliskModifier
import com.goodcontent.timedexpeditions.content.ObeliskBlock
import com.goodcontent.timedexpeditions.registry.ModBlocks
import com.goodcontent.timedexpeditions.runtime.backend.CanonicalDimensionBackend
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.gametest.framework.GameTest
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.phys.AABB
import net.minecraftforge.gametest.PrefixGameTestTemplate
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path

@PrefixGameTestTemplate(false)
class ObeliskDataGameTests {
    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "obelisk_data", timeoutTicks = 200)
    fun font_break_conserves_internal_stacks_after_waterlogging(helper: GameTestHelper) {
        val level = helper.level
        listOf(ModBlocks.OBELISK.get(), ModBlocks.RETURN_FONT.get()).forEachIndexed { index, block ->
            val pos = helper.absolutePos(BlockPos(2 + index * 4, 2, 2))
            val bounds = AABB(pos).inflate(1.0)
            val prior = level.getEntitiesOfClass(ItemEntity::class.java, bounds).mapTo(hashSetOf()) { it.uuid }
            fun newDrops() = level.getEntitiesOfClass(ItemEntity::class.java, bounds) { it.uuid !in prior }
            val dry = block.defaultBlockState()
            level.setBlockAndUpdate(pos, dry)
            val obelisk = level.getBlockEntity(pos) as ObeliskBlockEntity
            val reserve = ItemStack(Items.AMETHYST_SHARD, 5).apply { orCreateTag.putString("fixture", "font_inventory") }
            val inventory = obelisk.getInternalItemHandler()
            inventory.setStackInSlot(0, reserve.copy())
            level.setBlockAndUpdate(pos, dry.setValue(ObeliskBlock.WATERLOGGED, true))
            helper.assertTrue(level.getBlockEntity(pos) === obelisk && ItemStack.matches(inventory.getStackInSlot(0), reserve),
                "Waterlogging must retain the existing Font inventory")
            helper.assertTrue(newDrops().isEmpty(), "A state-only update must not spill contents")
            helper.assertTrue(level.destroyBlock(pos, true), "Expected the Font to break in its fixture")
            val drops = newDrops()
            try {
                val stored = drops.filter { ItemStack.isSameItemSameTags(it.item, reserve) }
                helper.assertTrue(stored.sumOf { it.item.count } == reserve.count && inventory.getStackInSlot(0).isEmpty,
                    "Breaking either Font must spill exactly its original tagged inventory and clear the handler")
            } finally {
                drops.forEach { it.discard() }
                level.removeBlock(pos, false)
            }
        }
        helper.succeed()
    }

    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "obelisk_data", timeoutTicks = 200)
    fun font_load_uses_saved_modifiers_before_clamping_charge(helper: GameTestHelper) {
        val pos = helper.absolutePos(BlockPos(2, 2, 2))
        val state = ModBlocks.OBELISK.get().defaultBlockState()
        fun data(bonus: Int) = CompoundTag().apply {
            putInt("modifier_count", 1)
            put("modifier_0", CompoundTag().also(ObeliskModifier(ChargeStat.MAX_CHARGE, bonus)::save))
        }
        val source = ObeliskBlockEntity(pos, state).apply {
            load(data(50))
            fillToCapacity()
        }
        val persisted = source.saveWithoutMetadata()
        val receiver = ObeliskBlockEntity(pos, state).apply { load(data(0)) }
        helper.assertTrue(receiver.chargeStored < source.chargeStored, "Fixture must begin with a strictly lower capacity")
        receiver.load(persisted)
        helper.assertTrue(receiver.chargeStored == source.chargeStored && receiver.getChargePercent() == 1.0,
            "The saved bonus and full charge must survive reload into a differently rolled Font")
        receiver.load(data(50))
        helper.assertTrue(receiver.chargeStored == source.chargeStored, "Missing charge must default to the saved capacity")
        helper.succeed()
    }

    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "obelisk_data", timeoutTicks = 200)
    fun natural_fonts_do_not_catch_up_passive_charge(helper: GameTestHelper) {
        val pos = helper.absolutePos(BlockPos(2, 2, 2))
        val state = ModBlocks.OBELISK.get().defaultBlockState()
        val natural = ObeliskBlockEntity(pos, state).apply {
            initializeGeneratedFont("end", 15_000.0)
            setChargeStoredForDebug(0)
        }
        val playerFont = ObeliskBlockEntity(pos, state).apply {
            setTargetTemplate("end")
            setChargeStoredForDebug(0)
        }
        for (font in listOf(natural, playerFont)) {
            font.advancePassiveRegeneration(10L)
            font.advancePassiveRegeneration(410L)
        }
        helper.assertTrue(natural.chargeStored == 0.0 && playerFont.chargeStored > 0.0,
            "Passive catch-up must not refill spent natural Fonts, but must still refill a player Font")
        helper.succeed()
    }

    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "obelisk_data", timeoutTicks = 200)
    fun submerged_return_font_preserves_water_and_builds_four_bubble_columns(helper: GameTestHelper) {
        val origin = helper.absolutePos(BlockPos(8, 3, 8))
        val floor = BlockPos(origin.x,
            helper.level.getHeight(Heightmap.Types.WORLD_SURFACE, origin.x, origin.z) + 20, origin.z)
        for (dx in -3..3) for (dz in -3..3) {
            val column = floor.offset(dx, 0, dz)
            helper.level.setBlockAndUpdate(column, Blocks.STONE.defaultBlockState())
            for (dy in 1..7) {
                helper.level.setBlockAndUpdate(column.above(dy),
                    if (kotlin.math.abs(dx) == 3 || kotlin.math.abs(dz) == 3)
                        Blocks.STONE.defaultBlockState() else Blocks.WATER.defaultBlockState())
            }
        }
        val detectedFloor = CanonicalDimensionBackend.findSafeFloor(helper.level, floor.x, floor.z)
        helper.assertTrue(detectedFloor == floor,
            "Expected submerged seabed $floor as arrival floor, found $detectedFloor; " +
                "feet=${helper.level.getBlockState(floor.above())}, head=${helper.level.getBlockState(floor.above(2))}, " +
                "corner=${helper.level.getBlockState(floor.offset(2, 1, 2))}, " +
                "aboveWater=${helper.level.getBlockState(floor.above(8))}")
        CanonicalDimensionBackend.ensureArrivalAnchor(helper.level, floor)
        val font = helper.level.getBlockState(floor.above())
        helper.assertTrue(font.`is`(ModBlocks.RETURN_FONT.get()) && font.getValue(ObeliskBlock.WATERLOGGED),
            "Expected a waterlogged return Font")
        for (dx in -2..2) for (dz in -2..2) {
            val floorPos = floor.offset(dx, 0, dz)
            val corner = kotlin.math.abs(dx) == 2 && kotlin.math.abs(dz) == 2
            helper.assertTrue(helper.level.getBlockState(floorPos).`is`(
                if (corner) Blocks.SOUL_SAND else Blocks.STONE_BRICKS), "Incorrect arrival floor at $floorPos")
            for (dy in 2..7) {
                helper.assertTrue(!helper.level.getBlockState(floorPos.above(dy)).isAir,
                    "Underwater arrival introduced an air pocket at ${floorPos.above(dy)}")
            }
        }
        helper.runAfterDelay(30) {
            for (dx in listOf(-2, 2)) for (dz in listOf(-2, 2)) {
                val shaft = floor.offset(dx, 2, dz)
                helper.assertTrue(helper.level.getBlockState(shaft).`is`(Blocks.BUBBLE_COLUMN),
                    "Expected a rising bubble column at $shaft")
            }
            helper.succeed()
        }
    }

    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "obelisk_data", timeoutTicks = 200)
    fun naturally_generated_fonts_are_indexed_and_removed_with_the_block(helper: GameTestHelper) {
        val pos = helper.absolutePos(BlockPos(2, 2, 2))
        helper.level.setBlockAndUpdate(pos, ModBlocks.OBELISK.get().defaultBlockState())
        val obelisk = helper.level.getBlockEntity(pos) as ObeliskBlockEntity
        obelisk.initializeGeneratedFont("nether", 15_000.0)
        val data = FontLocationSavedData.get(helper.level.server)
        helper.assertTrue(data.snapshot().any { it.pos == pos && it.definitionId == "nether" }, "Expected generated Font in discovery index")

        helper.level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState())
        helper.assertTrue(data.snapshot().none { it.pos == pos }, "Expected removed generated Font to leave discovery index")
        helper.succeed()
    }

    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "obelisk_data", timeoutTicks = 200)
    fun player_or_debug_fonts_are_not_indexed(helper: GameTestHelper) {
        val pos = helper.absolutePos(BlockPos(4, 2, 4))
        helper.level.setBlockAndUpdate(pos, ModBlocks.OBELISK.get().defaultBlockState())
        val obelisk = helper.level.getBlockEntity(pos) as ObeliskBlockEntity
        obelisk.setDefinition("nether")
        helper.assertTrue(
            FontLocationSavedData.get(helper.level.server).snapshot().none { it.pos == pos },
            "Expected an ordinary placed/debug Font to remain outside the natural discovery index"
        )
        helper.succeed()
    }

    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "obelisk_data", timeoutTicks = 200)
    fun font_map_listing_uses_an_indexed_destination(helper: GameTestHelper) {
        val pos = helper.absolutePos(BlockPos(6, 2, 6))
        helper.level.setBlockAndUpdate(pos, ModBlocks.OBELISK.get().defaultBlockState())
        (helper.level.getBlockEntity(pos) as ObeliskBlockEntity).initializeGeneratedFont("nether", 15_000.0)
        val map = DimensionalFontMapListing(0).nextMap(helper.level, pos.offset(16, 0, 16), emptySet())
        helper.assertTrue(map?.tag?.getString(DimensionalFontMapListing.DEFINITION_TAG) == "nether", "Expected indexed Nether Font map")
        helper.succeed()
    }

    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "obelisk_data", timeoutTicks = 200)
    fun default_font_index_matches_bundled_definitions(helper: GameTestHelper) {
        val indexed = indexedJsonNames("defaults/fonts")
        val bundled = bundledJsonNames("defaults/fonts")
        helper.assertTrue(
            indexed == bundled,
            "Expected defaults/fonts/.index to match bundled definitions; index=$indexed bundled=$bundled"
        )
        helper.succeed()
    }

    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "font_shared_rewards", timeoutTicks = 400)
    fun reward_tables_follow_definition_with_shared_target_dimension(helper: GameTestHelper) {
        ObeliskFixtureConfigScope.begin(helper, "font_shared_rewards")
        ObeliskGameTestSupport.rewardTablesFollowDefinitionWithSharedTemplate(helper)
    }

    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "font_reload", timeoutTicks = 200)
    fun reload_command_refreshes_definition_data(helper: GameTestHelper) {
        ObeliskFixtureConfigScope.begin(helper, "font_reload")
        ObeliskGameTestSupport.reloadCommandRefreshesDefinitionData(helper)
    }

    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "obelisk_data_worldgen", timeoutTicks = 200)
    fun worldgen_definitions_produce_font_altar_sites(helper: GameTestHelper) {
        ObeliskFixtureConfigScope.begin(helper, "obelisk_data_worldgen")
        ObeliskGameTestSupport.worldgenDefinitionsProduceFontAltarSites(helper)
    }

    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "obelisk_island_suspension")
    fun generated_suspension_round_trips_but_mined_blocks_lose_it(helper: GameTestHelper) {
        val level = helper.level
        val pos = helper.absolutePos(BlockPos(1, 24, 1))
        val hasPhysics = net.minecraftforge.fml.ModList.get().isLoaded("rbp")
        val chunk = level.getChunkAt(pos)
        val stone = Blocks.STONE.defaultBlockState()
        level.setBlock(pos, stone, 2)
        IslandSuspension.mark(chunk, pos)
        helper.assertTrue(IslandSuspension.contains(pos), "Expected generated fragment to be suspended")
        helper.assertTrue(!IslandSuspension.contains(pos.above()), "Suspension must not cover a region")
        val tag = CompoundTag()
        IslandSuspension.write(ChunkDataEvent.Save(chunk, level, tag))
        IslandSuspension.unload(ChunkEvent.Unload(chunk))
        helper.assertTrue(!IslandSuspension.contains(pos), "Unloaded chunks must leave the physics index")
        level.removeBlock(pos, false)
        level.setBlock(pos, stone, 2)
        IslandSuspension.read(ChunkDataEvent.Load(chunk, tag, ChunkStatus.ChunkType.LEVELCHUNK))
        IslandSuspension.load(ChunkEvent.Load(chunk, false))
        helper.assertTrue(IslandSuspension.contains(pos), "Expected chunk NBT to restore suspension")
        if (hasPhysics) IslandPhysicsProbe.check(helper, pos, true)
        level.destroyBlock(pos, false)
        level.setBlock(pos, stone, 2)
        helper.assertTrue(!IslandSuspension.contains(pos), "Replacing mined material must not restore suspension")
        if (hasPhysics) IslandPhysicsProbe.check(helper, pos, false)
        level.removeBlock(pos, false)
        helper.succeed()
    }

    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "obelisk_data_structure_piece", timeoutTicks = 500)
    fun structure_piece_worldgen_produces_complete_font_altar_sites(helper: GameTestHelper) {
        ObeliskFixtureConfigScope.begin(helper, "obelisk_data_structure_piece")
        ObeliskGameTestSupport.structurePieceWorldgenProducesCompleteFontAltarSites(helper)
    }

    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "obelisk_data_literal_font", timeoutTicks = 300)
    fun structure_piece_worldgen_places_literal_dimensional_font(helper: GameTestHelper) {
        ObeliskFixtureConfigScope.begin(helper, "obelisk_data_literal_font")
        ObeliskGameTestSupport.structurePieceWorldgenPlacesLiteralDimensionalFont(helper)
    }

    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "obelisk_data_overworld_presence", timeoutTicks = 1600)
    fun generated_overworld_chunks_produce_cultivation_centers(helper: GameTestHelper) {
        ObeliskGameTestSupport.generatedOverworldChunksProduceCultivationCenters(helper)
    }

    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "font_underwater", timeoutTicks = 200)
    fun underwater_worldgen_does_not_place_fonts(helper: GameTestHelper) {
        ObeliskFixtureConfigScope.begin(helper, "font_underwater")
        ObeliskGameTestSupport.underwaterWorldgenDoesNotPlaceFonts(helper)
    }

    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "font_missing_namespace", timeoutTicks = 200)
    fun reload_skips_definitions_with_missing_required_namespace(helper: GameTestHelper) {
        ObeliskFixtureConfigScope.begin(helper, "font_missing_namespace")
        ObeliskGameTestSupport.reloadSkipsDefinitionsWithMissingRequiredNamespace(helper)
    }

    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "font_missing_template", timeoutTicks = 200)
    fun reload_keeps_definitions_and_defers_target_validation(helper: GameTestHelper) {
        ObeliskFixtureConfigScope.begin(helper, "font_missing_template")
        ObeliskGameTestSupport.reloadSkipsDefinitionsWithMissingInstanceTemplate(helper)
    }

    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "obelisk_data", timeoutTicks = 120)
    fun court_pots_resolve_available_plants_or_safe_fallback(helper: GameTestHelper) {
        val samples = listOf(BlockPos(1, 64, 1), BlockPos(4, 64, -3), BlockPos(-6, 70, 2))
        samples.forEach { pos ->
            val block = pickCourtPotBlock(false, pos)
            val id = BuiltInRegistries.BLOCK.getKey(block)
            val configuredId = com.goodcontent.timedexpeditions.worldgen.pickCourtPotBlockId(false, pos)
            val available = BuiltInRegistries.BLOCK.get(net.minecraft.resources.ResourceLocation(configuredId))
            if (available == Blocks.AIR) {
                helper.assertTrue(block == Blocks.POTTED_DEAD_BUSH, "Expected safe fallback when optional modded plants are absent")
            } else {
                helper.assertTrue(block == available && id.namespace != "minecraft", "Expected available modded pot $configuredId, found $id")
            }
            helper.assertTrue(id.path.startsWith("potted_"), "Expected non-dry court pot at $pos to resolve to a potted block, found $id")
        }
        helper.succeed()
    }

    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "obelisk_data", timeoutTicks = 120)
    fun court_pots_use_dead_bushes_in_dry_biomes(helper: GameTestHelper) {
        val block = pickCourtPotBlock(true, BlockPos(8, 64, -5))
        helper.assertTrue(block == Blocks.POTTED_DEAD_BUSH, "Expected dry-biome court pot selection to use potted dead bushes")
        helper.succeed()
    }

    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "obelisk_data", timeoutTicks = 200)
    fun font_maps_use_the_wandering_trader_listing(helper: GameTestHelper) {
        val listing = DimensionalFontMapTrades.wanderingTraderListing(0)
        helper.assertTrue(
            listing is DimensionalFontMapListing,
            "Expected the first-class wandering trader integration to expose a dimensional font map listing"
        )
        helper.succeed()
    }

    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "obelisk_data", timeoutTicks = 200)
    fun font_map_offer_identifies_its_destination(helper: GameTestHelper) {
        val definition = ObeliskDataManager.getObelisk("nether")
            ?: error("Missing bundled nether dimensional font definition")
        val offer = DimensionalFontMapListing.createOffer(
            helper.level,
            helper.absolutePos(BlockPos(1, 2, 1)),
            definition,
            6,
            Items.EMERALD
        )
        val result = offer.result

        helper.assertTrue(offer.baseCostA.`is`(Items.EMERALD) && offer.baseCostA.count == 8, "Expected an eight-unit map price")
        helper.assertTrue(offer.costB.isEmpty, "Expected no secondary map cost")
        helper.assertTrue(offer.maxUses == 8 && offer.xp == 6, "Expected authored map uses and villager XP")
        helper.assertTrue(offer.priceMultiplier == 0.0f, "Expected authored pricing not to scale with demand")
        helper.assertTrue(result.`is`(Items.FILLED_MAP), "Expected a vanilla filled map result")
        helper.assertTrue(result.hoverName.string == "${definition.displayName} Map", "Expected the font type in the map name")
        helper.assertTrue(
            result.tag?.getString(DimensionalFontMapListing.DEFINITION_TAG) == definition.id,
            "Expected the map to retain its font definition id"
        )
        helper.assertTrue(
            result.getTagElement("display")?.getList("Lore", 8)?.getString(0)?.contains(definition.displayName) == true,
            "Expected the font type in the map tooltip"
        )
        helper.assertTrue(
            result.tag?.getList("Decorations", 10)?.isEmpty() == false,
            "Expected a target decoration on the dimensional font map"
        )

        val nextDefinition = ObeliskDataManager.getObelisk("end")
            ?: error("Missing bundled end dimensional font definition")
        val nextMap = DimensionalFontMapListing.createMap(
            helper.level,
            helper.absolutePos(BlockPos(3, 2, 3)),
            nextDefinition
        )
        offer.increaseUses()
        DimensionalFontMapTrades.replaceOfferResult(offer, nextMap)
        helper.assertTrue(offer.uses == 1, "Expected rotation to preserve offer usage state")
        helper.assertTrue(offer.baseCostA.`is`(Items.EMERALD) && offer.baseCostA.count == 8, "Expected rotation to preserve map price")
        helper.assertTrue(
            offer.result.tag?.getString(DimensionalFontMapListing.DEFINITION_TAG) == nextDefinition.id,
            "Expected rotation to replace the offered destination definition"
        )
        helper.succeed()
    }

    @GameTest(templateNamespace = "timed_expeditions", template = "bootstrap/empty", batch = "obelisk_data", timeoutTicks = 200)
    fun font_map_rotation_prioritizes_unsold_types_and_cycles(helper: GameTestHelper) {
        val eligible = setOf("nether", "bumblezone", "aether")
        val first = DimensionalFontMapTrades.advanceSoldTypes(emptySet(), "nether", eligible)
        val second = DimensionalFontMapTrades.advanceSoldTypes(first, "bumblezone", eligible)
        val completed = DimensionalFontMapTrades.advanceSoldTypes(second, "aether", eligible)
        helper.assertTrue(first == setOf("nether"), "Expected the first sold type to be retained")
        helper.assertTrue(second == setOf("nether", "bumblezone"), "Expected distinct sold types to accumulate")
        helper.assertTrue(completed.isEmpty(), "Expected type history to reset after a complete cycle")
        helper.succeed()
    }

    private fun indexedJsonNames(resourceFolder: String): List<String> {
        val indexStream = javaClass.classLoader.getResourceAsStream("$resourceFolder/.index")
            ?: error("Missing resource index for $resourceFolder")
        return indexStream.bufferedReader().useLines { lines ->
            lines.map(String::trim)
                .filter { it.isNotEmpty() }
                .sorted()
                .toList()
        }
    }

    private fun bundledJsonNames(resourceFolder: String): List<String> {
        val resourceUri = requireNotNull(javaClass.classLoader.getResource(resourceFolder)) {
            "Missing resource folder $resourceFolder"
        }.toURI()
        return openResourceFolder(resourceUri, resourceFolder).use { resourcePath ->
            Files.list(resourcePath.path).use { stream ->
                stream.filter { entry -> Files.isRegularFile(entry) && entry.fileName.toString().endsWith(".json") }
                    .map { entry -> entry.fileName.toString() }
                    .sorted()
                    .toList()
            }
        }
    }

    private fun openResourceFolder(resourceUri: java.net.URI, resourceFolder: String): AutoCloseablePath {
        if (resourceUri.scheme == "jar") {
            val fileSystem = FileSystems.newFileSystem(resourceUri, emptyMap<String, Any>())
            return AutoCloseablePath(fileSystem.getPath("/$resourceFolder")) { fileSystem.close() }
        }
        return AutoCloseablePath(Path.of(resourceUri)) { }
    }

    private class AutoCloseablePath(val path: Path, private val closeAction: () -> Unit) : AutoCloseable {
        override fun close() = closeAction()
    }
}
