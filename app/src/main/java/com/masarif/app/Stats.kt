package com.masarif.app

import java.util.Calendar

object Stats {
    fun net(t: Tx) = if (t.type == "refund") -t.amount else t.amount
    private fun mine(t: Tx, egypt: Boolean) = (t.currency == "EGP") == egypt

    fun spent(db: Db, egypt: Boolean, offset: Int): Double {
        val (f, t) = monthRange(offset)
        return db.txBetween(f, t).filter { mine(it, egypt) && it.type != "income" }.sumOf { net(it) }
    }

    fun income(db: Db, egypt: Boolean, offset: Int): Double {
        val (f, t) = monthRange(offset)
        return db.txBetween(f, t).filter { mine(it, egypt) && it.type == "income" }.sumOf { it.amount }
    }

    fun daysInMonth(): Int = Calendar.getInstance().getActualMaximum(Calendar.DAY_OF_MONTH)
    fun dayOfMonth(): Int = Calendar.getInstance().get(Calendar.DAY_OF_MONTH)

    /** Straight-line projection of this month's spend (needs at least 3 days of data). */
    fun forecast(spent: Double): Double? = if (dayOfMonth() < 3) null else spent / dayOfMonth() * daysInMonth()

    /** (monthly budget - spent - bills still due this month) / days left, or null when no total budget is set. */
    fun safeToday(db: Db, egypt: Boolean): Double? {
        val limit = db.budgets()[Budgets.totalKey(egypt)] ?: return null
        val cal = Calendar.getInstance()
        val end = monthRange(1).first
        val cur = if (egypt) "EGP" else "SAR"
        val upcoming = BillsRepo.list(db).filter { it.status == "active" && (it.currency == "EGP") == egypt && it.nextDue in System.currentTimeMillis() until end }.sumOf { it.amount }
        val daysLeft = (daysInMonth() - cal.get(Calendar.DAY_OF_MONTH) + 1).coerceAtLeast(1)
        return (limit - spent(db, egypt, 0) - upcoming) / daysLeft
    }

    /** day-of-month -> spend, for the heat-map. */
    fun daily(db: Db, egypt: Boolean, offset: Int): Map<Int, Double> {
        val (f, t) = monthRange(offset)
        val cal = Calendar.getInstance()
        return db.txBetween(f, t).filter { mine(it, egypt) && it.type != "income" }
            .groupBy { cal.apply { timeInMillis = it.date }.get(Calendar.DAY_OF_MONTH) }.mapValues { e -> e.value.sumOf { net(it) } }
    }

    fun byCategory(db: Db, egypt: Boolean, offset: Int): Map<String, Double> {
        val (f, t) = monthRange(offset)
        return db.txBetween(f, t).filter { mine(it, egypt) && it.type != "income" }.groupBy { it.category }.mapValues { e -> e.value.sumOf { net(it) } }
    }
}
