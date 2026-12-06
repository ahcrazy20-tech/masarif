package com.masarif.app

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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** "Goals" tab: monthly total budget (drives "safe to spend today"), category/bank budgets, and savings goals. */
@Composable
fun GoalsTab() {
    var sub by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = sub, containerColor = Color.Transparent) {
            Tab(selected = sub == 0, onClick = { sub = 0 }, text = { Text("🎯 الأهداف") })
            Tab(selected = sub == 1, onClick = { sub = 1 }, text = { Text("📏 الميزانيات") })
        }
        if (sub == 0) GoalsScreen() else BudgetScreen()
    }
}

@Composable
fun GoalsScreen() {
    val ctx = LocalContext.current
    val db = remember { Db.get(ctx) }
    val scope = rememberCoroutineScope()
    var egypt by remember { mutableStateOf(false) }
    var goals by remember { mutableStateOf(emptyList<Goal>()) }
    var total by remember { mutableStateOf(0.0) }
    var safe by remember { mutableStateOf<Double?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    var dialog by remember { mutableStateOf<String?>(null) } // "total" | "new"
    var deposit by remember { mutableStateOf<Goal?>(null) }
    val cur = if (egypt) "EGP" else "SAR"

    LaunchedEffect(egypt, tick) {
        withContext(Dispatchers.IO) {
            goals = GoalsRepo.list(db).filter { (it.currency == "EGP") == egypt }
            total = db.budgets()[Budgets.totalKey(egypt)] ?: 0.0
            safe = Stats.safeToday(db, egypt)
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        RegionChips(egypt) { egypt = it }
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
            Column(Modifier.padding(18.dp)) {
                Text("ميزانية الشهر الكلية", style = MaterialTheme.typography.labelLarge)
                if (total > 0) {
                    Text("${fmtMoney(total)} $cur", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    safe?.let { Text(if (it >= 0) "✅ تقدر تصرف النهارده ${fmtMoney(it)} $cur وتفضل في الميزانية" else "⛔ صرفك فوق الميزانية: لازم تقلل ${fmtMoney(-it)} $cur في اليوم",
                        color = if (it >= 0) Color(0xFF1B9E6B) else Color(0xFFB3261E)) }
                    Text("بيحسب الباقي بعد المصاريف والفواتير اللي لسه جاية الشهر ده.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else Text("حط رقم وهقولك كل يوم تقدر تصرف كام.", style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { dialog = "total" }) { Text(if (total > 0) "غيّر" else "حدد الميزانية") }
            }
        }
        SectionTitle("أهداف التوفير")
        if (goals.isEmpty()) EmptyState("🏆", "مفيش أهداف لسه", "مثلًا: سفر، موبايل جديد، طوارئ.")
        goals.forEach { g ->
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    val p = (g.saved / g.target).toFloat().coerceIn(0f, 1f)
                    Box(contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(progress = { p }, modifier = Modifier.size(64.dp), strokeWidth = 7.dp, trackColor = MaterialTheme.colorScheme.surfaceVariant)
                        Text("${(p * 100).toInt()}٪", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(g.name, fontWeight = FontWeight.Bold)
                        Text("${fmtMoney(g.saved)} / ${fmtMoney(g.target)} ${g.currency}", style = MaterialTheme.typography.bodySmall)
                        if (p >= 1f) Text("🎉 حققته!", color = Color(0xFF1B9E6B))
                    }
                    TextButton(onClick = { deposit = g }) { Text("➕") }
                }
            }
        }
        Button(onClick = { dialog = "new" }, modifier = Modifier.fillMaxWidth()) { Text("➕ هدف جديد") }
    }

    if (dialog == "total") {
        var v by remember { mutableStateOf(if (total > 0) total.toLong().toString() else "") }
        AlertDialog(onDismissRequest = { dialog = null }, title = { Text("ميزانية الشهر ($cur)") },
            text = { OutlinedTextField(v, { v = it.filter { c -> c.isDigit() } }, singleLine = true, label = { Text("فاضي = امسح") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)) },
            confirmButton = { TextButton(onClick = { scope.launch(Dispatchers.IO) { db.setBudget(Budgets.totalKey(egypt), v.toDoubleOrNull() ?: 0.0); withContext(Dispatchers.Main) { tick++; dialog = null } } }) { Text("احفظ") } },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("إلغاء") } })
    }
    if (dialog == "new") {
        var n by remember { mutableStateOf("") }; var t by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { dialog = null }, title = { Text("هدف جديد") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(n, { n = it }, singleLine = true, label = { Text("اسم الهدف") })
                OutlinedTextField(t, { t = it }, singleLine = true, label = { Text("المبلغ المستهدف ($cur)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            } },
            confirmButton = { TextButton(enabled = n.isNotBlank() && (t.toDoubleOrNull() ?: 0.0) > 0, onClick = { scope.launch(Dispatchers.IO) { GoalsRepo.add(db, n.trim(), t.toDouble(), cur); withContext(Dispatchers.Main) { tick++; dialog = null } } }) { Text("أضف") } },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("إلغاء") } })
    }
    deposit?.let { g ->
        var a by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { deposit = null }, title = { Text(g.name) },
            text = { OutlinedTextField(a, { a = it }, singleLine = true, label = { Text("حط فلوس (سالب = سحب)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)) },
            confirmButton = { TextButton(enabled = a.toDoubleOrNull() != null, onClick = { scope.launch(Dispatchers.IO) { GoalsRepo.deposit(db, g, a.toDouble()); withContext(Dispatchers.Main) { tick++; deposit = null } } }) { Text("تمام") } },
            dismissButton = { TextButton(onClick = { scope.launch(Dispatchers.IO) { GoalsRepo.delete(db, g); withContext(Dispatchers.Main) { tick++; deposit = null } } }) { Text("احذف الهدف", color = Color(0xFFB3261E)) } })
    }
}
