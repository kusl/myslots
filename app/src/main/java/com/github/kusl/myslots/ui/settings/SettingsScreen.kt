package com.github.kusl.myslots.ui.settings

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.kusl.myslots.AppContainer
import com.github.kusl.myslots.BuildConfig
import com.github.kusl.myslots.R
import com.github.kusl.myslots.core.Logger
import com.github.kusl.myslots.core.Odds
import com.github.kusl.myslots.core.SpinSpeed
import com.github.kusl.myslots.data.Backup
import com.github.kusl.myslots.data.CopyResult
import com.github.kusl.myslots.data.Settings
import com.github.kusl.myslots.ui.Format
import com.github.kusl.myslots.ui.components.CasinoCard
import com.github.kusl.myslots.ui.components.IconTextButton
import com.github.kusl.myslots.ui.components.ScreenTitle
import com.github.kusl.myslots.ui.theme.Casino
import kotlinx.coroutines.launch

private val log = Logger("SettingsScreen")

@Composable
fun SettingsRoute(container: AppContainer) {
    val settings by container.settings.state.collectAsStateWithLifecycle()
    val stats by container.store.stats.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        ScreenTitle("Settings")
        Column(Modifier.widthIn(max = 720.dp).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            SettingsCards(settings) { change -> container.settings.edit(change) }
            BackupCard(container.backup, stats?.total)
            ShareRoute(container, settings)
            LogCard(container)
            AboutCard()
        }
    }
}

/** The switches, without the rest of the app, so tests can drive them. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsCards(settings: Settings, edit: ((Settings) -> Settings) -> Unit) {
    CasinoCard(Modifier.fillMaxWidth()) {
        SectionLabel("SOUND AND FEEL")
        SwitchRow("Sound", "Reels, wins and jackpots. The volume keys set the level.", settings.sound) { on -> edit { it.copy(sound = on) } }
        if (settings.sound) {
            // Saved when the drag ends, not on every step of it.
            var volume by remember(settings.volume) { mutableFloatStateOf(settings.volume.toFloat()) }
            Text("Volume ${volume.toInt()}%", style = MaterialTheme.typography.bodySmall, color = Casino.textDim)
            Slider(
                value = volume,
                onValueChange = { volume = it },
                onValueChangeFinished = { edit { it.copy(volume = volume.toInt()) } },
                valueRange = 0f..100f,
            )
        }
        SwitchRow("Haptics", "Feel each reel land, and a buzz for winners.", settings.haptics) { on -> edit { it.copy(haptics = on) } }
        SwitchRow("Reduce motion", "Shorter celebrations with no flashes; steady lights.", settings.reduceMotion) { on -> edit { it.copy(reduceMotion = on) } }
    }
    CasinoCard(Modifier.fillMaxWidth()) {
        SectionLabel("THE MACHINE")
        Text("Spin speed", style = MaterialTheme.typography.titleSmall, color = Casino.text)
        Text("Only the show changes; the odds are the same at every speed.", style = MaterialTheme.typography.bodySmall, color = Casino.textDim)
        FlowRow(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (speed in SpinSpeed.entries) {
                FilterChip(selected = settings.speed == speed, onClick = { edit { it.copy(speed = speed) } }, label = { Text(speed.label) })
            }
        }
        SwitchRow(
            "Auto spin in the background",
            "Keeps spinning when you leave the app, with a notification you can stop it from. Off: auto spin pauses until you come back.",
            settings.autoSpinInBackground,
        ) { on -> edit { it.copy(autoSpinInBackground = on) } }
        SwitchRow("Stop auto spin on a jackpot", "So you're there to see it.", settings.stopAutoOnJackpot) { on -> edit { it.copy(stopAutoOnJackpot = on) } }
        SwitchRow("Keep the screen on", "While auto spin runs with the app open.", settings.keepScreenOn) { on -> edit { it.copy(keepScreenOn = on) } }
    }
}

@Composable
internal fun SectionLabel(text: String) {
    Text(text, style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.5.sp), color = Casino.gold, modifier = Modifier.padding(bottom = 4.dp))
}

@Composable
internal fun SwitchRow(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = Casino.text)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = Casino.textDim)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** Export and import: copy, share, save, paste and open. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BackupCard(backup: Backup, total: Long?) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }

    fun export(action: suspend (String) -> String) {
        if (busy) return
        busy = true
        status = "Preparing the export…"
        scope.launch {
            status = try {
                action(backup.exportText())
            } catch (e: Exception) {
                log.e(e) { "Export failed" }
                "The export failed: ${e.message}"
            }
            busy = false
        }
    }

    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri: Uri? ->
        if (uri != null) {
            export { text ->
                backup.writeTo(uri, text)
                "Saved ${Format.size(text.length)}."
            }
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) backup.preview(uri, "the file")
    }

    CasinoCard(Modifier.fillMaxWidth()) {
        SectionLabel("YOUR SPINS")
        Text(
            if (total == null) "Counting…" else "${Odds.count(total)} spins are stored on this phone, forever.",
            style = MaterialTheme.typography.bodyMedium,
            color = Casino.text,
        )
        Text(
            "An export is one line of text holding every spin: its ID, time, result and whether auto spin pressed. " +
                "It starts with \"myslots:v1:\" and costs about 15 characters a spin. Up to about 17,000 spins fit on the " +
                "clipboard; bigger exports go as a file. Importing adds spins you don't have and never removes any.",
            style = MaterialTheme.typography.bodySmall,
            color = Casino.textDim,
            modifier = Modifier.padding(vertical = 6.dp),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            IconTextButton(R.drawable.ic_content_copy, "Copy", enabled = !busy, onClick = {
                export { text ->
                    when (backup.copy(text)) {
                        CopyResult.COPIED -> "Copied ${Format.size(text.length)} to the clipboard."
                        CopyResult.TOO_LARGE -> "The export is ${Format.size(text.length)}, too long for the clipboard. Use Share or Save instead."
                        CopyResult.FAILED -> "Android wouldn't take ${Format.size(text.length)} on the clipboard. Use Share or Save instead."
                    }
                }
            })
            IconTextButton(R.drawable.ic_share, "Share", enabled = !busy, onClick = {
                export { text ->
                    context.startActivity(backup.shareIntent(text))
                    if (text.length > Backup.SHARE_TEXT_LIMIT) "Shared as a file (${Format.size(text.length)})." else "Shared ${Format.size(text.length)}."
                }
            })
            IconTextButton(R.drawable.ic_save, "Save to file", enabled = !busy, onClick = { save.launch(backup.fileName()) })
            IconTextButton(R.drawable.ic_content_paste, "Paste to import", enabled = !busy, onClick = {
                val text = backup.clipboardText()
                if (text.isNullOrBlank()) status = "The clipboard is empty." else backup.preview(text, "the clipboard")
            })
            IconTextButton(R.drawable.ic_folder_open, "Open file", enabled = !busy, onClick = {
                open.launch(arrayOf("text/plain", "application/octet-stream", "*/*"))
            })
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
        status?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = Casino.goldLight,
                modifier = Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

