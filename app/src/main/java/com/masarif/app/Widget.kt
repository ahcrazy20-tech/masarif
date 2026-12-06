package com.masarif.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import java.util.Locale

class MasarifWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, mgr: AppWidgetManager, ids: IntArray) = Widget.refresh(context)
}

object Widget {
    fun refresh(ctx: Context) {
        val mgr = AppWidgetManager.getInstance(ctx)
        val ids = mgr.getAppWidgetIds(ComponentName(ctx, MasarifWidget::class.java))
        if (ids.isEmpty()) return
        val (f, t) = monthRange(0)
        val sar = Db.get(ctx).txBetween(f, t).filter { it.currency != "EGP" && it.type != "income" }
        val total = sar.sumOf { if (it.type == "refund") -it.amount else it.amount }
        val rv = RemoteViews(ctx.packageName, R.layout.widget)
        rv.setTextViewText(R.id.w_total, String.format(Locale.US, "%,.0f", total) + " SAR")
        val db = Db.get(ctx)
        val sub = buildList {
            Stats.forecast(total)?.let { add("توقع " + String.format(Locale.US, "%,.0f", it)) }
            Stats.safeToday(db, false)?.let { add("النهارده " + String.format(Locale.US, "%,.0f", it)) }
        }.joinToString(" • ")
        rv.setTextViewText(R.id.w_sub, sub)
        rv.setOnClickPendingIntent(R.id.root, PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        mgr.updateAppWidget(ids, rv)
    }
}
