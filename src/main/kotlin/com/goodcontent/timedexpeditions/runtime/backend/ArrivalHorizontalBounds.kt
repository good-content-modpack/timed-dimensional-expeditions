package com.goodcontent.timedexpeditions.runtime.backend

/** Containment, not just intersection with a border cell. Max edges are exclusive block coordinates. */
internal class ArrivalHorizontalBounds(minX: Double, minZ: Double, maxX: Double, maxZ: Double) {
    private val west = maxOf(minX, -HARD_LIMIT.toDouble())
    private val north = maxOf(minZ, -HARD_LIMIT.toDouble())
    private val east = minOf(maxX, HARD_LIMIT.toDouble())
    private val south = minOf(maxZ, HARD_LIMIT.toDouble())

    fun contains(x: Int, z: Int, radius: Int = 0): Boolean =
        x.toLong() - radius >= west && z.toLong() - radius >= north &&
            x.toLong() + radius + 1 <= east && z.toLong() + radius + 1 <= south

    // A census may count a chunk straddling the border, but must never load a wholly illegal chunk.
    fun intersectsChunk(x: Int, z: Int): Boolean {
        val startX = x.toLong() * 16
        val startZ = z.toLong() * 16
        return startX < east && startZ < south && startX + 16 > west && startZ + 16 > north
    }

    private companion object {
        const val HARD_LIMIT = 30_000_000 // Level's horizontal BlockPos build limit
    }
}
