@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package com.github.kusl.myslots.ui.machine

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.kusl.myslots.core.Odds
import com.github.kusl.myslots.core.Spin
import com.github.kusl.myslots.ui.components.ReelTiles
import com.github.kusl.myslots.ui.theme.Casino
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.random.Random

private enum class PieceShape { RIBBON, DOT, COIN, STAR }

/** One piece of confetti or one coin. Positions are fractions of the screen; times are seconds. */
private class Particle(
    val x0: Float,
    val y0: Float,
    val vx: Float,
    val vy: Float,
    val gravity: Float,
    val size: Float,
    val color: Color,
    val spin: Float,
    val wobble: Float,
    val phase: Float,
    val delay: Float,
    val shape: PieceShape,
)

private val confettiColors = listOf(
    Casino.gold, Casino.goldLight, Casino.magenta, Casino.cyan, Casino.emerald, Casino.ruby, Color.White, Color(0xFFB388FF),
)

private fun particles(jackpot: Boolean, reduceMotion: Boolean, seed: Long): List<Particle> {
    val random = Random(seed)
    fun r(a: Float, b: Float) = a + random.nextFloat() * (b - a)
    val out = ArrayList<Particle>()
    val rain = if (reduceMotion) 40 else if (jackpot) 120 else 110
    repeat(rain) {
        out += Particle(
            x0 = r(0f, 1f), y0 = r(-0.35f, -0.05f), vx = r(-0.05f, 0.05f), vy = r(0.12f, 0.3f), gravity = r(0.12f, 0.25f),
            size = r(7f, 14f), color = confettiColors[random.nextInt(confettiColors.size)], spin = r(-540f, 540f),
            wobble = r(0.005f, 0.03f), phase = r(0f, 6.28f), delay = r(0f, if (jackpot) 3.5f else 0.8f),
            shape = if (random.nextInt(3) == 0) PieceShape.DOT else PieceShape.RIBBON,
        )
    }
    if (jackpot) {
        // A burst from the middle of the screen...
        repeat(if (reduceMotion) 30 else 110) {
            val angle = r(0f, (2 * PI).toFloat())
            val speed = r(0.35f, 1.05f)
            out += Particle(
                x0 = 0.5f, y0 = 0.42f, vx = cos(angle) * speed * 0.7f, vy = sin(angle) * speed - 0.35f, gravity = 0.95f,
                size = r(8f, 16f), color = confettiColors[random.nextInt(confettiColors.size)], spin = r(-720f, 720f),
                wobble = 0f, phase = 0f, delay = r(0f, 0.15f), shape = if (random.nextInt(4) == 0) PieceShape.STAR else PieceShape.RIBBON,
            )
        }
        // ...then gold coins pouring down.
        repeat(if (reduceMotion) 16 else 70) {
            out += Particle(
                x0 = r(0.02f, 0.98f), y0 = r(-0.3f, -0.05f), vx = r(-0.03f, 0.03f), vy = r(0.25f, 0.5f), gravity = r(0.3f, 0.6f),
                size = r(16f, 26f), color = Casino.gold, spin = r(4f, 11f), wobble = 0f, phase = r(0f, 6.28f),
                delay = r(0.3f, 5f), shape = PieceShape.COIN,
            )
        }
    }
    return out
}

/**
 * A full-screen party for a winner. Wins get a confetti rain and pass touches through, so the
 * player can spin straight on. Jackpots get a white flash, turning gold rays, a confetti burst and
 * a shower of spinning coins; tap to close. [reduceMotion] keeps it short with no flash or rays.
 */
