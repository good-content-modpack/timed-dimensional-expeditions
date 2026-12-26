package com.goodcontent.timedexpeditions.data

import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.level.Level

object CanonicalTargetResolver {
    fun targetId(definition: ObeliskDefinition): String {
        return definition.targetDimension?.trim()?.takeIf { it.isNotEmpty() }
            ?: definition.instanceTemplateId.trim().takeIf { it.isNotEmpty() }
            ?: definition.id
    }

    fun targetId(definitionId: String): String {
        return ObeliskDataManager.getObelisk(definitionId)?.let(::targetId) ?: definitionId
    }

    fun targetLevelKey(definitionOrTargetId: String): ResourceKey<Level>? {
        val location = resourceLocationOrNull(targetId(definitionOrTargetId)) ?: return null
        return ResourceKey.create(Registries.DIMENSION, location)
    }

    // Font travel shares X/Z across dimensions; vanilla portal scaling does not apply.
    const val DEFAULT_COORDINATE_SCALE = 1.0

    fun coordinateScale(definition: ObeliskDefinition): Double {
        return definition.coordinateScale ?: DEFAULT_COORDINATE_SCALE
    }

    fun coordinateScale(definitionId: String): Double {
        return ObeliskDataManager.getObelisk(definitionId)?.let(::coordinateScale)
            ?: DEFAULT_COORDINATE_SCALE
    }

    fun resourceLocationOrNull(raw: String): ResourceLocation? {
        return runCatching { ResourceLocation(raw) }.getOrNull()
    }

}
