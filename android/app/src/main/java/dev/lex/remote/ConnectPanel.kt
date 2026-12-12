package dev.lex.remote

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun ConnectPanel(m: RemoteModel, busy: Boolean, status: String, scan: () -> Unit) {
    val pcs by m.pcs.collectAsState()
    val nearby by m.nearby.collectAsState()
    val searching by m.searching.collectAsState()
    var manual by rememberSaveable { mutableStateOf(false) }
    var address by rememberSaveable { mutableStateOf("") }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(if (pcs.isEmpty()) "Connect to your PC" else "Your computers",
            style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
        if (busy) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(status.ifBlank { "Connecting…" }, Modifier.weight(1f))
                TextButton(onClick = m::disconnect) { Text("Cancel") }
            }
        } else if (status.isNotBlank()) {
            Text(status, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        pcs.forEach { pc -> SavedComputer(pc, !busy, connect = { m.connect(pc, it) }) }
        Text("On Windows, open Devices and select Pair a phone.", style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = !busy, onClick = scan) {
                Icon(painterResource(R.drawable.ic_scan), null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp)); Text("Scan QR code")
            }
            OutlinedButton(enabled = !busy, onClick = { manual = !manual }) { Text("Enter IP") }
        }
        if (manual) {
            val submit = { if (address.isNotBlank() && !busy) m.manual(address.trim()) }
            OutlinedTextField(address, { address = it }, label = { Text("PC IP address") }, singleLine = true,
                modifier = Modifier.fillMaxWidth(), enabled = !busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { submit() }),
                trailingIcon = { IconButton(onClick = submit, enabled = !busy && address.isNotBlank()) {
                    Icon(painterResource(R.drawable.ic_arrow), "Connect locally")
                } })
        }
        HorizontalDivider(Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(painterResource(R.drawable.ic_network), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
            Text("Nearby computers", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = m::discover, enabled = !searching && !busy) { Text(if (searching) "Searching…" else "Refresh") }
        }
        if (nearby.isEmpty()) {
            Text(if (searching) "Looking for PCs on this network…" else "Connect both devices to the same Wi-Fi or phone hotspot. If your PC stays hidden, use its QR code or LAN address.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
        nearby.forEach { n -> Row(
            Modifier.fillMaxWidth().clickable(enabled = !busy) { m.found(n) }.padding(vertical = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(painterResource(R.drawable.ic_monitor), null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text(n.name, style = MaterialTheme.typography.titleMedium)
                Text(n.host, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(painterResource(R.drawable.ic_arrow), "Connect")
        } }
    }
}

@Composable private fun SavedComputer(pc: Pc, enabled: Boolean, connect: (String) -> Unit) {
    var menu by remember(pc.pin) { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(painterResource(R.drawable.ic_monitor), null, tint = MaterialTheme.colorScheme.primary)
                Text(pc.name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 2,
                    overflow = TextOverflow.Ellipsis)
                Box {
                    IconButton(onClick = { menu = true }, enabled = enabled) { Icon(painterResource(R.drawable.ic_more), "More connection options") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        if (pc.relay.isNotBlank()) DropdownMenuItem(text = { Text("Force relay") }, onClick = { menu = false; connect("Relay") })
                        DropdownMenuItem(text = { Text("Pair again") }, onClick = { menu = false; connect("Pair") })
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(enabled = enabled, onClick = { connect("Local") }) { Text("Local") }
                if (pc.direct.isNotBlank() || pc.relay.isNotBlank())
                    OutlinedButton(enabled = enabled, onClick = { connect("Internet") }) { Text("Internet") }
            }
        }
    }
}
