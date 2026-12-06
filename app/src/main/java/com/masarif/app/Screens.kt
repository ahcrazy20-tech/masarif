package com.masarif.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Locale

private val dayFmt = SimpleDateFormat("d MMM yyyy", Locale("ar"))
private fun money(v: Double) = String.format(Locale.US, "%,.0f", v)

@Composable
fun RegionChips(egypt: Boolean, set: (Boolean) -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    FilterChip(selected = !egypt, onClick = { set(false) }, label = { Text("🇸🇦 السعودية") })
    FilterChip(selected = egypt, onClick = { set(true) }, label = { Text("🇪🇬 مصر (جنيه)") })
}

@Composable
fun Bars(items: List<Pair<String, Double>>, modifier: Modifier = Modifier) {
    val max = (items.maxOfOrNull { it.second } ?: 1.0).coerceAtLeast(1.0)
    Row(modifier.fillMaxWidth().height(150.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
        items.forEach { (label, v) ->
            Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                Text(money(v), style = MaterialTheme.typography.labelSmall)
                val frac by androidx.compose.animation.core.animateFloatAsState((v / max).toFloat().coerceIn(0.02f, 1f), label = "bar")
                Box(Modifier.fillMaxWidth().fillMaxHeight(frac * 0.75f).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.primary))
                Text(label, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
fun InsightsScreen() {
    val ctx = LocalContext.current
    val db = remember { Db.get(ctx) }
    val scope = rememberCoroutineScope()
    var egypt by remember { mutableStateOf(false) }
    var months by remember { mutableStateOf(emptyList<Pair<String, Double>>()) }
    var merchants by remember { mutableStateOf(emptyList<Pair<String, Double>>()) }
    var banks by remember { mutableStateOf(emptyList<Pair<String, Double>>()) }
    var rec by remember { mutableStateOf(emptyList<Recurring.Item>()) }
    var bnpl by remember { mutableStateOf(emptyList<Array<String>>()) }
    var result by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    var cmp by remember { mutableStateOf(emptyList<Triple<String, Double, Double>>()) }
    var daily by remember { mutableStateOf(emptyMap<Int, Double>()) }

    var wk by remember { mutableStateOf(List(7) { 0.0 }) }
    var srcInc by remember { mutableStateOf(emptyList<Pair<String, Double>>()) }
    var mi by remember { mutableStateOf(emptyList<Triple<String, Double, Double>>()) }
    LaunchedEffect(egypt, PeriodState.kind, PeriodState.offset, PeriodState.from, PeriodState.to) {
        withContext(Dispatchers.IO) {
            fun net(t: Tx) = if (t.type == "refund") -t.amount else t.amount
            fun mine(t: Tx) = (t.currency == "EGP") == egypt
            val fmt = SimpleDateFormat("MMM", Locale("ar"))
            val ms = (-5..0).map { off -> val (f, t) = monthRange(off); (fmt.format(f)) to Stats.spentIn(db, egypt, f, t) }
            months = ms
            mi = (-5..0).map { off -> val (f, t) = monthRange(off); Triple(fmt.format(f), Stats.incomeIn(db, egypt, f, t), Stats.spentIn(db, egypt, f, t)) }
            val (f, t) = PeriodState.range(); val (pf, pt) = PeriodState.prevRange()
            val all = db.txBetween(f, t).filter { mine(it) }
            val cur = all.filter { Stats.isSpend(it) }
            merchants = cur.filter { it.merchant.isNotBlank() }.groupBy { it.merchant }.mapValues { e -> e.value.sumOf { net(it) } }.toList().sortedByDescending { it.second }.take(6)
            banks = cur.groupBy { srcKey(it) }.mapValues { e -> e.value.sumOf { net(it) } }.toList().sortedByDescending { it.second }
            srcInc = all.filter { it.type == "income" }.groupBy { it.category.ifBlank { "دخل آخر" } }.mapValues { e -> e.value.sumOf { it.amount } }.toList().sortedByDescending { it.second }
            val w = DoubleArray(7); val cal = java.util.Calendar.getInstance()
            cur.forEach { cal.timeInMillis = it.date; w[(cal.get(java.util.Calendar.DAY_OF_WEEK) + 1) % 7] += net(it) }
            wk = w.toList()
            val a = Stats.byCategoryIn(db, egypt, f, t); val b = Stats.byCategoryIn(db, egypt, pf, pt)
            cmp = (a.keys + b.keys).distinct().map { Triple(it, a[it] ?: 0.0, b[it] ?: 0.0) }.sortedByDescending { it.second + it.third }.take(7)
            daily = if (PeriodState.kind == "month") Stats.daily(db, egypt, f, t) else emptyMap()
            rec = Recurring.detect(db, egypt)
            bnpl = db.bnpl()
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("التحليلات", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        RegionChips(egypt) { egypt = it }
        PeriodBar()
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.padding(16.dp)) { Text("دخل ↔ مصروف (آخر ٦ شهور)", fontWeight = FontWeight.SemiBold); Spacer(Modifier.height(8.dp)); PairBars(mi) }
        }
        if (srcInc.isNotEmpty()) Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text("💰 مصادر الدخل (${PeriodState.label()})", fontWeight = FontWeight.SemiBold)
                srcInc.forEach { (m, v) -> Row(Modifier.padding(vertical = 3.dp)) { Text(m, Modifier.weight(1f)); Text("+" + money(v), fontWeight = FontWeight.Bold, color = Color(0xFF1B9E6B)) } }
            }
        }
        if (wk.any { it > 0 }) Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text("📅 المصروف حسب أيام الأسبوع", fontWeight = FontWeight.SemiBold); Spacer(Modifier.height(8.dp))
                Bars(listOf("س","ح","ن","ث","ر","خ","ج").zip(wk))
            }
        }
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.padding(16.dp)) { Text("مصاريف آخر ٦ شهور", fontWeight = FontWeight.SemiBold); Spacer(Modifier.height(8.dp)); Bars(months) }
        }
        if (cmp.isNotEmpty()) Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text("مقارنة بالفترة اللي فاتت", fontWeight = FontWeight.SemiBold)
                cmp.forEach { (c, now, prev) ->
                    val up = now > prev
                    Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(catIcon(c) + " " + c, Modifier.weight(1f))
                        Text(money(prev) + " ← " + money(now) + " " + (if (prev == 0.0) "" else if (up) "▲" else "▼"), fontWeight = FontWeight.Bold,
                            color = if (prev == 0.0) Color.Unspecified else if (up) Color(0xFFB3261E) else Color(0xFF1B9E6B))
                    }
                }
            }
        }
        if (daily.isNotEmpty() && PeriodState.kind == "month") Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text("🔥 خريطة الصرف اليومي", fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                val first = java.util.Calendar.getInstance().apply { set(java.util.Calendar.DAY_OF_MONTH, 1) }.get(java.util.Calendar.DAY_OF_WEEK) % 7
                Heatmap(daily, Stats.daysInMonth(), first)
            }
        }
        if (merchants.isNotEmpty()) Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text("أكتر التجار", fontWeight = FontWeight.SemiBold)
                merchants.forEach { (m, v) -> Row(Modifier.padding(vertical = 3.dp)) { Text(m, Modifier.weight(1f)); Text(money(v), fontWeight = FontWeight.Bold) } }
            }
        }
        if (banks.isNotEmpty()) Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text("حسب البنك / الكارت", fontWeight = FontWeight.SemiBold)
                banks.forEach { (m, v) -> Row(Modifier.padding(vertical = 3.dp)) { Text("🏦 $m", Modifier.weight(1f)); Text(money(v), fontWeight = FontWeight.Bold) } }
            }
        }
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text("🔁 مدفوعات متكررة", fontWeight = FontWeight.SemiBold)
                if (rec.isEmpty()) Text("لسه مفيش نمط متكرر واضح (محتاج ٣ مرات شهرية على الأقل).", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                rec.forEach { r ->
                    val soon = r.next - System.currentTimeMillis() in 0..(7 * 86_400_000L)
                    Row(Modifier.padding(vertical = 3.dp)) {
                        Text(r.merchant + if (soon) "  ⏰" else "", Modifier.weight(1f))
                        Text("${money(r.amount)} ${r.currency} • الجاي ${dayFmt.format(r.next)}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text("🧾 أقساط Tabby / Tamara (مخططة، مش محسوبة)", fontWeight = FontWeight.SemiBold)
                Text("بتتحسب بس لما البنك يخصمها فعلًا.", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                if (bnpl.isEmpty()) Text("مفيش.", style = MaterialTheme.typography.bodySmall)
                bnpl.forEach { b -> Row(Modifier.padding(vertical = 3.dp)) { Text(b[1].ifBlank { "—" }, Modifier.weight(1f)); Text("${money(b[2].toDouble())} ${b[3]}", style = MaterialTheme.typography.bodySmall) } }
            }
        }
        Button(onClick = {
            busy = true
            scope.launch(Dispatchers.IO) {
                val p = Prefs(ctx)
                result = try { if (p.activeKey.isBlank()) "حط مفتاح الـ AI في الإعدادات الأول." else Ai.analyze(p.provider, p.activeKey, Analysis.summary(db, egypt)) }
                catch (e: Exception) { "فشل التحليل: ${e.message}" }
                busy = false
            }
        }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "بيحلل..." else "🧠 تحليل أعمق بموديل أقوى") }
        OutlinedButton(onClick = { asking = true }, modifier = Modifier.fillMaxWidth()) { Text("💬 اسأل عن مصاريفك") }
    }
    result?.let { r -> AlertDialog(onDismissRequest = { result = null }, title = { Text("تحليل مصاريفك") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(r) } }, confirmButton = { TextButton(onClick = { result = null }) { Text("تمام") } }) }
    if (asking) AskDialog(egypt) { asking = false }
}

