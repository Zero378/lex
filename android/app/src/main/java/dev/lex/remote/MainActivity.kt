package dev.lex.remote

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.CancellationException

private val spruce = Color(0xffa9e9c1)
private val palette = darkColorScheme(primary = spruce, onPrimary = Color(0xff113b27),
    background = Color(0xff101916), surface = Color(0xff16221e), onSurface = Color(0xffe6efe8),
    secondary = Color(0xffa5c8b7), outline = Color(0xff698276))

class MainActivity : ComponentActivity() {
    private val model: RemoteModel by viewModels()
    private var openFiles by mutableIntStateOf(0)
    private val scan = registerForActivityResult(ScanContract()) { it.contents?.let(model::qr) }
    private val choose = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { model.files.import(it) }
    private val location = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let(model.files::setFolder) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) receive(intent)
        setContent {
            MaterialTheme(colorScheme = palette) {
                Surface(color = palette.background, modifier = Modifier.fillMaxSize()) {
                    Workspace()
                }
            }
        }
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); receive(intent) }
    override fun onPause() {
        if ((model.live.value?.permissions ?: 0) and 1 != 0) model.command("release")
        super.onPause()
    }
    @Suppress("DEPRECATION")
    private fun receive(intent: Intent?) {
        if (intent?.action !in listOf(Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE)) return
        val list = mutableListOf<Uri>()
        intent?.clipData?.let { d -> repeat(d.itemCount) { d.getItemAt(it).uri?.let(list::add) } }
        if (intent?.action == Intent.ACTION_SEND) intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let(list::add)
        else intent?.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.let(list::addAll)
        if (list.isNotEmpty()) { openFiles++; model.files.import(list.distinct()) }
    }

    @Composable private fun Workspace() {
        val live by model.live.collectAsState()
        val busy by model.busy.collectAsState()
        val status by model.status.collectAsState()
        val compare by model.comparison.collectAsState()
        var tab by rememberSaveable { mutableStateOf("Touchpad") }
        val cm = remember { getSystemService(ClipboardManager::class.java) }
        var pauseCount by remember { mutableIntStateOf(0) }
        DisposableEffect(Unit) {
            val watcher = androidx.lifecycle.LifecycleEventObserver { _, event ->
                if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) pauseCount++
            }
            lifecycle.addObserver(watcher); onDispose { lifecycle.removeObserver(watcher) }
        }
        LaunchedEffect(Unit) { for (s in model.clipboard) {
            cm.setPrimaryClip(ClipData.newPlainText("Lex", s)); model.status.value = "Copied PC text to phone"
        } }
        LaunchedEffect(openFiles) { if (openFiles > 0) tab = "Files" }
        DisposableEffect(live != null) {
            if (live != null) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        }
        Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 18.dp)) {
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Lex", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (live != null) {
                    Text(live!!.route, color = spruce, style = MaterialTheme.typography.labelLarge)
                    TextButton(onClick = model::disconnect) { Text("Disconnect") }
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (status.isNotEmpty()) Text(status, color = MaterialTheme.colorScheme.secondary,
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 6.dp))
            val current = live
            if (current == null) {
                ConnectPanel(model, busy, scan = {
                    scan.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setOrientationLocked(false)
                        .setPrompt("Scan the pairing code on your PC").setBeepEnabled(false))
                })
            } else {
                Text(current.name, style = MaterialTheme.typography.titleLarge)
                val pages = listOf("Touchpad", "Keyboard", "Files", "Screen", "Controls")
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 7.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    pages.forEach { FilterChip(selected = tab == it, onClick = { tab = it }, label = { Text(it) }) }
                }
                val needed = when (tab) { "Touchpad", "Keyboard" -> 1; "Files" -> 2; "Screen" -> 8; else -> 0 }
                if (current.permissions and needed != needed) Text("Enable " + tab.lowercase() + " access for this phone in the PC’s Devices tab.")
                else when (tab) {
                    "Touchpad" -> Pad(model)
                    "Keyboard" -> key(pauseCount) { KeyboardPanel(model) }
                    "Files" -> FilesPanel(model, { choose.launch(arrayOf("*/*")) }, { location.launch(null) })
                    "Screen" -> ScreenPanel(model)
                    else -> Controls(model, current.permissions) {
                        val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
                        if (text != null && text.length <= 16000) { model.command("clipSet", "text", text); model.status.value = "Sending clipboard text" }
                        else model.status.value = "Copy up to 16000 characters on your phone first"
                    }
                }
            }
        }
        compare?.let { c -> AlertDialog(onDismissRequest = { c.answer.complete(false) }, title = { Text("Pair with " + c.pc + "?") },
            text = { Column { Text("Check that both devices show this code."); Spacer(Modifier.height(12.dp)); Text(c.code, style = MaterialTheme.typography.headlineSmall) } },
            confirmButton = { TextButton(onClick = { c.answer.complete(true) }) { Text("Codes match") } },
            dismissButton = { TextButton(onClick = { c.answer.complete(false) }) { Text("Decline") } }) }
    }
}

