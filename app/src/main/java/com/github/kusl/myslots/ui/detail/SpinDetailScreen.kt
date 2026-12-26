@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package com.github.kusl.myslots.ui.detail

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.github.kusl.myslots.AppContainer
import com.github.kusl.myslots.R
import com.github.kusl.myslots.core.Odds
import com.github.kusl.myslots.core.Outcome
import com.github.kusl.myslots.core.Spin
import com.github.kusl.myslots.core.SpinId
import com.github.kusl.myslots.core.Symbols
import com.github.kusl.myslots.ui.Format
import com.github.kusl.myslots.ui.components.CasinoCard
import com.github.kusl.myslots.ui.components.ReelTiles
import com.github.kusl.myslots.ui.components.TierBadge
import com.github.kusl.myslots.ui.theme.Casino

@Composable
fun SpinDetailRoute(container: AppContainer, id: String, onBack: () -> Unit) {
    var spin by remember(id) { mutableStateOf<Spin?>(null) }
    var mine by remember(id) { mutableStateOf(true) }
    var missing by remember(id) { mutableStateOf(false) }
    LaunchedEffect(id) {
        val parsed = runCatching { SpinId.parse(id) }.getOrNull()
        val own = parsed?.let { container.store.find(it) }
        mine = own != null
        spin = own ?: parsed?.let { container.shared.find(it) }
        missing = spin == null
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Back", tint = Casino.gold) }
            Text("Spin", style = MaterialTheme.typography.titleLarge, color = Casino.goldLight)
        }
        val s = spin
        when {
            s != null -> SpinDetail(s, mine)
            missing -> Text("This spin isn't on this phone.", Modifier.padding(24.dp), color = Casino.textDim)
            else -> Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        }
    }
}

/** Everything about one spin: how rare it was, why, when, and how to check it. */
@Composable
fun SpinDetail(spin: Spin, mine: Boolean = true) {
    val outcome = spin.outcome
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(Modifier.widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            CasinoCard(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ReelTiles(spin.reels, size = 52.dp)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(outcome.title, style = MaterialTheme.typography.headlineSmall, color = Casino.tier(outcome.tier))
                        TierBadge(outcome)
                    }
                }
            }

            CasinoCard(Modifier.fillMaxWidth()) {
                Text("HOW RARE", style = MaterialTheme.typography.labelSmall, color = Casino.textDim)
                Text(
                    Odds.oneIn(outcome),
                    style = MaterialTheme.typography.displaySmall.copy(brush = Casino.goldBrush, shadow = Casino.glow(Casino.gold, 16f)),
                )
                Text(
                    "${Odds.percent(outcome.probability)} chance on any spin: ${Odds.ways(outcome)}.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Casino.text,
                )
                Text(outcome.why, style = MaterialTheme.typography.bodyMedium, color = Casino.textDim, modifier = Modifier.padding(top = 8.dp))
            }

            CasinoCard(Modifier.fillMaxWidth()) {
                Text("EVERY OUTCOME", style = MaterialTheme.typography.labelSmall, color = Casino.textDim)
                OddsLadder(outcome)
            }

            CasinoCard(Modifier.fillMaxWidth()) {
                Text("DETAILS", style = MaterialTheme.typography.labelSmall, color = Casino.textDim)
                DetailLine("When", Format.fullTime(spin.atMillis))
                DetailLine("UTC", Format.utc(spin.atMillis))
                DetailLine("Pressed by", if (mine) (if (spin.auto) "Auto spin" else "You") else (if (spin.auto) "Another player's auto spin" else "Another player"))
                if (spin.seq > 0) DetailLine("Spin number", "#${Odds.count(spin.seq)} on this phone")
                SpinIdLine(spin.id)
            }

            CasinoCard(Modifier.fillMaxWidth()) {
                Text("CHECK IT YOURSELF", style = MaterialTheme.typography.labelSmall, color = Casino.textDim)
                Proof(spin)
            }
        }
    }
}

@Composable
private fun OddsLadder(current: Outcome) {
    Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (o in Outcome.winnersByRarity + Outcome.NOTHING) {
            val here = o == current
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (here) Casino.gold.copy(alpha = 0.16f) else androidx.compose.ui.graphics.Color.Transparent)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    (if (here) "▶ " else "") + o.title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (here) Casino.goldLight else Casino.tier(o.tier),
                )
                Text(if (o == Outcome.NOTHING) Odds.percent(o.probability) else Odds.oneIn(o), style = MaterialTheme.typography.bodyMedium, color = Casino.text)
            }
        }
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Column(Modifier.padding(top = 8.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = Casino.textDim)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = Casino.text)
    }
}

@Composable
private fun SpinIdLine(id: SpinId) {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("ID (UUID version 7)", style = MaterialTheme.typography.labelMedium, color = Casino.textDim)
            Text(id.toString(), style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace), color = Casino.text)
        }
        IconButton(onClick = {
            context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Spin ID", id.toString()))
            // Android 13 and newer confirm a copy on their own.
            if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, "ID copied", Toast.LENGTH_SHORT).show()
        }) {
            Icon(painterResource(R.drawable.ic_content_copy), contentDescription = "Copy ID", tint = Casino.gold, modifier = Modifier.size(20.dp))
        }
    }
}

/** Walks through how the ID's random bits become the five symbols. */
@Composable
private fun Proof(spin: Spin) {
    val randB = spin.id.randB
    val value = randB % Symbols.OUTCOMES
    val digits = IntArray(Symbols.REELS).also {
        var v = value
        for (reel in Symbols.REELS - 1 downTo 0) {
            it[reel] = (v % Symbols.COUNT).toInt()
            v /= Symbols.COUNT
        }
    }
    val mono = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
    Text(
        "The result was drawn when the button was pressed and sealed into the ID. Anyone can recompute it:",
        style = MaterialTheme.typography.bodyMedium,
        color = Casino.textDim,
        modifier = Modifier.padding(vertical = 6.dp),
    )
    Text("1. The last 62 bits of the ID (rand_b):", style = MaterialTheme.typography.bodySmall, color = Casino.text)
    Text("   0x" + java.lang.Long.toHexString(randB) + " = " + Odds.count(randB), style = mono, color = Casino.goldLight)
    Text("2. Divide by 36⁵ = ${Odds.count(Symbols.OUTCOMES)} and keep the remainder:", style = MaterialTheme.typography.bodySmall, color = Casino.text)
    Text("   " + Odds.count(value), style = mono, color = Casino.goldLight)
    Text("3. Write that in base 36, five digits, reel 1 first:", style = MaterialTheme.typography.bodySmall, color = Casino.text)
    Text("   " + digits.joinToString(" · "), style = mono, color = Casino.goldLight)
    Text("4. Digit 0–25 is A–Z, 26–35 is 0–9:", style = MaterialTheme.typography.bodySmall, color = Casino.text)
    Text(
        "   " + digits.joinToString("   ") { Symbols.char(it).toString() },
        style = mono,
        color = Casino.goldLight,
        textAlign = TextAlign.Start,
    )
}
