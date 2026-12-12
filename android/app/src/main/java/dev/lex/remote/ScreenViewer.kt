package dev.lex.remote

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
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
fun ScreenViewer(m: RemoteModel, fullScreen: Boolean, onFullScreenChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val frame by m.image.collectAsState()
    var monitor by rememberSaveable { mutableIntStateOf(0) }
    var low by rememberSaveable { mutableStateOf(false) }
    var fill by rememberSaveable { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var controlsVisible by remember(fullScreen) { mutableStateOf(true) }
    var resetZoom by remember { mutableIntStateOf(0) }
    var attempt by remember { mutableIntStateOf(0) }
    var problem by remember { mutableStateOf("") }
    val options by rememberUpdatedState(monitor to low)
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    BackHandler(enabled = fullScreen) { onFullScreenChange(false) }
    FullScreenWindow(fullScreen)
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(fullScreen, controlsVisible, showMenu, accessibility) {
        if (fullScreen && controlsVisible && !showMenu) {
            delay(accessibility?.calculateRecommendedTimeoutMillis(5000, containsText = true, containsControls = true) ?: 5000)
            controlsVisible = false
        }
    }

    // Keep this stream across display mode, rotation, monitor and quality changes.
    LaunchedEffect(m, attempt, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            problem = ""
            try {
                m.watch { options }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                problem = e.message ?: "Screen unavailable"
            }
        }
    }

    Box(modifier.background(Color.Black)) {
        AndroidView(
            factory = { MonitorView(it, m) },
            update = { view ->
                view.display(frame, fill, resetZoom)
                view.onTwoFingerTap = if (fullScreen) ({ controlsVisible = !controlsVisible }) else null
            },
            modifier = Modifier.fillMaxSize()
        )
        if (problem.isNotEmpty()) {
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

        // Keep the title bar and window buttons reachable without sending a PC click to reveal controls.
        if (!controlsVisible) return@Box
        Row(
            modifier = Modifier.align(if (fullScreen) Alignment.TopCenter else Alignment.TopEnd)
                .then(if (fullScreen) Modifier.displayCutoutPadding() else Modifier)
                .padding(8.dp).background(MaterialTheme.colorScheme.surface.copy(alpha = .94f), RoundedCornerShape(16.dp)),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box {
                TextButton(onClick = { showMenu = true }) { Text("Display") }
                DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                    DropdownMenuItem(text = { Text("Fit entire screen") },
                        trailingIcon = { RadioButton(selected = !fill, onClick = null) },
                        onClick = { fill = false; resetZoom++; showMenu = false })
                    DropdownMenuItem(text = { Text("Fill display") },
                        trailingIcon = { RadioButton(selected = fill, onClick = null) },
                        onClick = { fill = true; resetZoom++; showMenu = false })
                    DropdownMenuItem(text = { Text("Low data") },
                        trailingIcon = { Checkbox(checked = low, onCheckedChange = null) },
                        onClick = { low = !low; showMenu = false })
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
            TextButton(onClick = { onFullScreenChange(!fullScreen) }) {
                Text(if (fullScreen) "Exit full screen" else "Full screen")
            }
        }
        if (fullScreen) {
            Text("Tap with two fingers to show or hide controls",
                style = MaterialTheme.typography.labelLarge, color = Color.White,
                modifier = Modifier.align(Alignment.BottomCenter).displayCutoutPadding().padding(12.dp)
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
