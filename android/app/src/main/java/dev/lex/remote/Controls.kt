package dev.lex.remote

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

@Composable internal fun Controls(m: RemoteModel, current: Live, showGuide: () -> Unit, pushClip: () -> Unit) {
    val input = current.permissions and 1 != 0
    val media = current.media && current.permissions and 16 != 0
    val player = @Composable {
        Text(if (media) "Now playing" else "Media", style = MaterialTheme.typography.titleMedium)
        if (input || media) NowPlaying(m, current)
        else Text("Enable mouse, keyboard and media access on the PC.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    val actions = @Composable {
        Text("Clipboard", style = MaterialTheme.typography.titleMedium)
        if (current.permissions and 4 == 0) Text("Enable Share clipboard in Devices on the PC.",
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        else {
            Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                Column {
                    ControlRow(R.drawable.ic_arrow_up, "Phone to PC", "Send phone clipboard", pushClip)
                    HorizontalDivider(Modifier.padding(start = 56.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    ControlRow(R.drawable.ic_arrow_down, "PC to phone", "Copy PC clipboard") { m.command("clipGet") }
                }
            }
        }
        if (input) {
            Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                ControlRow(R.drawable.ic_monitor, "Presentation remote", "Slide controls and timer") { m.page.value = Page.Presentation }
            }
        }
        TextButton(onClick = showGuide) {
            Icon(painterResource(R.drawable.ic_guide), null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Install guide")
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val layout = Modifier.widthIn(max = 960.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp)
        val gap = Arrangement.spacedBy(12.dp)
        if (maxWidth >= 620.dp) Row(layout, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = gap) { player() }
            Column(Modifier.weight(1f), verticalArrangement = gap) { actions() }
        } else Column(layout, verticalArrangement = gap) {
            player()
            Spacer(Modifier.height(2.dp))
            actions()
        }
    }
}

@Composable private fun ControlRow(icon: Int, title: String, hint: String, click: () -> Unit) {
    Surface(onClick = click, color = Color.Transparent) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(painterResource(R.drawable.ic_arrow), null, Modifier.size(20.dp))
        }
    }
}

@Composable internal fun MediaDeck(
    track: Track?, input: Boolean, message: String?, retry: (() -> Unit)?,
    key: (String) -> Unit, overlay: Boolean = false, seek: (String, Long) -> Unit
) {
    val interactive = track?.canSeek == true && input
    val details = @Composable {
        if (track != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(14.dp)) {
                    Icon(painterResource(R.drawable.ic_music), null, Modifier.padding(12.dp).size(24.dp),
                        tint = MaterialTheme.colorScheme.primary)
                }
                Column(Modifier.weight(1f)) {
                    Text(track.title.ifBlank { "Unknown track" }, style = MaterialTheme.typography.titleLarge,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(listOf(track.artist, if (track.playing) "Playing" else "Paused").filter { it.isNotBlank() }.joinToString(" · "),
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (track.duration > 0) key(track.id) { Timeline(track, interactive) { seek(track.id, it) } }
        } else if (message != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(message, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium)
                if (retry != null) TextButton(onClick = retry) { Text("Retry") }
            }
        }
    }
    val controls = @Composable {
        if (input) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly) {
                IconButton(onClick = { key("Previous") }) {
                    Icon(painterResource(R.drawable.ic_previous), "Previous", Modifier.size(26.dp))
                }
                if (interactive) Skip(false) { seek(track.id, (track.position - 10000).coerceAtLeast(0)) }
                FilledIconButton(onClick = { key("PlayPause") }, modifier = Modifier.size(if (interactive) 64.dp else 76.dp)) {
                    val icon = when (track?.playing) {
                        true -> R.drawable.ic_pause
                        false -> R.drawable.ic_play
                        null -> R.drawable.ic_playback
                    }
                    Icon(painterResource(icon), "Play / pause", Modifier.size(32.dp))
                }
                if (interactive) Skip(true) { seek(track.id, (track.position + 10000).coerceAtMost(track.duration)) }
                IconButton(onClick = { key("Next") }) {
                    Icon(painterResource(R.drawable.ic_next), "Next", Modifier.size(26.dp))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                VolumeButton(R.drawable.ic_quieter, "Volume down") { key("VolumeDown") }
                VolumeButton(R.drawable.ic_mute, "Mute", repeat = false) { key("Mute") }
                VolumeButton(R.drawable.ic_louder, "Volume up") { key("VolumeUp") }
            }
        }
    }
    val gap = Arrangement.spacedBy(12.dp)
    val hasDetails = track != null || message != null
    val bounds = if (overlay) Modifier.widthIn(max = if (hasDetails) 700.dp else 380.dp) else Modifier
    Surface(modifier = bounds, shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(14.dp)) {
            if (overlay && hasDetails && maxWidth >= 540.dp) {
                Row(horizontalArrangement = gap, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = gap) { details() }
                    Column(Modifier.weight(1f), verticalArrangement = gap) { controls() }
                }
            } else Column(verticalArrangement = gap) {
                details()
                controls()
            }
        }
    }
}

@Composable private fun Timeline(track: Track, interactive: Boolean, seek: (Long) -> Unit) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    val progress = dragging ?: (track.position.toFloat() / track.duration)
    Column {
        if (interactive) Slider(progress, onValueChange = { dragging = it },
            onValueChangeFinished = {
                dragging?.let { seek((it * track.duration).toLong().coerceIn(0, track.duration)) }
                dragging = null
            }, modifier = Modifier.semantics { contentDescription = "Playback position" })
        else LinearProgressIndicator({ progress }, Modifier.fillMaxWidth().padding(vertical = 8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            fun time(ms: Long): String {
                val seconds = ms / 1000
                return if (seconds < 3600) "%d:%02d".format(seconds / 60, seconds % 60)
                    else "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
            }
            Text(time(dragging?.let { (it * track.duration).toLong() } ?: track.position),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            Text(time(track.duration), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable private fun Skip(forward: Boolean, click: () -> Unit) {
    TextButton(onClick = click, contentPadding = PaddingValues(0.dp),
        modifier = Modifier.size(48.dp).semantics {
            contentDescription = if (forward) "Forward 10 seconds" else "Back 10 seconds"
        }) { Text(if (forward) "+10s" else "−10s", style = MaterialTheme.typography.labelMedium, maxLines = 1) }
}

@Composable private fun RowScope.VolumeButton(icon: Int, description: String, repeat: Boolean = true, click: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val held by interaction.collectIsPressedAsState()
    LaunchedEffect(held) {
        if (held && repeat) {
            delay(450)
            while (true) { click(); delay(150) }
        }
    }
    FilledTonalIconButton(onClick = click, interactionSource = interaction, modifier = Modifier.weight(1f).height(52.dp),
        shape = RoundedCornerShape(14.dp)) { Icon(painterResource(icon), description) }
}
