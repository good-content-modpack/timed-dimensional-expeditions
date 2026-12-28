package com.goodcontent.timedexpeditions.runtime.backend

/** Keeps the search within the configured square, visiting one entire chunk footprint at a time. */
internal class AetherColumnSearch(x: Int, z: Int, radius: Int) {
    private val minX = x - radius
    private val minZ = z - radius
    private val maxX = x + radius
    private val maxZ = z + radius
    private var chunkX = minX shr 4
    private var chunkZ = minZ shr 4
    private var columnIndex = 0

    fun column(): Pair<Int, Int>? {
        if (chunkX > maxX shr 4) return null
        val startX = maxOf(minX, chunkX shl 4)
        val startZ = maxOf(minZ, chunkZ shl 4)
        val depth = minOf(maxZ, (chunkZ shl 4) + 15) - startZ + 1
        return startX + columnIndex / depth to startZ + columnIndex % depth
    }

    fun skipChunk() {
        columnIndex = 0
        if (++chunkZ > maxZ shr 4) {
            chunkZ = minZ shr 4
            chunkX++
        }
    }

    fun advanceColumn() {
        columnIndex++
        val width = minOf(maxX, (chunkX shl 4) + 15) - maxOf(minX, chunkX shl 4) + 1
        val depth = minOf(maxZ, (chunkZ shl 4) + 15) - maxOf(minZ, chunkZ shl 4) + 1
        if (columnIndex >= width * depth) skipChunk()
    }
}
