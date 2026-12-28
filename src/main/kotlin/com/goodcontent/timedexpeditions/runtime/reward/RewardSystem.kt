package com.goodcontent.timedexpeditions.runtime.reward

import com.mojang.logging.LogUtils
import com.goodcontent.timedexpeditions.content.ObeliskBlockEntity
import com.goodcontent.timedexpeditions.data.ObeliskDataManager
import com.goodcontent.timedexpeditions.data.KillCurrencyDefinition
import com.goodcontent.timedexpeditions.data.RewardEntryDefinition
import com.goodcontent.timedexpeditions.data.RewardTableDefinition
import com.goodcontent.timedexpeditions.runtime.run.RunRecord
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.Level
import net.minecraftforge.event.TickEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import net.minecraftforge.registries.ForgeRegistries
import kotlin.math.floor

object RewardSystem {
    private val logger = LogUtils.getLogger()

    private const val LEGACY_CURRENCY_POOL_ID = "emeralds"
    private const val KILL_CURRENCY_EJECTION_DURATION_TICKS = 20

    private val pendingCurrencyEjections = mutableListOf<ScheduledCurrencyEjection>()

    fun spawnRewards(server: MinecraftServer, run: RunRecord): Boolean {
        if (run.rewardsGranted) return false

        val originLevelKey = run.originLevelKey ?: return false
        val originPos = run.originObeliskPos ?: return false
        val level = server.getLevel(originLevelKey) ?: return false
        val obelisk = level.getBlockEntity(originPos) as? ObeliskBlockEntity ?: return false
        val rewardTable = ObeliskDataManager.rewardForFont(run.definitionId)?.takeIf { it.enabled } ?: return false
        val survivorSnapshot = run.survivors.toList()
        val disqualifiedSnapshot = run.disqualifiedPlayers.toSet()
        val recipients = survivorSnapshot
            .filterNot { it in disqualifiedSnapshot }
            .mapNotNull { server.playerList.getPlayer(it) }
        if (recipients.isEmpty()) {
            return false
        }

        var deliveredAny = false
        recipients.forEach { player ->
            val rewards = buildRewards(run, rewardTable)
            val currencyRewards = buildKillCurrencyRewards(run, rewardTable)
            (rewards + currencyRewards).forEach { stack ->
                deliverToPlayerOrFont(level, originPos, obelisk, player, stack)
                deliveredAny = true
            }
        }
        if (!deliveredAny) return false

        level.playSound(null, originPos, SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.BLOCKS, 0.5f, 1.3f)
        level.sendParticles(
            ParticleTypes.HAPPY_VILLAGER,
            originPos.x + 0.5,
            originPos.y + 1.0,
            originPos.z + 0.5,
            12,
            0.35,
            0.35,
            0.35,
            0.05
        )
        return true
    }

    @SubscribeEvent
    fun onServerTick(event: TickEvent.ServerTickEvent) {
        if (event.phase != TickEvent.Phase.END || pendingCurrencyEjections.isEmpty()) {
            return
        }

        val iterator = pendingCurrencyEjections.iterator()
        while (iterator.hasNext()) {
            val scheduled = iterator.next()
            if (scheduled.remainingDelay > 0) {
                scheduled.remainingDelay--
                continue
            }

            val level = event.server.getLevel(scheduled.levelKey)
            if (level != null) {
                ejectCurrency(level, scheduled.originPos, scheduled.stack)
            }
            iterator.remove()
        }
    }

    private fun buildRewards(run: RunRecord, table: RewardTableDefinition): List<ItemStack> {
        val totalRolls = RewardBudget.rolls(table, run.monstersKilled, run.totalDamageDealt)
        if (totalRolls == 0) return emptyList()
        val pools = table.pools.filter { it.id != LEGACY_CURRENCY_POOL_ID && it.entries.isNotEmpty() && it.chance > 0 }
        if (pools.isEmpty()) return emptyList()
        val rewards = mutableListOf<ItemStack>()
        repeat(totalRolls) {
            for (pool in pools) {
                if (Math.random() >= pool.chance) continue
                val entry = RewardBudget.chooseEntry(pool.entries) ?: continue
                rewards += buildStacks(entry, RewardBudget.MAX_LOOT_STACKS - rewards.size)
                if (rewards.size == RewardBudget.MAX_LOOT_STACKS) return rewards
            }
        }
        return rewards
    }

