package com.masarif.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

fun fmtMoney(v: Double) = String.format(Locale.US, "%,.0f", v)

/** Number that counts up/down smoothly whenever [value] changes. */
@Composable
fun AnimatedNumber(value: Double, style: TextStyle, color: Color = Color.Unspecified, suffix: String = "") {
    val v by animateFloatAsState(value.toFloat(), tween(900, easing = FastOutSlowInEasing), label = "num")
    Text(fmtMoney(v.toDouble()) + suffix, style = style, color = color, fontWeight = FontWeight.Bold)
}

@Composable
fun GlassChip(text: String) {
    Text(text, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.20f)).padding(horizontal = 12.dp, vertical = 6.dp))
}

/** Gradient hero card with the month total, change vs last month, forecast and "safe to spend today". */
@Composable
fun HeroCard(title: String, total: Double, currency: String, deltaPct: Int?, forecast: Double?, safe: Double?, income: Double) {
    val grad = LocalGrad.current
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(Brush.linearGradient(grad)).padding(22.dp)) {
        // soft decorative circles give the card its glassy depth
        Box(Modifier.size(140.dp).align(Alignment.TopStart).offset(x = (-40).dp, y = (-50).dp).clip(CircleShape).background(Color.White.copy(alpha = 0.08f)))
        Box(Modifier.size(100.dp).align(Alignment.BottomEnd).offset(x = 30.dp, y = 40.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.10f)))
        Column {
            Text(title, color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.labelLarge)
            Row(verticalAlignment = Alignment.Bottom) {
                AnimatedNumber(total, MaterialTheme.typography.displaySmall, Color.White)
                Text(" $currency", color = Color.White.copy(alpha = 0.85f), modifier = Modifier.padding(bottom = 8.dp))
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                deltaPct?.let { GlassChip((if (it > 0) "▲ " else "▼ ") + kotlin.math.abs(it) + "٪ عن الشهر اللي فات") }
                if (income > 0) GlassChip("دخل ${fmtMoney(income)}")
            }
            if (forecast != null || safe != null) Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                forecast?.let { GlassChip("📈 توقع آخر الشهر ${fmtMoney(it)}") }
                safe?.let { GlassChip(if (it >= 0) "✅ تصرف النهارده ${fmtMoney(it)}" else "⛔ فوق الميزانية ${fmtMoney(-it)}/يوم") }
            }
        }
    }
}

