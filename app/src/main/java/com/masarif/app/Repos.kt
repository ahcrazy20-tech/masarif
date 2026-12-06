package com.masarif.app

import android.content.ContentValues

data class Bill(
    val id: Long, val name: String, val amount: Double, val currency: String, val everyDays: Int,
    val nextDue: Long, val bank: String, val status: String, val source: String, val remindDays: Int, val lastRemind: Long,
) {
    val monthlyCost get() = amount * 30.0 / everyDays
    val yearlyCost get() = amount * 365.0 / everyDays
}

object BillsRepo {
    private const val DAY = 86_400_000L

    fun list(db: Db): List<Bill> = db.readableDatabase.rawQuery(
        "SELECT id,name,amount,currency,every_days,next_due,bank,status,source,remind_days,last_remind FROM bill", null
    ).use { c ->
        buildList { while (c.moveToNext()) add(Bill(c.getLong(0), c.getString(1), c.getDouble(2), c.getString(3), c.getInt(4), c.getLong(5), c.getString(6) ?: "", c.getString(7), c.getString(8), c.getInt(9), c.getLong(10))) }
    }

    fun insert(db: Db, name: String, amount: Double, currency: String, everyDays: Int, nextDue: Long, bank: String, source: String, remindDays: Int = 2) {
        db.writableDatabase.insert("bill", null, ContentValues().apply {
            put("name", name); put("amount", amount); put("currency", currency); put("every_days", everyDays); put("next_due", nextDue)
            put("bank", bank); put("status", "active"); put("source", source); put("remind_days", remindDays); put("last_remind", 0)
        })
    }

    fun update(db: Db, b: Bill) = db.writableDatabase.update("bill", ContentValues().apply {
        put("name", b.name); put("amount", b.amount); put("every_days", b.everyDays); put("next_due", b.nextDue); put("remind_days", b.remindDays)
    }, "id=?", arrayOf(b.id.toString()))

    fun setStatus(db: Db, b: Bill, status: String) = db.writableDatabase.execSQL("UPDATE bill SET status=? WHERE id=?", arrayOf(status, b.id))
    fun delete(db: Db, b: Bill) = db.writableDatabase.execSQL("DELETE FROM bill WHERE id=?", arrayOf(b.id))
    fun markReminded(db: Db, b: Bill) = db.writableDatabase.execSQL("UPDATE bill SET last_remind=? WHERE id=?", arrayOf(b.nextDue, b.id))

    /** "I paid it": move the due date forward past today. */
    fun markPaid(db: Db, b: Bill) {
        var n = b.nextDue
        val now = System.currentTimeMillis()
        do { n += b.everyDays * DAY } while (n <= now)
        db.writableDatabase.execSQL("UPDATE bill SET next_due=? WHERE id=?", arrayOf(n, b.id))
    }

    /** Add what the recurring detector finds, without touching bills the user already has (or cancelled). */
    fun syncAuto(db: Db) {
        val have = list(db).map { it.name.lowercase() }.toSet()
        for (egypt in listOf(false, true)) Recurring.detect(db, egypt).forEach {
            if (it.merchant.lowercase() !in have) insert(db, it.merchant, it.amount, it.currency, it.everyDays, it.next, "", "auto")
        }
    }

    /** A matching charge appeared after the due date: roll the due date to the next cycle automatically. */
    fun advance(db: Db) {
        val now = System.currentTimeMillis()
        for (b in list(db).filter { it.status == "active" && it.nextDue < now }) {
            val last = db.txBetween(b.nextDue - 5 * DAY, Long.MAX_VALUE).filter { it.type == "expense" && it.merchant.equals(b.name, ignoreCase = true) }.maxByOrNull { it.date } ?: continue
            db.writableDatabase.execSQL("UPDATE bill SET next_due=? WHERE id=?", arrayOf(last.date + b.everyDays * DAY, b.id))
        }
    }
}

data class Goal(val id: Long, val name: String, val target: Double, val saved: Double, val currency: String)

object GoalsRepo {
    fun list(db: Db): List<Goal> = db.readableDatabase.rawQuery("SELECT id,name,target,saved,currency FROM goal ORDER BY id DESC", null).use { c ->
        buildList { while (c.moveToNext()) add(Goal(c.getLong(0), c.getString(1), c.getDouble(2), c.getDouble(3), c.getString(4))) }
    }
    fun add(db: Db, name: String, target: Double, currency: String) = db.writableDatabase.insert("goal", null, ContentValues().apply {
        put("name", name); put("target", target); put("saved", 0.0); put("currency", currency)
    })
    fun deposit(db: Db, g: Goal, amount: Double) = db.writableDatabase.execSQL("UPDATE goal SET saved=max(0, saved+?) WHERE id=?", arrayOf(amount, g.id))
    fun delete(db: Db, g: Goal) = db.writableDatabase.execSQL("DELETE FROM goal WHERE id=?", arrayOf(g.id))
}
