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
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.unit.sp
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
        ThemeState.load(Prefs(this)); PeriodState.load(Prefs(this))
        androidx.work.WorkManager.getInstance(this).enqueueUniquePeriodicWork("daily", androidx.work.ExistingPeriodicWorkPolicy.KEEP,
            androidx.work.PeriodicWorkRequestBuilder<DailyWorker>(12, java.util.concurrent.TimeUnit.HOURS).build())
        if (Prefs(this).quickAdd) QuickAdd.post(this)
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                AppTheme {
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

    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    var tab by remember { mutableIntStateOf(0) }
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
    // Every financial message (old and new) goes through the AI: turn it on once for existing users,
    // then quietly finish whatever old messages are left (cached per message, so nothing is sent twice).
    LaunchedEffect(hasPerm) {
        ctx.getSharedPreferences("masarif_mig", 0).let { m -> if (!m.getBoolean("fullai_all", false)) { prefs.fullAi = true; m.edit().putBoolean("fullai_all", true).apply() } }
        if (hasPerm && prefs.fullAi && prefs.useAi && prefs.activeKey.isNotBlank() && !FullAi.running)
            activity.lifecycleScope.launch { FullAi.run(ctx); refreshKey++ }
    }

    LaunchedEffect(PeriodState.kind, PeriodState.offset, PeriodState.from, PeriodState.to, refreshKey) {
        val (f, t) = PeriodState.range()
        txs = withContext(Dispatchers.IO) { db.txBetween(f, t) }
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        hasPerm = r[Manifest.permission.READ_SMS] == true
        if (hasPerm) Sync.enqueue(ctx)
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                listOf("💰" to "الرئيسية", "🧾" to "فواتير", "📊" to "تحليلات", "🎯" to "أهداف", "⚙️" to "إعدادات").forEachIndexed { i, (ic, lb) ->
                    NavigationBarItem(selected = tab == i, onClick = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); tab = i },
                        icon = { Text(ic, fontSize = 20.sp) }, label = { Text(lb, fontSize = 11.sp) })
                }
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
            } else androidx.compose.animation.AnimatedContent(targetState = tab, label = "tabs",
                transitionSpec = { androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220)) togetherWith androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(120)) }) { t ->
                when (t) {
                    0 -> HomeScreen(txs, syncing, status, onSync = { Sync.enqueue(ctx) }) { tx, action ->
                        activity.lifecycleScope.launch(Dispatchers.IO) {
                            when (action) {
                                is TxAction.Category -> { db.setCategory(tx!!, action.cat); db.remember(tx.id) }
                                is TxAction.Correct -> db.correct(tx!!, action.type, action.amount, action.merchant)
                                TxAction.Delete -> db.delete(tx!!)
                                TxAction.Confirm -> db.confirm(tx!!)
                                TxAction.Block -> db.block(tx!!)
                                is TxAction.Edit -> db.updateTx(tx!!, action.merchant, action.amount)
                                is TxAction.Split -> db.split(tx!!, action.amount, action.cat)
                                is TxAction.Add -> db.addManual(System.currentTimeMillis(), action.merchant, action.amount, if (action.egypt) "EGP" else "SAR", action.cat, if (action.income) "income" else "expense")
                                is TxAction.SetType -> {
                                    val t = tx!!
                                    db.setType(t, action.type, when (action.type) { "income" -> Rules.incomeCategory(t.body); "expense" -> Rules.guessCategory(t.merchant, t.body); else -> null })
                                    if (action.type == "transfer" && t.merchant.isNotBlank()) db.addAlias(t.merchant)   // learn: this counterparty is one of my accounts
                                    db.remember(t.id)
                                }
                                TxAction.Verify -> {
                                    val t = tx!!
                                    val msg = try {
                                        if (prefs.activeKey.isBlank()) "حط مفتاح الـ AI في الإعدادات" else {
                                            val sms = Sms(t.smsId, t.bank, t.body, t.date)
                                            val r = Sync.crossParse(prefs, db, listOf(sms), full = true)[0]
                                            if (r == null || r.type == "ignore") "الـ AI شايف إنها مش عملية مالية" else {
                                                db.applyParsed(t, r)
                                                when (r.verdict) { "agree" -> "Gemini و Groq متفقين ✓"; "disagree" -> "الموديلين مختلفين: راجعها (${r.alt})"; else -> "اتحققت بالـ AI ✓" }
                                            }
                                        }
                                    } catch (e: Exception) { "فشل التحقق: ${e.message}" }
                                    withContext(Dispatchers.Main) { android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_LONG).show() }
                                }
                                TxAction.OpenEdit -> {}
                            }
                            withContext(Dispatchers.Main) { refreshKey++ }
                        }
                    }
                    1 -> BillsScreen()
                    2 -> InsightsScreen()
                    3 -> GoalsTab()
                    else -> SettingsScreen(prefs, syncing, onSync = { Sync.enqueue(ctx) })
                }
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
    data class Add(val merchant: String, val amount: Double, val cat: String, val egypt: Boolean, val income: Boolean = false) : TxAction()
    data class SetType(val type: String) : TxAction()
    data class Correct(val type: String, val amount: Double, val merchant: String) : TxAction()
    data object Verify : TxAction()
}

