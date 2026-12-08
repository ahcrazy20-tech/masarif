package com.masarif.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

private val rowFmt = SimpleDateFormat("h:mm a", Locale("ar"))
private val dayHeaderFmt = SimpleDateFormat("EEEE d MMMM", Locale("ar"))
private val fullFmt = SimpleDateFormat("d MMMM yyyy • h:mm a", Locale("ar"))

private fun dayKey(t: Long) = Calendar.getInstance().apply { timeInMillis = t }.let { it.get(Calendar.YEAR) * 1000 + it.get(Calendar.DAY_OF_YEAR) }
private fun dayLabel(t: Long): String {
    val k = dayKey(t); val now = System.currentTimeMillis()
    return when (k) { dayKey(now) -> "النهارده"; dayKey(now - 86_400_000L) -> "امبارح"; else -> dayHeaderFmt.format(t) }
}

private fun cumulative(txs: List<Tx>, from: Long, to: Long): List<Float> {
    val day = 86_400_000L
    val n = (((to - from) / day).toInt()).coerceIn(1, 400)
    val per = FloatArray(n)
    txs.filter { Stats.isSpend(it) }.forEach { t -> val i = ((t.date - from) / day).toInt(); if (i in 0 until n) per[i] += Stats.net(t).toFloat() }
    var run = 0f
    val nowIdx = ((System.currentTimeMillis() - from) / day).toInt()
    return per.toList().mapIndexedNotNull { i, v -> run += v; if (i <= nowIdx) run else null }
}

