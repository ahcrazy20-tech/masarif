package com.masarif.app

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

val Cairo = FontFamily(
    Font(R.font.cairo_regular, FontWeight.Normal),
    Font(R.font.cairo_semibold, FontWeight.SemiBold),
    Font(R.font.cairo_bold, FontWeight.Bold),
)

class Pal(val id: String, val label: String, val light: Color, val dark: Color, val grad: List<Color>)

val PALETTES = listOf(
    Pal("emerald", "زمردي", Color(0xFF0B6E4F), Color(0xFF6FD3A8), listOf(Color(0xFF0B6E4F), Color(0xFF1FA37A))),
    Pal("ocean", "محيط", Color(0xFF0B5FA5), Color(0xFF8CC8FF), listOf(Color(0xFF0B5FA5), Color(0xFF2B9BD6))),
    Pal("sunset", "غروب", Color(0xFFC2410C), Color(0xFFFFB38A), listOf(Color(0xFFD9481C), Color(0xFFF2A03D))),
    Pal("violet", "بنفسجي", Color(0xFF6D3FC4), Color(0xFFCBB2FF), listOf(Color(0xFF6D3FC4), Color(0xFFA06BE0))),
    Pal("rose", "وردي", Color(0xFFB4235A), Color(0xFFFFB1CB), listOf(Color(0xFFC2375F), Color(0xFFF06A8F))),
)

/** User-chosen look; reading these in composition makes the whole app recompose when they change. */
object ThemeState {
    var name by mutableStateOf("emerald")
    var mode by mutableStateOf("system") // system | light | dark | amoled
    fun load(p: Prefs) { name = p.theme; mode = p.themeMode }
}

val LocalGrad = compositionLocalOf { PALETTES[0].grad }

fun catColor(cat: String): Color = when (cat) {
    "أكل ومطاعم" -> Color(0xFFE8743B); "سوبرماركت" -> Color(0xFF2E9E6B); "مواصلات وبنزين" -> Color(0xFF3B82C4)
    "فواتير واشتراكات" -> Color(0xFF8E5BD0); "تسوق" -> Color(0xFFD9468F); "صحة" -> Color(0xFFD64545)
    "ترفيه" -> Color(0xFFE0A100); "تحويلات" -> Color(0xFF5B7C99); "سحب نقدي" -> Color(0xFF7A8B3C); "تعليم" -> Color(0xFF2AA3A3)
    "راتب", "تحويل وارد", "عمولة / مكافأة", "دخل آخر" -> Color(0xFF1B9E6B); "رسوم بنكية" -> Color(0xFF9C6B3C)
    else -> Color(0xFF8A8F98)
}

private fun style(base: TextStyle) = base.copy(fontFamily = Cairo)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val pal = PALETTES.firstOrNull { it.id == ThemeState.name } ?: PALETTES[0]
    val dark = when (ThemeState.mode) { "light" -> false; "dark", "amoled" -> true; else -> isSystemInDarkTheme() }
    val amoled = ThemeState.mode == "amoled"
    val scheme = if (dark) {
        val bg = if (amoled) Color.Black else Color(0xFF111413)
        darkColorScheme(
            primary = pal.dark, onPrimary = Color(0xFF00241A), background = bg, surface = bg,
            surfaceVariant = lerp(bg, pal.dark, 0.14f), surfaceContainer = lerp(bg, pal.dark, 0.10f),
            secondaryContainer = lerp(bg, pal.dark, 0.28f), primaryContainer = lerp(bg, pal.dark, 0.35f),
            onSurface = Color(0xFFE6E9E7), onSurfaceVariant = Color(0xFFB4BBB7),
        )
    } else {
        val bg = Color(0xFFFAFCFB)
        lightColorScheme(
            primary = pal.light, background = bg, surface = bg,
            surfaceVariant = lerp(Color.White, pal.light, 0.10f), surfaceContainer = lerp(Color.White, pal.light, 0.06f),
            secondaryContainer = lerp(Color.White, pal.light, 0.20f), primaryContainer = lerp(Color.White, pal.light, 0.25f),
        )
    }
    val t = Typography()
    val typo = Typography(
        displayLarge = style(t.displayLarge), displayMedium = style(t.displayMedium), displaySmall = style(t.displaySmall),
        headlineLarge = style(t.headlineLarge), headlineMedium = style(t.headlineMedium), headlineSmall = style(t.headlineSmall),
        titleLarge = style(t.titleLarge), titleMedium = style(t.titleMedium), titleSmall = style(t.titleSmall),
        bodyLarge = style(t.bodyLarge), bodyMedium = style(t.bodyMedium), bodySmall = style(t.bodySmall),
        labelLarge = style(t.labelLarge), labelMedium = style(t.labelMedium), labelSmall = style(t.labelSmall),
    )
    val view = LocalView.current
    SideEffect {
        (view.context as? Activity)?.window?.let { w ->
            w.statusBarColor = scheme.background.toArgb(); w.navigationBarColor = scheme.background.toArgb()
            WindowCompat.getInsetsController(w, view).apply { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark }
        }
    }
    CompositionLocalProvider(LocalGrad provides pal.grad) {
        MaterialTheme(colorScheme = scheme, typography = typo,
            shapes = Shapes(small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(18.dp), large = RoundedCornerShape(26.dp)), content = content)
    }
}
