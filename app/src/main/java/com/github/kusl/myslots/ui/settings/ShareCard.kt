package com.github.kusl.myslots.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.kusl.myslots.AppContainer
import com.github.kusl.myslots.core.BridgeAddress
import com.github.kusl.myslots.core.Odds
import com.github.kusl.myslots.data.Settings
import com.github.kusl.myslots.share.ShareState
import com.github.kusl.myslots.ui.Format
import com.github.kusl.myslots.ui.components.CasinoCard
import com.github.kusl.myslots.ui.theme.Casino

const val SHARE_NOTICE =
    "Every spin on this phone, imported ones included, and every spin you make while this is on goes to a public server on the internet, where anyone can read it.\n\n" +
        "A shared spin says when it happened, to the millisecond, what it showed and whether auto spin pressed the button. " +
        "No name, account, phone ID or location goes with it. The times do show when you play, and spins sent together can be seen to come from one player. " +
        "Like any website, the server and GitHub, which knows the server's address, see your internet address.\n\n" +
        "What has been sent can't be taken back; turning this off only stops sending more. " +
        "It uses any connection, mobile data included, and may finish sending while the app is closed."

fun shareLine(on: Boolean, share: ShareState): String {
    val waiting = when (share.waiting) {
        0L -> ""
        1L -> " 1 spin is waiting to be sent."
        else -> " ${Odds.count(share.waiting)} spins are waiting to be sent."
    }
    val last = share.lastSyncMs?.let { " Last synced ${Format.shortTime(it)}." }.orEmpty()
    return when {
        !on -> "Sharing is off: nothing is sent or fetched.$last"
        share.syncing -> "Syncing…$waiting"
        !share.online -> "No network. Sharing continues when it's back.$waiting"
        share.problem != null -> share.problem.calm + share.retryAtMs?.let { " Next try ${Format.shortTime(it)}." }.orEmpty() + waiting
        share.lastSyncMs == null -> "Looking for the server…$waiting"
        else -> (waiting.ifEmpty { "Everything is shared." } + last).trim()
    }
}

@Composable
fun ShareRoute(container: AppContainer, settings: Settings) {
    val share by container.share.state.collectAsStateWithLifecycle()
    var asking by rememberSaveable { mutableStateOf(false) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    ShareCard(
        settings = settings,
        share = share,
        onSwitch = { on -> if (on) asking = true else container.settings.edit { it.copy(shareSpins = false) } },
        onSyncNow = container.share::syncNow,
        onFindServer = container.share::findServer,
        onChooseServer = { choosing = true },
    )
    if (asking) {
        ShareDialog(
            onAccept = {
                asking = false
                container.settings.edit { it.copy(shareSpins = true) }
            },
            onDecline = { asking = false },
        )
    }
    if (choosing) {
        ServerDialog(
            current = settings.shareServer,
            onSave = { address ->
                choosing = false
                container.settings.edit { it.copy(shareServer = address) }
            },
            onDismiss = { choosing = false },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShareCard(
    settings: Settings,
    share: ShareState,
    onSwitch: (Boolean) -> Unit,
    onSyncNow: () -> Unit,
    onFindServer: () -> Unit,
    onChooseServer: () -> Unit,
) {
    val on = settings.shareSpins
    val custom = settings.shareServer.isNotBlank()
    CasinoCard(Modifier.fillMaxWidth()) {
        SectionLabel("EVERYONE")
        SwitchRow(
            "Share my spins with everyone",
            "Sends every spin on this phone, old and new, to a public server, and shows everyone's results under Stats. You'll see what that means before anything is sent.",
            on,
            onSwitch,
        )
        Text(
            shareLine(on, share),
            style = MaterialTheme.typography.bodySmall,
            color = Casino.goldLight,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        Text(
            when {
                custom -> "Your server: ${settings.shareServer}"
                on && share.address != null -> "Default server: ${share.address}"
                else -> "Default server, found through github.com/kusl/myblazorplayground"
            },
            style = MaterialTheme.typography.bodySmall,
            color = Casino.textDim,
            modifier = Modifier.padding(top = 4.dp),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (on) {
                TextButton(onClick = onSyncNow, enabled = !share.syncing) { Text("Sync now") }
                if (!custom) TextButton(onClick = onFindServer, enabled = !share.syncing) { Text("Find the server again") }
            }
            TextButton(onClick = onChooseServer) { Text("Choose a server") }
        }
    }
}

@Composable
fun ShareDialog(onAccept: () -> Unit, onDecline: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDecline,
        title = { Text("Share all your spins with everyone?") },
        text = { Text(SHARE_NOTICE, modifier = Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { Button(onClick = onAccept) { Text("Share them") } },
        dismissButton = { TextButton(onClick = onDecline) { Text("Not now") } },
    )
}

@Composable
fun ServerDialog(current: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var address by rememberSaveable { mutableStateOf(current) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose a server") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Any server that runs the same bridge and has a channel for My Slots works. Your spins then go there instead of to the default server.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedTextField(
                    value = address,
                    onValueChange = {
                        address = it.take(200)
                        error = null
                    },
                    label = { Text("Address (https://…)") },
                    singleLine = true,
                    isError = error != null,
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    try {
                        onSave(BridgeAddress.custom(address).toString())
                    } catch (e: IllegalArgumentException) {
                        error = e.message
                    }
                },
            ) { Text("Use this server") }
        },
        dismissButton = {
            Row {
                if (current.isNotBlank()) TextButton(onClick = { onSave("") }) { Text("Use the default") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}
