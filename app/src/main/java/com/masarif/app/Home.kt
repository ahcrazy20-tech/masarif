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

@Composable
fun HomeScreen(
    allTxs: List<Tx>, monthOffset: Int, setMonth: (Int) -> Unit, syncing: Boolean, status: String,
    onSync: () -> Unit, onAction: (Tx?, TxAction) -> Unit,
) {
    val ctx = LocalContext.current
    var selected by remember { mutableStateOf<Tx?>(null) }
    var egypt by remember { mutableStateOf(false) }
    var src by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var onlyReview by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Tx?>(null) }
    var prevSpent by remember { mutableStateOf<Double?>(null) }
    var safe by remember { mutableStateOf<Double?>(null) }

    // Egypt (EGP) is kept completely apart from the Saudi/other currencies.
    val regionTxs = allTxs.filter { (it.currency == "EGP") == egypt }
    val sources = regionTxs.map { srcKey(it) }.distinct().sorted()
    val txs = if (src.isEmpty() || src !in sources) regionTxs else regionTxs.filter { srcKey(it) == src }
    val needReview = txs.count { it.review }
    val spent = txs.filter { it.type != "income" }.sumOf { Stats.net(it) }
    val income = txs.filter { it.type == "income" }.sumOf { it.amount }
    val cur = if (egypt) "EGP" else (txs.firstOrNull { it.currency != "EGP" }?.currency ?: "SAR")
    val monthName = remember(monthOffset) { SimpleDateFormat("MMMM yyyy", Locale("ar")).format(monthRange(monthOffset).first) }

    LaunchedEffect(egypt, monthOffset, allTxs) {
        withContext(Dispatchers.IO) {
            val db = Db.get(ctx)
            prevSpent = Stats.spent(db, egypt, monthOffset - 1)
            safe = if (monthOffset == 0) Stats.safeToday(db, egypt) else null
        }
    }
    val delta = prevSpent?.takeIf { it > 0 }?.let { ((spent - it) / it * 100).toInt() }
    val forecast = if (monthOffset == 0) Stats.forecast(spent) else null

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                TextButton(onClick = { setMonth(monthOffset - 1) }) { Text("‹") }
                Text(monthName, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                TextButton(onClick = { setMonth(monthOffset + 1) }, enabled = monthOffset < 0) { Text("›") }
                IconSync(syncing, onSync)
            }
        }
        item { RegionChips(egypt) { egypt = it; src = "" } }
        item {
            Spacer(Modifier.height(10.dp))
            HeroCard("إجمالي المصاريف", spent, cur, delta, forecast, safe, income)
            if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
        }

        val cats = txs.filter { it.type != "income" }.groupBy { it.category }.mapValues { e -> e.value.sumOf { Stats.net(it) } }.toList().filter { it.second > 0 }.sortedByDescending { it.second }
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

        item {
            SectionTitle("العمليات")
            if (sources.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = src.isEmpty(), onClick = { src = "" }, label = { Text("كل المصادر") })
                sources.forEach { s -> FilterChip(selected = src == s, onClick = { src = s }, label = { Text("🏦 $s") }) }
            }
            Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (needReview > 0) FilterChip(selected = onlyReview, onClick = { onlyReview = !onlyReview }, label = { Text("⚠️ للمراجعة ($needReview)") })
                AssistChip(onClick = { adding = true }, label = { Text("➕ مصروف يدوي") })
            }
            OutlinedTextField(query, { query = it }, placeholder = { Text("🔍 دوّر: تاجر، فئة، بنك...") }, singleLine = true,
                shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
        }

        val shown = txs.filter { t -> (!onlyReview || t.review) && (query.isBlank() || listOf(t.merchant, t.category, t.bank, t.body, t.card).any { it.contains(query.trim(), ignoreCase = true) }) }
        if (shown.isEmpty()) item { EmptyState("🧾", "مفيش عمليات هنا", "دوس 🔄 فوق علشان يقرا الرسايل، أو ضيف مصروف يدوي.") }
        shown.groupBy { dayKey(it.date) }.forEach { (_, day) ->
            item(key = "h" + dayKey(day.first().date)) {
                Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 2.dp)) {
                    Text(dayLabel(day.first().date), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(fmtMoney(day.filter { it.type != "income" }.sumOf { Stats.net(it) }), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            items(day, key = { it.id }) { tx -> TxRow(tx) { selected = tx } }
        }
    }

    selected?.let { tx -> ReceiptSheet(tx, onDismiss = { selected = null }) { a ->
        if (a == TxAction.OpenEdit) editing = tx else onAction(tx, a)
        selected = null
    } }
    editing?.let { tx -> EditDialog(tx, { editing = null }, { m, a -> onAction(tx, TxAction.Edit(m, a)); editing = null }, { a, c -> onAction(tx, TxAction.Split(a, c)); editing = null }) }
    if (adding) ManualDialog(egypt, { adding = false }) { m, a, c -> onAction(null, TxAction.Add(m, a, c, egypt)); adding = false }
}