@Composable
fun SettingsScreen(prefs: Prefs, syncing: Boolean, onSync: () -> Unit) {
    var provider by remember { mutableStateOf(prefs.provider) }
    var geminiKey by remember { mutableStateOf(prefs.geminiKey) }
    var geminiModel by remember { mutableStateOf(prefs.geminiModel) }
    var groqKey by remember { mutableStateOf(prefs.groqKey) }
    var groqModel by remember { mutableStateOf(prefs.groqModel) }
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
        Text("🤝 موديل تاني يراجع (مجاني)", style = MaterialTheme.typography.labelLarge)
        OutlinedTextField(
            value = groqKey, onValueChange = { groqKey = it; saved = false }, label = { Text("Groq API key") },
            singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = groqModel, onValueChange = { groqModel = it; saved = false }, label = { Text("موديل Groq") },
            singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        Text("من console.groq.com/keys (مجاني). بيحلل نفس الرسايل ويقارن مع Gemini والقواعد.", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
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
            // New Groq key: re-read everything once so every old message gets the second opinion too.
            if (prefs.groqKey.isBlank() && groqKey.isNotBlank()) Db.get(ctx).resetFull()
            prefs.groqKey = groqKey; prefs.groqModel = groqModel
            prefs.provider = provider; prefs.geminiKey = geminiKey; prefs.geminiModel = geminiModel; prefs.apiKey = key; prefs.useAi = useAi; prefs.daysBack = days.toIntOrNull()?.coerceIn(1, 365) ?: 60
            saved = true; onSync()
            if (prefs.fullAi && prefs.activeKey.isNotBlank() && !FullAi.running) (ctx as MainActivity).lifecycleScope.launch { FullAi.run(ctx) }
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
        Text("🎨 المظهر", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PALETTES.forEach { p ->
                Box(Modifier.size(40.dp).clip(CircleShape).background(androidx.compose.ui.graphics.Brush.linearGradient(p.grad))
                    .clickable { ThemeState.name = p.id; prefs.theme = p.id },
                    contentAlignment = Alignment.Center) { if (ThemeState.name == p.id) Text("✓", color = Color.White, fontWeight = FontWeight.Bold) }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("system" to "تلقائي", "light" to "فاتح", "dark" to "داكن", "amoled" to "AMOLED").forEach { (k, l) ->
                FilterChip(selected = ThemeState.mode == k, onClick = { ThemeState.mode = k; prefs.themeMode = k }, label = { Text(l) })
            }
        }
        var quick by remember { mutableStateOf(prefs.quickAdd) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text("⚡ إضافة سريعة من الإشعار"); Text("اكتب \"قهوة 15\" من شريط الإشعارات", style = MaterialTheme.typography.bodySmall, color = Color.Gray) }
            Switch(checked = quick, onCheckedChange = { quick = it; prefs.quickAdd = it; if (it) QuickAdd.post(ctx) else QuickAdd.cancel(ctx) })
        }
        var weekly by remember { mutableStateOf(prefs.weekly) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("📅 ملخص أسبوعي (الجمعة)", Modifier.weight(1f))
            Switch(checked = weekly, onCheckedChange = { weekly = it; prefs.weekly = it })
        }
        var aliases by remember { mutableStateOf(emptyList<String>()) }
        var newAlias by remember { mutableStateOf("") }
        LaunchedEffect(Unit) { aliases = withContext(Dispatchers.IO) { Db.get(ctx).aliases() } }
        Text("🔁 حساباتي", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text("التحويل بين حساباتك (بنك ← برق أو STC Pay) مش بيتحسب دخل ولا مصروف. برق وSTC Pay معروفين تلقائي، وأي اسم أو رقم تضيفه هنا بيتعامل نفس المعاملة.", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(newAlias, { newAlias = it }, singleLine = true, label = { Text("اسمك أو آخر أرقام حساب") }, modifier = Modifier.weight(1f))
            Button(enabled = newAlias.isNotBlank(), onClick = { val a = newAlias; newAlias = ""; scope.launch(Dispatchers.IO) { Db.get(ctx).addAlias(a); aliases = Db.get(ctx).aliases() } }) { Text("ضيف") }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            aliases.forEach { a -> FilterChip(selected = true, onClick = { scope.launch(Dispatchers.IO) { Db.get(ctx).removeAlias(a); aliases = Db.get(ctx).aliases() } }, label = { Text("$a ✕") }) }
        }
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
        FullAiCard(prefs)
        var showAudit by remember { mutableStateOf(false) }
        if (showAudit) AuditDialog { showAudit = false }
        Button(onClick = { showAudit = true }, Modifier.fillMaxWidth()) { Text("🔎 مراجعة الحسابات (إيه محسوب وإيه مستبعد)") }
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
    "راتب" -> "💼"; "تحويل وارد" -> "📥"; "عمولة / مكافأة" -> "🎁"; "دخل آخر" -> "💵"; "رسوم بنكية" -> "🏷️"
    "تسوق" -> "🛍️"; "صحة" -> "💊"; "ترفيه" -> "🎬"; "تحويلات" -> "🔁"; "سحب نقدي" -> "🏧"; "تعليم" -> "🎓"; else -> "📦"
}
