package dev.lex.remote

import android.app.Application
import android.os.Build
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException

data class Live(val name: String, val route: String, val permissions: Int,
                val screenV2: Boolean = false, val presenter: Boolean = false, val video: Boolean = false, val paged: Boolean = false,
                val pin: String = "", val media: Boolean = false, val phone: Boolean = false)
data class Comparison(val pc: String, val code: String, val answer: CompletableDeferred<Boolean>)
data class ScreenImage(val image: android.graphics.Bitmap?, val monitors: List<String>, val index: Int,
                       val pointer: Pair<Float, Float>? = null,
                       val width: Int = image?.width ?: 0, val height: Int = image?.height ?: 0)

private class OutputQueue {
    val signal = Channel<Unit>(Channel.CONFLATED)
    private val pending = ArrayDeque<JSONObject>()
    @Synchronized fun add(m: JSONObject): Boolean {
        val last = pending.lastOrNull()
        if (last != null && m.optString("op") == "move" && last.optString("op") == "move") {
            for (axis in listOf("x", "y")) last.put(axis, (last.optInt(axis) + m.optInt(axis)).coerceIn(-8192, 8192))
        } else {
            if (pending.size >= 192) return false
            pending.addLast(m)
        }
        signal.trySend(Unit)
        return true
    }
    @Synchronized fun next() = pending.removeFirstOrNull()
}

class RemoteModel(app: Application) : AndroidViewModel(app) {
    internal val routes = Routes(app)
    internal val prefs = app.getSharedPreferences("lex", 0)
    val pcs = MutableStateFlow(readPcs())
    internal val page = MutableStateFlow(Page.Touchpad)
    internal val options = MutableStateFlow(pcs.value.associate { it.pin to PcOptions.read(prefs, it.pin) })
    internal val phone = PhoneSettings(app, viewModelScope)
    @Volatile private var sharedFiles = false
    val searching = MutableStateFlow(false)
    val nearby = MutableStateFlow<List<Nearby>>(emptyList())
    val live = MutableStateFlow<Live?>(null)
    val busy = MutableStateFlow(false)
    val status = MutableStateFlow("")
    val comparison = MutableStateFlow<Comparison?>(null)
    val sharedText = MutableStateFlow<String?>(null)
    val clipboard = Channel<String>(Channel.BUFFERED)
    val image = MutableStateFlow<ScreenImage?>(null)
    internal val streamStats = MutableStateFlow<StreamStats?>(null)
    internal val screenPaused = MutableStateFlow(false)
    internal val pingMs = MutableStateFlow<Long?>(null)
    internal val streamGeneration = java.util.concurrent.atomic.AtomicLong()
    val reverseScroll = MutableStateFlow(prefs.getBoolean("reverseScroll", false))
    val acceleration = MutableStateFlow(prefs.getBoolean("acceleration", false))
    val tapFeedback = MutableStateFlow(prefs.getBoolean("tapFeedback", false))
    val sensitivity = MutableStateFlow(prefs.getFloat("gain", 1.35f))
    @Volatile var session: Session? = null
        private set
    val files = Transfers(app, viewModelScope, routes, { session }, { pin -> pcs.value.any { it.pin == pin } }) { status.value = it }
    @Volatile private var ctrl: Link? = null
    @Volatile private var outbox: OutputQueue? = null
    private var connection: Job? = null

