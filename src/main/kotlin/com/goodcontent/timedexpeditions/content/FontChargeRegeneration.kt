package com.goodcontent.timedexpeditions.content

import kotlin.math.floor

internal data class ChargeRefill(val units: Int, val carry: Double)

internal fun validFraction(carry: Double): Double = carry.takeIf { it.isFinite() && it >= 0 && it < 1.0 } ?: 0.0

internal fun planChargeRefill(missing: Int, carry: Double, amount: Double): ChargeRefill {
    if (missing <= 0) return ChargeRefill(0, 0.0)
    val retained = validFraction(carry)
    if (!amount.isFinite() || amount <= 0) return ChargeRefill(0, retained)
    val total = (amount + retained).coerceAtMost(missing.toDouble())
    val units = floor(total).toInt()
    return ChargeRefill(units, if (units == missing) 0.0 else total - units)
}

internal data class PassiveChargeTick(val checkpoint: Long?, val budget: Double)

internal fun passiveChargeTick(previous: Long?, now: Long, missing: Int, rate: Double): PassiveChargeTick {
    if (missing <= 0 || !rate.isFinite() || rate <= 0) return PassiveChargeTick(null, 0.0)
    if (previous == null || now <= previous) return PassiveChargeTick(now, 0.0)
    // Minecraft's game clock is nonnegative; reject malformed negative saved clocks.
    if (previous < 0) return PassiveChargeTick(now, 0.0)
    return PassiveChargeTick(now, (rate * (now - previous)).coerceAtMost(missing.toDouble()))
}