@Composable
fun AskDialog(egypt: Boolean, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var q by remember { mutableStateOf("") }
    var answer by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = onClose, title = { Text("اسأل عن مصاريفك") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(q, { q = it }, label = { Text("مثلًا: صرفت كام على الأكل الشهر ده؟") }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Text("بيتبعت ملخص أرقام بس، مش نص الرسايل.", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                if (answer.isNotBlank()) { Spacer(Modifier.height(8.dp)); Text(answer) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && q.isNotBlank(), onClick = {
                busy = true; answer = "..."
                scope.launch(Dispatchers.IO) {
                    val p = Prefs(ctx)
                    answer = try { if (p.activeKey.isBlank()) "حط مفتاح الـ AI في الإعدادات." else Ai.ask(p.provider, p.activeKey, Analysis.summary(Db.get(ctx), egypt, 25), q) }
                    catch (e: Exception) { "فشل: ${e.message}" }
                    busy = false
                }
            }) { Text(if (busy) "..." else "اسأل") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("اقفل") } })
}

@Composable
fun BudgetScreen() {
    val ctx = LocalContext.current
    val db = remember { Db.get(ctx) }
    val scope = rememberCoroutineScope()
    var egypt by remember { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }
    var statuses by remember { mutableStateOf(emptyList<Budgets.Status>()) }
    var spend by remember { mutableStateOf(emptyMap<String, Double>() to emptyMap<String, Double>()) }
    var edit by remember { mutableStateOf<Triple<String, String, Double>?>(null) } // key,label,current

    LaunchedEffect(egypt, tick) {
        withContext(Dispatchers.IO) { statuses = Budgets.statuses(db, egypt); spend = Budgets.spend(db, egypt) }
    }
    val cur = if (egypt) "EGP" else "SAR"
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("الميزانيات", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text("هتوصلك إشعار لما توصل ٨٠٪ وعند ١٠٠٪ من أي ميزانية.", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
        RegionChips(egypt) { egypt = it }
        statuses.forEach { s ->
            Card(Modifier.fillMaxWidth().clickable { edit = Triple(s.key, s.label, s.limit) }, shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(14.dp)) {
                    Row { Text(s.label, Modifier.weight(1f), fontWeight = FontWeight.SemiBold); Text("${money(s.spent)} / ${money(s.limit)} $cur") }
                    LinearProgressIndicator(progress = { s.ratio.toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp).height(8.dp).clip(RoundedCornerShape(4.dp)),
                        color = if (s.ratio >= 1) Color(0xFFB3261E) else if (s.ratio >= 0.8) Color(0xFFE0A100) else MaterialTheme.colorScheme.primary)
                }
            }
        }
        Text("أضف ميزانية", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
        Text("حسب الفئة:", style = MaterialTheme.typography.labelLarge)
        CATEGORIES.forEach { c ->
            val key = Budgets.catKey(egypt, c)
            if (statuses.none { it.key == key }) TextButton(onClick = { edit = Triple(key, catIcon(c) + " " + c, 0.0) }) { Text("${catIcon(c)} $c  (صرفت ${money(spend.first[c] ?: 0.0)})") }
        }
        Text("حسب البنك:", style = MaterialTheme.typography.labelLarge)
        spend.second.keys.forEach { b ->
            val key = Budgets.bankKey(egypt, b)
            if (statuses.none { it.key == key }) TextButton(onClick = { edit = Triple(key, "🏦 $b", 0.0) }) { Text("🏦 $b  (صرفت ${money(spend.second[b] ?: 0.0)})") }
        }
    }
    edit?.let { (key, label, curLimit) ->
        var v by remember(key) { mutableStateOf(if (curLimit > 0) curLimit.toLong().toString() else "") }
        AlertDialog(onDismissRequest = { edit = null }, title = { Text(label) },
            text = { OutlinedTextField(v, { v = it.filter { ch -> ch.isDigit() } }, label = { Text("الحد الشهري ($cur) - فاضي = امسح") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true) },
            confirmButton = { TextButton(onClick = { scope.launch(Dispatchers.IO) { db.setBudget(key, v.toDoubleOrNull() ?: 0.0); withContext(Dispatchers.Main) { tick++; edit = null } } }) { Text("احفظ") } },
            dismissButton = { TextButton(onClick = { edit = null }) { Text("إلغاء") } })
    }
}

@Composable
fun CategoryPicker(selected: String, onPick: (String) -> Unit, list: List<String> = CATEGORIES) {
    list.forEach { c ->
        Row(Modifier.fillMaxWidth().clickable { onPick(c) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = c == selected, onClick = { onPick(c) }); Text(catIcon(c) + " " + c)
        }
    }
}

@Composable
fun EditDialog(tx: Tx, onDismiss: () -> Unit, onSave: (String, Double) -> Unit, onSplit: (Double, String) -> Unit) {
    var m by remember { mutableStateOf(tx.merchant) }
    var a by remember { mutableStateOf(tx.amount.toString().removeSuffix(".0")) }
    var splitAmt by remember { mutableStateOf("") }
    var splitCat by remember { mutableStateOf(tx.category) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("تعديل العملية") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(m, { m = it }, label = { Text("التاجر") }, singleLine = true)
                OutlinedTextField(a, { a = it }, label = { Text("المبلغ (${tx.currency})") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                HorizontalDivider()
                Text("قسّم جزء لفئة تانية:", style = MaterialTheme.typography.labelLarge)
                OutlinedTextField(splitAmt, { splitAmt = it }, label = { Text("مبلغ الجزء التاني") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                CategoryPicker(splitCat, { splitCat = it })
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val s = splitAmt.toDoubleOrNull()
                if (s != null && s > 0) onSplit(s, splitCat) else onSave(m.trim(), a.toDoubleOrNull() ?: tx.amount)
            }) { Text(if ((splitAmt.toDoubleOrNull() ?: 0.0) > 0) "قسّم" else "احفظ") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } })
}

@Composable
fun ManualDialog(egypt: Boolean, onDismiss: () -> Unit, onAdd: (String, Double, String, Boolean) -> Unit) {
    var income by remember { mutableStateOf(false) }
    var m by remember { mutableStateOf("") }
    var a by remember { mutableStateOf("") }
    var c by remember { mutableStateOf("أخرى") }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("إضافة يدوي (${if (egypt) "EGP" else "SAR"})") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(m, { m = it }, label = { Text("التاجر / الوصف") }, singleLine = true)
                OutlinedTextField(a, { a = it }, label = { Text("المبلغ") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !income, onClick = { income = false; c = "أخرى" }, label = { Text("مصروف") })
                    FilterChip(selected = income, onClick = { income = true; c = "دخل آخر" }, label = { Text("دخل") })
                }
                CategoryPicker(c, { c = it }, if (income) INCOME_CATEGORIES else CATEGORIES)
            }
        },
        confirmButton = { TextButton(enabled = (a.toDoubleOrNull() ?: 0.0) > 0, onClick = { onAdd(m.trim(), a.toDouble(), c, income) }) { Text("أضف") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } })
}
