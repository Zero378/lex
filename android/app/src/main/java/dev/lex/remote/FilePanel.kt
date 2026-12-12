package dev.lex.remote

import android.net.Uri
import android.provider.DocumentsContract
import android.text.format.Formatter
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
fun FilesPanel(m: RemoteModel, choose: () -> Unit, dest: () -> Unit, modifier: Modifier = Modifier) {
    val files = m.files
    val folder by files.folder.collectAsState()
    val jobs by files.jobs.collectAsState()
    val shared by files.listing.collectAsState()
    val loading by files.listingBusy.collectAsState()
    val error by files.listingError.collectAsState()
    val pin = m.session?.pc?.pin
    var historyOpen by rememberSaveable(pin) { mutableStateOf(false) }
    val visible = jobs.filter { it.pin.isBlank() || it.pin == pin }
    val (pending, completed) = visible.partition { it.state != "Done" }
    val history = completed.asReversed()
    val destination = remember(folder) {
        if (folder.isBlank()) "" else runCatching {
            DocumentsContract.getTreeDocumentId(Uri.parse(folder)).substringAfter(':').ifBlank { "Storage root" }
        }.getOrDefault("Selected folder")
    }
    LaunchedEffect(pin) { files.refresh() }
    LazyColumn(modifier = modifier.fillMaxSize(), contentPadding = PaddingValues(18.dp)) {
        item {
            Button(onClick = choose, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text("Send files to PC")
            }
            Spacer(Modifier.height(8.dp))
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    Modifier.clickable(onClickLabel = "Choose receive folder", onClick = dest).padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(painterResource(R.drawable.ic_folder), null, tint = MaterialTheme.colorScheme.primary)
                    Column(Modifier.weight(1f)) {
                        Text("Phone receive folder", style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(destination.ifBlank { "Choose a folder" }, style = MaterialTheme.typography.bodyLarge,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Icon(painterResource(R.drawable.ic_arrow), null, modifier = Modifier.size(18.dp))
                }
            }
        }
        if (pending.isNotEmpty()) {
            item { SectionHeading("Transfer queue") }
            items(pending, key = { "transfer-" + it.id }) { job -> TransferRow(job, files, dest) }
        }
        item {
            Row(
                Modifier.fillMaxWidth().padding(top = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Files on PC", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold)
                TextButton(enabled = !loading, onClick = files::refresh) { Text("Refresh") }
            }
            when {
                loading -> LinearProgressIndicator(Modifier.fillMaxWidth().semantics { contentDescription = "Loading files on PC" })
                error.isNotBlank() -> Text(error, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                shared.isEmpty() -> Text("Choose a shared folder in Lex on Windows to browse its files here.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        items(shared, key = { "shared-" + it.id }) { file ->
            val inQueue = pending.any { !it.upload && it.remote == file.id }
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(file.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                    Text(displaySize(file.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = { files.get(file) }, enabled = !inQueue,
                    modifier = Modifier.semantics { contentDescription = "Retrieve " + file.name }) {
                    Text(if (inQueue) "In queue" else "Retrieve")
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
        if (history.isNotEmpty()) {
            item {
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Recent transfers (" + history.size + ")", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = { historyOpen = !historyOpen }) { Text(if (historyOpen) "Hide" else "Show") }
                }
            }
            if (historyOpen) items(history, key = { "history-" + it.id }) { job -> TransferRow(job, files, dest) }
        }
    }
}

@Composable
private fun SectionHeading(title: String) {
    Text(title, Modifier.padding(top = 18.dp, bottom = 8.dp), style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold)
}

@Composable
private fun displaySize(bytes: Long) = Formatter.formatShortFileSize(LocalContext.current, bytes)

@Composable
private fun TransferRow(job: Transfer, files: Transfers, dest: () -> Unit) {
    val active = job.state == "Preparing" || job.state == "Running"
    val verifying = job.state == "Running" && job.progressKnown && job.bytes == job.size
    val state = when (job.state) {
        "Running" -> when {
            verifying -> "Verifying"
            !job.progressKnown -> "Connecting"
            job.upload -> "Sending"
            else -> "Receiving"
        }
        "Overwrite?" -> "File already exists"
        "Done" -> "Verified"
        else -> job.state
    }
    val fraction = if (job.size > 0L) (job.bytes.toDouble() / job.size).toFloat().coerceIn(0f, 1f) else 0f
    Surface(
        color = if (active) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surface,
        border = if (active) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().padding(bottom = 5.dp)
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(job.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text((if (job.upload) "To PC" else "To phone") + "  ·  " + state,
                style = MaterialTheme.typography.labelMedium,
                color = if (active || job.state == "Done") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            if (active) {
                Spacer(Modifier.height(6.dp))
                val known = job.size > 0 && (job.state == "Preparing" || job.progressKnown)
                if (known && !verifying) {
                    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                } else LinearProgressIndicator(Modifier.fillMaxWidth())
                Spacer(Modifier.height(3.dp))
                val bytes = if (job.size > 0) displaySize(job.bytes) + " / " + displaySize(job.size) else displaySize(job.bytes)
                val detail = when {
                    job.bytesPerSecond > 0 && job.progressKnown && !verifying -> displaySize(job.bytesPerSecond) + "/s"
                    known && !verifying -> (fraction * 100).roundToInt().toString() + "%"
                    else -> ""
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(bytes, style = MaterialTheme.typography.bodySmall)
                    if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                when (job.state) {
                    "Overwrite?" -> TextButton(onClick = { files.retry(job.id, true) }) { Text("Replace file") }
                    "Paused", "Canceled", "Choose PC" -> TextButton(onClick = { files.retry(job.id) }) {
                        Text(if (job.state == "Choose PC") "Send to this PC" else "Resume")
                    }
                    "Choose folder" -> TextButton(onClick = dest) { Text("Choose folder") }
                }
                if (job.state == "Canceled" || job.state == "Done") {
                    TextButton(onClick = { files.remove(job.id) }) { Text("Dismiss") }
                } else TextButton(onClick = { files.cancel(job.id) }) { Text("Cancel") }
            }
        }
    }
}
