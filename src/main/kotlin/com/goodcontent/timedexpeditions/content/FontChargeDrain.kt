package com.goodcontent.timedexpeditions.content

import kotlin.math.floor

internal data class FontChargeDrain(val wholeUnits: Int, val carry: Double)

internal fun planChargeDrain(available: Int, carry: Double, amount: Double): FontChargeDrain? {
    if (amount == 0.0) return FontChargeDrain(0, carry)
    if (!amount.isFinite() || amount < 0.0) return null
    val total = amount + carry
    if (!total.isFinite() || total > available) return null
    val units = floor(total).toInt()
    return FontChargeDrain(units, total - units)
}
