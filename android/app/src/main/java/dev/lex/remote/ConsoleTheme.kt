package dev.lex.remote

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.foundation.clickable
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Wait for key-up before a form disappears so Enter cannot also trigger the next focused button.
internal fun Modifier.submitOnEnter(submit: () -> Unit) = onPreviewKeyEvent {
    val enter = it.key == Key.Enter || it.key == Key.NumPadEnter
    if (enter && it.type == KeyEventType.KeyUp) submit()
    enter
}

internal val consoleColors = darkColorScheme(
    primary = Color(0xFF9CE6BC), onPrimary = Color(0xFF0B3021),
    primaryContainer = Color(0xFF204A37), onPrimaryContainer = Color(0xFFC8F5DA),
    secondary = Color(0xFFB4CBC0), onSecondary = Color(0xFF1C3027),
    secondaryContainer = Color(0xFF2B4337), onSecondaryContainer = Color(0xFFD6EEDF),
    background = Color(0xFF101512), onBackground = Color(0xFFF0F5F0),
    surface = Color(0xFF151B18), onSurface = Color(0xFFF0F5F0),
    surfaceDim = Color(0xFF101512), surfaceBright = Color(0xFF37423B),
    surfaceContainerLowest = Color(0xFF0C100E), surfaceContainerLow = Color(0xFF181F1B),
    surfaceContainer = Color(0xFF1E2722), surfaceContainerHigh = Color(0xFF28322C),
    surfaceContainerHighest = Color(0xFF343F37), surfaceVariant = Color(0xFF2D3931),
    onSurfaceVariant = Color(0xFFB7C5BB), outline = Color(0xFF85968B), outlineVariant = Color(0xFF3C4A41)
)

internal enum class Page(val title: String, val icon: Int, val permission: Int = 0) {
    Touchpad("Touchpad", R.drawable.ic_pad, 1),
    Keyboard("Keyboard", R.drawable.ic_keyboard, 1),
    Files("Files", R.drawable.ic_folder, 2),
    Screen("Screen", R.drawable.ic_monitor, 8),
    Controls("Controls", R.drawable.ic_sliders),
    Presentation("Presentation", R.drawable.ic_monitor, 1)
}

private val tabs = Page.entries.filterNot { it == Page.Presentation }

