package com.masarif.app

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Reads bank/wallet app push notifications (Al Rajhi, SNB, STC Pay, Barq, InstaPay, ...)
 * and feeds them through the exact same pipeline as bank SMS: Rules first, then AI.
 * Only financial-looking apps are considered; OTPs and personal chats are ignored.
 * Everything stays on the phone unless the user enabled AI parsing.
 */
class MasarifNotificationListener : NotificationListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val s = sbn ?: return
        try { handle(s) } catch (_: Exception) {}
    }

    private fun handle(sbn: StatusBarNotification) {
        val ctx = applicationContext
        if (sbn.packageName == ctx.packageName) return
        if (!Prefs(ctx).notifEnabled) return
        val n = sbn.notification ?: return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val extras = n.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val big = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val sub = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()
        val bodyRaw = listOf(title, text, big, sub).filter { it.isNotBlank() }.distinct().joinToString("\n").trim()
        if (bodyRaw.isBlank()) return
        val body = Rules.normalize(bodyRaw)
        if (Rules.isOtp(body)) return
        if (!Rules.mentionsMoney(body)) return
        val pkg = sbn.packageName.lowercase()
        if (pkg in IGNORED_PACKAGES || IGNORED_PREFIXES.any { pkg.startsWith(it) }) return
        val label = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString()
        } catch (_: Exception) { sbn.packageName }
        val sender = label.ifBlank { sbn.packageName }
        if (!isFinancial(pkg, label, body, sender)) return
        // Stable negative id: same notification updated within the same minute dedupes via the seen table,
        // and it can never collide with a real SMS id (positive) or a manual entry.
        val minute = sbn.postTime / 60000L
        val h = sbn.key.hashCode().toLong() xor minute xor (pkg.hashCode().toLong() shl 1)
        val id = -((h and 0x7fffffffL).let { if (it == 0L) 1L else it })
        val sms = Sms(id, sender, body, sbn.postTime)
        scope.launch { try { Sync.processOne(ctx, sms) } catch (_: Exception) {} }
    }

    private fun isFinancial(pkg: String, label: String, body: String, sender: String): Boolean {
        val hayLabel = label.lowercase()
        if (FINANCE_KEYWORDS.any { it in pkg || it in hayLabel }) return true
        if (Rules.meta(sender, body).bank.isNotBlank()) return true
        return false
    }

    companion object {
        private val FINANCE_KEYWORDS = listOf(
            "rajhi", "snb", "alahli", "al ahli", "ncb", "riyad", "bank", "stc", "barq",
            "instapay", "vodafone", "orange", "etisalat", "cib", "nbe", "misr", "qnb",
            "enbd", "adcb", "mashreq", "alinma", "bilad", "jazira", "fransi", "sabb",
            "tamara", "tabby", "wallet", "pay",
            "مصرف", "بنك", "الراجحي", "الأهلي", "الاهلي", "الرياض", "برق", "انستاباي",
            "فودافون", "اورنج", "اتصالات", "مشرق", "الإنماء", "البلاد", "الجزيرة", "الفرنسي", "ساب", "تابي", "تمارا", "محفظة"
        )
        private val IGNORED_PACKAGES = setOf(
            "com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger",
            "com.google.android.apps.messaging", "com.android.mms", "com.samsung.android.messaging"
        )
        private val IGNORED_PREFIXES = listOf(
            "com.android.systemui", "com.google.android.apps.nexuslauncher",
            "com.miui.home", "com.sec.android.app.launcher"
        )
    }
}
