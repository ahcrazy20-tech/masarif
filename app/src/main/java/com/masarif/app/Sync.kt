package com.masarif.app

import android.content.Context
import android.provider.Telephony
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

object Sync {
    private const val BATCH = 30

    /** delaySec gives the system time to store a just-received SMS in the inbox. */
    fun enqueue(ctx: Context, delaySec: Long = 0) {
        WorkManager.getInstance(ctx).enqueueUniqueWork(
            "sync", ExistingWorkPolicy.APPEND_OR_REPLACE,
            OneTimeWorkRequestBuilder<SyncWorker>().setInitialDelay(delaySec, TimeUnit.SECONDS).build()
        )
    }

    /** Confidence for an AI answer: it must be backed by the SMS text itself (amount and merchant really appear in it). */
    fun scored(p: Parsed, sms: Sms): Parsed {
        if (p.type == "ignore") return p
        val plain = java.math.BigDecimal.valueOf(p.amount).stripTrailingZeros().toPlainString()
        val body = sms.body.replace(",", "")
        var c = 70
        if (body.contains(plain) || body.contains("$plain.00")) c += 18 else c -= 25
        if (p.merchant.isBlank()) c -= 25 else if (sms.body.contains(p.merchant, ignoreCase = true)) c += 10
        if (p.amount >= 10_000) c -= 15
        c = c.coerceIn(0, 100)
        return p.copy(conf = c, review = c < 70)
    }

    internal fun withMeta(p: Parsed, sms: Sms): Parsed =
        Rules.meta(sms.sender, sms.body).let {
            // AI sometimes leaves the currency empty: Egyptian banks mean EGP, everything else SAR.
            val cur = p.currency.ifBlank { if (Rules.isEgyptBank(it.bank)) "EGP" else "SAR" }
            p.copy(bank = it.bank, card = it.card, method = it.method, currency = cur)
        }

    fun readInbox(ctx: Context, since: Long): List<Sms> {
        val out = ArrayList<Sms>()
        ctx.contentResolver.query(
            Telephony.Sms.Inbox.CONTENT_URI,
            arrayOf(Telephony.Sms._ID, Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
            "${Telephony.Sms.DATE} >= ?", arrayOf(since.toString()), "${Telephony.Sms.DATE} DESC"
        )?.use { c ->
            while (c.moveToNext()) out.add(Sms(c.getLong(0), c.getString(1) ?: "", c.getString(2) ?: "", c.getLong(3)))
        }
        return out
    }

    /** Runs the whole pipeline; returns a short Arabic status line. */
    fun run(ctx: Context): String {
        val db = Db.get(ctx)
        val prefs = Prefs(ctx)
        ctx.getSharedPreferences("masarif_mig", 0).let { m -> if (!m.getBoolean("internal1", false)) { db.reclassifyInternal(); m.edit().putBoolean("internal1", true).apply() } }
        val since = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(prefs.daysBack.toLong())
        val seen = db.seenIds()
        val fresh = readInbox(ctx, since).filter { it.id !in seen }

        var byRules = 0; var skipped = 0
        val forAi = ArrayList<Sms>()
        for (raw in fresh) {
            val sms = raw.copy(body = Rules.normalize(raw.body))
            when {
                Rules.isBnplNotice(sms.sender, sms.body) && !Rules.isOtp(sms.body) -> {
                    // Planned instalments: remember them for the tracker, never count them.
                    Rules.bnplInfo(sms.body)?.let { (store, amt) -> db.saveBnpl(sms.id, sms.date, store, amt, if (Regex("EGP|جنيه").containsMatchIn(sms.body)) "EGP" else "SAR", sms.body.take(120)) }
                    db.markSeen(sms.id, "ignored"); skipped++
                }
                Rules.isPersonalSender(sms.sender) || Rules.isOtp(sms.body) || !Rules.mentionsMoney(sms.body) -> {
                    db.markSeen(sms.id, "ignored"); skipped++
                }
                else -> {
                    val p = Rules.parse(sms.body, sms.sender)
                    if (p != null && !(prefs.fullAi && prefs.useAi && prefs.activeKey.isNotBlank())) { db.save(sms, withMeta(p, sms), "rule"); byRules++ } else forAi.add(sms)
                }
            }
        }

        var byAi = 0
        var err: String? = null
        if (forAi.isNotEmpty()) {
            if (!prefs.useAi || prefs.activeKey.isBlank()) {
                err = "${forAi.size} رسالة محتاجة AI (حط مفتاح الـ AI في الإعدادات)"
            } else {
                for (chunk in forAi.chunked(BATCH)) {
                    try {
                        val res = Ai.parse(prefs.provider, prefs.activeKey, chunk, prefs.geminiModel, prefs.fullAi)
                        chunk.forEachIndexed { i, sms ->
                            res[i]?.let { db.save(sms, withMeta(scored(it, sms), sms), "ai"); byAi++ }
                        }
                    } catch (e: Exception) {
                        err = e.message ?: e.toString(); break
                    }
                }
            }
        }
        val status = "جديد: ${fresh.size} • بالقواعد: $byRules • بالـ AI: $byAi • متجاهَل: $skipped" + (err?.let { "\n⚠️ $it" } ?: "")
        prefs.lastStatus = status
        try { Budgets.checkAndNotify(ctx); Widget.refresh(ctx) } catch (_: Exception) {}
        return status
    }
}

class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        Sync.run(applicationContext)
        return Result.success()
    }
}
