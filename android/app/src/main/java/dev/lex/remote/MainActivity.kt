package dev.lex.remote

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import org.json.JSONObject

class MainActivity : ComponentActivity() {
    private val model: RemoteModel by viewModels()
    private var openFiles by mutableIntStateOf(0)
    private val scan = registerForActivityResult(ScanContract()) { it.contents?.let(model::qr) }
    private val choose = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { model.files.import(it) }
    private val location = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let(model.files::setFolder) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        if (savedInstanceState == null) receive(intent)
        setContent {
            MaterialTheme(colorScheme = consoleColors) {
                Surface(color = consoleColors.background, modifier = Modifier.fillMaxSize()) {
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
        var page by rememberSaveable { mutableStateOf(Page.Touchpad) }
        var fullScreen by rememberSaveable { mutableStateOf(false) }
        var showGuide by rememberSaveable { mutableStateOf(false) }
        val cm = remember { getSystemService(ClipboardManager::class.java) }
        LaunchedEffect(Unit) { for (s in model.clipboard) {
            cm.setPrimaryClip(ClipData.newPlainText("Lex", s)); model.status.value = "Copied PC text to phone"
        } }
        LaunchedEffect(openFiles) { if (openFiles > 0) page = Page.Files }
        DisposableEffect(live != null) {
            if (live != null) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        }
        val current = live
        val viewing = page == Page.Screen && current != null && current.permissions and Page.Screen.permission != 0
        val immersive = viewing && fullScreen
        LaunchedEffect(viewing) { if (!viewing) fullScreen = false }
        val messages = remember { SnackbarHostState() }
        LaunchedEffect(status, current != null, immersive) {
            if (current != null && !immersive && status.isNotBlank()) messages.showSnackbar(status, withDismissAction = true)
        }
        BoxWithConstraints(Modifier.fillMaxSize().then(if (immersive) Modifier else Modifier.safeDrawingPadding().imePadding())) {
            val rail = current != null && maxWidth >= 520.dp && maxWidth > maxHeight && !immersive
            Row(Modifier.fillMaxSize()) {
                if (rail) ConsoleNavigation(page, true) { page = it }
                Column(Modifier.fillMaxSize()) {
                    if (!immersive) {
                        ConsoleHeader(page, current, { showGuide = true }, model::disconnect)
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        if (current == null) {
                            ConnectPanel(model, busy, status, scan = {
                                scan.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setOrientationLocked(false)
                                    .setPrompt("Scan the pairing code on your PC").setBeepEnabled(false))
                            })
                        } else if (current.permissions and page.permission != page.permission) {
                            val grant = when (page.permission) {
                                1 -> "Mouse, keyboard and media"
                                2 -> "Send and retrieve files"
                                else -> "View screen"
                            }
                            Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(painterResource(page.icon), null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.height(12.dp))
                                Text("Allow access on your PC", style = MaterialTheme.typography.titleLarge)
                                Spacer(Modifier.height(6.dp))
                                Text("In Devices, select this phone, enable “" + grant + "” and apply permissions.")
                            }
                        } else when (page) {
                            Page.Touchpad -> Pad(model)
                            Page.Keyboard -> KeyboardPanel(model)
                            Page.Files -> FilesPanel(model, { choose.launch(arrayOf("*/*")) }, { location.launch(null) }, Modifier.fillMaxSize())
                            Page.Screen -> ScreenViewer(model, immersive, { fullScreen = it }, Modifier.fillMaxSize())
                            Page.Controls -> Controls(model, current, showGuide = { showGuide = true }) {
                                val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
                                if (text != null && text.length <= 16000) model.command("clipSet", "text", text)
                                else model.status.value = "Copy up to 16000 characters on your phone first"
                            }
                        }
                        if (!immersive && current != null) SnackbarHost(messages, Modifier.align(Alignment.BottomCenter))
                    }
                    if (current != null && !immersive && !rail) ConsoleNavigation(page, false) { page = it }
                }
            }
        }
        if (showGuide) InstallGuide(onClose = { showGuide = false })
        compare?.let { c -> AlertDialog(onDismissRequest = { c.answer.complete(false) }, title = { Text("Pair with " + c.pc + "?") },
            text = { Column { Text("Check that both devices show this code."); Spacer(Modifier.height(12.dp)); Text(c.code, style = MaterialTheme.typography.headlineSmall) } },
            confirmButton = { TextButton(onClick = { c.answer.complete(true) }) { Text("Codes match") } },
            dismissButton = { TextButton(onClick = { c.answer.complete(false) }) { Text("Decline") } }) }
    }
}