@Composable
private fun LogCard(container: AppContainer) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    CasinoCard(Modifier.fillMaxWidth()) {
        SectionLabel("RECENT LOG")
        Text(
            "My Slots has no telemetry, and it goes online only while you share your spins. It keeps its last 2,000 log lines " +
                "in memory, so you can copy them into a bug report.",
            style = MaterialTheme.typography.bodySmall,
            color = Casino.textDim,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { open = !open }) { Text(if (open) "Hide log" else "Show log") }
            TextButton(onClick = {
                val text = container.recentLogs.snapshot().joinToString("\n")
                context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("My Slots log", text))
            }) { Text("Copy log") }
        }
        if (open) {
            val lines = remember { container.recentLogs.snapshot().takeLast(200) }
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(280.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF050109))
                    .verticalScroll(rememberScrollState())
                    .horizontalScroll(rememberScrollState())
                    .padding(8.dp),
            ) {
                Text(
                    if (lines.isEmpty()) "(empty)" else lines.joinToString("\n"),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                    color = Casino.textDim,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
private fun AboutCard() {
    val context = LocalContext.current
    CasinoCard(Modifier.fillMaxWidth()) {
        SectionLabel("ABOUT")
        Text("My Slots ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.titleSmall, color = Casino.text)
        Text(
            "Five reels of A–Z and 0–9: 60,466,176 equally likely results. Just for fun: no money, no prizes, no ads, " +
                "no tracking. Every result comes from Android's secure random number generator.",
            style = MaterialTheme.typography.bodySmall,
            color = Casino.textDim,
        )
        TextButton(onClick = {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/kusl/myslots")))
            } catch (_: ActivityNotFoundException) {
                // No browser: nothing to do.
            }
        }) { Text("Source code on GitHub") }
    }
}