    private fun readPcs(): List<Pc> {
        val a = JSONArray(prefs.getString("pcs", "[]"))
        return List(a.length()) { Pc.read(a.getJSONObject(it)) }
    }
    @Synchronized private fun remember(pc: Pc) {
        val old = pcs.value
        if (old.any { it == pc }) return
        storePcs(old.filterNot { it.pin == pc.pin } + pc)
    }
    private fun storePcs(next: List<Pc>, forgotten: String? = null) {
        val edit = prefs.edit()
        if (forgotten != null) prefs.all.keys.filter {
            it.endsWith(".$forgotten") || it.startsWith("display.$forgotten.")
        }.forEach(edit::remove)
        edit.putString("pcs", JSONArray(next.map { it.json() }).toString()).apply()
        pcs.value = next
    }
    @Synchronized internal fun forget(pin: String) {
        if (live.value != null || busy.value || connection?.isActive == true || pcs.value.none { it.pin == pin }) return
        storePcs(pcs.value.filterNot { it.pin == pin }, pin)
        options.value -= pin
        files.cancelPending(pin)
        status.value = ""
    }
    internal fun customize(pin: String, choice: PcOptions) {
        if (pin.isBlank() || pcs.value.none { it.pin == pin }) return
        choice.save(prefs, pin)
        options.value += pin to choice
        if (!choice.ring && session?.pc?.pin == pin) phone.ring(false)
    }
    internal fun showSharedFiles() {
        sharedFiles = live.value == null
        page.value = Page.Files
    }
    internal fun startPage(pin: String, permissions: Int) {
        page.value = if (sharedFiles) Page.Files else (options.value[pin] ?: PcOptions()).entry(permissions)
        sharedFiles = false
    }
    fun discover() {
        if (!searching.compareAndSet(false, true)) return
        viewModelScope.launch {
            try { nearby.value = routes.discover() }
            catch (e: Exception) { status.value = e.message.orEmpty() }
            finally { searching.value = false }
        }
    }
    fun qr(raw: String) {
        try {
            val obj = JSONObject(raw)
            require(obj.getString("app") == "lex" && obj.getInt("v") == 1)
            val pc = Pc.read(obj)
            require(pc.pin.matches(Regex("[0-9a-f]{64}")) && pc.hosts.size in 1..32 && pc.port in 1..65535)
            val known = pcs.value.find { it.pin == pc.pin }
            if (known == null) connect(pc, "Pair") else connect(known.copy(hosts = pc.hosts, port = pc.port), "Local")
        } catch (_: Exception) { status.value = "This QR code is not a Lex pairing code" }
    }
    fun manual(host: String, name: String = host) {
        try {
            val t = routes.endpoint(host, 47831, "Local")
            val known = pcs.value.find { t.host in it.hosts && t.port == it.port }
            connect(known ?: Pc("", name, listOf(t.host), t.port), if (known != null) "Local" else "Pair")
        } catch (e: Exception) { status.value = e.message.orEmpty() }
    }
    fun found(n: Nearby) {
        val pc = pcs.value.find { it.pin == n.pin }
        if (pc == null) connect(Pc(n.pin, n.name, listOf(n.host)), "Pair")
        else connect(pc.prefer(n), "Local")
    }
    fun setReverseScroll(value: Boolean) {
        reverseScroll.value = value
        prefs.edit().putBoolean("reverseScroll", value).apply()
    }
    fun setAcceleration(value: Boolean) {
        acceleration.value = value
        prefs.edit().putBoolean("acceleration", value).apply()
    }
    fun setTapFeedback(value: Boolean) {
        tapFeedback.value = value
        prefs.edit().putBoolean("tapFeedback", value).apply()
    }
    fun gain(value: Float) { sensitivity.value = value; prefs.edit().putFloat("gain", value).apply() }

