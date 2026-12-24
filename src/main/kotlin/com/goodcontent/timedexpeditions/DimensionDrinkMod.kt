package com.goodcontent.timedexpeditions

import com.mojang.logging.LogUtils
import com.goodcontent.timedexpeditions.data.ObeliskDataManager
import com.goodcontent.timedexpeditions.commands.ObeliskCommands
import com.goodcontent.timedexpeditions.content.FontHarvestEvents
import com.goodcontent.timedexpeditions.gametest.ObeliskGameTestRegistrar
import com.goodcontent.timedexpeditions.registry.ModRegistries
import com.goodcontent.timedexpeditions.runtime.player.VanillaPortalBlocker
import com.goodcontent.timedexpeditions.runtime.player.FontCompanions
import com.goodcontent.timedexpeditions.runtime.run.FontChunkTicketManager
import com.goodcontent.timedexpeditions.runtime.run.RunRegistry
import com.goodcontent.timedexpeditions.runtime.ui.RunBossBarManager
import com.goodcontent.timedexpeditions.trade.DimensionalFontMapTrades
import com.goodcontent.timedexpeditions.worldgen.village.VillageShrinePools
import net.minecraftforge.common.MinecraftForge
import net.minecraftforge.fml.common.Mod
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext

@Mod(MOD_ID)
class DimensionDrinkMod {

    init {
        LOGGER.info("Starting {}", MOD_NAME)
        ObeliskDataManager.ensureLoaded()
        val modBus = FMLJavaModLoadingContext.get().modEventBus
        ModRegistries.registerAll(modBus)
        modBus.register(ObeliskGameTestRegistrar)
        modBus.addListener(::onCommonSetup)
        MinecraftForge.EVENT_BUS.register(VanillaPortalBlocker)
        MinecraftForge.EVENT_BUS.register(FontCompanions)
        MinecraftForge.EVENT_BUS.register(FontHarvestEvents)
        MinecraftForge.EVENT_BUS.register(RunRegistry)
        MinecraftForge.EVENT_BUS.register(RunBossBarManager)
        MinecraftForge.EVENT_BUS.register(ObeliskCommands)
        MinecraftForge.EVENT_BUS.register(DimensionalFontMapTrades)
        MinecraftForge.EVENT_BUS.register(VillageShrinePools)
    }

    private fun onCommonSetup(event: FMLCommonSetupEvent) {
        event.enqueueWork {
            FontChunkTicketManager.registerValidationCallback()
            com.goodcontent.timedexpeditions.runtime.CelestialIntegration.register()
        }
    }

    companion object {
        private val LOGGER = LogUtils.getLogger()
    }
}
