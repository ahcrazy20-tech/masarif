package com.masarif.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Export {
    private fun share(ctx: Context, name: String, mime: String, content: String) {
        val dir = File(ctx.cacheDir, "exports").apply { mkdirs() }
        val f = File(dir, name).apply { writeText(content) }
        val uri = FileProvider.getUriForFile(ctx, "com.masarif.app.files", f)
        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "حفظ / مشاركة").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** UTF-8 with BOM so Excel shows Arabic correctly. */
    fun csv(ctx: Context, txs: List<Tx>) {
        val df = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        fun q(s: String) = "\"" + s.replace("\"", "\"\"") + "\""
        val sb = StringBuilder("﻿").append("التاريخ,النوع,المبلغ,العملة,التاجر,الفئة,البنك,الكارت,طريقة الدفع\n")
        txs.sortedBy { it.date }.forEach {
            sb.append(df.format(Date(it.date))).append(',').append(it.type).append(',').append(it.amount).append(',').append(it.currency).append(',')
                .append(q(it.merchant)).append(',').append(q(it.category)).append(',').append(q(it.bank)).append(',').append(q(it.card)).append(',').append(q(it.method)).append('\n')
        }
        share(ctx, "masarif.csv", "text/csv", sb.toString())
    }

    fun backup(ctx: Context, txs: List<Tx>, budgets: Map<String, Double>) {
        val arr = JSONArray()
        txs.forEach {
            arr.put(JSONObject().put("sms", it.smsId).put("date", it.date).put("type", it.type).put("amount", it.amount).put("cur", it.currency)
                .put("merchant", it.merchant).put("cat", it.category).put("source", it.source).put("body", it.body).put("review", it.review)
                .put("bank", it.bank).put("card", it.card).put("method", it.method))
        }
        val b = JSONObject(); budgets.forEach { (k, v) -> b.put(k, v) }
        share(ctx, "masarif-backup.json", "application/json", JSONObject().put("version", 1).put("tx", arr).put("budgets", b).toString())
    }

    fun restore(ctx: Context, uri: Uri): Int {
        val j = JSONObject(ctx.contentResolver.openInputStream(uri)!!.bufferedReader().readText())
        val arr = j.getJSONArray("tx")
        val list = (0 until arr.length()).map { arr.getJSONObject(it) }.map {
            Tx(0, it.getLong("sms"), it.getLong("date"), it.getString("type"), it.getDouble("amount"), it.getString("cur"), it.getString("merchant"),
                it.getString("cat"), it.getString("source"), it.getString("body"), it.optBoolean("review"), it.optString("bank"), it.optString("card"), it.optString("method"))
        }
        val db = Db.get(ctx)
        db.restore(list)
        j.optJSONObject("budgets")?.let { b -> b.keys().forEach { k -> db.setBudget(k, b.getDouble(k)) } }
        return list.size
    }
}
