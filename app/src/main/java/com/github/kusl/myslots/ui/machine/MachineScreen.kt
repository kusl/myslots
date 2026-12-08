package com.github.kusl.myslots.ui.machine

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.kusl.myslots.AppContainer
import com.github.kusl.myslots.R
import com.github.kusl.myslots.core.Cue
import com.github.kusl.myslots.core.CueTracker
import com.github.kusl.myslots.core.Odds
import com.github.kusl.myslots.core.Outcome
import com.github.kusl.myslots.core.Reels
import com.github.kusl.myslots.core.Spin
import com.github.kusl.myslots.core.SpinInProgress
import com.github.kusl.myslots.core.SpinStats
import com.github.kusl.myslots.data.HistoryFilter
import com.github.kusl.myslots.ui.components.ReelTiles
import com.github.kusl.myslots.ui.theme.Casino
import kotlinx.coroutines.delay

/** Everything the machine screen shows, so the layout can be tested without the app around it. */
data class MachineUi(
    val showing: Reels = Reels.START,
    val spinning: SpinInProgress? = null,
    val last: Spin? = null,
    val stats: SpinStats? = null,
    val recent: List<Spin> = emptyList(),
    val autoSpin: Boolean = false,
    val autoCount: Int = 0,
    val sound: Boolean = true,
    val teasing: Boolean = false,
    val denied: Boolean = false,
    val reduceMotion: Boolean = false,
    val lights: LightShow = LightShow.IDLE,
)

class MachineActions(
    val onSpin: () -> Unit = {},
    val onAuto: () -> Unit = {},
    val onSound: () -> Unit = {},
    val onOpenSpin: (Spin) -> Unit = {},
)

/** The machine screen, wired to the app: the machine, settings, totals, sound and haptics. */
@Composable
fun MachineRoute(container: AppContainer, onOpenSpin: (Spin) -> Unit) {
    val machine by container.machine.state.collectAsStateWithLifecycle()
    val settings by container.settings.state.collectAsStateWithLifecycle()
    val stats by container.store.stats.collectAsStateWithLifecycle()
    val changes by container.store.changes.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val view = LocalView.current

    val elapsed = remember { mutableDoubleStateOf(0.0) }
    var celebrating by remember { mutableStateOf<Spin?>(null) }
    var teasing by remember { mutableStateOf(false) }
    var deniedAt by remember { mutableStateOf(0L) }
    var recent by remember { mutableStateOf(emptyList<Spin>()) }
    val spinning = machine.spinning

    // Drive the reels from the machine's clock, and play each sound as its moment comes up.
    LaunchedEffect(spinning) {
        if (spinning == null) return@LaunchedEffect
        teasing = false
        val tracker = CueTracker(spinning.plan, joinedAtMs = (container.clock() - spinning.startedAtMs).toDouble())
        while (true) {
            withFrameMillis { }
            val e = (container.clock() - spinning.startedAtMs).toDouble()
            elapsed.doubleValue = e
            for (cue in tracker.advance(e)) {
                container.feedback.cue(cue, spinning.spin)
                if (cue is Cue.Tease) teasing = true
                if (cue == Cue.Done) {
                    teasing = false
                    if (spinning.spin.outcome.isWin) celebrating = spinning.spin
                }
            }
            if (e > spinning.plan.totalMs) break
        }
    }

    LaunchedEffect(changes) { recent = container.store.page(HistoryFilter.ALL, null, 16) }

    LaunchedEffect(deniedAt) {
        if (deniedAt != 0L) {
            delay(1_600)
            deniedAt = 0L
        }
    }

    val keepOn = machine.autoSpin && settings.keepScreenOn
    DisposableEffect(keepOn) {
        view.keepScreenOn = keepOn
        onDispose { view.keepScreenOn = false }
    }

    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        container.machine.setAutoSpin(true)
    }

    val celebration = celebrating
    val ui = MachineUi(
        showing = machine.showing,
        spinning = spinning,
        last = machine.last,
        stats = stats,
        recent = recent,
        autoSpin = machine.autoSpin,
        autoCount = machine.autoRunSpins,
        sound = settings.sound,
        teasing = teasing,
        denied = deniedAt != 0L,
        reduceMotion = settings.reduceMotion,
        lights = when {
            celebration?.outcome?.isJackpot == true -> LightShow.JACKPOT
            celebration != null -> LightShow.WIN
            spinning != null -> LightShow.SPIN
            else -> LightShow.IDLE
        },
    )
    val actions = MachineActions(
        onSpin = {
            if (container.machine.press()) {
                container.feedback.quiet()
                container.feedback.press()
                celebrating = null
            } else {
                container.feedback.deny()
                deniedAt = System.nanoTime()
            }
        },
        onAuto = {
            when {
                machine.autoSpin -> container.machine.setAutoSpin(false)
                Build.VERSION.SDK_INT >= 33 &&
                    settings.autoSpinInBackground &&
                    !settings.askedForNotifications &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED -> {
                    // Once, so the background notification (with its Stop button) can show.
                    container.settings.edit { it.copy(askedForNotifications = true) }
                    askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                else -> container.machine.setAutoSpin(true)
            }
        },
        onSound = { container.settings.edit { it.copy(sound = !it.sound) } },
        onOpenSpin = onOpenSpin,
    )

    Box(Modifier.fillMaxSize()) {
        MachineContent(ui, { elapsed.doubleValue }, actions)
        if (celebration != null) {
            Celebration(celebration, settings.reduceMotion) { if (celebrating == celebration) celebrating = null }
        }
    }
}