@Composable
fun HomeScreen(
    allTxs: List<Tx>, syncing: Boolean, status: String,
    onSync: () -> Unit, onAction: (Tx?, TxAction) -> Unit,
) {
    val ctx = LocalContext.current
    var selected by remember { mutableStateOf<Tx?>(null) }
    var egypt by remember { mutableStateOf(false) }
    var src by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var typeFilter by remember { mutableStateOf("all") }
    var onlyReview by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Tx?>(null) }
    var prevTxs by remember { mutableStateOf(emptyList<Tx>()) }
    var safe by remember { mutableStateOf<Double?>(null) }
    val (from, to) = PeriodState.range()

    // Egypt (EGP) is kept completely apart from the Saudi/other currencies.
    val regionTxs = allTxs.filter { (it.currency == "EGP") == egypt }
    val sources = regionTxs.map { srcKey(it) }.distinct().sorted()
    val txs = if (src.isEmpty() || src !in sources) regionTxs else regionTxs.filter { srcKey(it) == src }
    val needReview = txs.count { it.review }
    val spent = txs.filter { Stats.isSpend(it) }.sumOf { Stats.net(it) }
    val incomeTxs = txs.filter { it.type == "income" }
    val income = incomeTxs.sumOf { it.amount }
    val transfers = txs.filter { it.type == "transfer" }
    val cur = if (egypt) "EGP" else (txs.firstOrNull { it.currency != "EGP" }?.currency ?: "SAR")

    LaunchedEffect(egypt, PeriodState.kind, PeriodState.offset, PeriodState.from, PeriodState.to, allTxs) {
        withContext(Dispatchers.IO) {
            val db = Db.get(ctx)
            val (pf, pt) = PeriodState.prevRange()
            prevTxs = db.txBetween(pf, pt).filter { (it.currency == "EGP") == egypt }
            safe = if (PeriodState.isCurrentMonth()) Stats.safeToday(db, egypt) else null
        }
    }
    val prevSpent = prevTxs.filter { Stats.isSpend(it) }.sumOf { Stats.net(it) }
    val delta = prevSpent.takeIf { it > 0 }?.let { ((spent - it) / it * 100).toInt() }
    val forecast = if (PeriodState.isCurrentMonth()) Stats.forecast(spent) else null

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { PeriodBar() }
                IconSync(syncing, onSync)
            }
        }
        item { RegionChips(egypt) { egypt = it; src = "" } }
        item {
            Spacer(Modifier.height(10.dp))
            HeroCard("إجمالي المصاريف • " + PeriodState.label(), spent, cur, delta, forecast, safe, income)
            if (income > 0 || transfers.isNotEmpty()) Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (income > 0) AssistChip(onClick = { typeFilter = "income" }, label = { Text("الصافي ${if (income - spent >= 0) "+" else ""}${fmtMoney(income - spent)} $cur") })
                if (transfers.isNotEmpty()) AssistChip(onClick = { typeFilter = "transfer" }, label = { Text("🔁 ${transfers.size} تحويل داخلي (مش محسوب)") })
            }
            if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
        }

        // auto insights, computed locally (no AI, no tokens)
        val cards = insightCards(txs, spent, income, cur)
        if (cards.isNotEmpty()) item {
            Row(Modifier.padding(top = 12.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                cards.forEach { (t, d) ->
                    Column(Modifier.width(190.dp).clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(14.dp)) {
                        Text(t, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(d, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }

        val curSeries = cumulative(txs, from, to)
        if (curSeries.size > 2) item {
            SectionTitle("مسار الصرف (مقارنة بالفترة اللي فاتت)")
            LineChart(curSeries, cumulative(prevTxs, PeriodState.prevRange().first, PeriodState.prevRange().second))
        }

        val cats = txs.filter { Stats.isSpend(it) }.groupBy { it.category }.mapValues { e -> e.value.sumOf { Stats.net(it) } }.toList().filter { it.second > 0 }.sortedByDescending { it.second }
        if (cats.isNotEmpty()) item {
            SectionTitle("الفئات")
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Donut(cats, centerTop = fmtMoney(cats.sumOf { it.second }), centerBottom = cur)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    cats.take(6).forEach { (c, v) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(10.dp).clip(CircleShape).background(catColor(c)))
                            Text(" ${catIcon(c)} $c", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                            Text(fmtMoney(v), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        if (incomeTxs.isNotEmpty()) item {
            SectionTitle("💵 تفاصيل الدخل")
            val max = incomeTxs.groupBy { it.category }.maxOf { e -> e.value.sumOf { it.amount } }.coerceAtLeast(1.0)
            Column(Modifier.clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                incomeTxs.groupBy { it.category }.entries.sortedByDescending { e -> e.value.sumOf { it.amount } }.forEach { (c, list) ->
                    val sum = list.sumOf { it.amount }
                    Row { Text(catIcon(c) + " " + c, Modifier.weight(1f)); Text(fmtMoney(sum) + " $cur", fontWeight = FontWeight.Bold, color = Color(0xFF1B9E6B)) }
                    LinearProgressIndicator(progress = { (sum / max).toFloat() }, Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)), color = Color(0xFF1B9E6B), trackColor = MaterialTheme.colorScheme.surfaceVariant)
                }
                HorizontalDivider()
                Text("المصادر", style = MaterialTheme.typography.labelLarge)
                incomeTxs.groupBy { it.merchant.ifBlank { it.bank.ifBlank { "غير معروف" } } + (if (it.bank.isNotBlank() && it.merchant.isNotBlank()) "  🏦 ${it.bank}" else "") }
                    .entries.sortedByDescending { e -> e.value.sumOf { it.amount } }.take(5).forEach { (k, list) ->
                        Row { Text(k, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis); Text("${list.size}× • " + fmtMoney(list.sumOf { it.amount }), style = MaterialTheme.typography.bodySmall) }
                    }
            }
        }

        item {
            SectionTitle("العمليات")
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("all" to "الكل", "spend" to "مصروفات", "income" to "دخل", "transfer" to "🔁 تحويلات").forEach { (k, l) ->
                    FilterChip(selected = typeFilter == k, onClick = { typeFilter = k }, label = { Text(l) })
                }
            }
            if (sources.size > 1) Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = src.isEmpty(), onClick = { src = "" }, label = { Text("كل المصادر") })
                sources.forEach { s -> FilterChip(selected = src == s, onClick = { src = s }, label = { Text("🏦 $s") }) }
            }
            Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (needReview > 0) FilterChip(selected = onlyReview, onClick = { onlyReview = !onlyReview }, label = { Text("⚠️ للمراجعة ($needReview)") })
                AssistChip(onClick = { adding = true }, label = { Text("➕ إضافة يدوي") })
            }
            OutlinedTextField(query, { query = it }, placeholder = { Text("🔍 دوّر: تاجر، فئة، بنك...") }, singleLine = true,
                shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
        }

        val shown = txs.filter { t ->
            (!onlyReview || t.review) &&
                (typeFilter == "all" || (typeFilter == "spend" && Stats.isSpend(t)) || t.type == typeFilter) &&
                (query.isBlank() || listOf(t.merchant, t.category, t.bank, t.body, t.card).any { it.contains(query.trim(), ignoreCase = true) })
        }
        if (shown.isEmpty()) item { EmptyState("🧾", "مفيش عمليات هنا", "دوس 🔄 فوق علشان يقرا الرسايل، أو ضيف عملية يدوي.") }
        shown.groupBy { dayKey(it.date) }.forEach { (_, day) ->
            item(key = "h" + dayKey(day.first().date)) {
                Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 2.dp).animateItem()) {
                    Text(dayLabel(day.first().date), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(fmtMoney(day.filter { Stats.isSpend(it) }.sumOf { Stats.net(it) }), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            items(day, key = { it.id }) { tx -> Box(Modifier.animateItem()) { TxRow(tx) { selected = tx } } }
        }
    }

    selected?.let { tx -> ReceiptSheet(tx, onDismiss = { selected = null }) { a ->
        if (a == TxAction.OpenEdit) editing = tx else onAction(tx, a)
        selected = null
    } }
    editing?.let { tx -> EditDialog(tx, { editing = null }, { m, a -> onAction(tx, TxAction.Edit(m, a)); editing = null }, { a, c -> onAction(tx, TxAction.Split(a, c)); editing = null }) }
    if (adding) ManualDialog(egypt, { adding = false }) { m, a, c, inc -> onAction(null, TxAction.Add(m, a, c, egypt, inc)); adding = false }
}

/** Small facts worked out on the phone from the numbers on screen. */
private fun insightCards(txs: List<Tx>, spent: Double, income: Double, cur: String): List<Pair<String, String>> {
    val sp = txs.filter { Stats.isSpend(it) && it.type == "expense" }
    if (sp.isEmpty()) return emptyList()
    val out = mutableListOf<Pair<String, String>>()
    sp.maxByOrNull { it.amount }?.let { out += "💸 أغلى عملية" to "${it.merchant.ifBlank { "غير معروف" }} • ${fmtMoney(it.amount)} $cur" }
    sp.groupBy { it.category }.maxByOrNull { e -> e.value.sumOf { it.amount } }?.let { (c, l) ->
        out += "🏆 أكتر فئة" to "${catIcon(c)} $c • ${(l.sumOf { it.amount } / spent.coerceAtLeast(1.0) * 100).toInt()}٪ من الصرف"
    }
    sp.groupBy { Calendar.getInstance().apply { timeInMillis = it.date }.get(Calendar.DAY_OF_WEEK) }.maxByOrNull { e -> e.value.sumOf { it.amount } }?.let { (d, l) ->
        val names = mapOf(1 to "الأحد", 2 to "الاتنين", 3 to "التلات", 4 to "الأربع", 5 to "الخميس", 6 to "الجمعة", 7 to "السبت")
        out += "📆 أكتر يوم صرف" to "${names[d]} • ${fmtMoney(l.sumOf { it.amount })} $cur"
    }
    val days = ((sp.maxOf { it.date } - sp.minOf { it.date }) / 86_400_000L + 1).coerceAtLeast(1)
    out += "📊 متوسط يومي" to "${fmtMoney(spent / days)} $cur"
    sp.groupBy { it.merchant.lowercase() }.filter { it.key.isNotBlank() }.maxByOrNull { it.value.size }?.let { (_, l) ->
        if (l.size >= 3) out += "🔁 التاجر الأكتر تكرار" to "${l.first().merchant} • ${l.size} مرة"
    }
    if (income > 0) out += "💰 نسبة الادخار" to "${((income - spent) / income * 100).toInt()}٪ من الدخل"
    return out
}

@Composable
private fun IconSync(syncing: Boolean, onSync: () -> Unit) {
    if (syncing) CircularProgressIndicator(Modifier.padding(horizontal = 12.dp).size(22.dp), strokeWidth = 2.dp)
    else TextButton(onClick = onSync) { Text("🔄") }
}

@Composable
fun TxRow(tx: Tx, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(vertical = 8.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(tx.category, emoji = if (tx.type == "transfer") "🔁" else catIcon(tx.category))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(tx.merchant.ifBlank { "غير معروف" }, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(buildString {
                append(rowFmt.format(tx.date)); append(" • "); append(tx.category)
                if (tx.bank.isNotBlank() || tx.card.isNotBlank()) append(" • ").append(srcKey(tx))
                if (tx.method.isNotBlank()) append(" • ").append(tx.method)
                if (tx.type == "refund") append(" • مرتجع")
            }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Column(horizontalAlignment = Alignment.End) {
            val plus = tx.type == "income" || tx.type == "refund"
            val xfer = tx.type == "transfer"
            Text((if (xfer) "⇄ " else if (plus) "+" else "-") + fmtMoney2(tx.amount) + " " + tx.currency, fontWeight = FontWeight.Bold,
                color = if (xfer) MaterialTheme.colorScheme.onSurfaceVariant else if (plus) Color(0xFF1B9E6B) else MaterialTheme.colorScheme.onSurface)
            if (tx.review) Text("⚠️ راجع", style = MaterialTheme.typography.labelSmall, color = Color(0xFFB7791F))
        }
    }
}

fun fmtMoney2(v: Double) = String.format(Locale.US, "%,.2f", v).removeSuffix(".00")

/** Receipt-style detail sheet with every action for one transaction. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReceiptSheet(tx: Tx, onDismiss: () -> Unit, onAction: (TxAction) -> Unit) {
    var showSms by remember { mutableStateOf(false) }
    var pickCat by remember { mutableStateOf(false) }
    var wrong by remember { mutableStateOf(false) }
    if (wrong) WrongDialog(tx, { wrong = false }) { t, a, m -> wrong = false; onAction(TxAction.Correct(t, a, m)) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Avatar(tx.category, 64.dp)
            Spacer(Modifier.height(8.dp))
            Text(tx.merchant.ifBlank { "غير معروف" }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text((if (tx.type == "transfer") "⇄ " else if (tx.type == "expense") "-" else "+") + fmtMoney2(tx.amount) + " " + tx.currency, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold,
                color = if (tx.type == "expense") MaterialTheme.colorScheme.onSurface else if (tx.type == "transfer") MaterialTheme.colorScheme.onSurfaceVariant else Color(0xFF1B9E6B))
            Text(when (tx.type) { "refund" -> "مرتجع"; "income" -> "دخل"; "transfer" -> "تحويل بين حساباتك (مش محسوب)"; else -> "مصروف" }, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(14.dp)); DashedDivider(); Spacer(Modifier.height(10.dp))
            @Composable fun row(k: String, v: String) { if (v.isNotBlank()) Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) { Text(k, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant); Text(v, fontWeight = FontWeight.SemiBold) } }
            row("التاريخ", fullFmt.format(tx.date))
            row("الفئة", catIcon(tx.category) + " " + tx.category)
            row("البنك", tx.bank)
            row("الكارت", if (tx.card.isNotBlank()) "•• ${tx.card}" else "")
            row("طريقة الدفع", tx.method)
            row("اتقرت بواسطة", when (tx.source) { "ai" -> "AI"; "manual" -> "يدوي"; else -> "قواعد" })
            if (tx.source != "manual") row("درجة الثقة", "${tx.conf}٪" + if (tx.conf < 70) " ⚠️" else "")
            row("المراجعة", when (tx.verdict) {
                "agree" -> "✅ Gemini و Groq متفقين"; "tiebreak" -> "⚖️ اختلفوا والقواعد حسمت"; "disagree" -> "⚠️ الموديلين مختلفين"
                "single" -> "موديل واحد بس"; "user" -> "✍️ إنت صححتها"; else -> "" })
            if (tx.alt.isNotBlank() && tx.verdict != "agree") row("الرأي التاني", tx.alt)
            Spacer(Modifier.height(10.dp)); DashedDivider(); Spacer(Modifier.height(10.dp))
            if (tx.review) Button(onClick = { onAction(TxAction.Confirm) }, modifier = Modifier.fillMaxWidth()) { Text("✓ البيانات صح") }
            if (tx.type == "transfer") Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { onAction(TxAction.SetType("expense")) }, Modifier.weight(1f)) { Text("ده مصروف") }
                OutlinedButton(onClick = { onAction(TxAction.SetType("income")) }, Modifier.weight(1f)) { Text("ده دخل") }
            } else OutlinedButton(onClick = { onAction(TxAction.SetType("transfer")) }, Modifier.fillMaxWidth()) { Text("🔁 ده تحويل بين حساباتي") }
            if (tx.body.isNotBlank() && tx.source != "manual") Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { onAction(TxAction.Verify) }, Modifier.weight(1f)) { Text("🤖 تحقق بالـ AI") }
                OutlinedButton(onClick = { wrong = true }, Modifier.weight(1f)) { Text("❌ ده غلط") }
            }
            if (tx.type != "transfer") Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { pickCat = !pickCat }, Modifier.weight(1f)) { Text("🏷 الفئة") }
                OutlinedButton(onClick = { onAction(TxAction.OpenEdit) }, Modifier.weight(1f)) { Text("✏️ تعديل") }
            }
            if (pickCat) Column(Modifier.fillMaxWidth()) { Text("هتتطبق على كل عمليات التاجر ده:", style = MaterialTheme.typography.labelMedium); CategoryPicker(tx.category, { onAction(TxAction.Category(it)) }, if (tx.type == "income") INCOME_CATEGORIES else CATEGORIES) }
            if (tx.body.isNotBlank()) TextButton(onClick = { showSms = !showSms }) { Text(if (showSms) "إخفاء نص الرسالة" else "عرض نص الرسالة") }
            if (showSms) Text(tx.body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { onAction(TxAction.Delete) }, Modifier.weight(1f)) { Text("🗑 امسح", color = Color(0xFFB3261E)) }
                if (tx.merchant.isNotBlank()) TextButton(onClick = { onAction(TxAction.Block) }, Modifier.weight(1f)) { Text("🚫 تجاهل التاجر", color = Color(0xFFB3261E)) }
            }
        }
    }
}

/** "This is wrong": the user gives the right reading; it is saved and taught to the AI as an example. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WrongDialog(tx: Tx, onDismiss: () -> Unit, onSave: (String, Double, String) -> Unit) {
    var type by remember { mutableStateOf(tx.type) }
    var amount by remember { mutableStateOf(fmtMoney2(tx.amount).replace(",", "")) }
    var merchant by remember { mutableStateOf(tx.merchant) }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text("إيه الصح؟") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("تصحيحك بيتحفظ والـ AI بيتعلم منه في الرسايل الشبهها.", style = MaterialTheme.typography.bodySmall)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("expense" to "مصروف", "income" to "دخل", "refund" to "مرتجع", "transfer" to "تحويل لحسابي").forEach { (k, l) ->
                        FilterChip(selected = type == k, onClick = { type = k }, label = { Text(l) })
                    }
                }
                OutlinedTextField(amount, { amount = it.filter { c -> c.isDigit() || c == '.' } }, label = { Text("المبلغ") }, singleLine = true,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal))
                OutlinedTextField(merchant, { merchant = it }, label = { Text("التاجر / الجهة") }, singleLine = true)
            }
        },
        confirmButton = { TextButton(enabled = amount.toDoubleOrNull() != null, onClick = { onSave(type, amount.toDouble(), merchant.trim()) }) { Text("احفظ التصحيح") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } })
}
