package com.github.kusl.myslots.ui.stats

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.kusl.myslots.AppContainer
import com.github.kusl.myslots.core.Odds
import com.github.kusl.myslots.core.Outcome
import com.github.kusl.myslots.core.Spin
import com.github.kusl.myslots.core.SpinStats
import com.github.kusl.myslots.core.Symbols
import com.github.kusl.myslots.ui.Format
import com.github.kusl.myslots.ui.components.CasinoCard
import com.github.kusl.myslots.ui.components.Figure
import com.github.kusl.myslots.ui.components.ScreenTitle
import com.github.kusl.myslots.ui.theme.Casino
import java.util.Locale

@Composable
fun StatsRoute(container: AppContainer, everyone: Boolean, onEveryone: (Boolean) -> Unit, onOpenSpin: (Spin) -> Unit) {
    if (everyone) {
        EveryoneRoute(container, onOpenSpin) { WhoseStats(everyone = true, onEveryone) }
    } else {
        val stats by container.store.stats.collectAsStateWithLifecycle()
        StatsContent(stats) { WhoseStats(everyone = false, onEveryone) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WhoseStats(everyone: Boolean, onEveryone: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = !everyone, onClick = { onEveryone(false) }, label = { Text("You") })
        FilterChip(selected = everyone, onClick = { onEveryone(true) }, label = { Text("Everyone") })
    }
}

@Composable
fun StatsContent(stats: SpinStats?, header: @Composable () -> Unit = {}) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        ScreenTitle("Stats", "Everything you've spun, against what the odds predict")
        header()
        if (stats == null) {
            Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Column
        }
        Column(Modifier.widthIn(max = 720.dp).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            CasinoCard(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Figure("Spins", Odds.count(stats.total), color = Casino.goldLight, note = "${Odds.count(stats.manual)} by you · ${Odds.count(stats.auto)} auto")
                }
                WinFigures(stats)
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Figure("Since last win", Odds.count(stats.sinceWin), Modifier.weight(1f), note = "spins")
                    Figure("Since last jackpot", Odds.count(stats.sinceJackpot), Modifier.weight(1f), note = "spins")
                }
                stats.rarest?.let {
                    Text(
                        "Rarest so far: ${it.title} (${Odds.oneIn(it)})",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Casino.goldLight,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
                stats.firstAtMillis?.let {
                    Text("First spin ${Format.dateTime(it)}", style = MaterialTheme.typography.bodySmall, color = Casino.textDim, modifier = Modifier.padding(top = 4.dp))
                }
            }

            SeenAndExpected(stats)
        }
    }
}

@Composable
internal fun WinFigures(stats: SpinStats) {
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Figure(
            "Wins",
            Odds.count(stats.wins),
            Modifier.weight(1f),
            color = Casino.emerald,
            note = "expected ${expected(stats.total * Outcome.WINNING_WAYS.toDouble() / Symbols.OUTCOMES)}",
        )
        Figure(
            "Jackpots",
            Odds.count(stats.jackpots),
            Modifier.weight(1f),
            color = Casino.gold,
            note = "expected ${expected(stats.total * Outcome.JACKPOT_WAYS.toDouble() / Symbols.OUTCOMES)}",
        )
    }
}

@Composable
internal fun SeenAndExpected(stats: SpinStats) {
    CasinoCard(Modifier.fillMaxWidth()) {
        Text("SEEN AND EXPECTED", style = MaterialTheme.typography.labelSmall, color = Casino.textDim)
        Text(
            "Each bar is how often an outcome came up compared with the long-run average for ${Odds.count(stats.total)} spins. " +
                "The gold tick is the average. Rare outcomes swing a lot until there are many spins.",
            style = MaterialTheme.typography.bodySmall,
            color = Casino.textDim,
            modifier = Modifier.padding(vertical = 6.dp),
        )
        for (o in Outcome.winnersByRarity + Outcome.NOTHING) OutcomeBar(o, stats)
    }
}

private fun expected(value: Double): String = when {
    value < 10 -> String.format(Locale.getDefault(), "%.2f", value)
    else -> Odds.count(Math.round(value))
}

@Composable
private fun OutcomeBar(outcome: Outcome, stats: SpinStats) {
    val seen = stats.count(outcome)
    val expected = stats.expected(outcome)
    // Bars are scaled so the expected count sits at the middle; double or more fills the bar.
    val ratio = if (expected > 0) (seen / expected / 2).toFloat().coerceIn(0f, 1f) else 0f
    val color = Casino.tier(outcome.tier)
    Column(
        Modifier.fillMaxWidth().padding(vertical = 6.dp).semantics {
            contentDescription = "${outcome.title}: seen $seen times, expected ${expected(expected)}"
        },
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(outcome.title, style = MaterialTheme.typography.bodyMedium, color = if (outcome.isWin) color else Casino.text)
            Text(
                "${Odds.count(seen)} seen · ${expected(expected)} expected",
                style = MaterialTheme.typography.bodySmall,
                color = Casino.textDim,
            )
        }
        Canvas(Modifier.fillMaxWidth().height(10.dp).padding(top = 3.dp)) {
            val r = CornerRadius(size.height / 2)
            drawRoundRect(Color(0x33FFFFFF), cornerRadius = r)
            if (ratio > 0f) drawRoundRect(color, size = Size(size.width * ratio, size.height), cornerRadius = r)
            val mid = size.width / 2
            drawLine(Casino.gold, Offset(mid, -2f), Offset(mid, size.height + 2f), strokeWidth = 3f)
        }
    }
}
