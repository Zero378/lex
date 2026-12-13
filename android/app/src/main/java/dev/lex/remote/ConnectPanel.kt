package dev.lex.remote

import androidx.compose.foundation.Image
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

@Composable internal fun ConnectPanel(m: RemoteModel, busy: Boolean, status: String, scan: () -> Unit) {
    val pcs by m.pcs.collectAsState()
    val nearby by m.nearby.collectAsState()
    val searching by m.searching.collectAsState()
    val sharedText by m.sharedText.collectAsState()
    val others = nearby.filterNot { n -> pcs.any { it.pin == n.pin } }
    var manual by rememberSaveable { mutableStateOf(false) }
    var address by rememberSaveable { mutableStateOf("") }
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val showArt = pcs.isEmpty() && !manual && maxHeight >= 510.dp && sharedText == null
        val artHeight = (maxHeight * .24f).coerceAtMost(178.dp)
        Column(Modifier.widthIn(max = 600.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (showArt) Image(painterResource(R.drawable.pairing_art), null, Modifier.fillMaxWidth().height(artHeight))
            Text(if (pcs.isEmpty()) "Connect to your PC" else "Your computers",
                style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
            if (sharedText != null) {
                Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(14.dp)) {
                    Row(Modifier.padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Connect to review your shared text.", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = { m.sharedText.value = null }) { Text("Discard") }
                    }
                }
            }
            if (busy) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(status.ifBlank { "Connecting…" }, Modifier.weight(1f))
                    TextButton(onClick = m::disconnect) { Text("Cancel") }
                }
            } else if (status.isNotBlank()) {
                Text(status, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            pcs.forEach { pc ->
                val seen = nearby.firstOrNull { it.pin == pc.pin }
                key(pc.pin) {
                    SavedComputer(pc, seen, !busy) { mode ->
                        m.connect(if (mode == "Local" || mode == "Pair") pc.prefer(seen) else pc, mode)
                    }
                }
            }
            if (pcs.isNotEmpty()) {
                Text("Add another PC", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium)
            }
            Text(if (pcs.isEmpty()) "Join the same Wi-Fi or phone hotspot. In Lex on Windows, open Devices and select Pair a phone."
                else "On Windows, select Pair a phone in Devices.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(enabled = !busy, onClick = scan, modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                    contentPadding = PaddingValues(8.dp),
                    colors = if (pcs.isEmpty()) ButtonDefaults.buttonColors() else ButtonDefaults.filledTonalButtonColors()) {
                    Icon(painterResource(R.drawable.ic_scan), null, Modifier.size(21.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Scan QR code")
                }
                OutlinedButton(enabled = !busy, modifier = Modifier.heightIn(min = 52.dp),
                    onClick = { manual = !manual }) { Text("Enter IP") }
            }
            if (manual) {
                val submit = { if (address.isNotBlank() && !busy) m.manual(address.trim()) }
                OutlinedTextField(address, { address = it }, label = { Text("PC IP address") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().submitOnEnter(submit), enabled = !busy, shape = RoundedCornerShape(16.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { submit() }),
                    trailingIcon = { IconButton(onClick = submit, enabled = !busy && address.isNotBlank()) {
                        Icon(painterResource(R.drawable.ic_arrow), "Connect locally")
                    } })
            }
            HorizontalDivider(Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(painterResource(R.drawable.ic_network), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                Text(if (pcs.isEmpty()) "Nearby computers" else "Other nearby PCs",
                    modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = m::discover, enabled = !searching && !busy) { Text(if (searching) "Searching…" else "Refresh") }
            }
            if (others.isEmpty()) {
                Text(when {
                    searching -> "Looking for PCs on this network…"
                    pcs.isEmpty() -> "No PCs found yet. Open Lex on your PC and refresh, or use the IP shown under its QR code."
                    else -> "No other PCs found on this network."
                }, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
            others.forEach { n -> Row(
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
}

@Composable private fun SavedComputer(pc: Pc, seen: Nearby?, enabled: Boolean, connect: (String) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(22.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                    Icon(painterResource(R.drawable.ic_monitor), null, Modifier.padding(11.dp).size(25.dp),
                        tint = MaterialTheme.colorScheme.primary)
                }
                Column(Modifier.weight(1f)) {
                    Text(pc.name, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(if (seen != null) "Nearby · " + seen.host else "Saved · " + pc.hosts.firstOrNull().orEmpty(),
                        style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        color = if (seen != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Box {
                    IconButton(onClick = { menu = true }, enabled = enabled) { Icon(painterResource(R.drawable.ic_more), "More connection options") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        if (pc.relay.isNotBlank()) DropdownMenuItem(text = { Text("Force relay") }, onClick = { menu = false; connect("Relay") })
                        DropdownMenuItem(text = { Text("Pair again") }, onClick = { menu = false; connect("Pair") })
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(enabled = enabled, onClick = { connect("Local") }, modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    contentPadding = PaddingValues(6.dp)) {
                    Icon(painterResource(R.drawable.ic_network), null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Local")
                }
                if (pc.direct.isNotBlank() || pc.relay.isNotBlank()) {
                    OutlinedButton(enabled = enabled, onClick = { connect("Internet") }, modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        contentPadding = PaddingValues(6.dp)) {
                        Icon(painterResource(R.drawable.ic_globe), null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Internet")
                    }
                }
            }
        }
    }
}
