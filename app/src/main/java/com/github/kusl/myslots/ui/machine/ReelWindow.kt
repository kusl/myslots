package com.github.kusl.myslots.ui.machine

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import com.github.kusl.myslots.core.Outcome
import com.github.kusl.myslots.core.Reels
import com.github.kusl.myslots.core.Spin
import com.github.kusl.myslots.core.SpinInProgress
import com.github.kusl.myslots.core.Symbols
import com.github.kusl.myslots.ui.theme.Casino
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min

/**
 * The five reels behind glass. Everything is drawn in one Canvas and only the draw phase reads the
 * clock, so a spinning frame costs no recomposition.
 *
 * [elapsedMs] is read while drawing: milliseconds since [spinning] started.
 * [result] is the finished spin whose winning reels glow, or null.
 */
@Composable
fun ReelWindow(
    showing: Reels,
    spinning: SpinInProgress?,
    elapsedMs: () -> Double,
    result: Spin?,
    modifier: Modifier = Modifier,
    heightLimit: Dp = Dp.Unspecified,
) {
    val measurer = rememberTextMeasurer(cacheSize = 48)
    val transition = rememberInfiniteTransition(label = "reels")
    val pulse = transition.animateFloat(0f, 1f, infiniteRepeatable(tween(650, easing = LinearEasing), RepeatMode.Reverse), label = "pulse")
    val winning = remember(result) { result?.let { Outcome.winningReels(it.reels) } }
    val density = LocalDensity.current
    val layouts = remember { HashMap<Int, TextLayoutResult>() }
    val layoutCell = remember { floatArrayOf(-1f) }

    BoxWithConstraints(modifier.fillMaxWidth()) {
        val pad = 14.dp
        val gap = 6.dp
        val fromWidth = (maxWidth - pad * 2 - gap * 4) / 5
        val cell = if (heightLimit != Dp.Unspecified) min(fromWidth, (heightLimit - pad * 2) / 3) else fromWidth
        val height = cell * 3 + pad * 2
        val description = if (spinning != null) "Reels spinning" else "Reels show ${showing.text.toList().joinToString(" ")}"

        Canvas(Modifier.fillMaxWidth().height(height).semantics { contentDescription = description }) {
            val padPx = pad.toPx()
            val gapPx = gap.toPx()
            val cellPx = cell.toPx()
            val reelW = cellPx
            val totalW = reelW * 5 + gapPx * 4
            val left = (size.width - totalW) / 2
            val top = padPx
            val midY = top + cellPx * 1.5f
            val e = spinning?.let { elapsedMs() } ?: 0.0
            val plan = spinning?.plan

            if (layoutCell[0] != cellPx) {
                layouts.clear()
                layoutCell[0] = cellPx
            }
            val style = with(density) {
                TextStyle(fontSize = (cellPx * 0.62f).toSp(), fontWeight = FontWeight.Black, fontFamily = FontFamily.SansSerif)
            }

            drawFrame(left - padPx * 0.6f, top - padPx * 0.6f, totalW + padPx * 1.2f, cellPx * 3 + padPx * 1.2f)

            for (reel in 0 until Symbols.REELS) {
                val x = left + reel * (reelW + gapPx)
                val position = plan?.position(reel, e) ?: showing[reel].toDouble()
                val speed = plan?.speed(reel, e) ?: 0.0
                clipRect(x, top, x + reelW, top + cellPx * 3) {
                    drawRect(
                        Brush.verticalGradient(
                            0f to Color(0xFF8E846F), 0.18f to Color(0xFFE9E1CC), 0.5f to Casino.cream,
                            0.82f to Color(0xFFE9E1CC), 1f to Color(0xFF8E846F),
                            startY = top, endY = top + cellPx * 3,
                        ),
                        topLeft = Offset(x, top),
                        size = Size(reelW, cellPx * 3),
                    )
                    val base = floor(position).toInt()
                    for (k in -2..2) {
                        val index = Math.floorMod(base + k, Symbols.COUNT)
                        val offsetCells = (base + k - position).toFloat()
                        val y = midY - offsetCells * cellPx
                        if (y < top - cellPx || y > top + cellPx * 4) continue
                        val layout = layouts.getOrPut(index) { measurer.measure(Symbols.char(index).toString(), style) }
                        drawSymbol(layout, index, x + reelW / 2, y, offsetCells, speed, cellPx)
                    }
                    // Shade the top and bottom so the strip looks like a turning drum.
                    drawRect(
                        Brush.verticalGradient(
                            0f to Color(0x99000000), 0.28f to Color.Transparent, 0.72f to Color.Transparent, 1f to Color(0x99000000),
                            startY = top, endY = top + cellPx * 3,
                        ),
                        topLeft = Offset(x, top),
                        size = Size(reelW, cellPx * 3),
                    )
                }

                val corner = CornerRadius(cellPx * 0.08f)
                val stopped = plan == null || plan.stopped(reel, e)
                if (plan != null && plan.teaseFrom >= 1 && plan.teases(reel) && !stopped && e >= plan.stopAtMs[plan.teaseFrom - 1]) {
                    val glow = 0.45f + 0.55f * pulse.value
                    drawRoundRect(Casino.magenta.copy(alpha = 0.35f * glow), Offset(x - 4, top - 4), Size(reelW + 8, cellPx * 3 + 8), corner, style = Stroke(10f))
                    drawRoundRect(Casino.magenta.copy(alpha = glow), Offset(x, top), Size(reelW, cellPx * 3), corner, style = Stroke(4f))
                } else if (winning != null && spinning == null && winning.any { it }) {
                    if (winning[reel]) {
                        val glow = 0.55f + 0.45f * pulse.value
                        drawRoundRect(Casino.gold.copy(alpha = 0.3f * glow), Offset(x - 5, top - 5), Size(reelW + 10, cellPx * 3 + 10), corner, style = Stroke(12f))
                        drawRoundRect(Casino.goldLight.copy(alpha = glow), Offset(x, top), Size(reelW, cellPx * 3), corner, style = Stroke(5f))
                    } else {
                        drawRect(Color(0x66000000), Offset(x, top), Size(reelW, cellPx * 3))
                    }
                }
            }
            drawPayline(left, totalW, midY, padPx)
        }
    }
}

