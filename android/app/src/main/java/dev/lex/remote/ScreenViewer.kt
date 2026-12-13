package dev.lex.remote

import android.app.Activity
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.view.Surface
import android.view.TextureView
import java.util.concurrent.atomic.AtomicInteger
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

@Composable
fun ScreenViewer(m: RemoteModel, fullScreen: Boolean, onFullScreenChange: (Boolean) -> Unit,
                 floating: Boolean, floatScreen: ((Rect) -> Unit)?, modifier: Modifier = Modifier) {
    val frame by m.image.collectAsState()
    var monitor by rememberSaveable { mutableIntStateOf(0) }
    val live by m.live.collectAsState()
    val paused by m.screenPaused.collectAsState()
    val canControl = (live?.permissions ?: 0) and 1 != 0
    val advanced = live?.screenV2 == true
    val videoAvailable = live?.video == true
    val context = LocalContext.current
    val root = LocalView.current
    var rate by remember { mutableIntStateOf(videoRate(root.display?.refreshRate ?: 60f)) }
    DisposableEffect(root) {
        val manager = context.getSystemService(DisplayManager::class.java)
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayChanged(id: Int) { rate = videoRate(root.display?.refreshRate ?: 60f) }
            override fun onDisplayAdded(id: Int) {}
            override fun onDisplayRemoved(id: Int) {}
        }
        manager.registerDisplayListener(listener, null)
        onDispose { manager.unregisterDisplayListener(listener) }
    }
    val profile = m.session?.let { "display.${it.pc.pin}.${it.target.route}" }
    var quality by rememberSaveable(profile) {
        val saved = profile?.let { m.prefs.getString("$it.quality", null) }
        val initial = if (videoAvailable && live?.route == "Local") Quality.Video else Quality.Auto
        mutableStateOf(Quality.entries.find { it.name == saved && (advanced || it != Quality.Detail) &&
            (videoAvailable || !it.video) } ?: initial)
    }
    var input by rememberSaveable(profile) {
        val saved = profile?.let { m.prefs.getString("$it.input", null) }
        mutableStateOf(ScreenInput.entries.find { it.name == saved } ?: ScreenInput.Direct)
    }
    val mode = if (canControl && !paused && !floating) input else ScreenInput.ViewOnly
    var showInput by remember { mutableStateOf(false) }
    var typing by remember { mutableStateOf(false) }
    var playback by remember(fullScreen, canControl, paused) { mutableStateOf(false) }
    var showStats by rememberSaveable { mutableStateOf(false) }
    var fill by rememberSaveable(profile) {
        mutableStateOf(profile != null && m.prefs.getBoolean("$profile.fill", false))
    }
    LaunchedEffect(profile, quality, input, fill) {
        if (profile != null) m.prefs.edit().putString("$profile.quality", quality.name)
            .putString("$profile.input", input.name).putBoolean("$profile.fill", fill).apply()
    }
    var showMenu by remember { mutableStateOf(false) }
    var controlsVisible by remember(fullScreen) { mutableStateOf(true) }
    var keepControls by rememberSaveable { mutableStateOf(m.prefs.getBoolean("keepControls", false)) }
    var resetZoom by remember { mutableIntStateOf(0) }
    var attempt by remember { mutableIntStateOf(0) }
    var problem by remember { mutableStateOf("") }
    var fallback by remember(quality, monitor, attempt) { mutableStateOf(false) }
    val video = quality.video && videoAvailable && !fallback
    val fps = if (quality == Quality.Video30) minOf(30, rate) else rate
    val compact by rememberUpdatedState(floating)
    val options by rememberUpdatedState(ScreenOptions(monitor, if (quality.video) Quality.Auto else quality))
    val rendered = remember { AtomicInteger() }
    var outputTexture by remember { mutableStateOf<SurfaceTexture?>(null) }
    val surface = remember(outputTexture) { outputTexture?.let { Surface(it) } }
    DisposableEffect(surface) { onDispose { surface?.release() } }
    val texture = remember(context, video) {
        if (!video) null else TextureView(context).apply {
            isOpaque = false
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(t: SurfaceTexture, w: Int, h: Int) { outputTexture = t }
                override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, w: Int, h: Int) {}
                override fun onSurfaceTextureUpdated(t: SurfaceTexture) { rendered.incrementAndGet() }
                override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean {
                    outputTexture = null
                    return true
                }
            }
        }
    }
    LaunchedEffect(frame?.monitors) {
        frame?.let { if (monitor !in it.monitors.indices) monitor = it.index }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    BackHandler(enabled = fullScreen) { onFullScreenChange(false) }
    FullScreenWindow(fullScreen)
    val accessibility = LocalAccessibilityManager.current
    val popup = showMenu || showInput || typing || playback
    LaunchedEffect(fullScreen, controlsVisible, keepControls, popup, accessibility) {
        if (fullScreen && controlsVisible && !popup && !keepControls) {
            delay(accessibility?.calculateRecommendedTimeoutMillis(5000, containsText = true, containsControls = true) ?: 5000)
            controlsVisible = false
        }
    }

    // A video stream has a fixed monitor and frame rate. Rotation alone keeps the decoder alive.
    LaunchedEffect(m, attempt, lifecycle, video, if (video) surface else null,
        if (video) monitor else null, if (video) fps else null) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val output = surface
            if (video && output == null) {
                // A new Surface restarts this effect. Fall back if the device cannot provide one.
                delay(2500)
                fallback = true
                return@repeatOnLifecycle
            }
            problem = ""
            var retries = 0
            while (true) {
                try {
                    if (video) m.watchVideo(checkNotNull(output), rendered, monitor, fps) { compact }
                    else m.watch { options }
                    break
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (transportLost(e) && retries < 2) {
                        delay(400L shl retries++)
                        continue
                    }
                    if (video) fallback = true else problem = e.message ?: "Screen unavailable"
                    break
                }
            }
        }
    }

    val viewer = remember { Rect() }
    Box(modifier.clipToBounds().background(Color.Black).onGloballyPositioned {
        val bounds = it.boundsInWindow()
        viewer.set(bounds.left.toInt(), bounds.top.toInt(), bounds.right.toInt(), bounds.bottom.toInt())
    }) {
        if (texture != null) AndroidView(factory = { texture }, modifier = Modifier.fillMaxSize())
        AndroidView(
            factory = { MonitorView(it, m) },
            update = { view ->
                view.video = if (video) texture else null
                view.display(if (paused || (frame?.image == null && !video)) null else frame, fill && !floating, if (floating) -1 else resetZoom, if (typing || playback) ScreenInput.ViewOnly else mode)
                view.onTwoFingerTap = if (fullScreen) ({ controlsVisible = !controlsVisible }) else null
            },
            modifier = Modifier.fillMaxSize()
        )
        if (paused) {
            Text("Screen sharing paused on the PC", Modifier.align(Alignment.Center).padding(24.dp),
                color = Color.White, style = MaterialTheme.typography.titleMedium)
        } else if (problem.isNotEmpty()) {
            Surface(
                modifier = Modifier.align(Alignment.Center).padding(16.dp),
                shape = MaterialTheme.shapes.medium
            ) {
                Column(Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(problem)
                    TextButton(onClick = { attempt++ }) { Text("Retry screen") }
                }
            }
        } else if (frame == null) {
            CircularProgressIndicator(Modifier.align(Alignment.Center).size(32.dp))
        }

        if (floating) return@Box
        if (showStats && !paused) frame?.let {
            StreamInfo(m, it, Modifier.align(Alignment.BottomStart).displayCutoutPadding())
        }
        if (playback) {
            BackHandler { playback = false }
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .24f))
                .clickable(onClickLabel = "Close playback controls") { playback = false })
            Box(Modifier.align(Alignment.BottomCenter).displayCutoutPadding().padding(12.dp)
                .verticalScroll(rememberScrollState())) {
                live?.let { NowPlaying(m, it, overlay = true) }
            }
        }
        if (typing && mode != ScreenInput.ViewOnly) QuickKeyboard(m) { typing = false }
        LaunchedEffect(mode) {
            if (mode == ScreenInput.ViewOnly) {
                typing = false
                showInput = false
            }
        }
        // Keep the title bar and window buttons reachable without sending a PC click to reveal controls.
        if (!controlsVisible || typing || playback) return@Box
        Row(
            modifier = Modifier.align(if (fullScreen) Alignment.TopCenter else Alignment.TopEnd)
                .then(if (fullScreen) Modifier.displayCutoutPadding() else Modifier)
                .padding(8.dp).background(MaterialTheme.colorScheme.surface.copy(alpha = .94f), RoundedCornerShape(16.dp)),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box {
                TextButton(onClick = { showMenu = true }) { Text("Display") }
                DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }, modifier = Modifier.widthIn(min = 216.dp)) {
                    if (floatScreen != null) DropdownMenuItem(enabled = frame != null && !paused,
                        text = { Text("Picture in picture") }, trailingIcon = { Icon(painterResource(R.drawable.ic_pip), null) },
                        onClick = { showMenu = false; floatScreen(viewer) })
                    if (fullScreen) DropdownMenuItem(text = { Text("Keep controls visible") },
                        trailingIcon = { Checkbox(checked = keepControls, onCheckedChange = null) },
                        onClick = {
                            keepControls = !keepControls
                            m.prefs.edit().putBoolean("keepControls", keepControls).apply()
                            showMenu = false
                        })
                    DropdownMenuItem(text = { Text("Fit entire screen") },
                        trailingIcon = { RadioButton(selected = !fill, onClick = null) },
                        onClick = { fill = false; resetZoom++; showMenu = false })
                    DropdownMenuItem(text = { Text("Fill display") },
                        trailingIcon = { RadioButton(selected = fill, onClick = null) },
                        onClick = { fill = true; resetZoom++; showMenu = false })
                    HorizontalDivider()
                    Quality.entries.forEach { option ->
                        if (option.video && (!videoAvailable || (option == Quality.Video30 && rate <= 30))) return@forEach
                        if (advanced || option != Quality.Detail) {
                            val title = when {
                                !advanced && option == Quality.Auto -> "Standard"
                                option == Quality.Video -> "Smooth · $rate FPS"
                                else -> option.title
                            }
                            DropdownMenuItem(text = { Text(title) },
                                trailingIcon = { RadioButton(selected = (if (fallback) Quality.Auto else quality) == option, onClick = null) },
                                onClick = { fallback = false; quality = option; showMenu = false })
                        }
                    }
                    DropdownMenuItem(text = { Text("Stream stats") },
                        trailingIcon = { Checkbox(checked = showStats, onCheckedChange = null) },
                        onClick = { showStats = !showStats; showMenu = false })
                    frame?.let { current ->
                        HorizontalDivider()
                        current.monitors.forEachIndexed { index, _ ->
                            DropdownMenuItem(
                                text = { Text("Monitor " + (index + 1)) },
                                trailingIcon = { RadioButton(selected = current.index == index, onClick = null) },
                                onClick = { monitor = index; showMenu = false })
                        }
                    }
                }
            }
            Box {
                TextButton(enabled = canControl && !paused, onClick = { showInput = true }) { Text(mode.title) }
                DropdownMenu(expanded = showInput, onDismissRequest = { showInput = false }) {
                    ScreenInput.entries.forEach { choice ->
                        DropdownMenuItem(text = { Text(choice.title) },
                            trailingIcon = { RadioButton(selected = mode == choice, onClick = null) },
                            onClick = { input = choice; showInput = false })
                    }
                    HorizontalDivider()
                    DropdownMenuItem(enabled = mode != ScreenInput.ViewOnly, text = { Text("Quick keyboard") },
                        onClick = { showInput = false; typing = true })
                }
            }
            if (fullScreen && canControl && !paused) IconButton(onClick = { playback = true }) {
                Icon(painterResource(R.drawable.ic_playback), "Playback controls", tint = MaterialTheme.colorScheme.primary)
            }
            TextButton(onClick = { onFullScreenChange(!fullScreen) }) {
                Text(if (fullScreen) "Exit full screen" else "Full screen")
            }
        }
        if (fullScreen && !keepControls || mode == ScreenInput.Precision || fallback) {
            val hint = when {
                fallback -> "Video unavailable · Using Auto"
                mode == ScreenInput.Precision -> "Drag to aim · Tap to click" + if (advanced) " · Hold to right-click" else ""
                else -> "Tap with two fingers to show or hide controls"
            }
            Text(hint,
                style = MaterialTheme.typography.labelLarge, color = Color.White,
                modifier = Modifier.align(Alignment.BottomCenter).displayCutoutPadding()
                    .padding(bottom = if (showStats) 46.dp else 12.dp).padding(horizontal = 12.dp)
                    .background(Color.Black.copy(alpha = .78f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp))
        }
    }
}

