package dev.lex.remote

import android.app.PictureInPictureParams
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Build
import android.util.Rational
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
    private var floating by mutableStateOf(false)
    private val scan = registerForActivityResult(ScanContract()) { it.contents?.let(model::qr) }
    private val choose = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { model.files.import(it) }
    private val location = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let(model.files::setFolder) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        floating = isInPictureInPictureMode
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
    override fun onPictureInPictureModeChanged(inPicture: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(inPicture, newConfig)
        floating = inPicture
    }

    private fun floatScreen(viewer: Rect) {
        val image = model.image.value ?: return
        if (model.screenPaused.value || image.width <= 0 || image.height <= 0) return
        val aspect = Rational(image.width, image.height).coerceIn(Rational(100, 239), Rational(239, 100))
        val ok = runCatching {
            val params = PictureInPictureParams.Builder().setAspectRatio(aspect)
            if (!viewer.isEmpty) {
                val source = Rect(viewer)
                // Start the animation at the desktop, excluding the black bars and Lex controls.
                source.inset(((viewer.width() - viewer.height() * aspect.toFloat()) / 2).toInt().coerceAtLeast(0),
                    ((viewer.height() - viewer.width() / aspect.toFloat()) / 2).toInt().coerceAtLeast(0))
                params.setSourceRectHint(source)
            }
            // Going Home must never expose the desktop over other apps without an explicit request.
            if (Build.VERSION.SDK_INT >= 31) params.setAutoEnterEnabled(false)
            enterPictureInPictureMode(params.build())
        }.getOrDefault(false)
        if (!ok) Toast.makeText(this, "Allow picture-in-picture for Lex in Android settings.", Toast.LENGTH_LONG).show()
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); receive(intent) }
    override fun onResume() {
        super.onResume()
        // The local network may have changed while Lex was in the background.
        if (model.live.value == null && !model.busy.value) model.discover()
    }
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
        model.sharedText.value = null
        if (list.isNotEmpty()) {
            model.showSharedFiles()
            model.files.import(list.distinct())
        } else if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
            intent.removeExtra(Intent.EXTRA_TEXT)
            when {
                text.isNullOrBlank() -> model.status.value = "No text to share"
                text.length > 16000 -> model.status.value = "Share up to 16,000 characters at a time"
                else -> model.sharedText.value = text
            }
        }
    }

    @Composable private fun Workspace() {
        val live by model.live.collectAsState()
        val busy by model.busy.collectAsState()
        val status by model.status.collectAsState()
        val compare by model.comparison.collectAsState()
        val page by model.page.collectAsState()
        val tab = if (page == Page.Presentation) Page.Controls else page
        var fullScreen by rememberSaveable { mutableStateOf(false) }
        var showGuide by rememberSaveable { mutableStateOf(false) }
        val cm = remember { getSystemService(ClipboardManager::class.java) }
        LaunchedEffect(Unit) { for (s in model.clipboard) {
            cm.setPrimaryClip(ClipData.newPlainText("Lex", s)); model.status.value = "Copied PC text to phone"
        } }
        DisposableEffect(live != null) {
            if (live != null) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        }
        val current = live
        val viewing = page == Page.Screen && current != null && current.permissions and Page.Screen.permission != 0
        val supportsFloating = remember { packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) }
        val immersive = viewing && (fullScreen || floating)
        if (floating && !viewing) {
            // Never replace the desktop with the device list, clipboard or a file picker in the floating window.
            Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black), contentAlignment = Alignment.Center) {
                when {
                    busy -> Text("Reconnecting…")
                    current == null -> LaunchedEffect(Unit) { finish() }
                    else -> Text("Open Lex to continue")
                }
            }
            return
        }
        LaunchedEffect(viewing, busy) { if (!viewing && !busy) fullScreen = false }
        val messages = remember { SnackbarHostState() }
        LaunchedEffect(status, current != null, immersive) {
            if (current != null && !immersive && status.isNotBlank()) messages.showSnackbar(status, withDismissAction = true)
        }
        BoxWithConstraints(Modifier.fillMaxSize().then(if (immersive) Modifier else Modifier.safeDrawingPadding().imePadding())) {
            val rail = current != null && maxWidth >= 520.dp && maxWidth > maxHeight && !immersive
            Row(Modifier.fillMaxSize()) {
                if (rail) ConsoleNavigation(model, tab, true) { model.page.value = it }
                Column(Modifier.fillMaxSize()) {
                    if (!immersive) {
                        ConsoleHeader(model, page, current) { showGuide = true }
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
                            Page.Screen -> ScreenViewer(model, fullScreen && !floating, { fullScreen = it },
                                floating, if (supportsFloating) ::floatScreen else null, Modifier.fillMaxSize())
                            Page.Presentation -> PresentationRemote(model, current.presenter) { model.page.value = Page.Controls }
                            Page.Controls -> Controls(model, current, showGuide = { showGuide = true }) {
                                val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
                                if (text != null && text.length <= 16000) model.command("clipSet", "text", text)
                                else model.status.value = "Copy up to 16000 characters on your phone first"
                            }
                        }
                        if (!immersive && current != null) SnackbarHost(messages, Modifier.align(Alignment.BottomCenter))
                    }
                    if (current != null && !immersive && !rail) ConsoleNavigation(model, tab, false) { model.page.value = it }
                }
            }
        }
        if (floating) return
        if (showGuide) InstallGuide(onClose = { showGuide = false })
        if (current != null) {
            ReviewShare(model, current)
            val ringing by model.phone.ringing.collectAsState()
            if (ringing) AlertDialog(onDismissRequest = { model.phone.ring(false) },
                title = { Text("Ringing this phone") },
                text = { Text("Requested by " + current.name + " on your local network.") },
                confirmButton = { Button(onClick = { model.phone.ring(false) }) { Text("Stop ringing") } })
        }
        compare?.let { c -> AlertDialog(onDismissRequest = { c.answer.complete(false) }, title = { Text("Pair with " + c.pc + "?") },
            text = { Column { Text("Check that both devices show this code."); Spacer(Modifier.height(12.dp)); Text(c.code, style = MaterialTheme.typography.headlineSmall) } },
            confirmButton = { TextButton(onClick = { c.answer.complete(true) }) { Text("Codes match") } },
            dismissButton = { TextButton(onClick = { c.answer.complete(false) }) { Text("Decline") } }) }
    }
}

@Composable private fun ReviewShare(model: RemoteModel, live: Live) {
    val pending by model.sharedText.collectAsState()
    val text = pending ?: return
    val session = model.session
    val allowed = live.permissions and 4 != 0
    val discard: () -> Unit = { model.sharedText.compareAndSet(text, null) }
    AlertDialog(onDismissRequest = discard,
        title = { Text("Copy to " + live.name + "?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(if (allowed) "This replaces the Windows clipboard. Links stay as plain text."
                    else "Enable Share clipboard for this phone in Devices on your PC.")
                Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerLowest) {
                    Text(text, Modifier.fillMaxWidth().padding(12.dp))
                }
            }
        },
        confirmButton = {
            Button(enabled = allowed, onClick = {
                if (model.session === session && model.sharedText.compareAndSet(text, null))
                    model.command("clipSet", "text", text)
            }) { Text("Copy to PC") }
        },
        dismissButton = { TextButton(onClick = discard) { Text("Discard") } })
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
