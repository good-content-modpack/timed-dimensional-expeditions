package com.goodcontent.timedexpeditions.runtime.player

import net.minecraft.resources.ResourceKey
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.Level
import java.util.UUID

/** A one-call capability for the Font's own entry and return teleport. */
object FontTravelAuthorization {
    private val permits = ThreadLocal<ScopedTravelPermits<UUID, ResourceKey<Level>>>()

    fun <T> authorize(player: ServerPlayer, destination: ResourceKey<Level>, action: () -> T): T {
        val scoped = permits.get() ?: ScopedTravelPermits<UUID, ResourceKey<Level>>().also(permits::set)
        return try {
            scoped.authorize(player.uuid, destination, action)
        } finally {
            if (scoped.isEmpty()) permits.remove()
        }
    }

    fun consume(player: ServerPlayer, destination: ResourceKey<Level>): Boolean =
        permits.get()?.consume(player.uuid, destination) == true

    fun clear(playerId: UUID) {
        permits.get()?.invalidate(playerId)
    }
}

/** Tied to the synchronous action and never reusable, even by a reentrant callback. */
internal class ScopedTravelPermits<K, D> {
    private data class Permit<D>(val destination: D, var consumed: Boolean = false)
    private val permits = mutableMapOf<K, Permit<D>>()

    fun <T> authorize(key: K, destination: D, action: () -> T): T {
        check(key !in permits) { "Nested Font travel authorization for $key" }
        permits[key] = Permit(destination)
        return try { action() } finally { permits.remove(key) }
    }

    fun consume(key: K, destination: D): Boolean {
        val permit = permits[key] ?: return false
        if (permit.consumed || permit.destination != destination) return false
        permit.consumed = true
        return true
    }

    fun invalidate(key: K) { permits[key]?.consumed = true }
    fun isEmpty(): Boolean = permits.isEmpty()
}