@Composable
private fun FullScreenWindow(enabled: Boolean) {
    val activity = LocalContext.current.activity()
    val view = LocalView.current
    DisposableEffect(enabled, activity, view) {
        if (!enabled || activity == null) return@DisposableEffect onDispose { }
        val window = activity.window
        val originalOrientation = activity.requestedOrientation
        val bars = WindowCompat.getInsetsController(window, view)
        val oldBehavior = bars.systemBarsBehavior
        val insets = ViewCompat.getRootWindowInsets(view)
        val status = WindowInsetsCompat.Type.statusBars()
        val nav = WindowInsetsCompat.Type.navigationBars()
        val showStatusOnExit = insets?.isVisible(status) ?: true
        val showNavOnExit = insets?.isVisible(nav) ?: true
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(status or nav)
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose {
            activity.requestedOrientation = originalOrientation
            bars.systemBarsBehavior = oldBehavior
            if (showStatusOnExit) bars.show(status) else bars.hide(status)
            if (showNavOnExit) bars.show(nav) else bars.hide(nav)
        }
    }
}

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

@Composable private fun StreamInfo(m: RemoteModel, frame: ScreenImage, modifier: Modifier) {
    val stats by m.streamStats.collectAsState()
    val ping by m.pingMs.collectAsState()
    val context = LocalContext.current
    val parts = listOfNotNull(
        "${frame.width} × ${frame.height}",
        stats?.let { if (it.targetFps > 0) "%.1f / %d FPS".format(it.imagesPerSecond, it.targetFps)
            else "%.1f images/s".format(it.imagesPerSecond) },
        stats?.let { Formatter.formatShortFileSize(context, it.bytesPerSecond) + if (it.targetFps > 0) "/s VP8" else "/s JPEG" },
        ping?.let { "Ping ${it} ms" }
    )
    Text(parts.joinToString("  ·  "), style = MaterialTheme.typography.labelSmall, color = Color.White,
        modifier = modifier.padding(8.dp).background(Color.Black.copy(alpha = .8f), RoundedCornerShape(8.dp))
            .padding(horizontal = 9.dp, vertical = 6.dp))
}

@Composable private fun QuickKeyboard(m: RemoteModel, close: () -> Unit) {
    var value by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    BackHandler(onBack = close)
    Box(Modifier.fillMaxSize().imePadding().navigationBarsPadding()) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .28f))
            .clickable(onClickLabel = "Dismiss keyboard", onClick = close))
        Surface(Modifier.align(Alignment.BottomCenter).displayCutoutPadding().widthIn(max = 560.dp),
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
            color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value, { if (it.length <= 4096) value = it },
                        label = { Text("Type on PC") }, modifier = Modifier.weight(1f).focusRequester(focus),
                        shape = RoundedCornerShape(12.dp), maxLines = 3)
                    Button(enabled = value.isNotEmpty(), onClick = {
                        m.command("text", "text", value)
                        close()
                    }) { Text("Send text") }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    listOf("Esc", "Backspace", "Enter").forEach { key ->
                        TextButton(onClick = { m.command("key", "key", key) }) { Text(key) }
                    }
                    TextButton(onClick = close) { Text("Close") }
                }
            }
        }
    }
    LaunchedEffect(focus) { focus.requestFocus() }
}
