package com.wechatai.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val WcaiAccent = Color(0xFFB9ACFF)
val WcaiOnAccent = Color(0xFF241C4D)
val WcaiTint = Color(0xFF292441)
val WcaiGreen = Color(0xFF91EBCB)
val WcaiBg = Color(0xFF05050A)
internal val TwilightBanner = Color(0xFF30276E)
val WcaiSurface = Color(0xFF151422)
val WcaiSurfaceVariant = Color(0xFF222035)
val WcaiText = Color(0xFFF6F3FF)
val WcaiMuted = Color(0xFFB9B6CE)
val WcaiOutline = Color(0xFF67617F)
val WcaiDivider = Color(0xFF302E43)
val WcaiRed = Color(0xFFFF939E)
val WcaiAmber = Color(0xFFFFD18A)
val WcaiOrange = Color(0xFFFFA379)

private val TwilightColors = darkColorScheme(
    primary = WcaiAccent,
    onPrimary = WcaiOnAccent,
    primaryContainer = WcaiTint,
    onPrimaryContainer = WcaiText,
    secondary = WcaiAccent,
    onSecondary = WcaiOnAccent,
    secondaryContainer = WcaiTint,
    onSecondaryContainer = WcaiText,
    tertiary = WcaiGreen,
    background = WcaiBg,
    onBackground = WcaiText,
    surface = WcaiSurface,
    onSurface = WcaiText,
    surfaceVariant = WcaiSurfaceVariant,
    onSurfaceVariant = WcaiMuted,
    surfaceTint = WcaiAccent,
    surfaceContainerLowest = WcaiBg,
    surfaceContainerLow = WcaiSurface,
    surfaceContainer = WcaiSurface,
    surfaceContainerHigh = WcaiSurfaceVariant,
    surfaceContainerHighest = WcaiTint,
    outline = WcaiOutline,
    outlineVariant = WcaiDivider,
    error = WcaiRed,
    onError = Color(0xFF390B19),
)

private val TwilightShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/**
 * 2026-11-28：Typography 不再固定颜色（用户要求清理）——此前 headlineSmall/titleLarge/titleMedium/bodyMedium
 * 固定 WcaiText、bodySmall/labelSmall 固定 WcaiMuted，导致依赖样式色的组件（如 Snackbar）无法通过
 * contentColor/LocalContentColor 控制颜色（白底白字事故根因）。颜色一律由调用处显式给色或经
 * LocalContentColor（onBackground/onSurface = WcaiText）继承；提示类文本已在调用处显式 WcaiMuted。
 */
private val AppTypography = Typography(
    headlineSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 22.sp),
    titleLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 18.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 16.sp),
    bodyMedium = TextStyle(fontSize = 14.sp),
    bodySmall = TextStyle(fontSize = 12.sp),
    labelSmall = TextStyle(fontSize = 11.sp),
)

@Composable
fun WeChatAITheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = TwilightColors,
        shapes = TwilightShapes,
        typography = AppTypography,
        content = content,
    )
}