    private fun buildKillCurrencyRewards(run: RunRecord, table: RewardTableDefinition): List<ItemStack> {
        val killCurrency = RewardBudget.currency(table, run.monstersKilled) ?: return emptyList()
        val item = resolveCurrencyItem(killCurrency) ?: return emptyList()
        return RewardBudget.currencyCounts(run.monstersKilled, killCurrency, item.defaultInstance.maxStackSize)
            .map { ItemStack(item, it) }
    }

    private fun buildStacks(entry: RewardEntryDefinition, stackBudget: Int): List<ItemStack> {
        val itemId = ResourceLocation.tryParse(entry.item) ?: return emptyList()
        val item = ForgeRegistries.ITEMS.getValue(itemId)?.takeUnless { it == Items.AIR } ?: return emptyList()
        return RewardBudget.lootCounts(entry, item.defaultInstance.maxStackSize, stackBudget).map { ItemStack(item, it) }
    }

    private fun resolveCurrencyItem(currency: KillCurrencyDefinition): Item? {
        val itemId = ResourceLocation.tryParse(currency.item)
        if (itemId == null) {
            logger.warn("Invalid killCurrency item id '{}'; skipping kill-currency rewards", currency.item)
            return null
        }
        val item = ForgeRegistries.ITEMS.getValue(itemId)
        if (item == null || item == Items.AIR) {
            logger.warn("Missing killCurrency item '{}'; skipping kill-currency rewards", currency.item)
            return null
        }
        return item
    }

    private fun scheduleCurrencyEjections(level: ServerLevel, pos: BlockPos, stacks: List<ItemStack>) {
        if (stacks.isEmpty()) return
        val burstCount = stacks.size
        stacks.forEachIndexed { index, stack ->
            val delay = if (burstCount == 1) {
                0
            } else {
                floor(index.toDouble() * (KILL_CURRENCY_EJECTION_DURATION_TICKS - 1).toDouble() / (burstCount - 1).toDouble()).toInt()
            }
            pendingCurrencyEjections += ScheduledCurrencyEjection(level.dimension(), pos.immutable(), stack.copy(), delay)
        }
        val log = com.goodcontent.timedexpeditions.PlaytestDiagnostics.LOG
        if (log.enabled("rewards")) com.goodcontent.timedexpeditions.diagnostics.FeatureTelemetry.rewardEjection(log,
            com.goodcontent.timedexpeditions.diagnostics.PlaytestLog.Context("server", level.dimension().location().toString(),
                level.gameTime, "", "${pos.x},${pos.y},${pos.z}"), burstCount)
    }

    private fun insertIntoBufferOrEject(level: ServerLevel, pos: BlockPos, obelisk: ObeliskBlockEntity, stack: ItemStack) {
        var remaining = stack.copy()
        val itemHandler = obelisk.getInternalItemHandler()
        for (slot in 0 until itemHandler.slots) {
            if (remaining.isEmpty) break
            remaining = itemHandler.insertItem(slot, remaining, false)
        }
        if (!remaining.isEmpty) {
            eject(level, pos, remaining)
        }
    }

    private fun deliverToPlayerOrFont(
        level: ServerLevel,
        pos: BlockPos,
        obelisk: ObeliskBlockEntity,
        player: net.minecraft.server.level.ServerPlayer,
        stack: ItemStack
    ) {
        RewardBudget.deliverRemainder(stack, { player.inventory.add(it) }) {
            insertIntoBufferOrEject(level, pos, obelisk, it)
        }
    }

    private fun eject(level: ServerLevel, pos: BlockPos, stack: ItemStack) {
        val entity = ItemEntity(
            level,
            pos.x + 0.5,
            pos.y + 1.25,
            pos.z + 0.5,
            stack.copy()
        )
        entity.deltaMovement = entity.deltaMovement.add(0.0, 0.25, 0.0)
        level.addFreshEntity(entity)
    }

    private fun ejectCurrency(level: ServerLevel, pos: BlockPos, stack: ItemStack) {
        val entity = ItemEntity(
            level,
            pos.x + 0.5,
            pos.y + 1.05,
            pos.z + 0.5,
            stack.copy()
        )
        val random = level.random
        entity.deltaMovement = entity.deltaMovement.add(
            (random.nextDouble() - 0.5) * 0.08,
            0.34,
            (random.nextDouble() - 0.5) * 0.08
        )
        level.addFreshEntity(entity)
        level.playSound(null, pos, SoundEvents.ITEM_PICKUP, SoundSource.BLOCKS, 0.22f, 1.6f + random.nextFloat() * 0.25f)
    }

    private data class ScheduledCurrencyEjection(
        val levelKey: ResourceKey<Level>,
        val originPos: BlockPos,
        val stack: ItemStack,
        var remainingDelay: Int
    )
}
