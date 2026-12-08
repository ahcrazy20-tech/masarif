package com.masarif.app

import kotlin.math.abs

/**
 * Compares Gemini, the second model (Groq) and the local rules for one message.
 * verdict: "agree" (both models match), "tiebreak" (models differ, rules sided with one),
 * "disagree" (needs the user), "single" (only one model answered).
 */
object CrossCheck {
    /** Same meaning: same type, and for money messages the same amount and currency. */
    fun same(a: Parsed, b: Parsed): Boolean {
        if (a.type != b.type) return false
        if (a.type == "ignore") return true
        return abs(a.amount - b.amount) < 0.01 && (a.currency.isBlank() || b.currency.isBlank() || a.currency == b.currency)
    }

    fun describe(p: Parsed) = if (p.type == "ignore") "تجاهل" else "${typeAr(p.type)} ${fmt(p.amount)} ${p.currency}".trim()

    private fun typeAr(t: String) = when (t) { "expense" -> "مصروف"; "income" -> "دخل"; "refund" -> "مرتجع"; "transfer" -> "تحويل"; else -> t }
    private fun fmt(v: Double) = java.math.BigDecimal.valueOf(v).stripTrailingZeros().toPlainString()

    /** [gem] and [second] are already scored. Returns null only when nothing answered. */
    fun decide(rule: Parsed?, gem: Parsed?, second: Parsed?): Parsed? {
        if (gem == null && second == null) return rule
        if (gem == null || second == null) return (gem ?: second)!!.copy(verdict = "single")
        if (same(gem, second)) {
            val boosted = maxOf(gem.conf, 92).let { if (rule != null && rule.type != "ignore" && same(rule, gem)) maxOf(it, 97) else it }
            return gem.copy(conf = boosted, review = false, verdict = "agree")
        }
        rule?.takeIf { it.type != "ignore" || gem.type == "ignore" || second.type == "ignore" }?.let { r ->
            if (same(r, gem)) return gem.copy(conf = maxOf(minOf(gem.conf, 85), 75), review = false, verdict = "tiebreak", alt = describe(second))
            if (same(r, second)) return second.copy(conf = maxOf(minOf(second.conf, 85), 75), review = false, verdict = "tiebreak", alt = describe(gem))
        }
        // No tiebreak: keep a real transaction visible (never hide it as "ignore") and ask the user.
        val (main, other) = if (gem.type == "ignore" && second.type != "ignore") second to gem else gem to second
        return main.copy(conf = minOf(main.conf, 60), review = true, verdict = "disagree", alt = describe(other))
    }

    /**
     * Balance reconciliation: for each account, consecutive messages that state a balance must differ by the
     * transaction amount. Returns the pairs that don't (a hint of a missed or misread message).
     */
    data class Gap(val account: String, val currency: String, val before: Tx, val after: Tx, val diff: Double)

    fun balanceGaps(txs: List<Tx>): Pair<Int, List<Gap>> {
        var ok = 0
        val gaps = ArrayList<Gap>()
        txs.filter { it.balance != null && it.source != "manual" && (it.bank.isNotBlank() || it.card.isNotBlank()) }
            .groupBy { Triple(it.bank, it.card, it.currency) }
            .forEach { (k, list) ->
                list.sortedBy { it.date }.zipWithNext().forEach { (a, b) ->
                    val change = abs(b.balance!! - a.balance!!)
                    if (abs(change - b.amount) < 0.05) ok++ else gaps += Gap(listOf(k.first, k.second).filter { it.isNotBlank() }.joinToString(" ••"), k.third, a, b, change - b.amount)
                }
            }
        return ok to gaps
    }
}
