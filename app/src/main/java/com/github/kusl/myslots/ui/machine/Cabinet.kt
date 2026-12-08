@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package com.github.kusl.myslots.ui.machine

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.kusl.myslots.R
import com.github.kusl.myslots.ui.theme.Casino
import kotlin.math.floor

/** What the marquee bulbs are doing. */
enum class LightShow { IDLE, SPIN, WIN, JACKPOT }

/**
 * The machine's cabinet: a velvet box with a gold edge and a ring of marquee bulbs that chase
 * slowly at rest, race while the reels spin, flash for a win and cycle through the rainbow for a
 * jackpot. With [reduceMotion] the bulbs glow steadily instead.
 */
@Composable
fun Cabinet(show: LightShow, reduceMotion: Boolean, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(28.dp)
    val transition = rememberInfiniteTransition(label = "marquee")
    val seconds = transition.animateFloat(
        0f, 600f, infiniteRepeatable(tween(600_000, easing = LinearEasing)), label = "clock",
    )
    Box(
        modifier
            .shadow(18.dp, shape, ambientColor = Casino.magenta, spotColor = Casino.gold)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(Casino.plum, Casino.velvet, Color(0xFF12061F))))
            .border(3.dp, Brush.linearGradient(listOf(Casino.goldLight, Casino.goldDeep, Casino.gold, Casino.goldDeep)), shape),
    ) {
        Canvas(Modifier.matchParentSize()) { drawBulbs(show, if (reduceMotion) 0f else seconds.value) }
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 20.dp), content = content)
    }
}

private fun DrawScope.drawBulbs(show: LightShow, t: Float) {
    val r = 3.4.dp.toPx()
    val inset = 9.dp.toPx()
    val spacing = 22.dp.toPx()
    val w = size.width - inset * 2
    val h = size.height - inset * 2
    val perimeter = 2 * (w + h)
    val n = (perimeter / spacing).toInt().coerceAtLeast(8)
    for (i in 0 until n) {
        var d = perimeter * i / n
        val p = when {
            d < w -> Offset(inset + d, inset)
            d < w + h -> { d -= w; Offset(inset + w, inset + d) }
            d < 2 * w + h -> { d -= w + h; Offset(inset + w - d, inset + h) }
            else -> { d -= 2 * w + h; Offset(inset, inset + h - d) }
        }
        val color = when (show) {
            LightShow.IDLE, LightShow.SPIN -> Casino.goldLight
            LightShow.WIN -> Casino.emerald
            LightShow.JACKPOT -> Color.hsv((i * 24f + t * 240f) % 360f, 0.75f, 1f)
        }
        val on = when (show) {
            LightShow.IDLE -> (i + floor(t * 3).toInt()) % 3 == 0
            LightShow.SPIN -> (i + floor(t * 14).toInt()) % 4 < 2
            LightShow.WIN -> (i + floor(t * 5).toInt()) % 2 == 0
            LightShow.JACKPOT -> (i + floor(t * 10).toInt()) % 3 != 0
        }
        if (t == 0f || on) {
            drawCircle(color.copy(alpha = 0.28f), r * 2.6f, p)
            drawCircle(Brush.radialGradient(listOf(Color.White, color), center = p, radius = r), r, p)
        } else {
            drawCircle(color.copy(alpha = 0.22f), r, p)
        }
    }
}

/** The machine's name in glowing gold. */
@Composable
fun Marquee(modifier: Modifier = Modifier) {
    Text(
        "MY SLOTS",
        modifier = modifier.fillMaxWidth(),
        style = MaterialTheme.typography.displaySmall.copy(
            brush = Casino.goldBrush,
            shadow = Casino.glow(Casino.gold, 28f),
            letterSpacing = 6.sp,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        ),
    )
}

/** A little LED readout: SPINS, WINS or JACKPOTS. */
@Composable
fun LedCounter(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF050109))
            .border(1.dp, Color(0xFF2A1844), RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.5.sp), color = Casino.textDim)
        Text(
            value,
            maxLines = 1,
            style = TextStyle(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
                color = color,
                shadow = Casino.glow(color, 14f),
            ),
        )
    }
}

