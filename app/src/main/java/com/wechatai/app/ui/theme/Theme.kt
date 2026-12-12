package com.wechatai.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val WcaiGreen = Color(0xFF4ADE80)
val WcaiGreenDark = Color(0xFF06240F)
val WcaiBlue = Color(0xFF60A5FA)
val WcaiBg = Color(0xFF0B1220)
val WcaiSurface = Color(0xFF121A27)
val WcaiSurfaceVariant = Color(0xFF1A2435)
val WcaiText = Color(0xFFE6EDF3)
val WcaiMuted = Color(0xFF8B949E)
val WcaiRed = Color(0xFFF87171)
val WcaiAmber = Color(0xFFFBBF24)
val WcaiOrange = Color(0xFFFB923C)

private val DarkColors = darkColorScheme(
    primary = WcaiGreen,
    onPrimary = WcaiGreenDark,
    primaryContainer = Color(0xFF134E2A),
    onPrimaryContainer = Color(0xFFBBF7D0),
    secondary = WcaiBlue,
    onSecondary = Color(0xFF0B1220),
    tertiary = WcaiAmber,
    background = WcaiBg,
    onBackground = WcaiText,
    surface = WcaiSurface,
    onSurface = WcaiText,
    surfaceVariant = WcaiSurfaceVariant,
    onSurfaceVariant = Color(0xFFB8C4D4),
    outline = Color(0xFF334155),
    error = WcaiRed,
    onError = Color(0xFF2A0A0A),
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
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 15.sp),
    bodyMedium = TextStyle(fontSize = 14.sp),
    bodySmall = TextStyle(fontSize = 12.sp),
    labelSmall = TextStyle(fontSize = 11.sp),
)

@Composable
fun WeChatAITheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else DarkColors,
        typography = AppTypography,
        content = content,
    )
}
