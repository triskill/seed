package cz.trety.seed.ui.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

@Composable
internal fun CredentialWarning() {
    Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.medium) {
        Text(
            "API key warning: Pi saves your key as plain text in auth.json in private app storage. " +
                "It is not encrypted by Seed. Agents and commands running in Seed can read it. Use a limited key you can revoke.",
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

private enum class Notice(val label: String, val file: String) {
    Seed("Seed — GPLv3 only", "LICENSE"),
    Termux("Termux — license and exceptions", "LICENSE.md"),
    Terminal("Terminal Emulator — Apache 2.0", "Apache-2.0.txt"),
    Fd("fd — MIT", "fd-MIT.txt"),
    Ripgrep("ripgrep — MIT", "ripgrep-MIT.txt"),
}

@Composable
internal fun DataUseAndNotices() {
    Text("How Seed uses data", style = MaterialTheme.typography.titleMedium)
    Text(
        "AI requests send your prompts and authentication to the selected provider. " +
            "Context can include files, code, errors and tool results. Only share data you have permission to send.",
    )
    Text(
        "Seed stores settings, generated apps and uploads on this device. Agent sessions can retain chats and tool results. " +
            "Clearing local data does not delete provider records.",
    )
    Text(
        "Model updates contact pi.dev. Agent commands and generated apps can also send data over the network, " +
            "including photos or location you share with them.",
    )
    Text("Offline licenses and notices", style = MaterialTheme.typography.titleMedium)
    var selected by rememberSaveable { mutableStateOf<Notice?>(null) }
    for (notice in Notice.entries) {
        TextButton(onClick = { selected = notice }) { Text(notice.label) }
    }
    selected?.let { NoticeDialog(it) { selected = null } }
}

@Composable
private fun NoticeDialog(notice: Notice, close: () -> Unit) {
    val assets = LocalContext.current.assets
    val content by produceState("Loading…", notice) {
        value = withContext(Dispatchers.IO) {
            try {
                assets.open("notices/${notice.file}").bufferedReader().use { it.readText() }
            } catch (_: IOException) {
                "Could not read the bundled notice: ${notice.file}"
            }
        }
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(notice.label) },
        text = { Text(content, Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton(onClick = close) { Text("Close") } },
    )
}
