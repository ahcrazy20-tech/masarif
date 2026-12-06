package com.masarif.app

import org.json.JSONArray
import org.json.JSONObject

/** Builds a small aggregate summary (no raw messages) for the on-demand deep analysis. */
object Analysis {
    fun summary(db: Db, egypt: Boolean, topN: Int = 8): String {
        val months = JSONArray()
        val (pf, pt) = PeriodState.range()
        for (off in 0 downTo -11) {
            val (mf, mt) = monthRange(off)
            val f = maxOf(mf, pf); val t = minOf(mt, pt)
            if (f >= t) continue
            val tx = db.txBetween(f, t).filter { (it.currency == "EGP") == egypt }
            if (tx.isEmpty()) continue
            fun net(x: Tx) = if (x.type == "refund") -x.amount else x.amount
            val spend = tx.filter { Stats.isSpend(it) }
            val cur = spend.groupBy { it.currency }.maxByOrNull { e -> e.value.sumOf { net(it) } }?.key ?: continue
            val sp = spend.filter { it.currency == cur }
            val o = JSONObject().put("month", java.text.SimpleDateFormat("yyyy-MM", java.util.Locale.US).format(f))
                .put("currency", cur).put("spent", r(sp.sumOf { net(it) })).put("transactions", sp.size)
                .put("income", r(tx.filter { it.type == "income" && it.currency == cur }.sumOf { it.amount }))
                .put("refunds", r(sp.filter { it.type == "refund" }.sumOf { it.amount }))
            val cats = JSONObject()
            sp.groupBy { it.category }.mapValues { e -> e.value.sumOf { net(it) } }.entries.sortedByDescending { it.value }
                .forEach { cats.put(it.key, r(it.value)) }
            o.put("by_category", cats)
            val merchants = JSONArray()
            sp.filter { it.type == "expense" && it.merchant.isNotBlank() }.groupBy { it.merchant.lowercase() }
                .entries.sortedByDescending { e -> e.value.sumOf { it.amount } }.take(topN).forEach { e ->
                    merchants.put(JSONObject().put("name", e.value.first().merchant).put("total", r(e.value.sumOf { it.amount })).put("count", e.value.size))
                }
            o.put("top_merchants", merchants)
            months.put(o)
        }
        return JSONObject().put("region", if (egypt) "Egypt" else "Saudi Arabia").put("period", PeriodState.label()).put("note", "internal transfers between own accounts are excluded").put("months_newest_first", months).toString()
    }

    private fun r(v: Double) = Math.round(v * 100) / 100.0
}
