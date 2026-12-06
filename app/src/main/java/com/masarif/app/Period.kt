package com.masarif.app

import android.app.DatePickerDialog
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** The date range every screen, chart and analysis works on. */
object PeriodState {
    var kind by mutableStateOf("month")          // week | month | m3 | m6 | year | custom
    var offset by mutableIntStateOf(0)           // steps back (week/month/year)
    var from by mutableLongStateOf(0L)           // custom range start
    var to by mutableLongStateOf(0L)             // custom range end (inclusive day)

    private fun cal() = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }

    fun load(p: Prefs) { kind = p.periodKind }

    fun range(): Pair<Long, Long> = when (kind) {
        "week" -> cal().let { c ->
            c.set(Calendar.DAY_OF_WEEK, Calendar.SUNDAY); c.add(Calendar.WEEK_OF_YEAR, offset)
            val f = c.timeInMillis; c.add(Calendar.WEEK_OF_YEAR, 1); f to c.timeInMillis
        }
        "m3" -> monthRange(-2).first to monthRange(1).first
        "m6" -> monthRange(-5).first to monthRange(1).first
        "year" -> cal().let { c ->
            c.set(Calendar.DAY_OF_YEAR, 1); c.add(Calendar.YEAR, offset)
            val f = c.timeInMillis; c.add(Calendar.YEAR, 1); f to c.timeInMillis
        }
        "custom" -> (if (from > 0) from else monthRange(0).first) to ((if (to > 0) to else System.currentTimeMillis()) + 86_400_000L)
        else -> monthRange(offset)
    }

    fun prevRange(): Pair<Long, Long> = range().let { (f, t) -> (f - (t - f)) to f }
    fun isCurrentMonth() = kind == "month" && offset == 0
    fun canStep() = kind == "week" || kind == "month" || kind == "year"
    fun step(dir: Int) { if (canStep()) offset = (offset + dir).coerceAtMost(0) }
    fun set(k: String) { kind = k; offset = 0 }

    fun label(): String {
        val (f, t) = range()
        return when (kind) {
            "week" -> SimpleDateFormat("d MMM", Locale("ar")).let { it.format(f) + " – " + it.format(t - 1) }
            "m3" -> "آخر ٣ شهور"; "m6" -> "آخر ٦ شهور"
            "year" -> SimpleDateFormat("yyyy", Locale("ar")).format(f)
            "custom" -> SimpleDateFormat("d MMM yy", Locale("ar")).let { it.format(f) + " – " + it.format(t - 1) }
            else -> SimpleDateFormat("MMMM yyyy", Locale("ar")).format(f)
        }
    }
}

/** ‹ [period ▾] › : step through periods or open the picker. */
@Composable
fun PeriodBar() {
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        TextButton(onClick = { PeriodState.step(-1) }, enabled = PeriodState.canStep()) { Text("‹") }
        Text(PeriodState.label() + "  ▾", Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).clickable { open = true }.padding(vertical = 8.dp),
            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        TextButton(onClick = { PeriodState.step(1) }, enabled = PeriodState.canStep() && PeriodState.offset < 0) { Text("›") }
    }
    if (open) PeriodDialog { open = false }
}

@Composable
private fun PeriodDialog(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    val fmt = remember { SimpleDateFormat("d MMM yyyy", Locale("ar")) }
    fun pick(initial: Long, set: (Long) -> Unit) {
        val c = Calendar.getInstance().apply { timeInMillis = if (initial > 0) initial else System.currentTimeMillis() }
        DatePickerDialog(ctx, { _, y, m, d -> set(Calendar.getInstance().apply { set(y, m, d, 0, 0, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis) },
            c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show()
    }
    fun choose(k: String) { PeriodState.set(k); prefs.periodKind = k; onClose() }
    AlertDialog(onDismissRequest = onClose, title = { Text("اختار الفترة") },
        text = {
            Column {
                listOf("week" to "الأسبوع ده", "month" to "الشهر ده", "m3" to "آخر ٣ شهور", "m6" to "آخر ٦ شهور", "year" to "السنة دي").forEach { (k, l) ->
                    Row(Modifier.fillMaxWidth().clickable { choose(k) }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = PeriodState.kind == k && (k != "month" || PeriodState.offset == 0), onClick = { choose(k) }); Text(l)
                    }
                }
                Row(Modifier.fillMaxWidth().clickable { PeriodState.set("month"); PeriodState.offset = -1; prefs.periodKind = "month"; onClose() }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = PeriodState.kind == "month" && PeriodState.offset == -1, onClick = { PeriodState.set("month"); PeriodState.offset = -1; onClose() }); Text("الشهر اللي فات")
                }
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                Text("📅 فترة مخصصة", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { pick(PeriodState.from) { PeriodState.from = it } }) { Text(if (PeriodState.from > 0) fmt.format(Date(PeriodState.from)) else "من") }
                    OutlinedButton(onClick = { pick(PeriodState.to) { PeriodState.to = it } }) { Text(if (PeriodState.to > 0) fmt.format(Date(PeriodState.to)) else "إلى") }
                }
                TextButton(enabled = PeriodState.from > 0 && PeriodState.to >= PeriodState.from, onClick = { choose("custom") }) { Text("طبّق الفترة") }
            }
        }, confirmButton = { TextButton(onClick = onClose) { Text("اقفل") } })
}
