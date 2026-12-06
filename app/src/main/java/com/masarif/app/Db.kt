package com.masarif.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class Db private constructor(ctx: Context) : SQLiteOpenHelper(ctx, "masarif.db", null, 3) {
    companion object {
        @Volatile private var inst: Db? = null
        fun get(ctx: Context) = inst ?: synchronized(this) { inst ?: Db(ctx.applicationContext).also { inst = it } }
    }

    override fun onCreate(db: SQLiteDatabase) {
        // Every SMS we looked at, so it is never parsed (or sent to AI) twice.
        db.execSQL("CREATE TABLE seen(sms_id INTEGER PRIMARY KEY, status TEXT NOT NULL)")
        db.execSQL(
            """CREATE TABLE tx(id INTEGER PRIMARY KEY AUTOINCREMENT, sms_id INTEGER UNIQUE, date INTEGER,
               type TEXT, amount REAL, currency TEXT, merchant TEXT, category TEXT, source TEXT, body TEXT, review INTEGER DEFAULT 0, bank TEXT DEFAULT '', card TEXT DEFAULT '', method TEXT DEFAULT '')"""
        )
        // Remembers the category the user chose for a merchant.
        db.execSQL("CREATE TABLE merchant_cat(merchant TEXT PRIMARY KEY, category TEXT)")
    }

    override fun onUpgrade(db: SQLiteDatabase, o: Int, n: Int) {
        if (o < 2) db.execSQL("ALTER TABLE tx ADD COLUMN review INTEGER DEFAULT 0")
        if (o < 3) for (c in listOf("bank", "card", "method")) db.execSQL("ALTER TABLE tx ADD COLUMN $c TEXT DEFAULT ''")
    }

    fun seenIds(): Set<Long> = readableDatabase.rawQuery("SELECT sms_id FROM seen", null).use { c ->
        buildSet { while (c.moveToNext()) add(c.getLong(0)) }
    }

    fun markSeen(id: Long, status: String) {
        writableDatabase.insertWithOnConflict("seen", null, ContentValues().apply {
            put("sms_id", id); put("status", status)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun save(sms: Sms, p: Parsed, source: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (p.type == "expense" || p.type == "income" || p.type == "refund") {
                if (isDuplicate(db, sms, p)) { markSeen(sms.id, "dup"); db.setTransactionSuccessful(); return }
                val cat = merchantCategory(p.merchant) ?: p.category
                db.insertWithOnConflict("tx", null, ContentValues().apply {
                    put("sms_id", sms.id); put("date", sms.date); put("type", p.type)
                    put("amount", p.amount); put("currency", p.currency); put("merchant", p.merchant)
                    put("category", cat); put("source", source); put("body", sms.body); put("review", if (p.review) 1 else 0)
                    put("bank", p.bank); put("card", p.card); put("method", p.method)
                }, SQLiteDatabase.CONFLICT_IGNORE)
            }
            markSeen(sms.id, if (p.type == "ignore") "ignored" else source)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    /** Same type/amount/currency within 10 minutes and the same (or an unknown) merchant = the same purchase reported twice. */
    private fun isDuplicate(db: SQLiteDatabase, sms: Sms, p: Parsed): Boolean = db.rawQuery(
        "SELECT 1 FROM tx WHERE type=? AND currency=? AND abs(amount-?)<0.005 AND abs(date-?)<=600000 AND (lower(merchant)=? OR merchant='' OR ?='') LIMIT 1",
        arrayOf(p.type, p.currency, p.amount.toString(), sms.date.toString(), p.merchant.lowercase(), p.merchant)
    ).use { it.moveToFirst() }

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
        writableDatabase.execSQL("DELETE FROM tx"); writableDatabase.execSQL("DELETE FROM seen")
    }

    fun delete(tx: Tx) = writableDatabase.execSQL("DELETE FROM tx WHERE id=?", arrayOf(tx.id))

    fun txBetween(from: Long, to: Long): List<Tx> = readableDatabase.rawQuery(
        "SELECT id,sms_id,date,type,amount,currency,merchant,category,source,body,review,bank,card,method FROM tx WHERE date>=? AND date<? ORDER BY date DESC",
        arrayOf(from.toString(), to.toString())
    ).use { c ->
        buildList {
            while (c.moveToNext()) add(
                Tx(c.getLong(0), c.getLong(1), c.getLong(2), c.getString(3), c.getDouble(4), c.getString(5),
                    c.getString(6), c.getString(7), c.getString(8), c.getString(9), c.getInt(10) == 1, c.getString(11) ?: "", c.getString(12) ?: "", c.getString(13) ?: "")
            )
        }
    }
}
