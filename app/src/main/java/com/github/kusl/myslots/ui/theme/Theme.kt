package com.github.kusl.myslots.ui.theme

import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.github.kusl.myslots.core.Symbols
import com.github.kusl.myslots.core.Tier

/** The machine's palette: velvet night, polished gold, and neon. */
object Casino {
    val night = Color(0xFF0B0417)
    val velvet = Color(0xFF1C0B33)
    val plum = Color(0xFF2E1250)
    val card = Color(0xFF1F1236)
    val cardBorder = Color(0xFF3D2566)
    val gold = Color(0xFFFFC940)
    val goldLight = Color(0xFFFFE89A)
    val goldDeep = Color(0xFFB8860B)
    val ruby = Color(0xFFE0245E)
    val magenta = Color(0xFFFF4FA3)
    val cyan = Color(0xFF4FE3FF)
    val emerald = Color(0xFF3DDC97)
    val cream = Color(0xFFFFF7E6)
    val text = Color(0xFFF6EEFF)
    val textDim = Color(0xFFB9A8D6)

    val goldBrush: Brush get() = Brush.verticalGradient(listOf(goldLight, gold, goldDeep))
    val backgroundBrush: Brush
        get() = Brush.radialGradient(0f to plum, 0.55f to velvet, 1f to night)

    fun tier(tier: Tier): Color = when (tier) {
        Tier.JACKPOT -> gold
        Tier.WIN -> emerald
        Tier.NONE -> textDim
    }

    /** Every symbol has its own rich colour, spread around the colour wheel by the golden angle. */
    fun symbol(index: Int): Color {
        val hue = (index * 137.508f) % 360f
        return Color.hsv(hue, if (Symbols.isLetter(index)) 0.78f else 0.85f, if (Symbols.isLetter(index)) 0.58f else 0.50f)
    }

    /** A soft glow for neon text. */
    fun glow(color: Color, radius: Float = 18f) = Shadow(color = color.copy(alpha = 0.85f), blurRadius = radius)
}

/** The background every screen sits on. */
fun Modifier.casinoBackground(): Modifier = background(Casino.backgroundBrush)

private val display = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Black, letterSpacing = 1.sp)

@Composable
fun MySlotsTheme(content: @Composable () -> Unit) {
    val colors = darkColorScheme(
        primary = Casino.gold,
        onPrimary = Color(0xFF2A1700),
        primaryContainer = Casino.goldDeep,
        onPrimaryContainer = Color.White,
        secondary = Casino.magenta,
        onSecondary = Color.White,
        secondaryContainer = Casino.plum,
        onSecondaryContainer = Casino.text,
        tertiary = Casino.cyan,
        background = Casino.velvet,
        onBackground = Casino.text,
        surface = Casino.card,
        onSurface = Casino.text,
        surfaceVariant = Casino.plum,
        onSurfaceVariant = Casino.textDim,
        surfaceContainer = Casino.card,
        surfaceContainerHigh = Casino.plum,
        surfaceContainerHighest = Casino.plum,
        surfaceContainerLow = Casino.velvet,
        outline = Casino.cardBorder,
        outlineVariant = Casino.cardBorder,
        error = Casino.ruby,
    )
    val base = Typography()
    val typography = base.copy(
        displayLarge = base.displayLarge.merge(display),
        displayMedium = base.displayMedium.merge(display),
        displaySmall = base.displaySmall.merge(display),
        headlineLarge = base.headlineLarge.merge(display),
        headlineMedium = base.headlineMedium.merge(display),
        headlineSmall = base.headlineSmall.merge(display),
        titleLarge = base.titleLarge.merge(display),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.Bold),
        labelLarge = base.labelLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = 1.sp),
    )
    MaterialTheme(colorScheme = colors, typography = typography, content = content)
}
