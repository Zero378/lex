package dev.lex.remote

import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

internal data class Track(val id: String, val title: String, val artist: String, val position: Long,
                          val duration: Long, val playing: Boolean, val canSeek: Boolean)

@Composable internal fun NowPlaying(m: RemoteModel, current: Live, overlay: Boolean = false) {
    val session = m.session
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val allowed = current.media && current.permissions and 16 != 0
    val input = current.permissions and 1 != 0
    var track by remember(session, allowed) { mutableStateOf<Track?>(null) }
    var failed by remember(session, allowed) { mutableStateOf(false) }
    var loading by remember(session, allowed) { mutableStateOf(allowed) }
    var retry by remember { mutableIntStateOf(0) }
    val seeks = remember(session, allowed, retry) { Channel<Pair<String, Long>>(Channel.CONFLATED) }

    LaunchedEffect(session, allowed, retry, lifecycle) {
        if (!allowed || session == null) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            loading = true
            failed = false
            try {
                withContext(Dispatchers.IO) {
                    val link = m.routes.lane(session, "media")
                    val closer = launch(start = CoroutineStart.UNDISPATCHED) {
                        try { awaitCancellation() } finally { runCatching { link.abort() } }
                    }
                    try {
                        while (isActive && m.session === session) {
                            val item = link.request(Link.msg("nowPlaying")).optJSONObject("track")
                            ensureActive()
                            track = item?.let {
                                val duration = it.getLong("durationMs").coerceAtLeast(0)
                                Track(it.getString("id"), it.getString("title"), it.getString("artist"),
                                    it.getLong("positionMs").coerceIn(0, duration), duration, it.getBoolean("playing"),
                                    it.getBoolean("canSeek") && duration > 0)
                            }
                            loading = false
                            val (id, ms) = withTimeoutOrNull(1000L) { seeks.receive() } ?: continue
                            ensureActive()
                            val result = link.request(Link.msg("seek", "id", id, "positionMs", ms))
                            if (!result.optBoolean("applied") && m.session === session)
                                m.status.value = "The track changed or the player couldn’t seek there."
                        }
                    } finally {
                        closer.cancel()
                        link.close()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                failed = true
            } finally {
                track = null
                seeks.tryReceive()
                loading = false
            }
        }
    }

    val message = when {
        !current.media || (overlay && !allowed) -> null
        !allowed -> "For track details, enable Show Now playing in Devices on Windows."
        failed -> "Player unavailable"
        loading -> "Checking the PC player…"
        track == null -> "No active player on this PC"
        else -> null
    }
    MediaDeck(track, input, message, if (failed) ({ retry++ }) else null,
        key = { m.command("key", "key", it) }, overlay = overlay, seek = { id, ms -> seeks.trySend(id to ms) })
}
