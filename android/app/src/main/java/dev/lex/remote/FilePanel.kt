package dev.lex.remote

import android.net.Uri
import android.provider.DocumentsContract
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

internal enum class FileOrder(val title: String) { Name("Name"), Large("Largest first"), Small("Smallest first") }

@Composable
fun FilesPanel(m: RemoteModel, choose: () -> Unit, dest: () -> Unit, modifier: Modifier = Modifier) {
    val files = m.files
    val folder by files.folder.collectAsState()
    val jobs by files.jobs.collectAsState()
    val shared by files.listing.collectAsState()
    val loading by files.listingBusy.collectAsState()
    val error by files.listingError.collectAsState()
    val pin = m.session?.pc?.pin
    val live by m.live.collectAsState()
    val paged = live?.paged == true
    val page by files.page.collectAsState()
    val scroll = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var historyOpen by rememberSaveable(pin) { mutableStateOf(false) }
    val visible = jobs.filter { it.pin.isBlank() || it.pin == pin }
    val (pending, completed) = visible.partition { it.state != "Done" }
    val history = completed.asReversed()
    var query by rememberSaveable(pin) { mutableStateOf("") }
    var order by rememberSaveable(pin) { mutableStateOf(FileOrder.Name) }
    var sorting by remember { mutableStateOf(false) }
    var choosing by remember(pin) { mutableStateOf(false) }
    var selected by remember(pin) { mutableStateOf(emptyMap<String, Listing>()) }
    val queued = pending.filterNot { it.upload }.mapTo(hashSetOf()) { it.remote }
    val result = if (paged) shared else remember(shared, query, order) {
        val matches = shared.filter { it.name.contains(query.trim(), ignoreCase = true) }
        when (order) {
            FileOrder.Name -> matches.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
            FileOrder.Large -> matches.sortedByDescending { it.size }
            FileOrder.Small -> matches.sortedBy { it.size }
        }
    }
    val picked = remember(selected, queued) { selected.values.filter { it.id !in queued } }
    fun finishSelection() {
        selected = emptyMap()
        choosing = false
    }
    BackHandler(enabled = choosing) { finishSelection() }
    val destination = remember(folder) {
        if (folder.isBlank()) "" else runCatching {
            DocumentsContract.getTreeDocumentId(Uri.parse(folder)).substringAfter(':').ifBlank { "Storage root" }
        }.getOrDefault("Selected folder")
    }
    LaunchedEffect(pin, if (paged) query else "", if (paged) order else null) {
        files.browse(query, order, debounce = paged && query.isNotEmpty())
    }
    fun goTo(offset: Int) {
        files.browse(query, order, offset)
        scope.launch { scroll.scrollToItem(if (pending.isEmpty()) 1 else 2 + pending.size) }
    }
    Column(modifier.fillMaxSize()) {
        LazyColumn(state = scroll, modifier = Modifier.weight(1f), contentPadding = PaddingValues(18.dp)) {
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
                    if (shared.isNotEmpty() || choosing) {
                        TextButton(onClick = { if (choosing) finishSelection() else choosing = true }) {
                            Text(if (choosing) "Done" else "Select")
                        }
                    }
                    TextButton(enabled = !loading, onClick = {
                        finishSelection()
                        files.browse(query, order, refresh = true)
                    }) { Text("Refresh") }
                }
                if (paged || shared.isNotEmpty()) {
                    OutlinedTextField(query, { if (it.length <= 255) query = it }, label = { Text("Search PC files") },
                        modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp), shape = RoundedCornerShape(12.dp),
                        singleLine = true, trailingIcon = {
                            Box {
                                IconButton(onClick = { sorting = true }) {
                                    Icon(painterResource(R.drawable.ic_sliders), "Sort PC files")
                                }
                                DropdownMenu(expanded = sorting, onDismissRequest = { sorting = false }) {
                                    FileOrder.entries.forEach { option ->
                                        DropdownMenuItem(text = { Text(option.title) },
                                            trailingIcon = { RadioButton(selected = order == option, onClick = null) },
                                            onClick = { order = option; sorting = false })
                                    }
                                }
                            }
                        })
                    if (!loading && paged && page.total > 0)
                        PageControls(page, shared.size, ::goTo)
                }
                when {
                    loading -> LinearProgressIndicator(Modifier.fillMaxWidth().semantics { contentDescription = "Loading files on PC" })
                    error.isNotBlank() -> Text(error, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    result.isEmpty() && query.isNotBlank() -> Text("No matching files", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    shared.isEmpty() -> Text("Choose a shared folder in Lex on Windows to browse its files here.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (!loading) items(result, key = { "shared-" + it.id }) { file ->
                val inQueue = file.id in queued
                val checked = file.id in selected && !inQueue
                val pick = {
                    selected = if (checked) selected - file.id else selected + (file.id to file)
                }
                val toggle = if (choosing && !inQueue) Modifier.clickable(onClick = pick) else Modifier
                Row(Modifier.fillMaxWidth().then(toggle).padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(file.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                        Text(displaySize(file.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (choosing && !inQueue) {
                        Checkbox(checked = checked, onCheckedChange = { pick() },
                            modifier = Modifier.semantics { contentDescription = "Select " + file.name })
                    } else {
                        TextButton(onClick = { files.retrieve(pin, listOf(file)) }, enabled = !inQueue,
                            modifier = Modifier.semantics { contentDescription = "Retrieve " + file.name }) {
                            Text(if (inQueue) "In queue" else "Retrieve")
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            if (paged && !loading && result.size > 6 && (page.start > 0 || page.next >= 0))
                item { PageControls(page, shared.size, ::goTo) }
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
        if (choosing) {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val available = result.filter { it.id !in queued }.associateBy { it.id }
                    val all = available.isNotEmpty() && selected.keys.containsAll(available.keys)
                    TextButton(enabled = !loading && available.isNotEmpty(), onClick = {
                        selected = if (all) selected - available.keys else selected + available
                    }) { Text(if (all) "Clear shown" else "Select shown") }
                    Button(enabled = picked.isNotEmpty() && !loading, modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        onClick = {
                            files.retrieve(pin, picked)
                            finishSelection()
                        }) {
                        Text("Retrieve " + picked.size + if (picked.isEmpty()) "" else " · " + displaySize(picked.sumOf { it.size }))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable private fun PageControls(page: FilePage, count: Int, goTo: (Int) -> Unit) {
    var jumping by remember(page) { mutableStateOf(false) }
    val range = "${page.start + 1}–${page.start + count} of ${page.total}"
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (page.pages > 2) {
            Row(Modifier.weight(1f).heightIn(min = 48.dp).clickable(onClickLabel = "Go to page") { jumping = !jumping },
                verticalAlignment = Alignment.CenterVertically) {
                Text(range, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Icon(painterResource(R.drawable.ic_chevron), "Go to page", Modifier.size(18.dp).rotate(if (jumping) 180f else 0f),
                    tint = MaterialTheme.colorScheme.primary)
            }
        } else {
            Text(range, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (page.pages > 1) {
            TextButton(enabled = page.start > 0, onClick = { goTo(page.start - FilePage.SIZE) }) { Text("Previous") }
            TextButton(enabled = page.next >= 0, onClick = { goTo(page.next) }) { Text("Next") }
        }
    }
    if (jumping) {
        var number by remember { mutableStateOf("") }
        val offset = number.toIntOrNull()?.let(page::offset)
        fun jump(target: Int) {
            jumping = false
            if (target != page.start) goTo(target)
        }
        val reveal = remember { BringIntoViewRequester() }
        LaunchedEffect(reveal) { reveal.bringIntoView() }
        BackHandler { jumping = false }
        Surface(Modifier.fillMaxWidth().padding(bottom = 8.dp).bringIntoViewRequester(reveal), shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp)) {
                Text("Page ${page.current} of ${page.pages}", style = MaterialTheme.typography.labelLarge)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(number, { if (it.length <= 8 && it.all(Char::isDigit)) number = it },
                        modifier = Modifier.weight(1f).submitOnEnter { offset?.let(::jump) },
                        label = { Text("Page number") }, singleLine = true,
                        shape = RoundedCornerShape(12.dp), isError = number.isNotEmpty() && offset == null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { offset?.let(::jump) }))
                    Button(enabled = offset != null, onClick = { offset?.let(::jump) }) { Text("Go") }
                }
                Row {
                    TextButton(onClick = { jump(0) }, enabled = page.start > 0) { Text("First page") }
                    TextButton(onClick = { jump((page.pages - 1) * FilePage.SIZE) },
                        enabled = page.next >= 0) { Text("Last page") }
                }
            }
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
