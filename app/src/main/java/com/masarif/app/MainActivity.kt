package com.masarif.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.fragment.app.FragmentActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

class MainActivity : FragmentActivity() {
    var unlocked by mutableStateOf(false)

    override fun onStart() {
        super.onStart()
        if (Prefs(this).lock && !unlocked) promptUnlock() else unlocked = true
    }

    override fun onStop() {
        super.onStop()
        if (Prefs(this).lock) unlocked = false
    }

    fun promptUnlock() {
        val cb = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { unlocked = true }
            override fun onAuthenticationError(code: Int, msg: CharSequence) {
                // No fingerprint set up on this phone: don't lock the owner out.
                if (code == BiometricPrompt.ERROR_NO_BIOMETRICS || code == BiometricPrompt.ERROR_HW_NOT_PRESENT || code == BiometricPrompt.ERROR_HW_UNAVAILABLE) unlocked = true
            }
        }
        BiometricPrompt(this, androidx.core.content.ContextCompat.getMainExecutor(this), cb).authenticate(
            BiometricPrompt.PromptInfo.Builder().setTitle("مصاريفي").setSubtitle("افتح بالبصمة")
                .setNegativeButtonText("إلغاء").setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK).build()
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                val dark = androidx.compose.foundation.isSystemInDarkTheme()
                MaterialTheme(colorScheme = if (dark) darkColorScheme(
                    primary = Color(0xFF6FD3A8), onPrimary = Color(0xFF00382A), background = Color(0xFF101412), surface = Color(0xFF101412),
                    surfaceVariant = Color(0xFF1E2622), secondaryContainer = Color(0xFF254034)
                ) else lightColorScheme(
                    primary = Color(0xFF0B6E4F), background = Color(0xFFFFFBFF), surface = Color(0xFFFFFBFF),
                    surfaceVariant = Color(0xFFE6EFEA), secondaryContainer = Color(0xFFCDEBDD)
                )) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        if (unlocked) App() else Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("🔒 مصاريفي", style = MaterialTheme.typography.headlineMedium)
                            Spacer(Modifier.height(16.dp))
                            Button(onClick = { promptUnlock() }) { Text("افتح بالبصمة") }
                        }
                    }
                }
            }
        }
    }
}

fun monthRange(offset: Int): Pair<Long, Long> {
    val c = Calendar.getInstance()
    c.set(Calendar.DAY_OF_MONTH, 1); c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0)
    c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
    c.add(Calendar.MONTH, offset)
    val from = c.timeInMillis
    c.add(Calendar.MONTH, 1)
    return from to c.timeInMillis
}

private fun fmt(v: Double) = String.format(Locale.US, "%,.2f", v).removeSuffix(".00")