@Composable
fun EmptyState(emoji: String, title: String, sub: String = "") {
    Column(Modifier.fillMaxWidth().padding(vertical = 36.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(emoji, fontSize = 44.sp)
        Spacer(Modifier.height(8.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

/** Round avatar tinted with the category colour and holding its icon. */
@Composable
fun Avatar(category: String, size: Dp = 44.dp, emoji: String = catIcon(category)) {
    Box(Modifier.size(size).clip(CircleShape).background(catColor(category).copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
        Text(emoji, fontSize = (size.value * 0.46f).sp)
    }
}

@Composable
fun Donut(slices: List<Pair<String, Double>>, size: Dp = 150.dp, centerTop: String, centerBottom: String) {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(slices) { progress.snapTo(0f); progress.animateTo(1f, tween(900, easing = FastOutSlowInEasing)) }
    val total = slices.sumOf { it.second }.coerceAtLeast(0.0001)
    val track = MaterialTheme.colorScheme.surfaceVariant
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().padding(10.dp)) {
            val stroke = Stroke(width = 22.dp.toPx(), cap = StrokeCap.Butt)
            drawArc(track, 0f, 360f, false, style = stroke, size = Size(this.size.width, this.size.height))
            var start = -90f
            slices.forEach { (cat, v) ->
                val sweep = (v / total * 360f).toFloat() * progress.value
                drawArc(catColor(cat), start, (sweep - 1.5f).coerceAtLeast(0f), false, style = stroke, size = Size(this.size.width, this.size.height))
                start += sweep
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(centerTop, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(centerBottom, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Month calendar where each day is shaded by how much was spent. */
@Composable
fun Heatmap(daily: Map<Int, Double>, daysInMonth: Int, firstDow: Int) {
    val max = (daily.values.maxOrNull() ?: 1.0).coerceAtLeast(1.0)
    val base = MaterialTheme.colorScheme.primary
    val empty = MaterialTheme.colorScheme.surfaceVariant
    val cells = List(firstDow) { 0 } + (1..daysInMonth).toList()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        cells.chunked(7).forEach { week ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                week.forEach { d ->
                    val v = daily[d] ?: 0.0
                    Box(Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(8.dp))
                        .background(if (d == 0) Color.Transparent else if (v <= 0) empty else base.copy(alpha = 0.25f + 0.75f * (v / max).toFloat())),
                        contentAlignment = Alignment.Center) {
                        if (d != 0) Text(d.toString(), fontSize = 10.sp, color = if (v / max > 0.55) Color.White else MaterialTheme.colorScheme.onSurface)
                    }
                }
                repeat(7 - week.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) =
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = modifier.padding(top = 18.dp, bottom = 8.dp))

@Composable
fun DashedDivider() {
    val c = MaterialTheme.colorScheme.outline
    Canvas(Modifier.fillMaxWidth().height(1.dp)) {
        drawLine(c, Offset(0f, 0f), Offset(size.width, 0f), strokeWidth = 2f, pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(12f, 10f)))
    }
}

/** Cumulative-spend line for this period (filled) against the previous period (dashed); draws itself in. */
@Composable
fun LineChart(cur: List<Float>, prev: List<Float>, modifier: Modifier = Modifier) {
    val prog = remember { Animatable(0f) }
    LaunchedEffect(cur) { prog.snapTo(0f); prog.animateTo(1f, tween(1100, easing = FastOutSlowInEasing)) }
    val main = MaterialTheme.colorScheme.primary
    val ghost = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
    Canvas(modifier.fillMaxWidth().height(150.dp)) {
        val maxV = maxOf(cur.maxOrNull() ?: 0f, prev.maxOrNull() ?: 0f, 1f)
        fun line(v: List<Float>): androidx.compose.ui.graphics.Path {
            val p = androidx.compose.ui.graphics.Path()
            v.forEachIndexed { i, y -> val px = if (v.size < 2) 0f else i.toFloat() / (v.size - 1) * size.width; val py = size.height - y / maxV * size.height * 0.92f
                if (i == 0) p.moveTo(px, py) else p.lineTo(px, py) }
            return p
        }
        if (prev.size > 1) drawPath(line(prev), ghost, style = Stroke(width = 3f, pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(14f, 10f))))
        if (cur.size > 1) clipRect(right = size.width * prog.value) {
            val l = line(cur)
            val fill = androidx.compose.ui.graphics.Path().apply { addPath(l); lineTo(size.width * (cur.size - 1).toFloat() / (cur.size - 1), size.height); lineTo(0f, size.height); close() }
            drawPath(fill, Brush.verticalGradient(listOf(main.copy(alpha = 0.35f), Color.Transparent)))
            drawPath(l, main, style = Stroke(width = 6f, cap = StrokeCap.Round))
        }
    }
}

/** Income (green) vs spending (accent) per label. */
@Composable
fun PairBars(items: List<Triple<String, Double, Double>>) {
    val max = (items.maxOfOrNull { maxOf(it.second, it.third) } ?: 1.0).coerceAtLeast(1.0)
    Row(Modifier.fillMaxWidth().height(150.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
        items.forEach { (label, inc, exp) ->
            Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom) {
                    for ((v, col) in listOf(inc to Color(0xFF1B9E6B), exp to MaterialTheme.colorScheme.primary.copy(alpha = 0.85f))) {
                        val f by animateFloatAsState((v / max).toFloat().coerceIn(0.02f, 1f), tween(800), label = "pb")
                        Box(Modifier.width(12.dp).fillMaxHeight(f).clip(RoundedCornerShape(5.dp)).background(col))
                    }
                }
                Text(label, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
