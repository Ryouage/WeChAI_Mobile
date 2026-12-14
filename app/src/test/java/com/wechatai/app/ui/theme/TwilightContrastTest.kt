package com.wechatai.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

class TwilightContrastTest {
    private fun checkText(text: Color, surface: Color) {
        val a = text.luminance()
        val b = surface.luminance()
        val ratio = (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)
        assertTrue("$text on $surface has contrast $ratio", ratio >= 4.5f)
    }

    @Test
    fun textAndControlsRemainReadable() {
        for (surface in listOf(WcaiBg, WcaiSurface, WcaiSurfaceVariant, WcaiTint)) {
            for (text in listOf(WcaiText, WcaiMuted, WcaiAccent, WcaiGreen, WcaiRed, WcaiAmber, WcaiOrange)) {
                checkText(text, surface)
            }
        }
        checkText(WcaiOnAccent, WcaiAccent)
    }

    @Test
    fun statusChipOnReplyBannerRemainsReadable() {
        for (color in listOf(WcaiGreen, WcaiRed, WcaiAmber)) {
            checkText(color, color.copy(alpha = 0.12f).compositeOver(TwilightBanner))
        }
    }
}
