package com.monelog.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val Bg = Color(0xFF15151C)
val Surface1 = Color(0xFF22222C)
val Surface2 = Color(0xFF2C2C38)
val Accent = Color(0xFF4494F1)
val Purple = Color(0xFFA855F7)
val IncomeGreen = Color(0xFF3CC46E)
val ExpenseRed = Color(0xFFEF4B4B)
val Muted = Color(0xFF9A9AAB)

private val scheme = darkColorScheme(
    primary = Accent,
    onPrimary = Color.White,
    secondary = Purple,
    onSecondary = Color.White,
    background = Bg,
    onBackground = Color(0xFFF2F2F7),
    surface = Bg,
    onSurface = Color(0xFFF2F2F7),
    surfaceVariant = Surface1,
    onSurfaceVariant = Muted,
    surfaceContainer = Surface1,
    surfaceContainerHigh = Surface2,
    surfaceContainerHighest = Surface2,
    surfaceContainerLow = Surface1,
    error = ExpenseRed,
    outline = Color(0xFF44445A),
)

private val base = Typography()
private val Rounded = FontFamily.SansSerif
val typography = Typography(
    headlineLarge = base.headlineLarge.copy(fontWeight = FontWeight.Bold, fontFamily = Rounded),
    headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.Bold, fontFamily = Rounded),
    titleLarge = base.titleLarge.copy(fontWeight = FontWeight.Bold),
    titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    bodyLarge = base.bodyLarge,
    labelSmall = TextStyle(fontSize = 12.sp, color = Muted),
)

@Composable
fun MonelogTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, typography = typography, content = content)
}