@Composable private fun ConnectPanel(m: RemoteModel, busy: Boolean, scan: () -> Unit) {
    val pcs by m.pcs.collectAsState(); val nearby by m.nearby.collectAsState()
    var manual by rememberSaveable { mutableStateOf(false) }; var host by rememberSaveable { mutableStateOf("") }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Connect to a PC", style = MaterialTheme.typography.headlineSmall)
        Text("For first-time pairing, open Pair a phone in Lex on Windows.", style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = !busy, onClick = scan) { Text("Scan QR code") }
            OutlinedButton(enabled = !busy, onClick = { manual = !manual }) { Text("Enter IP") }
        }
        if (manual) {
            OutlinedTextField(host, { host = it }, label = { Text("PC IP address") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Button(enabled = !busy && host.isNotBlank(), onClick = { m.manual(host) }) { Text("Connect locally") }
        }
        if (pcs.isNotEmpty()) Text("Paired computers", style = MaterialTheme.typography.titleMedium)
        pcs.forEach { pc -> Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Text(pc.name, fontWeight = FontWeight.Bold)
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    TextButton(enabled = !busy, onClick = { m.connect(pc, "Local") }) { Text("Local") }
                    if (pc.direct.isNotEmpty() || pc.relay.isNotEmpty())
                        TextButton(enabled = !busy, onClick = { m.connect(pc, "Internet") }) { Text("Internet") }
                    if (pc.relay.isNotEmpty()) TextButton(enabled = !busy, onClick = { m.connect(pc, "Relay") }) { Text("Force relay") }
                    TextButton(enabled = !busy, onClick = { m.connect(pc, "Pair") }) { Text("Pair again") }
                }
            }
        } }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Nearby computers", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = m::discover) { Text("Refresh") }
        }
        if (nearby.isEmpty()) Text("No PCs discovered. Use the QR code or enter the PC’s LAN address.")
        nearby.forEach { n -> OutlinedButton(enabled = !busy, onClick = { m.found(n) }) { Text(n.name + "  ·  " + n.host) } }
        if (busy) TextButton(onClick = m::disconnect) { Text("Cancel connection") }
    }
}

@Composable private fun ColumnScope.Pad(m: RemoteModel) {
    val sensitivity by m.sensitivity.collectAsState()
    AndroidView(factory = { PadView(it, m) }, modifier = Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(20.dp)))
    Text("Tap to click · Hold to drag · Two fingers to scroll or right-click",
        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 8.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Sensitivity"); Slider(value = sensitivity, onValueChange = m::gain, valueRange = .4f..4f, modifier = Modifier.weight(1f).padding(horizontal = 10.dp))
        Text("%.1f×".format(sensitivity))
    }
}

@Composable private fun KeyboardPanel(m: RemoteModel) {
    var text by rememberSaveable { mutableStateOf("") }
    val mods = remember { mutableStateListOf<String>() }
    DisposableEffect(Unit) { onDispose { if (mods.isNotEmpty()) m.command("release") } }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(text, { if (it.length <= 4096) text = it }, label = { Text("Type on PC") }, modifier = Modifier.fillMaxWidth())
        Button(enabled = text.isNotEmpty(), onClick = { m.command("text", "text", text); text = "" }) { Text("Send text") }
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            listOf("Ctrl", "Alt", "Shift").forEach { k ->
                FilterChip(selected = k in mods, onClick = {
                    val down = k !in mods
                    if (down) mods.add(k) else mods.remove(k)
                    m.command("key", "key", k, "down", down)
                }, label = { Text(k) })
            }
        }
        listOf(listOf("Esc","Tab","Enter","Backspace"), listOf("Left","Up","Down","Right","Delete")).forEach { row ->
            KeyRow(row) { m.command("key", "key", it) }
        }
        Text("Shortcuts", style = MaterialTheme.typography.titleMedium)
        listOf(listOf("Copy" to "C", "Paste" to "V", "Cut" to "X"), listOf("Select all" to "A", "Undo" to "Z", "Save" to "S")).forEach { row ->
            KeyRow(row.map { it.first }) { label -> m.command("shortcut", "key", row.first { it.first == label }.second) }
        }
    }
}

@Composable private fun KeyRow(labels: List<String>, invoke: (String) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        labels.forEach { OutlinedButton(onClick = { invoke(it) }, contentPadding = PaddingValues(horizontal = 12.dp)) { Text(it) } }
    }
}