@Composable
fun Celebration(spin: Spin, reduceMotion: Boolean, onFinished: () -> Unit) {
    val jackpot = spin.outcome.isJackpot
    val seconds = when {
        reduceMotion -> 1.8f
        jackpot -> 7f
        else -> 2.8f
    }
    val pieces = remember(spin.id) { particles(jackpot, reduceMotion, spin.id.lsb) }
    val time = remember(spin.id) { mutableFloatStateOf(0f) }
    LaunchedEffect(spin.id) {
        val start = withFrameNanos { it }
        while (time.floatValue < seconds) {
            time.floatValue = (withFrameNanos { it } - start) / 1e9f
        }
        onFinished()
    }

    val dismiss = if (jackpot) {
        Modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onFinished)
    } else {
        Modifier
    }
    Box(Modifier.fillMaxSize().then(dismiss), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val t = time.floatValue
            val fade = ((seconds - t) / 0.6f).coerceIn(0f, 1f)
            if (jackpot) {
                drawRect(Color.Black.copy(alpha = 0.45f * fade))
                if (!reduceMotion) drawRays(t, fade)
                if (!reduceMotion && t < 0.35f) drawRect(Color.White.copy(alpha = 0.6f * (1 - t / 0.35f)))
            }
            for (p in pieces) drawParticle(p, t, fade)
        }
        Column(
            Modifier
                .padding(24.dp)
                .graphicsLayer {
                    val t = time.floatValue
                    val enter = (t / 0.45f).coerceIn(0f, 1f)
                    val pop = if (enter < 1f) easeOutBack(enter) else 1f + 0.035f * sin(t * 6f)
                    scaleX = pop
                    scaleY = pop
                    alpha = (t / 0.15f).coerceIn(0f, 1f) * ((seconds - t) / 0.5f).coerceIn(0f, 1f)
                }
                .semantics { liveRegion = LiveRegionMode.Assertive },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                if (jackpot) "JACKPOT!" else "WINNER!",
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.displayLarge.copy(
                    fontSize = if (jackpot) 64.sp else 52.sp,
                    brush = if (jackpot) Casino.goldBrush else Brush.verticalGradient(listOf(Color.White, Casino.emerald)),
                    shadow = Casino.glow(if (jackpot) Casino.gold else Casino.emerald, 36f),
                    letterSpacing = 3.sp,
                ),
            )
            ReelTiles(spin.reels, size = 40.dp)
            Text(
                spin.outcome.title,
                style = MaterialTheme.typography.headlineSmall.copy(shadow = Casino.glow(Color.Black, 12f)),
                color = Color.White,
            )
            Text(
                "${Odds.oneIn(spin.outcome)} · ${Odds.percent(spin.outcome.probability)}",
                style = MaterialTheme.typography.titleMedium.copy(shadow = Casino.glow(Color.Black, 10f)),
                color = Casino.goldLight,
            )
            if (jackpot) Text("Tap to continue", style = MaterialTheme.typography.bodySmall, color = Casino.textDim)
        }
    }
}

private fun easeOutBack(x: Float): Float {
    val c1 = 1.70158f
    val c3 = c1 + 1
    val u = x - 1
    return 1 + c3 * u * u * u + c1 * u * u
}

private fun DrawScope.drawRays(t: Float, fade: Float) {
    val center = Offset(size.width / 2, size.height * 0.42f)
    val radius = max(size.width, size.height) * 1.2f
    val rays = 18
    rotate(t * 22f, center) {
        for (i in 0 until rays) {
            if (i % 2 == 1) continue
            val a0 = (2 * PI * i / rays).toFloat()
            val a1 = (2 * PI * (i + 1) / rays).toFloat()
            val path = Path().apply {
                moveTo(center.x, center.y)
                lineTo(center.x + cos(a0) * radius, center.y + sin(a0) * radius)
                lineTo(center.x + cos(a1) * radius, center.y + sin(a1) * radius)
                close()
            }
            drawPath(path, Brush.radialGradient(listOf(Casino.gold.copy(alpha = 0.32f * fade), Color.Transparent), center, radius))
        }
    }
}

private fun DrawScope.drawParticle(p: Particle, t: Float, fade: Float) {
    val life = t - p.delay
    if (life < 0) return
    val x = (p.x0 + p.vx * life + p.wobble * sin(life * 5 + p.phase)) * size.width
    val y = (p.y0 + p.vy * life + 0.5f * p.gravity * life * life) * size.height
    if (y > size.height + 40 || x < -40 || x > size.width + 40) return
    val s = p.size * density / 2.6f
    val center = Offset(x, y)
    when (p.shape) {
        PieceShape.RIBBON -> rotate(p.spin * life + p.phase * 57f, center) {
            // Flutter: the ribbon's visible width swings as it tumbles.
            val w = s * (0.35f + 0.65f * abs(cos(life * 7 + p.phase)))
            drawRect(p.color.copy(alpha = fade), Offset(x - w / 2, y - s * 0.3f), Size(w, s * 0.6f))
        }
        PieceShape.DOT -> drawCircle(p.color.copy(alpha = fade), s * 0.32f, center)
        PieceShape.STAR -> rotate(p.spin * life, center) {
            val path = Path()
            for (k in 0 until 10) {
                val r = if (k % 2 == 0) s * 0.6f else s * 0.25f
                val a = (PI / 5 * k - PI / 2).toFloat()
                val px = x + cos(a) * r
                val py = y + sin(a) * r
                if (k == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            path.close()
            drawPath(path, p.color.copy(alpha = fade))
        }
        PieceShape.COIN -> {
            // A coin spinning on its axis: its width follows |cos|, with a darker rim.
            val w = s * abs(cos(life * p.spin + p.phase)).coerceAtLeast(0.08f)
            val topLeft = Offset(x - w / 2, y - s / 2)
            drawOval(Casino.goldDeep.copy(alpha = fade), topLeft, Size(w, s))
            drawOval(
                Brush.linearGradient(listOf(Casino.goldLight, Casino.gold, Casino.goldDeep), topLeft, topLeft + Offset(w, s)),
                topLeft + Offset(w * 0.12f, s * 0.1f),
                Size(w * 0.76f, s * 0.8f),
                alpha = fade,
            )
        }
    }
}
