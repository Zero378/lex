package dev.lex.remote

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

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
    Controls("Controls", R.drawable.ic_sliders)
}

@Composable internal fun ConsoleHeader(page: Page, live: Live?, guide: () -> Unit, disconnect: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)).background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center) {
            Image(painterResource(R.drawable.lex_mark), null, Modifier.requiredSize(62.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(if (live == null) "Lex" else page.title, style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold, maxLines = 1)
            if (live != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(6.dp).clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.primary))
                Text(live.route + " · " + live.name, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (live == null) TextButton(onClick = guide) {
            Icon(painterResource(R.drawable.ic_guide), null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp)); Text("Install guide")
        } else TextButton(onClick = disconnect) { Text("Disconnect") }
    }
}

@Composable internal fun ConsoleNavigation(page: Page, rail: Boolean, select: (Page) -> Unit) {
    if (rail) {
        NavigationRail(containerColor = MaterialTheme.colorScheme.surface, windowInsets = WindowInsets(0)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Page.entries.forEach { p -> NavigationRailItem(
                    selected = p == page, onClick = { select(p) },
                    icon = { Icon(painterResource(p.icon), p.title) },
                    modifier = Modifier.height(52.dp)
                ) }
            }
        }
    } else {
        NavigationBar(containerColor = MaterialTheme.colorScheme.surface, windowInsets = WindowInsets(0), tonalElevation = 0.dp) {
            Page.entries.forEach { p -> NavigationBarItem(
                selected = p == page, onClick = { select(p) },
                icon = { Icon(painterResource(p.icon), null, Modifier.size(22.dp)) },
                label = { Text(p.title, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            ) }
        }
    }
}