@Composable
fun App() {
    val ctx = LocalContext.current
    val activity = ctx as MainActivity
    val db = remember { Db.get(ctx) }
    val prefs = remember { Prefs(ctx) }

    var tab by remember { mutableIntStateOf(0) }
    var monthOffset by remember { mutableIntStateOf(0) }
    var txs by remember { mutableStateOf(emptyList<Tx>()) }
    var status by remember { mutableStateOf(prefs.lastStatus) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var hasPerm by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED)
    }

    // Reload whenever the background sync finishes.
    val work by WorkManager.getInstance(ctx).getWorkInfosForUniqueWorkFlow("sync").collectAsState(initial = emptyList())
    val syncing = work.any { it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED }
    LaunchedEffect(syncing) { if (!syncing) { status = prefs.lastStatus; refreshKey++ } }

    LaunchedEffect(monthOffset, refreshKey) {
        val (f, t) = monthRange(monthOffset)
        txs = withContext(Dispatchers.IO) { db.txBetween(f, t) }
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        hasPerm = r[Manifest.permission.READ_SMS] == true
        if (hasPerm) Sync.enqueue(ctx)
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(selected = tab == 0, onClick = { tab = 0 }, icon = { Text("💰") }, label = { Text("مصاريفي") })
                NavigationBarItem(selected = tab == 1, onClick = { tab = 1 }, icon = { Text("📊") }, label = { Text("تحليلات") })
                NavigationBarItem(selected = tab == 2, onClick = { tab = 2 }, icon = { Text("🎯") }, label = { Text("ميزانيات") })
                NavigationBarItem(selected = tab == 3, onClick = { tab = 3 }, icon = { Text("⚙️") }, label = { Text("الإعدادات") })
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            if (!hasPerm) {
                Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("التطبيق محتاج إذن قراءة الرسايل علشان يلاقي رسايل البنك والمحافظ.", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Text("الرسايل بتفضل على موبايلك. أكواد التحقق والرسايل الشخصية مش بتتبعت لأي حد.", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = {
                        permLauncher.launch(arrayOf(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS, Manifest.permission.POST_NOTIFICATIONS))
                    }) { Text("اسمح بقراءة الرسايل") }
                }
            } else if (tab == 0) {
                HomeScreen(txs, monthOffset, { monthOffset = it }, syncing, status, onSync = { Sync.enqueue(ctx) }) { tx, action ->
                    activity.lifecycleScope.launch(Dispatchers.IO) {
                        when (action) {
                            is TxAction.Category -> db.setCategory(tx!!, action.cat)
                            TxAction.Delete -> db.delete(tx!!)
                            TxAction.Confirm -> db.confirm(tx!!)
                            TxAction.Block -> db.block(tx!!)
                            is TxAction.Edit -> db.updateTx(tx!!, action.merchant, action.amount)
                            is TxAction.Split -> db.split(tx!!, action.amount, action.cat)
                            is TxAction.Add -> db.addManual(System.currentTimeMillis(), action.merchant, action.amount, if (action.egypt) "EGP" else "SAR", action.cat)
                            TxAction.OpenEdit -> {}
                        }
                        withContext(Dispatchers.Main) { refreshKey++ }
                    }
                }
            } else if (tab == 1) {
                InsightsScreen()
            } else if (tab == 2) {
                BudgetScreen()
            } else {
                SettingsScreen(prefs, syncing, onSync = { Sync.enqueue(ctx) })
            }
        }
    }
}

sealed class TxAction {
    data class Category(val cat: String) : TxAction()
    data object Delete : TxAction()
    data object Confirm : TxAction()
    data object Block : TxAction()
    data object OpenEdit : TxAction()
    data class Edit(val merchant: String, val amount: Double) : TxAction()
    data class Split(val amount: Double, val cat: String) : TxAction()
    data class Add(val merchant: String, val amount: Double, val cat: String, val egypt: Boolean) : TxAction()
}

