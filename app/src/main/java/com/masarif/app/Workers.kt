package com.masarif.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import java.util.Calendar

object Notif {
    fun post(ctx: Context, channel: String, channelName: String, id: Int, title: String, text: String) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(channel, channelName, NotificationManager.IMPORTANCE_DEFAULT))
        val pi = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        try {
            nm.notify(id, NotificationCompat.Builder(ctx, channel).setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle(title)
                .setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text)).setContentIntent(pi).setAutoCancel(true).build())
        } catch (_: SecurityException) { /* no notification permission */ }
    }
}

/** Runs about twice a day: bill reminders, auto-rolling paid bills, Friday weekly summary, widget refresh. */
class DailyWorker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        val c = applicationContext
        val db = Db.get(c)
        val day = 86_400_000L
        BillsRepo.advance(db)
        val now = System.currentTimeMillis()
        BillsRepo.list(db).filter { it.status == "active" }.forEach { b ->
            val daysLeft = Math.floor((b.nextDue - now) / day.toDouble()).toInt() + 1
            if (daysLeft in 0..b.remindDays && b.lastRemind != b.nextDue) {
                Notif.post(c, "bills", "الفواتير", b.id.toInt() + 5000, "🧾 ${b.name} قربت",
                    "${fmtMoney2(b.amount)} ${b.currency} " + when (daysLeft) { 0 -> "النهارده"; 1 -> "بكرة"; else -> "بعد $daysLeft يوم" })
                BillsRepo.markReminded(db, b)
            }
        }
        val cal = Calendar.getInstance()
        val flags = c.getSharedPreferences("alerts", Context.MODE_PRIVATE)
        val weekKey = "week_" + cal.get(Calendar.YEAR) + "_" + cal.get(Calendar.WEEK_OF_YEAR)
        if (Prefs(c).weekly && cal.get(Calendar.DAY_OF_WEEK) == Calendar.FRIDAY && !flags.getBoolean(weekKey, false)) {
            val tx = db.txBetween(now - 14 * day, now).filter { it.currency != "EGP" && it.type != "income" }
            val thisWeek = tx.filter { it.date >= now - 7 * day }
            val last = tx.filter { it.date < now - 7 * day }.sumOf { Stats.net(it) }
            val sum = thisWeek.sumOf { Stats.net(it) }
            if (thisWeek.isNotEmpty()) {
                val top = thisWeek.groupBy { it.category }.maxByOrNull { e -> e.value.sumOf { Stats.net(it) } }?.key ?: ""
                val cmp = if (last > 0) " (" + (if (sum >= last) "▲ " else "▼ ") + kotlin.math.abs(((sum - last) / last * 100).toInt()) + "٪ عن الأسبوع اللي فات)" else ""
                Notif.post(c, "weekly", "الملخص الأسبوعي", 9001, "📅 ملخص أسبوعك", "صرفت ${fmtMoney(sum)} SAR$cmp. أكتر فئة: ${catIcon(top)} $top")
                flags.edit().putBoolean(weekKey, true).apply()
            }
        }
        if (Prefs(c).quickAdd) QuickAdd.post(c)
        Widget.refresh(c)
        return Result.success()
    }
}

/** Persistent notification with a text box: type "قهوة 15" and it is added as a manual expense. */
object QuickAdd {
    fun post(ctx: Context) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("quick", "إضافة سريعة", NotificationManager.IMPORTANCE_LOW))
        val ri = RemoteInput.Builder("text").setLabel("مثلًا: قهوة 15").build()
        val pi = PendingIntent.getBroadcast(ctx, 1, Intent(ctx, QuickAddReceiver::class.java), PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val action = NotificationCompat.Action.Builder(0, "➕ أضف مصروف", pi).addRemoteInput(ri).build()
        try {
            nm.notify(9002, NotificationCompat.Builder(ctx, "quick").setSmallIcon(android.R.drawable.ic_input_add).setContentTitle("مصاريفي")
                .setContentText("اكتب: اسم + مبلغ").setOngoing(true).setSilent(true).addAction(action).build())
        } catch (_: SecurityException) { }
    }
    fun cancel(ctx: Context) = (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(9002)
}

class QuickAddReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val text = Rules.normalize(RemoteInput.getResultsFromIntent(intent)?.getCharSequence("text")?.toString() ?: return)
        val m = Regex("(\\d+(?:[.,]\\d+)?)").find(text)
        val amount = m?.value?.replace(',', '.')?.toDoubleOrNull()
        if (amount != null && amount > 0) {
            val name = text.replace(m.value, "").trim()
            Db.get(context).addManual(System.currentTimeMillis(), name, amount, "SAR", Rules.guessCategory(name, name))
            Widget.refresh(context)
        }
        QuickAdd.post(context) // re-arm the input box
    }
}
