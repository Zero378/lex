package dev.lex.remote

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

@Composable
internal fun PresentationRemote(m: RemoteModel, extended: Boolean, close: () -> Unit) {
    BackHandler(onBack = close)
    var banked by rememberSaveable { mutableLongStateOf(0L) }
    var started by rememberSaveable { mutableLongStateOf(-1L) }
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val running = started >= 0
    fun pause() {
        if (running) banked += SystemClock.elapsedRealtime() - started
        started = -1
    }
    fun start() {
        now = SystemClock.elapsedRealtime()
        started = now
    }
    fun send(key: String) = m.command("key", "key", key)
    LaunchedEffect(running) {
        while (running) {
            now = SystemClock.elapsedRealtime()
            delay(1000 - (now - started) % 1000)
        }
    }
    val seconds = (banked + if (running) now - started else 0L) / 1000
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Presentation remote", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = close) { Text("Done") }
        }
        Text("Focus your slides on the PC. These keys go to the active window.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilledTonalButton(onClick = { send("Left") }, shape = RoundedCornerShape(18.dp),
                modifier = Modifier.weight(1f).heightIn(min = 112.dp), contentPadding = PaddingValues(8.dp)) {
                Text("← Previous", style = MaterialTheme.typography.titleMedium)
            }
            Button(onClick = { send("Right") }, shape = RoundedCornerShape(18.dp),
                modifier = Modifier.weight(1.25f).heightIn(min = 112.dp)) {
                Text("Next →", style = MaterialTheme.typography.titleLarge)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (extended) {
                OutlinedButton(onClick = { send("F5"); banked = 0; start() }, modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(6.dp)) { Text("Start show") }
                OutlinedButton(onClick = { send("B") }, modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(6.dp)) { Text("Black slide") }
            }
            OutlinedButton(onClick = { send("Esc"); pause() }, modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(6.dp)) { Text("End show") }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Elapsed time", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("%02d:%02d".format(seconds / 60, seconds % 60), style = MaterialTheme.typography.displayMedium,
                fontFamily = FontFamily.Monospace)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FilledTonalButton(onClick = { if (running) pause() else start() }) {
                    Text(if (running) "Pause timer" else if (banked > 0) "Resume timer" else "Start timer")
                }
                TextButton(onClick = { started = -1; banked = 0 }) { Text("Reset timer") }
            }
        }
    }
}
