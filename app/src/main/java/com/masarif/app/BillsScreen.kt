package com.masarif.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Locale

private const val DAY = 86_400_000L
private val dueFmt = SimpleDateFormat("d MMM", Locale("ar"))

private fun periodLabel(d: Int) = when (d) { 7 -> "كل أسبوع"; 30 -> "كل شهر"; 90 -> "كل ٣ شهور"; 365 -> "كل سنة"; else -> "كل $d يوم" }

private fun dueText(b: Bill): String {
    val days = Math.floor((b.nextDue - System.currentTimeMillis()) / DAY.toDouble()).toInt() + 1
    return when {
        days < 0 -> "متأخرة ${-days} يوم"; days == 0 -> "النهارده"; days == 1 -> "بكرة"; else -> "بعد $days يوم • ${dueFmt.format(b.nextDue)}"
    }
}

@Composable
fun BillsScreen() {
    val ctx = LocalContext.current
    val db = remember { Db.get(ctx) }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    var bills by remember { mutableStateOf(emptyList<Bill>()) }
    var tick by remember { mutableIntStateOf(0) }
    var sort by remember { mutableStateOf("due") }
    var selected by remember { mutableStateOf<Bill?>(null) }
    var form by remember { mutableStateOf<Pair<Bill?, Boolean>?>(null) } // bill (null = new), isEdit

    LaunchedEffect(tick) {
        withContext(Dispatchers.IO) { BillsRepo.syncAuto(db); BillsRepo.advance(db); bills = BillsRepo.list(db) }
    }
    val now = System.currentTimeMillis()
    val active = bills.filter { it.status == "active" }
    val sorter: Comparator<Bill> = when (sort) {
        "amount" -> compareByDescending { it.amount }
        "name" -> compareBy { it.name.lowercase() }
        "bank" -> compareBy { it.bank.ifBlank { "~" } }
        else -> compareBy { it.nextDue }
    }
    val overdue = active.filter { it.nextDue < now - DAY }.sortedWith(sorter)
    val soon = active.filter { it.nextDue in (now - DAY)..(now + 7 * DAY) }.sortedWith(sorter)
    val later = active.filter { it.nextDue > now + 7 * DAY }.sortedWith(sorter)
    val inactive = bills.filter { it.status != "active" }.sortedWith(sorter)
    val currencies = active.map { it.currency }.distinct()

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("الفواتير والاشتراكات", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(androidx.compose.ui.graphics.Brush.linearGradient(LocalGrad.current)).padding(20.dp)) {
            Column {
                Text("تكلفة اشتراكاتك وفواتيرك النشطة", color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.labelLarge)
                if (currencies.isEmpty()) Text("—", color = Color.White, style = MaterialTheme.typography.headlineMedium)
                currencies.forEach { c ->
                    val m = active.filter { it.currency == c }.sumOf { it.monthlyCost }
                    Row(verticalAlignment = Alignment.Bottom) {
                        AnimatedNumber(m, MaterialTheme.typography.headlineMedium, Color.White)
                        Text(" $c / شهر", color = Color.White.copy(alpha = 0.85f), modifier = Modifier.padding(bottom = 4.dp))
                    }
                    Text("≈ ${fmtMoney(m * 12)} $c في السنة", color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("ترتيب:", style = MaterialTheme.typography.labelLarge)
            listOf("due" to "الأقرب استحقاق", "amount" to "المبلغ", "name" to "الاسم", "bank" to "البنك").forEach { (k, l) ->
                FilterChip(selected = sort == k, onClick = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); sort = k }, label = { Text(l) })
            }
        }
        Spacer(Modifier.height(4.dp))
        Button(onClick = { form = null to false }, modifier = Modifier.fillMaxWidth()) { Text("➕ أضف فاتورة / اشتراك") }

        if (bills.isEmpty()) EmptyState("🧾", "لسه مفيش فواتير", "التطبيق بيكتشف الاشتراكات الشهرية لوحده بعد ما يشوف ٣ مرات، أو ضيفها بإيدك.")
        @Composable fun group(title: String, list: List<Bill>, tint: Color? = null) {
            if (list.isEmpty()) return
            SectionTitle("$title (${list.size})")
            list.forEach { b -> BillCard(b, tint) { selected = b } }
        }
        group("⛔ متأخرة", overdue, Color(0xFFB3261E))
        group("⏰ قريبة (٧ أيام)", soon, Color(0xFFB7791F))
        group("✅ نشطة", later)
        group("⏸ موقوفة / ملغية", inactive)
    }

    selected?.let { b ->
        AlertDialog(onDismissRequest = { selected = null }, title = { Text(b.name) },
            text = {
                Column {
                    Text("${fmtMoney2(b.amount)} ${b.currency} • ${periodLabel(b.everyDays)}")
                    Text("الاستحقاق: ${dueText(b)}", style = MaterialTheme.typography.bodySmall)
                    Text("تنبيه قبلها بـ ${b.remindDays} يوم", style = MaterialTheme.typography.bodySmall)
                    Text(if (b.source == "auto") "اتكتشفت تلقائي" else "مضافة يدوي", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    fun act(block: () -> Unit) { haptic.performHapticFeedback(HapticFeedbackType.LongPress); scope.launch(Dispatchers.IO) { block(); withContext(Dispatchers.Main) { tick++; selected = null } } }
                    if (b.status == "active") {
                        TextButton(onClick = { act { BillsRepo.markPaid(db, b) } }) { Text("✅ دفعتها (رحّل الاستحقاق)") }
                        TextButton(onClick = { act { BillsRepo.setStatus(db, b, "paused") } }) { Text("⏸ إيقاف مؤقت") }
                        TextButton(onClick = { act { BillsRepo.setStatus(db, b, "cancelled") } }) { Text("❌ ألغيتها") }
                    } else TextButton(onClick = { act { BillsRepo.setStatus(db, b, "active") } }) { Text("▶ فعّلها تاني") }
                    TextButton(onClick = { form = b to true; selected = null }) { Text("✏️ تعديل") }
                    TextButton(onClick = { act { BillsRepo.delete(db, b) } }) { Text("🗑 احذف", color = Color(0xFFB3261E)) }
                }
            }, dismissButton = { TextButton(onClick = { selected = null }) { Text("اقفل") } })
    }
    form?.let { (bill, _) ->
        BillForm(bill, onDismiss = { form = null }) { name, amount, every, dueIn, remind, cur ->
            scope.launch(Dispatchers.IO) {
                val due = System.currentTimeMillis() + dueIn * DAY
                if (bill == null) BillsRepo.insert(db, name, amount, cur, every, due, "", "manual", remind)
                else BillsRepo.update(db, bill.copy(name = name, amount = amount, everyDays = every, nextDue = if (dueIn >= 0) due else bill.nextDue, remindDays = remind))
                withContext(Dispatchers.Main) { tick++; form = null }
            }
        }
    }
}

@Composable
private fun BillCard(b: Bill, tint: Color?, onClick: () -> Unit) {
    val dim = b.status != "active"
    Card(Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable(onClick = onClick), shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Avatar(Rules.guessCategory(b.name, b.name).let { if (it == "أخرى") "فواتير واشتراكات" else it })
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(b.name, fontWeight = FontWeight.SemiBold)
                Text(if (dim) (if (b.status == "paused") "موقوفة" else "ملغية") else dueText(b), style = MaterialTheme.typography.bodySmall,
                    color = tint ?: MaterialTheme.colorScheme.onSurfaceVariant)
                if (b.bank.isNotBlank()) Text("🏦 ${b.bank}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("${fmtMoney2(b.amount)} ${b.currency}", fontWeight = FontWeight.Bold)
                Text(periodLabel(b.everyDays), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun BillForm(bill: Bill?, onDismiss: () -> Unit, onSave: (String, Double, Int, Int, Int, String) -> Unit) {
    var name by remember { mutableStateOf(bill?.name ?: "") }
    var amount by remember { mutableStateOf(bill?.amount?.toString()?.removeSuffix(".0") ?: "") }
    var every by remember { mutableIntStateOf(bill?.everyDays ?: 30) }
    var dueIn by remember { mutableStateOf(if (bill == null) "7" else "") }
    var remind by remember { mutableIntStateOf(bill?.remindDays ?: 2) }
    var egypt by remember { mutableStateOf(bill?.currency == "EGP") }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (bill == null) "فاتورة / اشتراك جديد" else "تعديل") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("الاسم (مثلًا Netflix، الكهرباء)") }, singleLine = true)
                OutlinedTextField(amount, { amount = it }, label = { Text("المبلغ") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                if (bill == null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !egypt, onClick = { egypt = false }, label = { Text("SAR") })
                    FilterChip(selected = egypt, onClick = { egypt = true }, label = { Text("EGP") })
                }
                Text("بتتكرر:", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(7, 30, 90, 365).forEach { d -> FilterChip(selected = every == d, onClick = { every = d }, label = { Text(periodLabel(d)) }) }
                }
                OutlinedTextField(dueIn, { dueIn = it.filter { c -> c.isDigit() } }, label = { Text(if (bill == null) "أول استحقاق بعد كام يوم" else "غيّر الاستحقاق: بعد كام يوم (فاضي = زي ما هو)") },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                Text("نبّهني قبلها بـ:", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0, 1, 2, 3, 7).forEach { d -> FilterChip(selected = remind == d, onClick = { remind = d }, label = { Text(if (d == 0) "يومها" else "$d") }) }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank() && (amount.toDoubleOrNull() ?: 0.0) > 0, onClick = {
                onSave(name.trim(), amount.toDouble(), every, dueIn.toIntOrNull() ?: -1, remind, if (egypt) "EGP" else (bill?.currency ?: "SAR"))
            }) { Text("احفظ") }
        }, dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } })
}
