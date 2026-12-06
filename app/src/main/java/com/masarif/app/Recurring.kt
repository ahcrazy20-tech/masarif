package com.masarif.app

object Recurring {
    data class Item(val merchant: String, val amount: Double, val currency: String, val next: Long, val count: Int, val everyDays: Int)

    private const val DAY = 86_400_000L

    /** Same merchant, 3+ charges, roughly monthly (24-38 days apart) and a similar amount. */
    fun detect(db: Db, egypt: Boolean): List<Item> {
        val since = System.currentTimeMillis() - 150 * DAY
        val tx = db.txBetween(since, Long.MAX_VALUE).filter { it.type == "expense" && it.merchant.isNotBlank() && (it.currency == "EGP") == egypt }
        return tx.groupBy { it.merchant.lowercase() + "|" + it.currency }.mapNotNull { (_, list) ->
            if (list.size < 3) return@mapNotNull null
            val s = list.sortedBy { it.date }
            val gaps = s.zipWithNext { a, b -> (b.date - a.date) / DAY }.sorted()
            val med = gaps[gaps.size / 2]
            if (med !in 24..38) return@mapNotNull null
            val amts = s.map { it.amount }.sorted()
            val m = amts[amts.size / 2]
            if (amts.any { kotlin.math.abs(it - m) > m * 0.15 }) return@mapNotNull null
            Item(s.last().merchant, s.last().amount, s.last().currency, s.last().date + med * DAY, s.size, med.toInt())
        }.sortedBy { it.next }
    }
}
