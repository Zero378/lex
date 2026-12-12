package dev.lex.remote

import androidx.compose.foundation.border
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

@Composable internal fun Pad(m: RemoteModel) {
    var settings by rememberSaveable { mutableStateOf(false) }
    val shape = RoundedCornerShape(18.dp)
    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 10.dp)) {
        AndroidView(factory = { PadView(it, m) }, modifier = Modifier.weight(1f).fillMaxWidth()
            .clip(shape).border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape))
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            FilledTonalButton(onClick = { m.command("click", "button", "left") }, modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp)) { Text("Left click") }
            FilledTonalButton(onClick = { m.command("click", "button", "right") }, modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp)) { Text("Right click") }
            IconButton(onClick = { settings = true }) {
                Icon(painterResource(R.drawable.ic_sliders), "Touchpad settings")
            }
        }
    }
    if (settings) {
        val gain by m.sensitivity.collectAsState()
        var adjusting by remember { mutableFloatStateOf(gain) }
        AlertDialog(onDismissRequest = { settings = false }, title = { Text("Touchpad settings") },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Sensitivity", Modifier.weight(1f))
                    Text("%.1f×".format(adjusting), color = MaterialTheme.colorScheme.primary)
                }
                Slider(value = adjusting, onValueChange = { adjusting = it }, onValueChangeFinished = { m.gain(adjusting) }, valueRange = .4f..4f)
                Spacer(Modifier.height(12.dp))
                Text("Tap to click. Hold and slide to drag. Use two fingers to scroll, or tap with both to right-click.",
                    style = MaterialTheme.typography.bodyMedium)
            } },
            confirmButton = { TextButton(onClick = { settings = false }) { Text("Done") } })
    }
}
