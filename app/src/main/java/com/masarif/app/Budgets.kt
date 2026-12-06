package com.masarif.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import java.text.SimpleDateFormat
import java.util.Locale

object Budgets {
    data class Status(val key: String, val label: String, val spent: Double, val limit: Double) {
        val ratio get() = if (limit > 0) spent / limit else 0.0
    }

    fun region(egypt: Boolean) = if (egypt) "EG" else "SA"
    fun totalKey(egypt: Boolean) = "${region(egypt)}|total|all"
    fun catKey(egypt: Boolean, cat: String) = "${region(egypt)}|cat|$cat"
    fun bankKey(egypt: Boolean, bank: String) = "${region(egypt)}|bank|$bank"

    private fun net(t: Tx) = if (t.type == "refund") -t.amount else t.amount

    /** This month's spend per category and per bank for one region. */
    fun spend(db: Db, egypt: Boolean): Pair<Map<String, Double>, Map<String, Double>> {
        val (f, t) = monthRange(0)
        val tx = db.txBetween(f, t).filter { (it.currency == "EGP") == egypt && it.type != "income" }
        return tx.groupBy { it.category }.mapValues { e -> e.value.sumOf { net(it) } } to
            tx.groupBy { it.bank.ifBlank { "غير معروف" } }.mapValues { e -> e.value.sumOf { net(it) } }
    }

    fun statuses(db: Db, egypt: Boolean): List<Status> {
        val (cats, banks) = spend(db, egypt)
        return db.budgets().mapNotNull { (k, limit) ->
            val p = k.split("|", limit = 3)
            if (p.size < 3 || p[0] != region(egypt) || p[1] == "total") return@mapNotNull null
            Status(k, (if (p[1] == "cat") catIcon(p[2]) + " " else "🏦 ") + p[2], (if (p[1] == "cat") cats[p[2]] else banks[p[2]]) ?: 0.0, limit)
        }.sortedByDescending { it.ratio }
    }

    /** After a sync: one notification the first time a budget passes 80% and again at 100% (per month). */
    fun checkAndNotify(ctx: Context) {
        val db = Db.get(ctx)
        val sp = ctx.getSharedPreferences("alerts", Context.MODE_PRIVATE)
        val month = SimpleDateFormat("yyyyMM", Locale.US).format(System.currentTimeMillis())
        for (egypt in listOf(false, true)) for (s in statuses(db, egypt)) {
            val level = if (s.ratio >= 1.0) 100 else if (s.ratio >= 0.8) 80 else continue
            val flag = "$month|${s.key}|$level"
            if (sp.getBoolean(flag, false)) continue
            sp.edit().putBoolean(flag, true).apply()
            notify(ctx, s.key.hashCode(), if (level == 100) "تعديت الميزانية ⛔" else "قربت تخلص الميزانية ⚠️",
                "${s.label}: ${fmtN(s.spent)} من ${fmtN(s.limit)} (${(s.ratio * 100).toInt()}%)")
        }
    }

    private fun fmtN(v: Double) = String.format(Locale.US, "%,.0f", v)

    private fun notify(ctx: Context, id: Int, title: String, text: String) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("budget", "الميزانيات", NotificationManager.IMPORTANCE_DEFAULT))
        val pi = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        try {
            nm.notify(id, NotificationCompat.Builder(ctx, "budget").setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title).setContentText(text).setContentIntent(pi).setAutoCancel(true).build())
        } catch (_: SecurityException) { /* notification permission not granted */ }
    }
}