/**
 * The big round SPIN button. While the reels move it looks unlit, but a press still counts: the
 * machine answers with a "not now" buzz, so you always know whether your press worked.
 */
@Composable
fun SpinButton(ready: Boolean, onPress: () -> Unit, modifier: Modifier = Modifier, size: Dp = 128.dp) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.92f else 1f, label = "press")
    val top = if (ready) Color(0xFFFF6A8E) else Color(0xFF8A4A5E)
    val bottom = if (ready) Color(0xFFB0103E) else Color(0xFF4A1E2C)
    Box(
        modifier
            .size(size)
            .scale(scale)
            .shadow(if (pressed) 4.dp else 16.dp, CircleShape, ambientColor = Casino.ruby, spotColor = Casino.ruby)
            .clip(CircleShape)
            .background(Brush.radialGradient(listOf(top, bottom), center = Offset.Unspecified))
            .border(6.dp, Casino.goldBrush, CircleShape)
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onPress)
            .semantics {
                contentDescription = "Spin"
                stateDescription = if (ready) "Ready" else "Reels spinning"
            },
        contentAlignment = Alignment.Center,
    ) {
        // A soft highlight across the top, like a glossy arcade button.
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .padding(top = size * 0.1f)
                .width(size * 0.55f)
                .height(size * 0.22f)
                .clip(RoundedCornerShape(50))
                .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.55f), Color.Transparent))),
        )
        Text(
            "SPIN",
            style = MaterialTheme.typography.headlineMedium.copy(
                color = if (ready) Color.White else Color.White.copy(alpha = 0.55f),
                shadow = Casino.glow(Color.Black, 10f),
                letterSpacing = 3.sp,
            ),
        )
    }
}

/** Starts and stops auto spin. While on, it turns, glows green and counts the spins. */
@Composable
fun AutoButton(on: Boolean, count: Int, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "auto")
    val angle by transition.animateFloat(0f, 360f, infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "spin")
    val glow by transition.animateFloat(0.5f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "glow")
    val shape = RoundedCornerShape(50)
    Row(
        modifier
            .height(52.dp)
            .shadow(if (on) 10.dp else 2.dp, shape, ambientColor = Casino.emerald, spotColor = Casino.emerald)
            .clip(shape)
            .background(
                if (on) Brush.verticalGradient(listOf(Color(0xFF5CF0B0), Color(0xFF0E8C5A))) else Brush.verticalGradient(listOf(Casino.plum, Casino.card)),
            )
            .border(2.dp, if (on) Casino.emerald.copy(alpha = glow) else Casino.gold.copy(alpha = 0.7f), shape)
            .clickable(role = Role.Switch, onClick = onToggle)
            .semantics {
                contentDescription = "Auto spin"
                stateDescription = if (on) "On, $count spins" else "Off"
            }
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            painterResource(R.drawable.ic_autorenew),
            contentDescription = null,
            tint = if (on) Color.White else Casino.gold,
            modifier = Modifier.size(22.dp).rotate(if (on) angle else 0f),
        )
        Text(
            if (on) "STOP · $count" else "AUTO",
            style = MaterialTheme.typography.labelLarge,
            color = if (on) Color.White else Casino.gold,
        )
    }
}

/** A round icon button for the quick sound switch. */
@Composable
fun RoundIconButton(icon: Int, description: String, onClick: () -> Unit, modifier: Modifier = Modifier, dim: Boolean = false) {
    Box(
        modifier
            .size(52.dp)
            .alpha(if (dim) 0.6f else 1f)
            .clip(CircleShape)
            .background(Brush.verticalGradient(listOf(Casino.plum, Casino.card)))
            .border(2.dp, Casino.gold.copy(alpha = 0.7f), CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = Casino.gold, modifier = Modifier.size(24.dp))
    }
}