@Composable internal fun ConsoleHeader(m: RemoteModel, page: Page, live: Live?, guide: () -> Unit) {
    val options by m.options.collectAsState()
    var details by remember(live?.pin, live?.route) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val info = if (live == null) Modifier else Modifier.clip(RoundedCornerShape(12.dp))
            .clickable { details = true }.semantics { contentDescription = "Connection details" }
        Row(Modifier.weight(1f).then(info).padding(4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center) {
                Image(painterResource(R.drawable.lex_mark), null, Modifier.requiredSize(64.dp))
            }
            Column(Modifier.weight(1f, fill = false)) {
                Text(if (live == null) "Lex" else page.title, style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (live == null) Text("v" + BuildConfig.VERSION_NAME, style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(6.dp).clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.primary))
                    Text(live.route + " · " + options[live.pin]?.nickname.orEmpty().ifBlank { live.name }, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (live != null) Icon(painterResource(R.drawable.ic_chevron), null, Modifier.size(17.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (live == null) TextButton(onClick = guide) {
            Icon(painterResource(R.drawable.ic_guide), null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Install guide")
        } else TextButton(onClick = m::disconnect) { Text("Disconnect") }
    }
    if (details && live != null) ConnectionDetails(m, live) { details = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun ConnectionDetails(m: RemoteModel, live: Live, close: () -> Unit) {
    val ping by m.pingMs.collectAsState()
    val pcs by m.pcs.collectAsState()
    val pc = pcs.firstOrNull { it.pin == live.pin }
    var editing by rememberSaveable(live.pin) { mutableStateOf(false) }
    if (editing && pc != null) {
        CustomizePc(m, pc, close)
        return
    }
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 22.dp, end = 22.dp, bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(live.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(painterResource(R.drawable.ic_lock), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                Text(when (live.route) {
                    "Local" -> "Local network"
                    "Direct" -> "Direct internet"
                    else -> "Internet via relay"
                } + " · Encrypted", color = MaterialTheme.colorScheme.primary)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Round-trip time", Modifier.weight(1f))
                Text(ping?.let { "$it ms" } ?: "Measuring…", style = MaterialTheme.typography.titleMedium)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text("Access on this PC", style = MaterialTheme.typography.titleMedium)
            listOfNotNull(Triple(1, R.drawable.ic_pad, "Input and media"), Triple(2, R.drawable.ic_folder, "Files"),
                Triple(4, R.drawable.ic_clipboard, "Clipboard"), Triple(8, R.drawable.ic_monitor, "Screen viewing"),
                if (live.media) Triple(16, R.drawable.ic_playback, "Now playing") else null
            ).forEach { (bit, icon, title) ->
                val allowed = live.permissions and bit != 0
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(painterResource(icon), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(title, Modifier.weight(1f))
                    Text(if (allowed) "Allowed" else "Off", style = MaterialTheme.typography.labelLarge,
                        color = if (allowed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text("To change access, open Devices on Windows, select this phone and apply permissions.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            if (pc != null) OutlinedButton(onClick = { editing = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text("Customize PC")
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Lex for Android · v" + BuildConfig.VERSION_NAME, Modifier.weight(1f),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                FilledTonalButton(onClick = close) { Text("Done") }
            }
        }
    }
}

@Composable private fun TabIcon(p: Page, rail: Boolean, pending: Int) {
    BadgedBox(badge = { if (p == Page.Files && pending > 0) Badge(containerColor = MaterialTheme.colorScheme.primary) {
        Text(if (pending > 99) "99+" else pending.toString())
    } }) { Icon(painterResource(p.icon), if (rail) p.title else null, Modifier.size(22.dp)) }
}

@Composable internal fun ConsoleNavigation(m: RemoteModel, page: Page, rail: Boolean, select: (Page) -> Unit) {
    val live by m.live.collectAsState()
    val pin = m.session?.pc?.pin
    val jobs = m.files.jobs.collectAsState()
    val count by remember(pin, jobs) { derivedStateOf {
        jobs.value.count { (it.pin.isBlank() || it.pin == pin) && it.state != "Canceled" && it.state != "Done" }
    } }
    val pending = if (live?.permissions?.and(2) == 2) count else 0
    fun tabInfo(p: Page) = if (p == Page.Files && pending > 0) Modifier.semantics {
        stateDescription = if (pending == 1) "1 pending transfer" else "$pending pending transfers"
    } else Modifier
    if (rail) {
        NavigationRail(containerColor = MaterialTheme.colorScheme.surface, windowInsets = WindowInsets(0)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                tabs.forEach { p -> NavigationRailItem(
                    selected = p == page, onClick = { select(p) },
                    icon = { TabIcon(p, true, pending) },
                    modifier = tabInfo(p).height(52.dp)
                ) }
            }
        }
    } else BoxWithConstraints {
        val space = maxWidth.value / LocalDensity.current.fontScale
        NavigationBar(containerColor = MaterialTheme.colorScheme.surface, windowInsets = WindowInsets(0), tonalElevation = 0.dp) {
            tabs.forEach { p ->
                val label = if (space >= 305) p.title else when (p) {
                    Page.Touchpad -> "Pad"
                    Page.Keyboard -> "Keys"
                    Page.Controls -> "More"
                    else -> p.title
                }
                NavigationBarItem(
                    selected = p == page, onClick = { select(p) },
                    modifier = tabInfo(p),
                    icon = { TabIcon(p, false, pending) },
                    label = { Text(label, fontSize = if (space < 365) 10.sp else 11.sp,
                        letterSpacing = 0.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                )
            }
        }
    }
}
