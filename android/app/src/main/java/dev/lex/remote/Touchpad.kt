package dev.lex.remote

import androidx.compose.foundation.border
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

@Composable internal fun Pad(m: RemoteModel) {
    var settings by rememberSaveable { mutableStateOf(false) }
    val shape = RoundedCornerShape(24.dp)
    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 10.dp)) {
        AndroidView(factory = { PadView(it, m) }, modifier = Modifier.weight(1f).fillMaxWidth()
            .clip(shape).border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape))
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            listOf("Left" to "left", "Right" to "right").forEach { (label, button) ->
                FilledTonalButton(onClick = { m.command("click", "button", button) },
                    modifier = Modifier.weight(1f).heightIn(min = 56.dp), contentPadding = PaddingValues(6.dp),
                    shape = RoundedCornerShape(16.dp)) { Text("$label click") }
            }
            FilledTonalIconButton(onClick = { settings = true }, modifier = Modifier.size(56.dp),
                shape = RoundedCornerShape(16.dp), colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                Icon(painterResource(R.drawable.ic_sliders), "Touchpad settings")
            }
        }
    }
    if (settings) {
        val reverse by m.reverseScroll.collectAsState()
        val acceleration by m.acceleration.collectAsState()
        val feedback by m.tapFeedback.collectAsState()
        val gain by m.sensitivity.collectAsState()
        var adjusting by remember { mutableFloatStateOf(gain) }
        AlertDialog(onDismissRequest = { settings = false }, title = { Text("Touchpad settings") },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Sensitivity", Modifier.weight(1f))
                    Text("%.1f×".format(adjusting), color = MaterialTheme.colorScheme.primary)
                }
                Slider(value = adjusting, onValueChange = { adjusting = it }, onValueChangeFinished = { m.gain(adjusting) }, valueRange = .4f..4f)
                PadSwitch("Pointer acceleration", acceleration, m::setAcceleration)
                if (acceleration) Text("Slide slowly for precision or swipe quickly to move farther.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                PadSwitch("Reverse scrolling", reverse, m::setReverseScroll)
                PadSwitch("Tap feedback", feedback, m::setTapFeedback)
                HorizontalDivider(Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)
                Text("Tap to click. Hold and slide to drag. Use two fingers to scroll, or tap with both to right-click.",
                    style = MaterialTheme.typography.bodyMedium)
            } },
            confirmButton = { TextButton(onClick = { settings = false }) { Text("Done") } })
    }
}

@Composable private fun PadSwitch(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).toggleable(checked, role = Role.Switch, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null)
    }
}