@Composable
fun MachineContent(ui: MachineUi, elapsedMs: () -> Double, actions: MachineActions) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 600.dp && maxWidth > maxHeight
        // Read here, in BoxWithConstraints' own scope: inside Row and Column below, Compose's scope
        // marker hides maxHeight, so it can't be reached there without an explicit receiver.
        val reelHeightLimit = maxHeight - 250.dp
        if (wide) {
            Row(Modifier.fillMaxSize().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Column(Modifier.weight(1.5f).fillMaxSize(), verticalArrangement = Arrangement.Center) {
                    MachineCabinet(ui, elapsedMs, actions, reelHeightLimit = reelHeightLimit)
                }
                Column(
                    Modifier.weight(1f).fillMaxSize().verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Controls(ui, actions)
                    Spacer(Modifier.height(16.dp))
                    RecentStrip(ui.recent, actions.onOpenSpin)
                }
            }
        } else {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.widthIn(max = 560.dp)) { MachineCabinet(ui, elapsedMs, actions, reelHeightLimit = Dp.Unspecified) }
                Spacer(Modifier.height(20.dp))
                Controls(ui, actions)
                Spacer(Modifier.height(18.dp))
                RecentStrip(ui.recent, actions.onOpenSpin)
            }
        }
    }
}

@Composable
private fun MachineCabinet(ui: MachineUi, elapsedMs: () -> Double, actions: MachineActions, reelHeightLimit: Dp) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Marquee(Modifier.padding(bottom = 10.dp))
        Cabinet(ui.lights, ui.reduceMotion) {
            val stats = ui.stats
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LedCounter("SPINS", stats?.total?.let { Odds.count(it) } ?: "–", Casino.goldLight, Modifier.weight(1f))
                LedCounter("WINS", stats?.wins?.let { Odds.count(it) } ?: "–", Casino.emerald, Modifier.weight(1f))
                LedCounter("JACKPOTS", stats?.jackpots?.let { Odds.count(it) } ?: "–", Casino.magenta, Modifier.weight(1f))
            }
            Spacer(Modifier.height(12.dp))
            ReelWindow(
                showing = ui.showing,
                spinning = ui.spinning,
                elapsedMs = elapsedMs,
                result = if (ui.spinning == null) ui.last else null,
                heightLimit = reelHeightLimit,
            )
            Spacer(Modifier.height(10.dp))
            ResultBanner(ui, actions.onOpenSpin)
        }
    }
}

@Composable
private fun ResultBanner(ui: MachineUi, onOpen: (Spin) -> Unit) {
    val last = ui.last
    val transition = rememberInfiniteTransition(label = "banner")
    val pulse by transition.animateFloat(0.55f, 1f, infiniteRepeatable(tween(420), RepeatMode.Reverse), label = "pulse")
    val clickable = if (ui.spinning == null && last != null) Modifier.clickable { onOpen(last) } else Modifier
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 58.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0x55000000))
            .then(clickable)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        when {
            ui.spinning != null && ui.teasing -> Text(
                "So close…",
                style = MaterialTheme.typography.titleLarge,
                color = Casino.magenta,
                modifier = Modifier.alpha(pulse),
            )
            ui.spinning != null -> Text("Good luck!", style = MaterialTheme.typography.titleLarge, color = Casino.goldLight)
            last == null -> {
                Text("Press SPIN to play", style = MaterialTheme.typography.titleMedium, color = Casino.goldLight)
                Text("Just for fun: no money, no prizes.", style = MaterialTheme.typography.bodySmall, color = Casino.textDim)
            }
            last.outcome.isWin -> {
                Text(last.outcome.title, style = MaterialTheme.typography.titleLarge, color = Casino.tier(last.outcome.tier))
                Text(
                    "${Odds.oneIn(last.outcome)} · tap for the odds",
                    style = MaterialTheme.typography.bodySmall,
                    color = Casino.textDim,
                )
            }
            else -> {
                Text("No win this time", style = MaterialTheme.typography.titleMedium, color = Casino.text)
                Text(
                    "About 1 spin in ${Odds.count(Outcome.SPINS_PER_WIN)} wins something",
                    style = MaterialTheme.typography.bodySmall,
                    color = Casino.textDim,
                )
            }
        }
    }
}

@Composable
private fun Controls(ui: MachineUi, actions: MachineActions) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            AutoButton(ui.autoSpin, ui.autoCount, actions.onAuto)
            SpinButton(ready = ui.spinning == null, onPress = actions.onSpin)
            RoundIconButton(
                if (ui.sound) R.drawable.ic_volume_up else R.drawable.ic_volume_off,
                if (ui.sound) "Sound on" else "Sound off",
                actions.onSound,
                dim = !ui.sound,
            )
        }
        AnimatedVisibility(ui.denied, enter = fadeIn(), exit = fadeOut()) {
            Text(
                "Wait for the reels to stop",
                modifier = Modifier.padding(top = 10.dp).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium,
                color = Casino.magenta,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun RecentStrip(recent: List<Spin>, onOpen: (Spin) -> Unit) {
    if (recent.isEmpty()) return
    Column(Modifier.fillMaxWidth()) {
        Text(
            "RECENT",
            style = MaterialTheme.typography.labelSmall,
            color = Casino.textDim,
            modifier = Modifier.padding(start = 6.dp, bottom = 6.dp),
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(recent, key = { it.id.toString() }) { spin ->
                val color = Casino.tier(spin.outcome.tier)
                Box(
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(Casino.card)
                        .border(1.5.dp, color.copy(alpha = if (spin.outcome.isWin) 1f else 0.3f), RoundedCornerShape(12.dp))
                        .clickable { onOpen(spin) }
                        .padding(6.dp),
                ) {
                    ReelTiles(spin.reels, size = 18.dp)
                }
            }
        }
    }
}
