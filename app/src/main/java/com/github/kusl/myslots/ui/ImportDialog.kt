package com.github.kusl.myslots.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.kusl.myslots.core.Odds
import com.github.kusl.myslots.data.ImportState
import com.github.kusl.myslots.ui.theme.Casino

/** Shows an import from start to finish: reading, a preview to confirm, progress, and the outcome. */
@Composable
fun ImportDialog(state: ImportState, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    when (state) {
        ImportState.Idle -> Unit
        ImportState.Reading -> AlertDialog(
            onDismissRequest = {},
            confirmButton = {},
            title = { Text("Reading the export…") },
            text = { LinearProgressIndicator(Modifier.fillMaxWidth()) },
        )
        is ImportState.Preview -> {
            val s = state.stats
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text("Import ${Odds.count(s.total)} spins?") },
                text = {
                    Column {
                        Text("From ${state.source}.", color = Casino.textDim)
                        if (s.firstAtMillis != null && s.lastAtMillis != null) {
                            Text("${Format.dateTime(s.firstAtMillis)} to ${Format.dateTime(s.lastAtMillis)}", modifier = Modifier.padding(top = 8.dp))
                        }
                        Text(
                            "${Odds.count(s.wins)} winners, ${Odds.count(s.jackpots)} jackpots, ${Odds.count(s.auto)} by auto spin.",
                            modifier = Modifier.padding(top = 8.dp),
                        )
                        Text(
                            "Spins already on this phone are skipped, so nothing is lost or counted twice.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Casino.textDim,
                            modifier = Modifier.padding(top = 12.dp),
                        )
                    }
                },
                confirmButton = { TextButton(onClick = onConfirm, enabled = s.total > 0) { Text("Import") } },
                dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
            )
        }
        is ImportState.Importing -> AlertDialog(
            onDismissRequest = {},
            confirmButton = {},
            title = { Text("Importing…") },
            text = {
                Column {
                    LinearProgressIndicator(
                        progress = { if (state.total == 0) 0f else state.done.toFloat() / state.total },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("${Odds.count(state.done.toLong())} of ${Odds.count(state.total.toLong())}", modifier = Modifier.padding(top = 8.dp))
                }
            },
        )
        is ImportState.Done -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Import finished") },
            text = {
                val r = state.result
                Text(
                    "Added ${Odds.count(r.added.toLong())} new ${if (r.added == 1) "spin" else "spins"}." +
                        if (r.alreadyHere > 0) " ${Odds.count(r.alreadyHere.toLong())} were already here." else "",
                )
            },
            confirmButton = { TextButton(onClick = onDismiss) { Text("OK") } },
        )
        is ImportState.Failed -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Can't import that") },
            text = { Text(state.message) },
            confirmButton = { TextButton(onClick = onDismiss) { Text("OK") } },
        )
    }
}
