package com.masarif.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class Db private constructor(ctx: Context) : SQLiteOpenHelper(ctx, "masarif.db", null, 7) {
    companion object {
        @Volatile private var inst: Db? = null
        fun get(ctx: Context) = inst ?: synchronized(this) { inst ?: Db(ctx.applicationContext).also { inst = it } }
    }

    override fun onCreate(db: SQLiteDatabase) {
        // Every SMS we looked at, so it is never parsed (or sent to AI) twice.
        db.execSQL("CREATE TABLE seen(sms_id INTEGER PRIMARY KEY, status TEXT NOT NULL)")
        db.execSQL(
            """CREATE TABLE tx(id INTEGER PRIMARY KEY AUTOINCREMENT, sms_id INTEGER UNIQUE, date INTEGER,
               type TEXT, amount REAL, currency TEXT, merchant TEXT, category TEXT, source TEXT, body TEXT, conf INTEGER DEFAULT 100, review INTEGER DEFAULT 0, bank TEXT DEFAULT '', card TEXT DEFAULT '', method TEXT DEFAULT '')"""
        )
        // Remembers the category the user chose for a merchant.
        db.execSQL("CREATE TABLE merchant_cat(merchant TEXT PRIMARY KEY, category TEXT)")
        createExtra(db)
        addV7(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, o: Int, n: Int) {
        if (o < 2) db.execSQL("ALTER TABLE tx ADD COLUMN review INTEGER DEFAULT 0")
        if (o < 5) createExtra(db)
        if (o < 6) { db.execSQL("ALTER TABLE tx ADD COLUMN conf INTEGER DEFAULT 100"); db.execSQL("CREATE TABLE IF NOT EXISTS alias(name TEXT PRIMARY KEY)") }
        if (o < 3) for (c in listOf("bank", "card", "method")) db.execSQL("ALTER TABLE tx ADD COLUMN $c TEXT DEFAULT ''")
        if (o < 7) addV7(db)
    }

    private fun addV7(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE tx ADD COLUMN verdict TEXT DEFAULT ''")
        db.execSQL("ALTER TABLE tx ADD COLUMN alt TEXT DEFAULT ''")
        db.execSQL("ALTER TABLE tx ADD COLUMN balance REAL")
        db.execSQL("CREATE TABLE IF NOT EXISTS correction(sms_id INTEGER PRIMARY KEY, date INTEGER, sender TEXT, body TEXT, answer TEXT)")
        val bal = db.rawQuery("SELECT id,body FROM tx", null).use { c -> buildList { while (c.moveToNext()) Rules.balance(c.getString(1) ?: "")?.let { add(c.getLong(0) to it) } } }
        bal.forEach { (id, b) -> db.execSQL("UPDATE tx SET balance=? WHERE id=?", arrayOf(b, id)) }
    }

    private fun createExtra(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS alias(name TEXT PRIMARY KEY)")
        db.execSQL("CREATE TABLE IF NOT EXISTS merchant_block(merchant TEXT PRIMARY KEY)")
        db.execSQL("CREATE TABLE IF NOT EXISTS budget(k TEXT PRIMARY KEY, amount REAL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS bill(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT, amount REAL, currency TEXT, every_days INTEGER, next_due INTEGER, bank TEXT, status TEXT, source TEXT, remind_days INTEGER DEFAULT 2, last_remind INTEGER DEFAULT 0)")
        db.execSQL("CREATE TABLE IF NOT EXISTS goal(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT, target REAL, saved REAL, currency TEXT)")
        db.execSQL("CREATE TABLE IF NOT EXISTS bnpl(sms_id INTEGER PRIMARY KEY, date INTEGER, merchant TEXT, amount REAL, currency TEXT, note TEXT)")
    }

    fun seenIds(): Set<Long> = readableDatabase.rawQuery("SELECT sms_id FROM seen", null).use { c ->
        buildSet { while (c.moveToNext()) add(c.getLong(0)) }
    }

    fun fullDoneIds(): Set<Long> = readableDatabase.rawQuery("SELECT sms_id FROM seen WHERE status='full'", null).use { c -> buildSet { while (c.moveToNext()) add(c.getLong(0)) } }
    fun deleteBySms(id: Long) = writableDatabase.execSQL("DELETE FROM tx WHERE sms_id=? AND source<>'manual'", arrayOf(id))
    fun resetFull() = writableDatabase.execSQL("UPDATE seen SET status='ai' WHERE status='full'")

    fun markSeen(id: Long, status: String) {
        writableDatabase.insertWithOnConflict("seen", null, ContentValues().apply {
            put("sms_id", id); put("status", status)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun save(sms: Sms, p: Parsed, source: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            var type = p.type
            if ((type == "expense" || type == "income") && ((Rules.isTransferLike(sms.body) && isOwnAccount(sms, p, type)) || Rules.isInternalMove(sms.body))) type = "transfer"
            if (type == "expense" || type == "income" || type == "refund" || type == "transfer") {
                if (isBlocked(p.merchant)) { markSeen(sms.id, "blocked"); db.setTransactionSuccessful(); return }
                if (isDuplicate(db, sms, p.copy(type = type))) { markSeen(sms.id, "dup"); db.setTransactionSuccessful(); return }
                val cat = merchantCategory(p.merchant) ?: p.category
                db.insertWithOnConflict("tx", null, ContentValues().apply {
                    put("sms_id", sms.id); put("date", sms.date); put("type", type)
                    put("amount", p.amount); put("currency", p.currency); put("merchant", p.merchant)
                    put("category", cat); put("source", source); put("body", sms.body); put("review", if (p.review) 1 else 0); put("conf", p.conf)
                    put("bank", p.bank); put("card", p.card); put("method", p.method)
                    put("verdict", p.verdict); put("alt", p.alt); Rules.balance(sms.body)?.let { put("balance", it) }
                }, SQLiteDatabase.CONFLICT_IGNORE)
                pairTransfers(db, sms.id)
            }
            markSeen(sms.id, if (p.type == "ignore") "ignored" else source)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    /** Same type/amount/currency within 10 minutes and the same (or an unknown) merchant = the same purchase reported twice. */
    private fun isDuplicate(db: SQLiteDatabase, sms: Sms, p: Parsed): Boolean = db.rawQuery(
        "SELECT 1 FROM tx WHERE type=? AND currency=? AND abs(amount-?)<0.005 AND abs(date-?)<=600000 AND (lower(merchant)=? OR merchant='' OR ?='' OR (?<>'' AND card=?)) LIMIT 1",
        arrayOf(p.type, p.currency, p.amount.toString(), sms.date.toString(), p.merchant.lowercase(), p.merchant, p.card, p.card)
    ).use { it.moveToFirst() }

    fun aliases(): List<String> = readableDatabase.rawQuery("SELECT name FROM alias ORDER BY name", null).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
    fun addAlias(a: String) { if (a.isNotBlank()) writableDatabase.insertWithOnConflict("alias", null, ContentValues().apply { put("name", a.trim().lowercase()) }, SQLiteDatabase.CONFLICT_IGNORE) }
    fun removeAlias(a: String) = writableDatabase.execSQL("DELETE FROM alias WHERE name=?", arrayOf(a))

    /** Outgoing money that names one of the user's own wallets (Barq, STC Pay, ...) or saved aliases is a transfer. */
    private fun isOwnAccount(sms: Sms, p: Parsed, type: String): Boolean {
        val text = (sms.body + " " + p.merchant).lowercase()
        if (type == "expense" && Rules.ownWalletRx.containsMatchIn(text)) return true
        return aliases().any { it in text }
    }

    /** Same amount leaving one account and arriving in another within 30 minutes = a transfer between own accounts. */
    private fun pairTransfers(db: SQLiteDatabase, smsId: Long) {
        db.rawQuery("SELECT id,type,amount,currency,date,bank,body FROM tx WHERE sms_id=?", arrayOf(smsId.toString())).use { c ->
            if (!c.moveToFirst()) return
            val id = c.getLong(0); val type = c.getString(1)
            if (type != "expense" && type != "income") return
            val other = if (type == "expense") "income" else "expense"
            val body = c.getString(6) ?: ""
            db.rawQuery("SELECT id,body FROM tx WHERE id<>? AND type=? AND currency=? AND abs(amount-?)<0.005 AND abs(date-?)<=172800000 AND bank<>? LIMIT 1",
                arrayOf(id.toString(), other, c.getString(3), c.getDouble(2).toString(), c.getLong(4).toString(), c.getString(5) ?: "")).use { m ->
                if (m.moveToFirst() && (Rules.isTransferLike(body) || Rules.isInternalMove(body) || Rules.ownWalletRx.containsMatchIn(body) || Rules.isTransferLike(m.getString(1) ?: "") || Rules.isInternalMove(m.getString(1) ?: "") || Rules.ownWalletRx.containsMatchIn(m.getString(1) ?: ""))) {
                    db.execSQL("UPDATE tx SET type='transfer' WHERE id IN (?,?)", arrayOf(id, m.getLong(0)))
                }
            }
        }
    }

    /** One-time cleanup of old rows that are really own-account moves (wallet top-ups, card bill payments). */
    fun reclassifyInternal(): Int {
        var n = 0
        readableDatabase.rawQuery("SELECT id,body FROM tx WHERE type IN ('expense','income') AND source<>'manual'", null).use { c ->
            val ids = buildList { while (c.moveToNext()) if (Rules.isInternalMove(c.getString(1) ?: "")) add(c.getLong(0)) }
            ids.forEach { writableDatabase.execSQL("UPDATE tx SET type='transfer' WHERE id=?", arrayOf(it)); n++ }
        }
        return n
    }

    fun setType(tx: Tx, type: String, category: String? = null) =
        writableDatabase.execSQL("UPDATE tx SET type=?, category=COALESCE(?, category), review=0 WHERE id=?", arrayOf(type, category, tx.id))

    /** Replace a transaction's fields with a fresh (e.g. AI) reading of the same message. */
    fun applyParsed(tx: Tx, p: Parsed) = writableDatabase.execSQL(
        "UPDATE tx SET type=?, amount=?, currency=?, merchant=?, category=?, conf=?, review=? WHERE id=?",
        arrayOf(p.type, p.amount, p.currency.ifBlank { tx.currency }, p.merchant, p.category, p.conf, if (p.review) 1 else 0, tx.id))

    fun isBlocked(m: String): Boolean = m.isNotBlank() && readableDatabase.rawQuery("SELECT 1 FROM merchant_block WHERE merchant=?", arrayOf(m.lowercase())).use { it.moveToFirst() }

    /** User said "never count this merchant": remember it, then drop its existing rows. */
    fun block(tx: Tx) {
        if (tx.merchant.isBlank()) { delete(tx); return }
        writableDatabase.insertWithOnConflict("merchant_block", null, ContentValues().apply { put("merchant", tx.merchant.lowercase()) }, SQLiteDatabase.CONFLICT_REPLACE)
        writableDatabase.execSQL("DELETE FROM tx WHERE lower(merchant)=?", arrayOf(tx.merchant.lowercase()))
    }

    fun updateTx(tx: Tx, merchant: String, amount: Double) =
        writableDatabase.execSQL("UPDATE tx SET merchant=?, amount=?, review=0 WHERE id=?", arrayOf(merchant, amount, tx.id))

    /** Move [amount2] of this transaction into a new one with another category. */
    fun split(tx: Tx, amount2: Double, cat2: String) {
        if (amount2 <= 0 || amount2 >= tx.amount) return
        writableDatabase.execSQL("UPDATE tx SET amount=amount-? WHERE id=?", arrayOf(amount2, tx.id))
        addManual(tx.date, tx.merchant, amount2, tx.currency, cat2, tx.type, tx.bank, tx.card, tx.method)
    }

    fun addManual(date: Long, merchant: String, amount: Double, currency: String, cat: String, type: String = "expense",
                  bank: String = "", card: String = "", method: String = "") {
        writableDatabase.insert("tx", null, ContentValues().apply {
            put("sms_id", -System.nanoTime()); put("date", date); put("type", type); put("amount", amount); put("currency", currency)
            put("merchant", merchant); put("category", cat); put("source", "manual"); put("body", "")
            put("review", 0); put("bank", bank); put("card", card); put("method", method)
        })
    }

    fun all(): List<Tx> = txBetween(0, Long.MAX_VALUE)

    fun restore(list: List<Tx>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (t in list) db.insertWithOnConflict("tx", null, ContentValues().apply {
                put("sms_id", t.smsId); put("date", t.date); put("type", t.type); put("amount", t.amount); put("currency", t.currency)
                put("merchant", t.merchant); put("category", t.category); put("source", t.source); put("body", t.body)
                put("review", if (t.review) 1 else 0); put("conf", t.conf); put("bank", t.bank); put("card", t.card); put("method", t.method)
            }, SQLiteDatabase.CONFLICT_IGNORE)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun budgets(): Map<String, Double> = readableDatabase.rawQuery("SELECT k,amount FROM budget", null).use { c ->
        buildMap { while (c.moveToNext()) put(c.getString(0), c.getDouble(1)) }
    }

    fun setBudget(k: String, amount: Double) {
        if (amount <= 0) writableDatabase.execSQL("DELETE FROM budget WHERE k=?", arrayOf(k))
        else writableDatabase.insertWithOnConflict("budget", null, ContentValues().apply { put("k", k); put("amount", amount) }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun saveBnpl(smsId: Long, date: Long, merchant: String, amount: Double, currency: String, note: String) {
        writableDatabase.insertWithOnConflict("bnpl", null, ContentValues().apply {
            put("sms_id", smsId); put("date", date); put("merchant", merchant); put("amount", amount); put("currency", currency); put("note", note)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** Planned instalments from Tabby/Tamara: shown for information only, never counted. */
    fun bnpl(): List<Array<String>> = readableDatabase.rawQuery("SELECT date,merchant,amount,currency,note FROM bnpl ORDER BY date DESC LIMIT 30", null).use { c ->
        buildList { while (c.moveToNext()) add(arrayOf(c.getLong(0).toString(), c.getString(1) ?: "", c.getDouble(2).toString(), c.getString(3) ?: "", c.getString(4) ?: "")) }
    }

    /** "This is wrong": the user's answer replaces the reading and is kept as an example for the AI. */
    fun correct(tx: Tx, type: String, amount: Double, merchant: String) {
        writableDatabase.execSQL("UPDATE tx SET type=?, amount=?, merchant=?, review=0, conf=100, verdict='user' WHERE id=?", arrayOf(type, amount, merchant, tx.id))
        if (type == "transfer" && merchant.isNotBlank()) addAlias(merchant)
        remember(tx.id)
    }

    /** Store the current (user-fixed) reading of a transaction as a correction example. */
    fun remember(txId: Long) {
        val t = readableDatabase.rawQuery("SELECT sms_id,date,bank,body,type,amount,currency,merchant,category FROM tx WHERE id=? AND source<>'manual'", arrayOf(txId.toString())).use { c ->
            if (!c.moveToFirst() || c.getString(3).isNullOrBlank()) return
            ContentValues().apply {
                put("sms_id", c.getLong(0)); put("date", c.getLong(1)); put("sender", c.getString(2) ?: ""); put("body", c.getString(3))
                put("answer", org.json.JSONObject().put("type", c.getString(4)).put("amount", c.getDouble(5)).put("currency", c.getString(6))
                    .put("merchant", c.getString(7)).put("category", c.getString(8)).toString())
            }
        }
        writableDatabase.insertWithOnConflict("correction", null, t, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** Latest user corrections, as few-shot examples for the AI prompt (kept short to save tokens). */
    fun correctionExamples(limit: Int = 12): String = readableDatabase.rawQuery("SELECT body,answer FROM correction ORDER BY date DESC LIMIT $limit", null).use { c ->
        buildString { while (c.moveToNext()) append("- \"").append(c.getString(0).take(220).replace('\n', ' ')).append("\" => ").append(c.getString(1)).append('\n') }
    }

    fun isUserFixed(smsId: Long): Boolean = readableDatabase.rawQuery("SELECT 1 FROM tx WHERE sms_id=? AND verdict='user'", arrayOf(smsId.toString())).use { it.moveToFirst() }

    fun correctionCount(): Int = readableDatabase.rawQuery("SELECT count(*) FROM correction", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    fun confirm(tx: Tx) = writableDatabase.execSQL("UPDATE tx SET review=0 WHERE id=?", arrayOf(tx.id))

    fun merchantCategory(m: String): String? {
        if (m.isBlank()) return null
        return readableDatabase.rawQuery("SELECT category FROM merchant_cat WHERE merchant=?", arrayOf(m.lowercase())).use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }

    /** Change one transaction's category and remember it for that merchant. */
    fun setCategory(tx: Tx, cat: String) {
        val db = writableDatabase
        if (tx.merchant.isNotBlank()) {
            db.insertWithOnConflict("merchant_cat", null, ContentValues().apply {
                put("merchant", tx.merchant.lowercase()); put("category", cat)
            }, SQLiteDatabase.CONFLICT_REPLACE)
            db.execSQL("UPDATE tx SET category=? WHERE lower(merchant)=?", arrayOf(cat, tx.merchant.lowercase()))
        }
        db.execSQL("UPDATE tx SET category=?, review=0 WHERE id=?", arrayOf(cat, tx.id))
    }

    /** Forget what was read so everything is parsed again. Merchant->category choices are kept. */
    fun resetParsed() {
        writableDatabase.execSQL("DELETE FROM tx WHERE source<>'manual'"); writableDatabase.execSQL("DELETE FROM seen"); writableDatabase.execSQL("DELETE FROM bnpl")
    }

    fun delete(tx: Tx) = writableDatabase.execSQL("DELETE FROM tx WHERE id=?", arrayOf(tx.id))

    fun txBetween(from: Long, to: Long): List<Tx> = readableDatabase.rawQuery(
        "SELECT id,sms_id,date,type,amount,currency,merchant,category,source,body,review,bank,card,method,conf,verdict,alt,balance FROM tx WHERE date>=? AND date<? ORDER BY date DESC",
        arrayOf(from.toString(), to.toString())
    ).use { c ->
        buildList {
            while (c.moveToNext()) add(
                Tx(c.getLong(0), c.getLong(1), c.getLong(2), c.getString(3), c.getDouble(4), c.getString(5),
                    c.getString(6), c.getString(7), c.getString(8), c.getString(9), c.getInt(10) == 1, c.getString(11) ?: "", c.getString(12) ?: "", c.getString(13) ?: "", c.getInt(14),
                    c.getString(15) ?: "", c.getString(16) ?: "", if (c.isNull(17)) null else c.getDouble(17))
            )
        }
    }
}
