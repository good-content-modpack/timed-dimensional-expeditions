package com.goodcontent.timedexpeditions.runtime.player

import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.entity.Entity
import net.minecraft.server.level.ServerPlayer
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraftforge.event.entity.EntityTravelToDimensionEvent
import net.minecraftforge.event.entity.player.PlayerInteractEvent
import net.minecraftforge.event.level.BlockEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import kotlin.math.ceil
import kotlin.math.floor

private val supportedPortalBlocks = setOf(
    ResourceLocation("minecraft", "nether_portal"),
    ResourceLocation("minecraft", "end_portal"),
    ResourceLocation("minecraft", "end_portal_frame"),
    ResourceLocation("minecraft", "end_gateway"),
    ResourceLocation("aether", "aether_portal")
)

internal fun isSupportedPortalId(id: ResourceLocation): Boolean = id in supportedPortalBlocks

/** Only cells with positive overlap; exact contact with the upper face is not intersection. */
internal fun overlappedPortalCells(min: Double, max: Double): IntRange =
    if (max > min) floor(min).toInt() until ceil(max).toInt() else IntRange.EMPTY

object VanillaPortalBlocker {

    private val fontOnlyDimensions = setOf(
        ResourceLocation("the_bumblezone", "the_bumblezone")
    )

    @SubscribeEvent
    fun onPortalSpawn(event: BlockEvent.PortalSpawnEvent) {
        event.isCanceled = true
    }

    @SubscribeEvent
    fun onBlockPlace(event: BlockEvent.EntityPlaceEvent) {
        if (isPortalSystemBlock(event.placedBlock.block)) {
            event.isCanceled = true
        }
    }

    @SubscribeEvent
    fun onRightClickBlock(event: PlayerInteractEvent.RightClickBlock) {
        val held = event.itemStack.item
        val clicked = event.level.getBlockState(event.pos)
        val heldIdPath = BuiltInRegistries.ITEM.getKey(held).path

        // Let ordinary ignition proceed. PortalSpawnEvent separately rejects a completed frame.
        val tryingToActivateEndPortal = held == Items.ENDER_EYE && clicked.`is`(Blocks.END_PORTAL_FRAME)
        val tryingToUsePortalSystemItem = heldIdPath.contains("portal") || heldIdPath.contains("gateway")
        val interactingWithPortalSystemBlock = isPortalSystemBlock(clicked.block)

        if (tryingToActivateEndPortal || (tryingToUsePortalSystemItem && interactingWithPortalSystemBlock)) {
            event.isCanceled = true
        }
    }

    @SubscribeEvent
    fun onEntityTravelToDimension(event: EntityTravelToDimensionEvent) {
        val player = event.entity as? ServerPlayer
        if (player != null && FontTravelAuthorization.consume(player, event.dimension)) return
        if (event.dimension.location() in fontOnlyDimensions) {
            event.isCanceled = true
            return
        }
        if (isEntityTouchingPortalSystem(event.entity)) {
            event.isCanceled = true
        }
    }

    private fun isEntityTouchingPortalSystem(entity: Entity): Boolean {
        val level = entity.level()
        val bounds = entity.boundingBox
        val xs = overlappedPortalCells(bounds.minX, bounds.maxX)
        val ys = overlappedPortalCells(bounds.minY, bounds.maxY)
        val zs = overlappedPortalCells(bounds.minZ, bounds.maxZ)
        for (x in xs) {
            for (y in ys) {
                for (z in zs) {
                    val state = level.getBlockState(BlockPos(x, y, z))
                    if (isPortalSystemBlock(state.block)) {
                        return true
                    }
                }
            }
        }
        return false
    }

    private fun isPortalSystemBlock(block: Block): Boolean = isSupportedPortalId(BuiltInRegistries.BLOCK.getKey(block))
}
