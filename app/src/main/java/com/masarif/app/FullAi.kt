package com.masarif.app

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

/** Sends every financial SMS to the AI once, with the ledger rules; resumable and cached per message. */
object FullAi {
    const val CHUNK = 25
    var running by mutableStateOf(false)
    var done by mutableStateOf(0)
    var total by mutableStateOf(0)
    var msg by mutableStateOf("")
    @Volatile var cancel = false

    private fun candidates(ctx: Context): List<Sms> {
        val db = Db.get(ctx); val prefs = Prefs(ctx)
        val since = System.currentTimeMillis() - java.util.concurrent.TimeUnit.DAYS.toMillis(prefs.daysBack.toLong())
        val done = db.fullDoneIds()
        return Sync.readInbox(ctx, since).filter { it.id !in done }.map { it.copy(body = Rules.normalize(it.body)) }.filter {
            !Rules.isPersonalSender(it.sender) && !Rules.isOtp(it.body) && Rules.mentionsMoney(it.body) && !Rules.isBnplNotice(it.sender, it.body)
        }
    }

    fun estimate(ctx: Context): Pair<Int, Int> = candidates(ctx).size.let { it to (it + CHUNK - 1) / CHUNK }

    suspend fun run(ctx: Context) = withContext(Dispatchers.IO) {
        val db = Db.get(ctx); val prefs = Prefs(ctx)
        if (prefs.activeKey.isBlank()) { msg = "حط مفتاح الـ AI الأول"; return@withContext }
        synchronized(this@FullAi) { if (running) return@withContext; running = true }; cancel = false; msg = ""
        try {
            val list = candidates(ctx)
            total = list.size; done = 0
            var fail = 0
            for (chunk in list.chunked(CHUNK)) {
                if (cancel) { msg = "اتوقف. هتكمل من مكانك"; break }
                try {
                    val res = Sync.crossParse(prefs, db, chunk, full = true)
                    chunk.forEachIndexed { i, sms ->
                        val p = res[i] ?: return@forEachIndexed
                        if (db.isUserFixed(sms.id)) { db.markSeen(sms.id, "full"); return@forEachIndexed }
                        db.deleteBySms(sms.id)
                        if (p.type == "ignore" || p.amount <= 0.0) db.markSeen(sms.id, "ignored")
                        else db.save(sms, p, "ai")
                        db.markSeen(sms.id, "full")
                    }
                    Sync.secondWarn?.let { msg = "⚠️ $it (كمّلت بـ Gemini بس)" }
                    done += chunk.size; fail = 0
                } catch (e: Exception) {
                    fail++; msg = "⚠️ ${e.message ?: e}"
                    if (fail >= 3) { msg += "\nاتوقف. اضغط تاني تكمل من مكانك"; break }
                    delay(10_000); continue
                }
                delay(if (prefs.groqKey.isBlank()) 2_000 else 500)   // Groq calls pace themselves
            }
            if (done >= total && !cancel && fail == 0) msg = "✅ خلص: $done رسالة اتحللت"
        } finally { running = false }
    }
}

@Composable
fun FullAiCard(prefs: Prefs) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var est by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var always by remember { mutableStateOf(prefs.fullAi) }
    Card(Modifier.fillMaxWidth(), shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("🧠 تحليل كامل بالـ AI", style = MaterialTheme.typography.titleMedium)
            Text("كل رسايلك المالية بتتبعت للـ AI مرة واحدة بقواعد الحسابات (تحويلات بين حساباتك، سداد بطاقات، شحن محافظ...). نتيجته بتغلب القواعد، وبيتحفظ لكل رسالة فمفيش حاجة بتتبعت تاني." +
                if (prefs.groqKey.isNotBlank()) " ومعاه Groq بيراجع كل رسالة: لو اتفقوا تتقبل بثقة عالية، ولو اختلفوا تتعلّم ⚠️ للمراجعة." else " ضيف مفتاح Groq المجاني في الإعدادات علشان موديل تاني يراجع وراه.", style = MaterialTheme.typography.bodySmall)
            if (FullAi.running) {
                LinearProgressIndicator(progress = { if (FullAi.total == 0) 0f else FullAi.done / FullAi.total.toFloat() }, Modifier.fillMaxWidth())
                Text("اتحلل ${FullAi.done} من ${FullAi.total} رسالة")
                OutlinedButton(onClick = { FullAi.cancel = true }) { Text("إيقاف") }
            } else {
                est?.let { (n, r) ->
                    Text("هيتحلل $n رسالة في حوالي $r طلب (مع انتظار بين كل طلب).")
                    Button(onClick = { est = null; scope.launch { FullAi.run(ctx) } }, enabled = n > 0) { Text(if (n > 0) "ابدأ" else "كله اتحلل") }
                } ?: Button(onClick = { scope.launch(Dispatchers.IO) { est = FullAi.estimate(ctx) } }) { Text("احسب وابدأ التحليل الكامل") }
                OutlinedButton(onClick = { scope.launch(Dispatchers.IO) { Db.get(ctx).resetFull() } }) { Text("حلّل الكل من الأول") }
            }
            if (FullAi.msg.isNotBlank()) Text(FullAi.msg, style = MaterialTheme.typography.bodySmall)
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("الرسايل الجديدة كمان كلها بالـ AI", Modifier.weight(1f))
                Switch(checked = always, onCheckedChange = { always = it; prefs.fullAi = it })
            }
        }
    }
}
