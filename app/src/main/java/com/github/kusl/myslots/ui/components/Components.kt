@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package com.github.kusl.myslots.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.kusl.myslots.core.Outcome
import com.github.kusl.myslots.core.Reels
import com.github.kusl.myslots.core.Symbols
import com.github.kusl.myslots.core.Tier
import com.github.kusl.myslots.ui.theme.Casino

/** A screen's big title, with an optional line under it. */
@Composable
fun ScreenTitle(title: String, subtitle: String? = null, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.headlineMedium.copy(brush = Casino.goldBrush, shadow = Casino.glow(Casino.gold, 12f)),
        )
        if (subtitle != null) {
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = Casino.textDim)
        }
    }
}

/** A rounded card with a faint gold edge. */
@Composable
fun CasinoCard(modifier: Modifier = Modifier, padding: Dp = 16.dp, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier
            .shadow(6.dp, shape)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(Casino.plum.copy(alpha = 0.9f), Casino.card)))
            .border(1.dp, Brush.verticalGradient(listOf(Casino.gold.copy(alpha = 0.55f), Casino.cardBorder)), shape)
            .padding(padding),
        content = content,
    )
}

/** One symbol on a little cream reel tile. */
@Composable
fun SymbolTile(index: Int, size: Dp, highlighted: Boolean = false, dimmed: Boolean = false) {
    val shape = RoundedCornerShape(size * 0.18f)
    Box(
        Modifier
            .size(size)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(Color(0xFFD9CFBA), Casino.cream, Color(0xFFD9CFBA))))
            .border(if (highlighted) 2.dp else 1.dp, if (highlighted) Casino.gold else Color(0x33000000), shape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            Symbols.char(index).toString(),
            color = Casino.symbol(index).copy(alpha = if (dimmed) 0.45f else 1f),
            fontWeight = FontWeight.Black,
            fontSize = (size.value * 0.58f).sp,
            textAlign = TextAlign.Center,
        )
    }
}

/** A result as five tiles, with the winning ones outlined in gold. */
@Composable
fun ReelTiles(reels: Reels, size: Dp, modifier: Modifier = Modifier, showWin: Boolean = true) {
    val winning = Outcome.winningReels(reels)
    val win = showWin && winning.any { it }
    Row(
        modifier.semantics { contentDescription = "Reels ${reels.text.toList().joinToString(" ")}" },
        horizontalArrangement = Arrangement.spacedBy(size * 0.12f),
    ) {
        for (reel in 0 until Symbols.REELS) {
            SymbolTile(reels[reel], size, highlighted = win && winning[reel], dimmed = win && !winning[reel])
        }
    }
}

/** "JACKPOT", "WIN" or nothing, as a coloured pill. */
@Composable
fun TierBadge(outcome: Outcome, modifier: Modifier = Modifier) {
    if (outcome.tier == Tier.NONE) return
    val color = Casino.tier(outcome.tier)
    Box(
        modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.18f))
            .border(1.dp, color, RoundedCornerShape(50))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(
            if (outcome.isJackpot) "JACKPOT" else "WIN",
            color = color,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Black, letterSpacing = 1.sp),
        )
    }
}

/** An outlined button with an icon, for the export and import actions. */
@Composable
fun IconTextButton(@DrawableRes icon: Int, text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    OutlinedButton(onClick = onClick, modifier = modifier, enabled = enabled) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(18.dp))
        Text(text, modifier = Modifier.padding(start = 8.dp))
    }
}

/** A label above a big number. */
@Composable
fun Figure(label: String, value: String, modifier: Modifier = Modifier, color: Color = Casino.text, note: String? = null) {
    Column(modifier) {
        Text(label.uppercase(), style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.5.sp), color = Casino.textDim)
        Text(value, style = MaterialTheme.typography.headlineSmall, color = color)
        if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = Casino.textDim)
    }
}
