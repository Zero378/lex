package dev.lex.remote

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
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
    val options by m.options.collectAsState()
    val nearby by m.nearby.collectAsState()
    val searching by m.searching.collectAsState()
    val sharedText by m.sharedText.collectAsState()
    val others = nearby.filterNot { n -> pcs.any { it.pin == n.pin } }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    pcs.find { it.pin == editing }?.let { CustomizePc(m, it) { editing = null } }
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
                    SavedComputer(pc, options[pc.pin] ?: PcOptions(), seen, !busy, { editing = pc.pin }, { m.forget(pc.pin) }) { mode ->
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

@Composable private fun SavedComputer(pc: Pc, options: PcOptions, seen: Nearby?, enabled: Boolean,
                                      edit: () -> Unit, forget: () -> Unit, connect: (String) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    var forgetting by rememberSaveable { mutableStateOf(false) }
    val name = options.nickname.ifBlank { pc.name }
    if (forgetting) AlertDialog(onDismissRequest = { forgetting = false },
        title = { Text("Forget $name?") },
        text = { Text("PC ID " + pc.pin.take(8).uppercase() + "\n\nThis clears the saved connection and settings on this phone and stops queued transfers. Your files stay in place. To revoke access, use Devices on Windows.") },
        confirmButton = { TextButton(enabled = enabled, onClick = { forgetting = false; forget() }) {
            Text("Forget", color = MaterialTheme.colorScheme.error)
        } },
        dismissButton = { TextButton(onClick = { forgetting = false }) { Text("Cancel") } })
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(22.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                    Icon(painterResource(R.drawable.ic_monitor), null, Modifier.padding(11.dp).size(25.dp),
                        tint = MaterialTheme.colorScheme.primary)
                }
                Column(Modifier.weight(1f)) {
                    Text(name, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(if (seen != null) "Nearby · " + seen.host else "Saved · " + pc.hosts.firstOrNull().orEmpty(),
                        style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        color = if (seen != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Box {
                    IconButton(onClick = { menu = true }, enabled = enabled) { Icon(painterResource(R.drawable.ic_more), "More connection options") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Customize PC") }, onClick = { menu = false; edit() })
                        if (pc.relay.isNotBlank()) DropdownMenuItem(text = { Text("Force relay") }, onClick = { menu = false; connect("Relay") })
                        DropdownMenuItem(text = { Text("Pair again") }, onClick = { menu = false; connect("Pair") })
                        DropdownMenuItem(text = { Text("Forget PC", color = MaterialTheme.colorScheme.error) },
                            onClick = { menu = false; forgetting = true })
                    }
                }
            }
            if (options.start != Page.Touchpad) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(painterResource(options.start.icon), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                    Text("Opens " + options.start.title, style = MaterialTheme.typography.labelLarge)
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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable internal fun CustomizePc(m: RemoteModel, pc: Pc, close: () -> Unit) {
    val saved = remember(pc.pin) { m.options.value[pc.pin] ?: PcOptions() }
    var nickname by rememberSaveable(pc.pin) { mutableStateOf(saved.nickname) }
    var start by rememberSaveable(pc.pin) { mutableStateOf(saved.start) }
    var battery by rememberSaveable(pc.pin) { mutableStateOf(saved.battery) }
    var ring by rememberSaveable(pc.pin) { mutableStateOf(saved.ring) }
    val live by m.live.collectAsState()
    val current = live?.takeIf { it.pin == pc.pin }
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = 20.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(bottom = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Customize PC", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Text(pc.name + "  ·  ID " + pc.pin.take(8).uppercase(), color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(nickname, { if (it.length <= 36) nickname = it }, singleLine = true,
                    label = { Text("Nickname on this phone") }, placeholder = { Text(pc.name) },
                    shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth())
                Text("Start screen", style = MaterialTheme.typography.titleMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Page.entries.forEach { option ->
                        FilterChip(selected = option == start, label = { Text(option.title) },
                            enabled = current == null || (current.permissions and option.permission) == option.permission,
                            onClick = { start = option })
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text("Phone access", style = MaterialTheme.typography.titleMedium)
                if (current != null && !current.phone) {
                    Text("Update Lex on Windows to use these settings.", style = MaterialTheme.typography.bodyMedium)
                }
                PhoneOption("Share battery", "Show charge level and charging status while connected.", battery) { battery = it }
                PhoneOption("Ring this phone", "Local only, up to 15 s. Respects silent mode and Do Not Disturb.", ring) { ring = it }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = close, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Cancel") }
                Button(onClick = {
                    m.customize(pc.pin, PcOptions(nickname.trim(), start, battery, ring))
                    close()
                }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Save") }
            }
        }
    }
}

@Composable private fun PhoneOption(title: String, description: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = change).padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title)
            Text(description, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked, null)
    }
}