    fun connect(pc: Pc, mode: String) {
        if (connection?.isActive == true || busy.value) return
        busy.value = true
        status.value = "Connecting…"
        connection = viewModelScope.launch(Dispatchers.IO) {
            var peer = pc
            var resume = ""
            var attempts = 0
            var lostAt = 0L
            try {
                val key = Identity.get()
                while (isActive) {
                    try {
                        val targets = routes.targets(peer, mode)
                        require(targets.isNotEmpty()) { "Enable internet access on the PC, then sync locally" }
                        for (target in targets) {
                            ensureActive()
                            var contacted = false
                            try {
                                if (mode == "Pair" && resume.isEmpty()) {
                                    routes.dial(target, pc.pin.ifEmpty { null }, true).use { link ->
                                        contacted = true
                                        ensureActive()
                                        ctrl = link
                                        val code = link.beginPair(key, (Build.MANUFACTURER + " " + Build.MODEL).take(80))
                                        val decision = CompletableDeferred<Boolean>()
                                        comparison.value = Comparison(link.pc, code, decision)
                                        val allow = withTimeoutOrNull(85000) { decision.await() } == true
                                        comparison.value = null
                                        link.finishPair(allow)
                                        peer = pc.copy(pin = link.pin, name = link.pc)
                                        remember(peer)
                                    }
                                }
                                routes.dial(target, peer.pin).use { link ->
                                    contacted = true
                                    ensureActive()
                                    ctrl = link
                                    val profile = link.open(key, if (resume.isEmpty()) "control" else "resume", resume)
                                    ensureActive()
                                    val s = Session(peer, target, key, profile.getString("session"),
                                        profile.optBoolean("listV2"), profile.optBoolean("videoV1"))
                                    if (resume.isEmpty()) startPage(peer.pin, profile.getInt("permissions"))
                                    resume = if (profile.optBoolean("resumeV1")) s.id else ""
                                    attempts = 0
                                    try { control(s, link, profile) }
                                    finally { if (!isActive) runCatching { link.send(Link.msg("bye")) } }
                                }
                                return@launch
                            } catch (e: Exception) {
                                if (contacted || !transportLost(e) || target == targets.last()) throw e
                            }
                        }
                    } catch (e: Exception) {
                        ensureActive()
                        if (resume.isEmpty() || !transportLost(e)) throw e
                        val wait = retryDelay(attempts) ?: throw java.io.IOException("Could not reconnect. Check the network and try again.")
                        if (attempts == 0) lostAt = SystemClock.elapsedRealtime()
                        if (SystemClock.elapsedRealtime() - lostAt > 36000) throw e
                        attempts++
                        busy.value = true
                        status.value = "Reconnecting to " + peer.name + " · " + attempts + "/4"
                        clearSession()
                        delay(wait)
                        peer = pcs.value.firstOrNull { it.pin == peer.pin } ?: peer
                        if (mode != "Internet" && mode != "Relay" && attempts % 2 == 1) {
                            val found = runCatching { routes.discover() }.getOrDefault(emptyList())
                            nearby.value = found
                            peer = peer.prefer(found.firstOrNull { it.pin == peer.pin })
                        }
                    }
                }
            } catch (e: Exception) {
                if (isActive) status.value = when {
                    e is SSLHandshakeException || e is CertificateException -> "PC identity check failed. Verify the PC before pairing again."
                    e is Link.Rejected -> e.message ?: "PC declined the request"
                    e is java.io.IOException && resume.isEmpty() && mode != "Pair" -> "PC unreachable. Check its network and open Lex on Windows."
                    else -> e.message ?: "Connection ended"
                }
            } finally {
                clearSession()
                busy.value = false
            }
        }
    }

    private suspend fun control(s: Session, link: Link, profile: JSONObject) {
        val queue = OutputQueue()
        outbox = queue
        session = s
        update(s, profile)
        busy.value = false
        status.value = ""
        files.connected()
        val reports = profile.optBoolean("phoneV1")
        val local = s.target.route == "Local"
        var lastPing = SystemClock.elapsedRealtime()
        while (currentCoroutineContext().isActive) {
            val left = 1500 - (SystemClock.elapsedRealtime() - lastPing)
            if (left <= 0) {
                val settings = options.value[s.pc.pin]
                val ping = if (reports && settings != null) phone.ping(local, settings) else Link.msg("ping")
                val sent = SystemClock.elapsedRealtime()
                val reply = link.request(ping)
                lastPing = SystemClock.elapsedRealtime()
                pingMs.value = lastPing - sent
                update(s, reply)
                currentCoroutineContext().ensureActive()
                if (reports) phone.ring(local && ping.optBoolean("canRing") && reply.optBoolean("ring") &&
                    options.value[s.pc.pin]?.ring == true)
                continue
            }
            val cmd = queue.next()
            if (cmd == null) { withTimeoutOrNull(left) { queue.signal.receive() }; continue }
            val reply = link.request(cmd)
            if (cmd.optString("op") == "clipGet") clipboard.send(reply.getString("text"))
            if (cmd.optString("op") == "clipSet") status.value = "Copied phone text to PC"
        }
    }