@Composable
fun HomeScreen(
    allTxs: List<Tx>, monthOffset: Int, setMonth: (Int) -> Unit, syncing: Boolean, status: String,
    onSync: () -> Unit, onAction: (Tx?, TxAction) -> Unit,
) {
    var selected by remember { mutableStateOf<Tx?>(null) }
    var egypt by remember { mutableStateOf(false) }
    var src by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var onlyReview by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Tx?>(null) }
    // Egypt (EGP) is kept completely apart from the Saudi/other currencies.
    val regionTxs = allTxs.filter { (it.currency == "EGP") == egypt }
    val sources = regionTxs.map { srcKey(it) }.distinct().sorted()
    val txs = if (src.isEmpty() || src !in sources) regionTxs else regionTxs.filter { srcKey(it) == src }
    val needReview = txs.count { it.review }
    fun net(t: Tx) = if (t.type == "refund") -t.amount else t.amount
    val expenses = txs.filter { it.type == "expense" || it.type == "refund" }
    val monthName = remember(monthOffset) {
        SimpleDateFormat("MMMM yyyy", Locale("ar")).format(monthRange(monthOffset).first)
    }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = PaddingValues(vertical = 12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                TextButton(onClick = { setMonth(monthOffset - 1) }) { Text("‹ السابق") }
                Text(monthName, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                TextButton(onClick = { setMonth(monthOffset + 1) }, enabled = monthOffset < 0) { Text("التالي ›") }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !egypt, onClick = { egypt = false }, label = { Text("🇸🇦 السعودية") })
                FilterChip(selected = egypt, onClick = { egypt = true }, label = { Text("🇪🇬 مصر (جنيه)") })
            }
            if (sources.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = src.isEmpty(), onClick = { src = "" }, label = { Text("كل المصادر") })
                sources.forEach { s -> FilterChip(selected = src == s, onClick = { src = s }, label = { Text(s) }) }
            }
            Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (needReview > 0) FilterChip(selected = onlyReview, onClick = { onlyReview = !onlyReview }, label = { Text("⚠️ للمراجعة ($needReview)") })
                AssistChip(onClick = { adding = true }, label = { Text("➕ مصروف يدوي") })
            }
            OutlinedTextField(query, { query = it }, placeholder = { Text("🔍 دوّر: تاجر، فئة، بنك...") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
        }
        item {
            Card(Modifier.fillMaxWidth().padding(vertical = 8.dp).animateContentSize(), shape = RoundedCornerShape(24.dp)) {
                Column(Modifier.padding(20.dp)) {
                    Text("إجمالي المصاريف", style = MaterialTheme.typography.labelLarge)
                    val byCur = expenses.groupBy { it.currency }.mapValues { e -> e.value.sumOf { net(it) } }
                    if (byCur.isEmpty()) Text("0", style = MaterialTheme.typography.headlineMedium)
                    byCur.forEach { (cur, sum) ->
                        Text("${fmt(sum)} $cur", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    }
                    val income = txs.filter { it.type == "income" }.groupBy { it.currency }.mapValues { e -> e.value.sumOf { it.amount } }
                    income.forEach { (cur, sum) -> Text("دخل: ${fmt(sum)} $cur", color = Color(0xFF0B6E4F)) }
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Button(onClick = onSync, enabled = !syncing) { Text(if (syncing) "بيقرا..." else "حدّث من الرسايل") }
                        if (syncing) { Spacer(Modifier.width(8.dp)); CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) }
                    }
                    if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
                }
            }
        }
        // Category breakdown (main currency only, the one with the most spending).
        val mainCur = expenses.groupBy { it.currency }.maxByOrNull { e -> e.value.sumOf { net(it) } }?.key
        if (mainCur != null) {
            val cats = expenses.filter { it.currency == mainCur }.groupBy { it.category }
                .mapValues { e -> e.value.sumOf { net(it) } }.toList().filter { it.second > 0 }.sortedByDescending { it.second }
            val max = cats.firstOrNull()?.second ?: 1.0
            item { Text("حسب الفئة ($mainCur)", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(vertical = 8.dp)) }
            items(cats) { (cat, sum) ->
                Column(Modifier.padding(vertical = 4.dp)) {
                    Row { Text(catIcon(cat) + " " + cat, Modifier.weight(1f)); Text(fmt(sum)) }
                    Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                        val frac by androidx.compose.animation.core.animateFloatAsState((sum / max).toFloat(), label = "bar")
                        Box(Modifier.fillMaxWidth(frac).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
                    }
                }
            }
        }
        item {
            val ctx = LocalContext.current
            val scope = rememberCoroutineScope()
            var busy by remember { mutableStateOf(false) }
            var result by remember { mutableStateOf<String?>(null) }
            Button(onClick = {
                busy = true
                scope.launch(Dispatchers.IO) {
                    val prefs = Prefs(ctx)
                    result = try {
                        if (prefs.activeKey.isBlank()) "حط مفتاح الـ AI في الإعدادات الأول."
                        else Ai.analyze(prefs.provider, prefs.activeKey, Analysis.summary(Db.get(ctx), egypt))
                    } catch (e: Exception) { "فشل التحليل: ${e.message}" }
                    busy = false
                }
            }, enabled = !busy, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) { Text(if (busy) "بيحلل..." else "🧠 تحليل أعمق (بيستخدم موديل أقوى مرة واحدة)") }
            result?.let { r ->
                AlertDialog(onDismissRequest = { result = null }, title = { Text("تحليل مصاريفك") },
                    text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(r) } },
                    confirmButton = { TextButton(onClick = { result = null }) { Text("تمام") } })
            }
        }
        item { Text("العمليات", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp)) }
        val shown = txs.filter { t -> (!onlyReview || t.review) && (query.isBlank() || listOf(t.merchant, t.category, t.bank, t.body, t.card).any { it.contains(query.trim(), ignoreCase = true) }) }
        if (shown.isEmpty()) item { Text("مفيش عمليات هنا.") }
        items(shown, key = { it.id }) { tx -> TxRow(tx) { selected = tx } }
    }

    selected?.let { tx -> TxDialog(tx, onDismiss = { selected = null }) { a ->
        if (a == TxAction.OpenEdit) editing = tx else onAction(tx, a)
        selected = null
    } }
    editing?.let { tx -> EditDialog(tx, { editing = null }, { m, a -> onAction(tx, TxAction.Edit(m, a)); editing = null }, { a, c -> onAction(tx, TxAction.Split(a, c)); editing = null }) }
    if (adding) ManualDialog(egypt, { adding = false }) { m, a, c -> onAction(null, TxAction.Add(m, a, c, egypt)); adding = false }
}