/** One symbol, squashed toward the drum's edges and smeared when the strip moves fast. */
private fun DrawScope.drawSymbol(layout: TextLayoutResult, index: Int, cx: Float, y: Float, offsetCells: Float, speed: Double, cellPx: Float) {
    val curve = cos((offsetCells * 0.55f).coerceIn(-1.5f, 1.5f))
    val stretch = 1f + min(0.6f, (speed * 14).toFloat())
    val color = Casino.symbol(index)
    val topLeft = Offset(cx - layout.size.width / 2f, y - layout.size.height / 2f)
    val alpha = (1f - abs(offsetCells) * 0.18f).coerceIn(0.2f, 1f)
    scale(scaleX = 1f, scaleY = curve * stretch, pivot = Offset(cx, y)) {
        if (speed > 0.012) {
            // Motion blur: faint copies trailing above and below.
            val smear = (speed * 16 * cellPx * 0.5).toFloat().coerceAtMost(cellPx * 0.45f)
            drawText(layout, color = color, topLeft = topLeft.copy(y = topLeft.y - smear), alpha = alpha * 0.22f)
            drawText(layout, color = color, topLeft = topLeft.copy(y = topLeft.y + smear), alpha = alpha * 0.22f)
            drawText(layout, color = color, topLeft = topLeft, alpha = alpha * 0.6f)
        } else {
            drawText(layout, color = Color(0x33000000), topLeft = topLeft + Offset(2f, 3f), alpha = alpha)
            drawText(layout, color = color, topLeft = topLeft, alpha = alpha)
        }
    }
}

/** The dark window and polished gold bezel around the reels. */
private fun DrawScope.drawFrame(x: Float, y: Float, w: Float, h: Float) {
    val r = CornerRadius(w * 0.035f)
    drawRoundRect(Brush.verticalGradient(listOf(Color(0xFF07020F), Color(0xFF1A0B2E))), Offset(x, y), Size(w, h), r)
    drawRoundRect(
        Brush.linearGradient(listOf(Casino.goldLight, Casino.goldDeep, Casino.gold, Casino.goldDeep, Casino.goldLight), Offset(x, y), Offset(x + w, y + h)),
        Offset(x, y),
        Size(w, h),
        r,
        style = Stroke(width = 5f),
    )
}

/** The red line the result is read on, with gold pointers either side. */
private fun DrawScope.drawPayline(left: Float, width: Float, midY: Float, pad: Float) {
    drawLine(Casino.ruby.copy(alpha = 0.35f), Offset(left - 4, midY), Offset(left + width + 4, midY), strokeWidth = 7f)
    drawLine(Casino.ruby.copy(alpha = 0.85f), Offset(left - 4, midY), Offset(left + width + 4, midY), strokeWidth = 2.5f)
    val s = pad * 0.55f
    val leftArrow = Path().apply {
        moveTo(left - pad * 0.95f, midY - s)
        lineTo(left - pad * 0.95f + s * 1.1f, midY)
        lineTo(left - pad * 0.95f, midY + s)
        close()
    }
    val rightArrow = Path().apply {
        moveTo(left + width + pad * 0.95f, midY - s)
        lineTo(left + width + pad * 0.95f - s * 1.1f, midY)
        lineTo(left + width + pad * 0.95f, midY + s)
        close()
    }
    drawPath(leftArrow, Casino.gold)
    drawPath(rightArrow, Casino.gold)
}
