package com.masarif.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class Db private constructor(ctx: Context) : SQLiteOpenHelper(ctx, "masarif.db", null, 1) {
    companion object {
        @Volatile private var inst: Db? = null
        fun get(ctx: Context) = inst ?: synchronized(this) { inst ?: Db(ctx.applicationContext).also { inst = it } }
    }

    override fun onCreate(db: SQLiteDatabase) {
        // Every SMS we looked at, so it is never parsed (or sent to AI) twice.
        db.execSQL("CREATE TABLE seen(sms_id INTEGER PRIMARY KEY, status TEXT NOT NULL)")
        db.execSQL(
            """CREATE TABLE tx(id INTEGER PRIMARY KEY AUTOINCREMENT, sms_id INTEGER UNIQUE, date INTEGER,
               type TEXT, amount REAL, currency TEXT, merchant TEXT, category TEXT, source TEXT, body TEXT)"""
        )
        // Remembers the category the user chose for a merchant.
        db.execSQL("CREATE TABLE merchant_cat(merchant TEXT PRIMARY KEY, category TEXT)")
    }

    override fun onUpgrade(db: SQLiteDatabase, o: Int, n: Int) {}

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
            if (p.type == "expense" || p.type == "income") {
                val cat = merchantCategory(p.merchant) ?: p.category
                db.insertWithOnConflict("tx", null, ContentValues().apply {
                    put("sms_id", sms.id); put("date", sms.date); put("type", p.type)
                    put("amount", p.amount); put("currency", p.currency); put("merchant", p.merchant)
                    put("category", cat); put("source", source); put("body", sms.body)
                }, SQLiteDatabase.CONFLICT_IGNORE)
            }
            markSeen(sms.id, if (p.type == "ignore") "ignored" else source)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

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
        db.execSQL("UPDATE tx SET category=? WHERE id=?", arrayOf(cat, tx.id))
    }

    /** Forget what was read so everything is parsed again. Merchant->category choices are kept. */
    fun resetParsed() {
        writableDatabase.execSQL("DELETE FROM tx"); writableDatabase.execSQL("DELETE FROM seen")
    }

    fun delete(tx: Tx) = writableDatabase.execSQL("DELETE FROM tx WHERE id=?", arrayOf(tx.id))

    fun txBetween(from: Long, to: Long): List<Tx> = readableDatabase.rawQuery(
        "SELECT id,sms_id,date,type,amount,currency,merchant,category,source,body FROM tx WHERE date>=? AND date<? ORDER BY date DESC",
        arrayOf(from.toString(), to.toString())
    ).use { c ->
        buildList {
            while (c.moveToNext()) add(
                Tx(c.getLong(0), c.getLong(1), c.getLong(2), c.getString(3), c.getDouble(4), c.getString(5),
                    c.getString(6), c.getString(7), c.getString(8), c.getString(9))
            )
        }
    }
}