@Composable private fun InstallGuide(onClose: () -> Unit) {
    val context = LocalContext.current
    val guide = remember(context) {
        context.assets.open("install-guide.json").bufferedReader().use { JSONObject(it.readText()) }
    }
    fun openLink(url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, "Install a browser to open this link.", Toast.LENGTH_LONG).show()
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Install guide") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val platforms = guide.getJSONArray("platforms")
                repeat(platforms.length()) { i ->
                    val platform = platforms.getJSONObject(i)
                    Text(platform.getString("heading"), style = MaterialTheme.typography.titleMedium)
                    Text(platform.getString("instructions"))
                    OutlinedButton(onClick = { openLink(platform.getString("url")) }) { Text(platform.getString("label")) }
                }
                Text(guide.getString("pairing"))
                TextButton(onClick = { openLink(guide.getString("guideUrl")) }) { Text("Full guide on GitHub") }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Done") } }
    )
}

@Composable private fun KeyboardPanel(m: RemoteModel) {
    var text by rememberSaveable { mutableStateOf("") }
    val mods = remember { mutableStateListOf<String>() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val watcher = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) mods.clear()
        }
        lifecycle.addObserver(watcher)
        onDispose {
            lifecycle.removeObserver(watcher)
            if (mods.isNotEmpty()) m.command("release")
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(text, { if (it.length <= 4096) text = it }, label = { Text("Type on PC") },
            minLines = 2, maxLines = 5, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth())
        Button(enabled = text.isNotEmpty(), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            onClick = { m.command("text", "text", text); text = "" }) { Text("Send text") }
        Text("Keys", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("Ctrl", "Alt", "Shift").forEach { k ->
                val down = k in mods
                Surface(selected = down, onClick = {
                    if (down) mods.remove(k) else mods.add(k)
                    m.command("key", "key", k, "down", !down)
                }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp),
                    color = if (down) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer) {
                    Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                        Text(k, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
        listOf(listOf("Esc","Tab","Enter","Backspace"), listOf("Left","Up","Down","Right","Delete")).forEach { row ->
            KeyRow(row) { m.command("key", "key", it) }
        }
        Text("Shortcuts", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
        listOf(listOf("Copy" to "C", "Paste" to "V", "Cut" to "X"), listOf("Select all" to "A", "Undo" to "Z", "Save" to "S")).forEach { row ->
            KeyRow(row.map { it.first }) { label -> m.command("shortcut", "key", row.first { it.first == label }.second) }
        }
    }
}

@Composable private fun KeyRow(labels: List<String>, invoke: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        labels.forEach { key ->
            val caption = when (key) {
                "Left" -> "←"
                "Up" -> "↑"
                "Down" -> "↓"
                "Right" -> "→"
                "Delete" -> "Del"
                else -> key
            }
            val arrow = key != caption && key != "Delete"
            Button(onClick = { invoke(key) }, shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface),
                modifier = Modifier.weight(if (key == "Backspace") 1.65f else 1f).fillMaxHeight().heightIn(min = 48.dp),
                contentPadding = PaddingValues(4.dp)) {
                Text(caption, textAlign = TextAlign.Center,
                    style = if (arrow) MaterialTheme.typography.titleLarge else MaterialTheme.typography.labelLarge,
                    modifier = if (caption == key) Modifier else Modifier.semantics { contentDescription = key })
            }
        }
    }
}

@Composable private fun Controls(m: RemoteModel, current: Live, showGuide: () -> Unit, pushClip: () -> Unit) {
    val permissions = current.permissions
    var presenting by rememberSaveable { mutableStateOf(false) }
    if (presenting && permissions and 1 != 0) {
        PresentationRemote(m, current.presenter) { presenting = false }
        return
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Clipboard", style = MaterialTheme.typography.titleMedium)
        if (permissions and 4 == 0) Text("Enable clipboard access on the PC.")
        else {
            Button(onClick = pushClip, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Send phone clipboard") }
            OutlinedButton(onClick = { m.command("clipGet") }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Copy PC clipboard") }
        }
        Text("Volume and playback", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
        if (permissions and 1 == 0) Text("Enable input access on the PC.")
        else {
            val keys = mapOf("Lower" to "VolumeDown", "Raise" to "VolumeUp", "Mute" to "Mute",
                "Previous" to "Previous", "Play / pause" to "PlayPause", "Next" to "Next")
            keys.keys.chunked(3).forEach { row -> KeyRow(row) { m.command("key", "key", keys.getValue(it)) } }
            Surface(onClick = { presenting = true }, shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.padding(top = 10.dp)) {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(painterResource(R.drawable.ic_monitor), null)
                    Column(Modifier.weight(1f)) {
                        Text("Presentation remote", style = MaterialTheme.typography.titleMedium)
                        Text("Slide controls and timer", style = MaterialTheme.typography.bodySmall)
                    }
                    Icon(painterResource(R.drawable.ic_arrow), null, Modifier.size(20.dp))
                }
            }
        }
        HorizontalDivider(Modifier.padding(top = 10.dp), color = MaterialTheme.colorScheme.outlineVariant)
        TextButton(onClick = showGuide) {
            Icon(painterResource(R.drawable.ic_guide), null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Install guide")
        }
    }
}
