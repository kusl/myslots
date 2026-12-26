package com.github.kusl.myslots.ui.stats

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.kusl.myslots.AppContainer
import com.github.kusl.myslots.core.Odds
import com.github.kusl.myslots.core.SharedSpin
import com.github.kusl.myslots.core.Spin
import com.github.kusl.myslots.core.World
import com.github.kusl.myslots.share.ShareState
import com.github.kusl.myslots.ui.Format
import com.github.kusl.myslots.ui.components.CasinoCard
import com.github.kusl.myslots.ui.components.Figure
import com.github.kusl.myslots.ui.components.ReelTiles
import com.github.kusl.myslots.ui.components.ScreenTitle
import com.github.kusl.myslots.ui.settings.ShareDialog
import com.github.kusl.myslots.ui.settings.shareLine
import com.github.kusl.myslots.ui.theme.Casino

@Composable
fun EveryoneRoute(container: AppContainer, onOpenSpin: (Spin) -> Unit, header: @Composable () -> Unit) {
    val world by container.shared.world.collectAsStateWithLifecycle()
    val settings by container.settings.state.collectAsStateWithLifecycle()
    val share by container.share.state.collectAsStateWithLifecycle()
    var asking by rememberSaveable { mutableStateOf(false) }
    EveryoneContent(world, settings.shareSpins, share, onShare = { asking = true }, onOpenSpin = onOpenSpin, header = header)
    if (asking) {
        ShareDialog(
            onAccept = {
                asking = false
                container.settings.edit { it.copy(shareSpins = true) }
            },
            onDecline = { asking = false },
        )
    }
}

@Composable
fun EveryoneContent(
    world: World?,
    on: Boolean,
    share: ShareState,
    onShare: () -> Unit,
    onOpenSpin: (Spin) -> Unit,
    header: @Composable () -> Unit = {},
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        ScreenTitle("Stats", "Spins shared by everyone, against what the odds predict")
        header()
        if (world == null) {
            Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Column
        }
        val stats = world.stats
        Column(Modifier.widthIn(max = 720.dp).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (!on) {
                CasinoCard(Modifier.fillMaxWidth()) {
                    Text(
                        "Share your spins with everyone, and see how everyone else's turned out. Nothing leaves this phone until you say so.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Casino.text,
                    )
                    Button(onClick = onShare, modifier = Modifier.padding(top = 10.dp)) { Text("Share my spins") }
                }
            }
            if (on || stats.total > 0) {
                CasinoCard(Modifier.fillMaxWidth()) {
                    Figure("Spins", Odds.count(stats.total), color = Casino.goldLight, note = "${Odds.count(stats.manual)} by hand · ${Odds.count(stats.auto)} auto")
                    WinFigures(stats)
                    stats.rarest?.let {
                        Text(
                            "Rarest so far: ${it.title} (${Odds.oneIn(it)})",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Casino.goldLight,
                            modifier = Modifier.padding(top = 12.dp),
                        )
                    }
                    Text(
                        shareLine(on, share),
                        style = MaterialTheme.typography.bodySmall,
                        color = Casino.textDim,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            }
            if (stats.total > 0) {
                Latest("LATEST JACKPOTS", world.jackpots, onOpenSpin)
                Latest("LATEST WINS", world.wins, onOpenSpin)
                SeenAndExpected(stats)
                Text(
                    "Anyone can send spins to the server, made-up ones too. Each result here is worked out from its spin's ID, but nobody can check that the ID was drawn fairly.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Casino.textDim,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun Latest(title: String, spins: List<SharedSpin>, onOpen: (Spin) -> Unit) {
    if (spins.isEmpty()) return
    CasinoCard(Modifier.fillMaxWidth()) {
        Text(title, style = MaterialTheme.typography.labelSmall, color = Casino.textDim)
        for ((spin, mine) in spins) {
            Row(
                Modifier.fillMaxWidth().clickable { onOpen(spin) }.padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ReelTiles(spin.reels, size = 24.dp)
                Column(Modifier.weight(1f)) {
                    Text(spin.outcome.title, style = MaterialTheme.typography.titleSmall, color = Casino.tier(spin.outcome.tier))
                    Text(
                        Format.shortTime(spin.atMillis) + if (mine) " · you" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = Casino.textDim,
                    )
                }
            }
        }
    }
}