@Composable private fun Controls(m: RemoteModel, permissions: Int, pushClip: () -> Unit) {
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Clipboard", style = MaterialTheme.typography.titleMedium)
        if (permissions and 4 == 0) Text("Enable clipboard access on the PC.")
        else { Button(onClick = pushClip) { Text("Send phone clipboard") }
            OutlinedButton(onClick = { m.command("clipGet") }) { Text("Copy PC clipboard") } }
        Text("Volume and playback", style = MaterialTheme.typography.titleMedium)
        if (permissions and 1 == 0) Text("Enable input access on the PC.")
        else {
            val keys = mapOf("Lower" to "VolumeDown", "Raise" to "VolumeUp", "Mute" to "Mute",
                "Previous" to "Previous", "Play / pause" to "PlayPause", "Next" to "Next")
            keys.keys.chunked(3).forEach { row -> KeyRow(row) { m.command("key", "key", keys.getValue(it)) } }
        }
    }
}

@Composable private fun ColumnScope.ScreenPanel(m: RemoteModel) {
    val frame by m.image.collectAsState()
    var monitor by remember { mutableIntStateOf(0) }; var low by rememberSaveable { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }; var problem by remember { mutableStateOf("") }
    val options by rememberUpdatedState(monitor to low)
    LaunchedEffect(retry) {
        problem = ""
        try { m.watch { options } } catch (e: CancellationException) { throw e }
        catch (e: Exception) { problem = e.message ?: "Screen unavailable" }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Low data"); Switch(checked = low, onCheckedChange = { low = it })
        val count = frame?.monitors?.size ?: 1
        TextButton(enabled = count > 1, onClick = { monitor = (monitor+1)%count }) { Text("Monitor " + ((frame?.index ?: monitor)+1) + " / " + count) }
    }
    if (problem.isNotEmpty()) { Text(problem); TextButton(onClick = { retry++ }) { Text("Retry screen") } }
    AndroidView(factory = { MonitorView(it, m) }, update = { it.display(frame) }, modifier = Modifier.fillMaxWidth().weight(1f))
    Text("Pinch to zoom · Drag to pan · Tap to click", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 8.dp))
}

@Composable private fun FilesPanel(m: RemoteModel, choose: () -> Unit, dest: () -> Unit) {
    val files = m.files; val folder by files.folder.collectAsState(); val jobs by files.jobs.collectAsState()
    val items by files.listing.collectAsState()
    LaunchedEffect(Unit) { files.refresh() }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item { Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(onClick = choose) { Text("Send files") }; OutlinedButton(onClick = dest) { Text("Receive folder") }
        } }
        item { Text(if (folder.isEmpty()) "Choose a phone folder for incoming files." else "Saving to " + Uri.decode(folder.substringAfterLast('/')),
            style = MaterialTheme.typography.bodySmall) }
        items(jobs.filter { it.pin.isBlank() || it.pin == m.session?.pc?.pin }.asReversed(), key = { it.id }) { job -> Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(10.dp)) {
                Text(job.name, fontWeight = FontWeight.Medium)
                Text((if (job.upload) "To PC" else "To phone") + " · " + job.state + " · " +
                    "%.1f / %.1f MiB".format(job.bytes/1048576.0, job.size/1048576.0), style = MaterialTheme.typography.bodySmall)
                if (job.state == "Running") LinearProgressIndicator(progress = { if (job.size != 0L) (job.bytes.toDouble()/job.size).toFloat() else 0f }, modifier = Modifier.fillMaxWidth())
                Row {
                    when (job.state) {
                        "Overwrite?" -> TextButton(onClick = { files.retry(job.id, true) }) { Text("Replace existing file") }
                        "Paused","Canceled","Choose PC" -> TextButton(onClick = { files.retry(job.id) }) { Text(if (job.state == "Choose PC") "Send to this PC" else "Resume") }
                        "Choose folder" -> TextButton(onClick = dest) { Text("Choose folder") }
                    }
                    if (job.state !in listOf("Canceled", "Done")) TextButton(onClick = { files.cancel(job.id) }) { Text("Cancel") }
                    else TextButton(onClick = { files.remove(job.id) }) { Text("Dismiss") }
                }
            }
        } }
        item { Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Files on PC", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = files::refresh) { Text("Refresh") }
        } }
        if (items.isEmpty()) item { Text("Drop files in Lex on Windows or choose a shared folder there.") }
        items(items, key = { it.id }) { file -> Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(file.name); Text("%.1f MiB".format(file.size/1048576.0), style = MaterialTheme.typography.bodySmall) }
            TextButton(onClick = { files.get(file) }) { Text("Retrieve") }
        } }
    }
}