@Composable
private fun IconSync(syncing: Boolean, onSync: () -> Unit) {
    if (syncing) CircularProgressIndicator(Modifier.padding(horizontal = 12.dp).size(22.dp), strokeWidth = 2.dp)
    else TextButton(onClick = onSync) { Text("🔄") }
}

@Composable
fun TxRow(tx: Tx, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(vertical = 8.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(tx.category)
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
            val plus = tx.type != "expense"
            Text((if (plus) "+" else "-") + fmtMoney2(tx.amount) + " " + tx.currency, fontWeight = FontWeight.Bold,
                color = if (plus) Color(0xFF1B9E6B) else MaterialTheme.colorScheme.onSurface)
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
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Avatar(tx.category, 64.dp)
            Spacer(Modifier.height(8.dp))
            Text(tx.merchant.ifBlank { "غير معروف" }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text((if (tx.type == "expense") "-" else "+") + fmtMoney2(tx.amount) + " " + tx.currency, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold,
                color = if (tx.type == "expense") MaterialTheme.colorScheme.onSurface else Color(0xFF1B9E6B))
            if (tx.type == "refund") Text("مرتجع", color = Color(0xFF1B9E6B))
            Spacer(Modifier.height(14.dp)); DashedDivider(); Spacer(Modifier.height(10.dp))
            @Composable fun row(k: String, v: String) { if (v.isNotBlank()) Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) { Text(k, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant); Text(v, fontWeight = FontWeight.SemiBold) } }
            row("التاريخ", fullFmt.format(tx.date))
            row("الفئة", catIcon(tx.category) + " " + tx.category)
            row("البنك", tx.bank)
            row("الكارت", if (tx.card.isNotBlank()) "•• ${tx.card}" else "")
            row("طريقة الدفع", tx.method)
            row("اتقرت بواسطة", when (tx.source) { "ai" -> "AI"; "manual" -> "يدوي"; else -> "قواعد" })
            Spacer(Modifier.height(10.dp)); DashedDivider(); Spacer(Modifier.height(10.dp))
            if (tx.review) Button(onClick = { onAction(TxAction.Confirm) }, modifier = Modifier.fillMaxWidth()) { Text("✓ البيانات صح") }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { pickCat = !pickCat }, Modifier.weight(1f)) { Text("🏷 الفئة") }
                OutlinedButton(onClick = { onAction(TxAction.OpenEdit) }, Modifier.weight(1f)) { Text("✏️ تعديل") }
            }
            if (pickCat) Column(Modifier.fillMaxWidth()) { Text("هتتطبق على كل عمليات التاجر ده:", style = MaterialTheme.typography.labelMedium); CategoryPicker(tx.category) { onAction(TxAction.Category(it)) } }
            if (tx.body.isNotBlank()) TextButton(onClick = { showSms = !showSms }) { Text(if (showSms) "إخفاء نص الرسالة" else "عرض نص الرسالة") }
            if (showSms) Text(tx.body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { onAction(TxAction.Delete) }, Modifier.weight(1f)) { Text("🗑 امسح", color = Color(0xFFB3261E)) }
                if (tx.merchant.isNotBlank()) TextButton(onClick = { onAction(TxAction.Block) }, Modifier.weight(1f)) { Text("🚫 تجاهل التاجر", color = Color(0xFFB3261E)) }
            }
        }
    }
}