private val dateFmt = SimpleDateFormat("d MMM، h:mm a", Locale("ar"))

@Composable
fun TxRow(tx: Tx, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(catIcon(tx.category) + " " + tx.merchant.ifBlank { "غير معروف" }, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${tx.category} • ${dateFmt.format(tx.date)}" + (if (tx.source == "ai") " • AI" else "") + (if (tx.type == "refund") " • مرتجع" else "") + (if (tx.bank.isNotBlank() || tx.card.isNotBlank()) " • " + srcKey(tx) else "") + (if (tx.method.isNotBlank()) " • ${tx.method}" else "") + (if (tx.review) " • ⚠️ راجع" else ""),
                style = MaterialTheme.typography.bodySmall, color = Color.Gray)
        }
        val inc = tx.type != "expense"
        Text((if (inc) "+" else "-") + fmt(tx.amount) + " " + tx.currency,
            color = if (inc) Color(0xFF0B6E4F) else Color(0xFFB3261E), fontWeight = FontWeight.Bold)
    }
    HorizontalDivider()
}

@Composable
fun TxDialog(tx: Tx, onDismiss: () -> Unit, onAction: (TxAction) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tx.merchant.ifBlank { "عملية" }) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (tx.bank.isNotBlank() || tx.card.isNotBlank() || tx.method.isNotBlank())
                    Text("🏦 " + srcKey(tx) + (if (tx.method.isNotBlank()) " • ${tx.method}" else ""), fontWeight = FontWeight.SemiBold)
                Text(tx.body, style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                Spacer(Modifier.height(12.dp))
                Text("غيّر الفئة (هتتطبق على كل عمليات التاجر ده):", style = MaterialTheme.typography.labelLarge)
                CATEGORIES.forEach { c ->
                    Row(Modifier.fillMaxWidth().clickable { onAction(TxAction.Category(c)) }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = c == tx.category, onClick = { onAction(TxAction.Category(c)) })
                        Text(c)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { if (tx.review) onAction(TxAction.Confirm) else onDismiss() }) { Text(if (tx.review) "صح ✓" else "تمام") } },
        dismissButton = {
            Column {
                TextButton(onClick = { onAction(TxAction.OpenEdit) }) { Text("✏️ تعديل / تقسيم") }
                TextButton(onClick = { onAction(TxAction.Delete) }) { Text("امسح العملية", color = Color(0xFFB3261E)) }
                if (tx.merchant.isNotBlank()) TextButton(onClick = { onAction(TxAction.Block) }) { Text("امسح وتجاهل التاجر ده دايمًا", color = Color(0xFFB3261E)) }
            }
        },
    )
}

