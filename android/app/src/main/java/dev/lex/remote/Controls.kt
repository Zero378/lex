package dev.lex.remote

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

@Composable internal fun Controls(m: RemoteModel, current: Live, showGuide: () -> Unit, pushClip: () -> Unit) {
    val input = current.permissions and 1 != 0
    var presenting by rememberSaveable { mutableStateOf(false) }
    if (presenting && input) {
        PresentationRemote(m, current.presenter) { presenting = false }
        return
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Media", style = MaterialTheme.typography.titleMedium)
        if (input) MediaDeck { m.command("key", "key", it) }
        else Text("Enable mouse, keyboard and media access on the PC.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Clipboard", Modifier.padding(top = 6.dp), style = MaterialTheme.typography.titleMedium)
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
                ControlRow(R.drawable.ic_monitor, "Presentation remote", "Slide controls and timer") { presenting = true }
            }
        }
        TextButton(onClick = showGuide) {
            Icon(painterResource(R.drawable.ic_guide), null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Install guide")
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

@Composable private fun MediaDeck(key: (String) -> Unit) {
    Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly) {
                IconButton(onClick = { key("Previous") }, modifier = Modifier.size(54.dp)) {
                    Icon(painterResource(R.drawable.ic_previous), "Previous", Modifier.size(28.dp))
                }
                FilledIconButton(onClick = { key("PlayPause") }, modifier = Modifier.size(76.dp)) {
                    Icon(painterResource(R.drawable.ic_playback), "Play / pause", Modifier.size(34.dp))
                }
                IconButton(onClick = { key("Next") }, modifier = Modifier.size(54.dp)) {
                    Icon(painterResource(R.drawable.ic_next), "Next", Modifier.size(28.dp))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                VolumeButton(R.drawable.ic_quieter, "Volume down") { key("VolumeDown") }
                VolumeButton(R.drawable.ic_mute, "Mute") { key("Mute") }
                VolumeButton(R.drawable.ic_louder, "Volume up") { key("VolumeUp") }
            }
        }
    }
}

@Composable private fun RowScope.VolumeButton(icon: Int, description: String, click: () -> Unit) {
    FilledTonalIconButton(onClick = click, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(14.dp)) {
        Icon(painterResource(icon), description)
    }
}