    private fun clearSession() {
        phone.ring(false)
        comparison.value = null
        outbox = null
        session = null
        ctrl = null
        streamGeneration.incrementAndGet()
        clearScreen()
        pingMs.value = null
        if (live.value != null) files.disconnected()
        live.value = null
    }

    private fun update(s: Session, p: JSONObject) {
        require(p.getString("route") == s.target.route) { "PC reported a different connection route" }
        val peer = s.pc.copy(name = p.getString("pc"), direct = p.optString("direct"), relay = p.optString("relay"), ticket = p.optString("ticket"))
        remember(peer)
        live.value = Live(peer.name, s.target.route, p.getInt("permissions"),
            p.optBoolean("screenV2"), p.optBoolean("presenter"), s.video, s.paged,
            peer.pin, p.optBoolean("mediaV1"), p.optBoolean("phoneV1"))
        files.offers(s, p.optJSONArray("offers") ?: JSONArray())
    }
    fun command(op: String, vararg kv: Any) {
        if (op == "clipSet" || op == "clipGet") status.value = ""
        if (outbox?.add(Link.msg(op, *kv)) == false) { status.value = "Input queue full. Reconnect to the PC."; disconnect() }
    }
    fun disconnect() {
        phone.ring(false)
        if (busy.value) status.value = ""
        connection?.cancel()
        comparison.value?.answer?.complete(false)
        val closing = ctrl
        viewModelScope.launch(Dispatchers.IO) { delay(120); runCatching { closing?.abort() } }
    }
    internal fun clearScreen() {
        image.value = null
        streamStats.value = null
        screenPaused.value = false
    }

    internal suspend fun watch(options: () -> ScreenOptions) = withContext(Dispatchers.IO) {
        val s = session ?: return@withContext
        val generation = streamGeneration.incrementAndGet()
        clearScreen()
        val policy = StreamPolicy(s.target.route == "Local")
        val link = routes.lane(s, "screen")
        val closer = launch(start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { runCatching { link.abort() } }
        }
        try {
            var cached: ScreenImage? = null
            var previousEdge = 0
            var meter = PictureMeter(SystemClock.elapsedRealtime())
            while (isActive && session === s && streamGeneration.get() == generation) {
                val choice = options()
                val edge = policy.edge(choice.quality)
                val reuse = cached?.index == choice.monitor && previousEdge == edge
                val start = SystemClock.elapsedRealtime()
                val reply = link.picture(choice.monitor, choice.quality == Quality.Low, edge, reuse)
                ensureActive()
                if (session !== s || generation != streamGeneration.get()) break
                val info = reply.header()
                if (info.getString("op") == "paused") {
                    screenPaused.value = true
                    cached = null
                    image.value = null
                    streamStats.value = null
                    meter = PictureMeter(SystemClock.elapsedRealtime())
                    continue
                }
                val bytes = reply.jpeg()
                val bitmap = if (bytes == null) checkNotNull(cached?.image) else {
                    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: error("Invalid screen image")
                }
                val pointer = info.optJSONObject("pointer")?.let {
                    it.getInt("x").coerceIn(0, 10000) / 10000f to it.getInt("y").coerceIn(0, 10000) / 10000f
                }
                cached = ScreenImage(bitmap, info.getJSONArray("monitors").strings(), info.getInt("monitor"), pointer)
                previousEdge = edge
                val now = SystemClock.elapsedRealtime()
                val size = bytes?.size ?: 0
                policy.delivered(choice.quality, size, now - start)
                ensureActive()
                if (session !== s || generation != streamGeneration.get()) break
                meter.sample(size, now)?.let { streamStats.value = it }
                screenPaused.value = false
                image.value = cached
            }
        } finally {
            closer.cancel()
            if (generation == streamGeneration.get()) clearScreen()
            link.close()
        }
    }
    override fun onCleared() { disconnect(); runCatching { ctrl?.abort() }; super.onCleared() }
}
