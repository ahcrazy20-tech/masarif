package com.masarif.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Locale

/** Reconciliation: what is counted, what is excluded and why, for the selected period. */
@Composable
fun AuditDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val db = remember { Db.get(ctx) }
    var txs by remember { mutableStateOf(emptyList<Tx>()) }
    LaunchedEffect(PeriodState.kind, PeriodState.offset, PeriodState.from, PeriodState.to) {
        txs = withContext(Dispatchers.IO) { PeriodState.range().let { (f, t) -> db.txBetween(f, t) } }
    }
    val fmt = remember { SimpleDateFormat("d/M HH:mm", Locale("ar")) }
    fun m(v: Double) = String.format(Locale.US, "%,.2f", v)
    AlertDialog(onDismissRequest = onDismiss, confirmButton = { TextButton(onClick = onDismiss) { Text("تمام") } },
        title = { Text("🔎 مراجعة الحسابات") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PeriodBar()
                if (txs.isEmpty()) Text("مفيش عمليات في الفترة دي")
                txs.groupBy { it.currency }.forEach { (cur, list) ->
                    val exp = list.filter { it.type == "expense" }; val ref = list.filter { it.type == "refund" }
                    val inc = list.filter { it.type == "income" }; val tr = list.filter { it.type == "transfer" }
                    Text("— $cur —", fontWeight = FontWeight.Bold)
                    Text("✅ مصروف محسوب: ${m(exp.sumOf { it.amount } - ref.sumOf { it.amount })} (${exp.size} عملية، مرتجعات ${m(ref.sumOf { it.amount })})")
                    Text("✅ دخل محسوب: ${m(inc.sumOf { it.amount })} (${inc.size})")
                    Text("🚫 تحويلات/سداد بطاقات مستبعدة: ${m(tr.sumOf { it.amount })} (${tr.size})")
                    Text("⚠️ محتاجة مراجعة: ${list.count { it.review }}")
                    Text("حسب البنك/الكارت:", fontWeight = FontWeight.SemiBold)
                    exp.groupBy { srcKey(it) }.mapValues { e -> e.value.sumOf { it.amount } }.toList().sortedByDescending { it.second }
                        .forEach { Text("  ${it.first}: ${m(it.second)}") }
                    Text("أكبر ٢٠ مصروف:", fontWeight = FontWeight.SemiBold)
                    exp.sortedByDescending { it.amount }.take(20).forEach {
                        Text("  ${m(it.amount)} • ${it.merchant.ifBlank { "؟" }} • ${it.bank} ${it.card} • ${fmt.format(it.date)} • ${it.source} ${it.conf}٪", style = MaterialTheme.typography.bodySmall)
                    }
                    val dup = exp.groupBy { it.amount }.values.filter { g -> g.size > 1 && g.maxOf { it.date } - g.minOf { it.date } <= 86_400_000L }.flatten().sortedBy { it.amount }
                    if (dup.isNotEmpty()) {
                        Text("🔁 ممكن تكون مكررة (نفس المبلغ في يوم واحد):", fontWeight = FontWeight.SemiBold)
                        dup.take(20).forEach { Text("  ${m(it.amount)} • ${it.merchant.ifBlank { "؟" }} • ${it.bank} • ${fmt.format(it.date)}", style = MaterialTheme.typography.bodySmall) }
                    }
                    if (tr.isNotEmpty()) {
                        Text("المستبعد (تحويلات):", fontWeight = FontWeight.SemiBold)
                        tr.sortedByDescending { it.amount }.take(10).forEach { Text("  ${m(it.amount)} • ${it.merchant.ifBlank { "؟" }} • ${it.bank} • ${fmt.format(it.date)}", style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
        })
}
