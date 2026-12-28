package com.goodcontent.timedexpeditions.worldgen

import com.goodcontent.timedexpeditions.worldgen.structure.DimensionalFontSiteGenerator
import com.goodcontent.timedexpeditions.worldgen.structure.FontLandmark
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class DimensionalFontSiteGeneratorTest {
    @Test
    fun currentLayoutAddsTwoStairRungsOnEveryCardinalApproach() {
        assertEquals(6, DimensionalFontSiteGenerator.LAYOUT_VERSION)
        val center = BlockPos(8, 70, 8)
        Direction.Plane.HORIZONTAL.forEach { direction ->
            assertEquals(
                listOf(center.relative(direction, 2).above(), center.relative(direction).above(2)),
                DimensionalFontSiteGenerator.altarApproachStairPositions(center, direction)
            )
        }
    }

    @Test
    fun roofStairsFacePerpendicularToTheirEntireEdge() {
        for (offset in -1..1) {
            assertEquals(Direction.NORTH, DimensionalFontSiteGenerator.altarRoofFacing(offset, -2))
            assertEquals(Direction.SOUTH, DimensionalFontSiteGenerator.altarRoofFacing(offset, 2))
            assertEquals(Direction.WEST, DimensionalFontSiteGenerator.altarRoofFacing(-2, offset))
            assertEquals(Direction.EAST, DimensionalFontSiteGenerator.altarRoofFacing(2, offset))
        }
    }

    @Test
    fun landmarksLeaveTheAltarOpenAndHaveDistinctProfiles() {
        assertEquals(setOf("nether", "aether", "bumblezone"), FontLandmark.values().map { it.id }.toSet())
        for (landmark in FontLandmark.values()) {
            val plan = landmark.plan
            assertTrue(plan.keys.all { it.x * it.x + it.z * it.z > 25 })
            assertTrue(plan.keys.all { it.x in -14..14 && it.z in -14..14 })
            assertTrue(plan.keys.maxOf { it.x } - plan.keys.minOf { it.x } >= 20)
        }
        val islands = FontLandmark.ISLES.plan
        assertTrue(islands.keys.all { it.y >= 8 }, "Even the lowest island needs an air gap above low trees")
        assertTrue("aether:pillar_top" in islands.values)
        assertTrue("aether:golden_oak_leaves" in islands.values)
        assertTrue(islands.values.all { it.startsWith("aether:") })
        assertTrue("aether:skyroot_log" in islands.values)
        val maw = FontLandmark.MAW.plan
        assertTrue(maw.any { (pos, id) -> pos.y >= 4 && id == "minecraft:magma_block" }, "Visible hot seams must climb the teeth")
        assertEquals(3, maw.values.count { it == "minecraft:lava" })
        for (basin in maw.filterValues { it == "minecraft:lava" }.keys) {
            assertEquals("minecraft:blackstone", maw[basin.below()])
            Direction.Plane.HORIZONTAL.forEach { assertEquals("minecraft:magma_block", maw[basin.relative(it)]) }
        }
        val hive = FontLandmark.COMB.plan
        assertTrue(hive.keys.maxOf { it.y } >= 16, "The crown should rise above the two lower tiers")
        assertEquals("the_bumblezone:porous_honeycomb_block", hive[BlockPos(0, 6, -7)])
        val shell = hive.filterValues { it != "minecraft:air" }.keys
        val grounded = shell.filterTo(mutableSetOf()) { it.y == 0 }
        val queue = ArrayDeque(grounded)
        while (queue.isNotEmpty()) {
            val pos = queue.removeFirst()
            for (direction in Direction.values()) {
                val neighbor = pos.relative(direction)
                if (neighbor in shell && grounded.add(neighbor)) queue.addLast(neighbor)
            }
        }
        assertEquals(shell.size, grounded.size, "Wax rims must connect by faces all the way to ground")
        for (z in -11..-7) {
            for (y in 1..4) assertEquals("minecraft:air", hive[BlockPos(0, y, z)])
            assertTrue(hive.getValue(BlockPos(0, 0, z)).startsWith("the_bumblezone:"))
        }
    }

    @Test
    fun centerCourtMustFitItsStartChunk() {
        assertTrue(DimensionalFontSiteGenerator.centerFitsStartChunk(BlockPos(5, 70, 5)))
        assertTrue(DimensionalFontSiteGenerator.centerFitsStartChunk(BlockPos(10, 70, 10)))
        assertFalse(DimensionalFontSiteGenerator.centerFitsStartChunk(BlockPos(4, 70, 8)))
        assertFalse(DimensionalFontSiteGenerator.centerFitsStartChunk(BlockPos(8, 70, 11)))
    }

    @Test
    fun approachIsAClosedRingWithoutCrossRoads() {
        assertFalse(DimensionalFontSiteGenerator.isRingColumn(5, 0))
        assertTrue(DimensionalFontSiteGenerator.isRingColumn(10, 0))
        assertTrue(DimensionalFontSiteGenerator.isRingColumn(6, 8))
        assertFalse(DimensionalFontSiteGenerator.isRingColumn(0, 24))
        assertFalse(DimensionalFontSiteGenerator.isRingColumn(2, 12))
    }

    @Test
    fun coordinateChoicesDoNotDependOnIterationOrder() {
        val positions = listOf(10 to 12, -4 to 90, 128 to -33, 0 to 0)
        val forward = positions.associateWith { (x, z) ->
            DimensionalFontSiteGenerator.coordinateHash(9012L, x, z)
        }
        val reverse = positions.reversed().associateWith { (x, z) ->
            DimensionalFontSiteGenerator.coordinateHash(9012L, x, z)
        }
        assertEquals(forward, reverse)
        assertNotEquals(forward[10 to 12], forward[-4 to 90])
    }
}
