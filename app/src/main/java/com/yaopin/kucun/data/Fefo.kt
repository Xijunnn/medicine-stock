package com.yaopin.kucun.data

/** Result of planning a stock-out across lots, nearest expiry first. */
data class FefoPlan(
    val picks: List<Pair<Lot, Int>>,
    /** Quantity that could not be covered by available stock. */
    val shortage: Int,
)

object Fefo {
    /** [lots] must contain only this product's lots; order does not matter. */
    fun plan(lots: List<Lot>, qty: Int): FefoPlan {
        var left = qty
        val picks = mutableListOf<Pair<Lot, Int>>()
        for (lot in lots.filter { it.qtyRemaining > 0 }.sortedWith(compareBy({ it.expiryEpochDay }, { it.id }))) {
            if (left <= 0) break
            val take = minOf(left, lot.qtyRemaining)
            picks += lot to take
            left -= take
        }
        return FefoPlan(picks, maxOf(left, 0))
    }
}
