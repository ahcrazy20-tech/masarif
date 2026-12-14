package com.masarif.app

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

private fun notifListenerGranted(ctx: Context): Boolean =
    NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)

@Composable
fun NotificationListenerCard(prefs: Prefs) {
    val ctx = LocalContext.current
    var enabled by remember { mutableStateOf(prefs.notifEnabled) }
    var granted by remember { mutableStateOf(notifListenerGranted(ctx)) }
    val activity = ctx as? ComponentActivity
    var resumeTick by remember { mutableIntStateOf(0) }
    DisposableEffect(activity) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) { resumeTick++; granted = notifListenerGranted(ctx) }
        }
        activity?.lifecycle?.addObserver(obs)
        onDispose { activity?.lifecycle?.removeObserver(obs) }
    }
    val tick = resumeTick // read so the status refreshes when coming back from system settings
    Column(Modifier.fillMaxWidth()) {
        Text("🔔 إشعارات التطبيقات البنكية", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(
            "بنوك ومحافظ كتير بتبعت إشعار بدل رسالة SMS (الراجحي، الأهلي، STC Pay، برق، انستاباي...). " +
                "فعّل الإذن وهنقرأ الإشعارات المالية دي تلقائي زي الرسايل بالظبط. أكواد التحقق والرسايل الشخصية بتتجاهل، وكل حاجة بتفضل على موبايلك.",
            style = MaterialTheme.typography.bodySmall, color = Color.Gray
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("اقرأ إشعارات البنوك والمحافظ", Modifier.weight(1f))
            Switch(checked = enabled, onCheckedChange = { enabled = it; prefs.notifEnabled = it })
        }
        Text(
            if (granted) "✓ إذن قراءة الإشعارات مفعّل" else "⚠️ الإذن مش مفعّل لسه (tick=$tick)",
            style = MaterialTheme.typography.bodySmall,
            color = if (granted) Color(0xFF2E7D32) else Color.Gray
        )
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = {
            try { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } catch (_: Exception) {}
        }, Modifier.fillMaxWidth()) { Text("افتح إعدادات إذن الإشعارات") }
        Spacer(Modifier.height(4.dp))
        Button(onClick = { granted = notifListenerGranted(ctx) }, Modifier.fillMaxWidth()) { Text("حدّث حالة الإذن") }
    }
}
