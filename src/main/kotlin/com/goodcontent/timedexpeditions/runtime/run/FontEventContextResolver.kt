package com.goodcontent.timedexpeditions.runtime.run

import com.goodcontent.timedexpeditions.MOD_ID
import com.goodcontent.timedexpeditions.data.ObeliskDataManager
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.level.Level

internal data class FontEventContext(
    val definitionId: ResourceLocation,
    val targetDimension: ResourceKey<Level>,
    val aggregateId: ResourceLocation
)

internal object FontEventContextResolver {
    private val aggregateByDestination = mapOf(
        ResourceLocation("minecraft", "the_nether") to ResourceLocation("minecraft", "netherrack"),
        ResourceLocation("aether", "the_aether") to ResourceLocation("aether", "holystone"),
        ResourceLocation("the_bumblezone", "the_bumblezone") to ResourceLocation("the_bumblezone", "pollen_puff"),
        ResourceLocation("minecraft", "the_end") to ResourceLocation("minecraft", "end_stone"),
        ResourceLocation("minecraft", "overworld") to ResourceLocation("minecraft", "stone")
    )

    fun capture(record: RunRecord, configured: (String) -> ResourceLocation? = ::configuredAggregate) {
        if (record.eventContextCaptured || record.backendLevelKey == null) return
        record.eventAggregate = resolve(record, configured)?.aggregateId
        record.eventContextCaptured = true
    }

    fun resolve(record: RunRecord, configured: (String) -> ResourceLocation? = ::configuredAggregate): FontEventContext? {
        val targetDimension = record.backendLevelKey ?: return null
        val aggregateId = (if (record.eventContextCaptured) record.eventAggregate
            else configured(record.definitionId) ?: aggregateFor(targetDimension.location())) ?: return null
        return FontEventContext(
            definitionId = definitionLocation(record.definitionId) ?: return null,
            targetDimension = targetDimension,
            aggregateId = aggregateId
        )
    }

    fun aggregateFor(targetDimension: ResourceLocation): ResourceLocation? =
        aggregateByDestination[targetDimension]

    private fun configuredAggregate(definitionId: String): ResourceLocation? {
        val configured = ObeliskDataManager.getObelisk(definitionId)?.dimensionDrinkCoreBlock
            ?.trim()
            ?.takeIf(String::isNotEmpty)
            ?: return null
        return runCatching { ResourceLocation(configured) }.getOrNull()
    }

    private fun definitionLocation(raw: String): ResourceLocation? {
        val normalized = raw.trim()
        if (normalized.isEmpty()) return null
        return ResourceLocation.tryParse(if (':' in normalized) normalized else "$MOD_ID:$normalized")
            ?.takeIf { it.path.isNotBlank() }
    }
}