@Composable
fun SettingsScreen(prefs: Prefs, syncing: Boolean, onSync: () -> Unit) {
    var provider by remember { mutableStateOf(prefs.provider) }
    var geminiKey by remember { mutableStateOf(prefs.geminiKey) }
    var geminiModel by remember { mutableStateOf(prefs.geminiModel) }
    val ctx = LocalContext.current
    var key by remember { mutableStateOf(prefs.apiKey) }
    var useAi by remember { mutableStateOf(prefs.useAi) }
    var days by remember { mutableStateOf(prefs.daysBack.toString()) }
    var saved by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("الإعدادات", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text("مزود الـ AI", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = provider == "gemini", onClick = { provider = "gemini"; saved = false }, label = { Text("Gemini") })
            FilterChip(selected = provider == "claude", onClick = { provider = "claude"; saved = false }, label = { Text("Claude Haiku") })
        }
        if (provider == "gemini") {
            OutlinedTextField(
                value = geminiKey, onValueChange = { geminiKey = it; saved = false }, label = { Text("Gemini API key") },
                singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = geminiModel, onValueChange = { geminiModel = it; saved = false }, label = { Text("موديل Gemini") },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            Text("من aistudio.google.com/apikey", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
        } else {
            OutlinedTextField(
                value = key, onValueChange = { key = it; saved = false }, label = { Text("Claude API key") },
                singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth()
            )
            Text("من console.anthropic.com", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
        }
        Text("المفاتيح متخزنة على موبايلك بس.", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("استخدم الـ AI للرسايل الصعبة")
                Text("بيتبعتله بس الرسايل اللي القواعد مفهمتهاش، مجمعة في طلب واحد، بموديل ${Ai.modelName(provider, geminiModel)}.",
                    style = MaterialTheme.typography.bodySmall, color = Color.Gray)
            }
            Switch(checked = useAi, onCheckedChange = { useAi = it; saved = false })
        }
        OutlinedTextField(
            value = days, onValueChange = { days = it.filter(Char::isDigit).take(3); saved = false },
            label = { Text("اقرا رسايل آخر كام يوم") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth()
        )
        Button(onClick = {
            prefs.provider = provider; prefs.geminiKey = geminiKey; prefs.geminiModel = geminiModel; prefs.apiKey = key; prefs.useAi = useAi; prefs.daysBack = days.toIntOrNull()?.coerceIn(1, 365) ?: 60
            saved = true; onSync()
        }, enabled = !syncing) { Text(if (saved) "اتحفظ ✓" else "احفظ واقرا الرسايل") }
        var upd by remember { mutableStateOf("النسخة الحالية: ${Updater.currentBuild(ctx)}") }
        var busy by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        OutlinedButton(onClick = {
            busy = true; upd = "بدوّر على تحديث..."
            scope.launch(Dispatchers.IO) {
                try {
                    val info = Updater.check(ctx)
                    if (info == null) upd = "إنت على آخر نسخة (${Updater.currentBuild(ctx)})"
                    else { upd = "بنزّل النسخة ${info.build}..."; Updater.downloadAndInstall(ctx, info); upd = "اضغط تثبيت" }
                } catch (e: Exception) { upd = "فشل: ${e.message}" }
                busy = false
            }
        }, enabled = !busy) { Text("دوّر على تحديث وسطّبه") }
        Text(upd, style = MaterialTheme.typography.bodySmall, color = Color.Gray)
        var lock by remember { mutableStateOf(prefs.lock) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("🔒 قفل التطبيق بالبصمة", Modifier.weight(1f))
            Switch(checked = lock, onCheckedChange = { lock = it; prefs.lock = it })
        }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) scope.launch(Dispatchers.IO) {
                upd = try { "اترجّع ${Export.restore(ctx, uri)} عملية" } catch (e: Exception) { "فشل الاسترجاع: ${e.message}" }
            }
        }
        OutlinedButton(onClick = { scope.launch(Dispatchers.IO) { Export.csv(ctx, Db.get(ctx).all()) } }) { Text("📤 صدّر Excel/CSV") }
        OutlinedButton(onClick = { scope.launch(Dispatchers.IO) { val d = Db.get(ctx); Export.backup(ctx, d.all(), d.budgets()) } }) { Text("💾 نسخة احتياطية") }
        OutlinedButton(onClick = { picker.launch(arrayOf("*/*")) }) { Text("♻️ استرجع نسخة احتياطية") }
        OutlinedButton(onClick = {
            Db.get(ctx).resetParsed(); onSync()
        }, enabled = !syncing) { Text("امسح وأعد قراءة كل الرسايل من الأول") }
    }
}

/** "بنك الرياض ••8687" - what the source filter groups by. */
fun srcKey(t: Tx) = t.bank.ifBlank { "غير معروف" } + if (t.card.isNotBlank()) " ••${t.card}" else ""

fun catIcon(c: String) = when (c) {
    "أكل ومطاعم" -> "🍔"; "سوبرماركت" -> "🛒"; "مواصلات وبنزين" -> "🚗"; "فواتير واشتراكات" -> "🧾"
    "تسوق" -> "🛍️"; "صحة" -> "💊"; "ترفيه" -> "🎬"; "تحويلات" -> "🔁"; "سحب نقدي" -> "🏧"; "تعليم" -> "🎓"; else -> "📦"
}
