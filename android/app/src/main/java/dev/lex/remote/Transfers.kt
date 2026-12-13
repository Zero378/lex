package dev.lex.remote

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.*
import java.security.MessageDigest
import java.util.UUID

data class Transfer(val id: String, val pin: String, val name: String, val upload: Boolean,
    val remote: String = "", val dest: String = "", val sha: String = "", val size: Long = 0,
    val bytes: Long = 0, val state: String = "Queued", val replace: Boolean = false,
    val delivery: String = "", val published: Boolean = false,
    val bytesPerSecond: Long = 0, val progressKnown: Boolean = false) {
    fun json() = JSONObject().put("id", id).put("pin", pin).put("name", name).put("up", upload)
        .put("remote", remote).put("dest", dest).put("sha", sha).put("size", size).put("bytes", bytes)
        .put("state", state).put("replace", replace).put("delivery", delivery).put("published", published)
    companion object {
        fun read(o: JSONObject): Transfer {
            val state = o.getString("state")
            return Transfer(o.getString("id"), o.getString("pin"), o.getString("name"), o.getBoolean("up"),
                o.optString("remote"), o.optString("dest"), o.optString("sha"), o.optLong("size"), o.optLong("bytes"),
                if (state == "Running") "Paused" else state, o.optBoolean("replace"), o.optString("delivery"), o.optBoolean("published"))
        }
    }
}
data class FilePage(val start: Int = 0, val next: Int = -1, val total: Int = 0) {
    companion object { const val SIZE = 48 }
    val pages get() = if (total <= 0) 0 else (total - 1) / SIZE + 1
    val current get() = start / SIZE + 1
    fun offset(number: Int) = if (number in 1..pages) (number - 1) * SIZE else null
}
data class Listing(val id: String, val name: String, val size: Long)

// Resolve selected opaque IDs against the active PC's current listing at the time of confirmation.
internal fun planRetrieval(pin: String, selected: Set<String>, shared: List<Listing>,
                           jobs: List<Transfer>, folder: String): List<Transfer> {
    val queued = jobs.filter { it.pin == pin && !it.upload && it.state != "Done" }.mapTo(hashSetOf()) { it.remote }
    return shared.filter { it.id in selected && queued.add(it.id) }.map {
        Transfer(UUID.randomUUID().toString(), pin, it.name, false, remote = it.id, dest = folder, size = it.size,
            state = if (folder.isEmpty()) "Choose folder" else "Queued")
    }
}

class Transfers(private val app: Context, private val scope: CoroutineScope, private val routes: Routes,
                private val session: () -> Session?, private val saved: (String) -> Boolean, private val notice: (String) -> Unit) {
    private val prefs = app.getSharedPreferences("lex.files", 0)
    private val root = File(app.filesDir, "transfers").apply { mkdirs() }
    private val queued = Channel<Unit>(Channel.CONFLATED)
    val folder = MutableStateFlow(prefs.getString("folder", "").orEmpty())
    val listing = MutableStateFlow<List<Listing>>(emptyList())
    val listingBusy = MutableStateFlow(false)
    val listingError = MutableStateFlow("")
    val jobs = MutableStateFlow(JSONArray(prefs.getString("queue", "[]")).let { a -> List(a.length()) { Transfer.read(a.getJSONObject(it)) } })
    @Volatile private var running: Pair<String, Link>? = null
    private var offered = emptySet<String>()

    init {
        scope.launch(Dispatchers.IO) {
            for (signal in queued) drainQueue()
        }
    }

    @Synchronized private fun save(list: List<Transfer>, persist: Boolean = true) {
        jobs.value = list
        if (persist) prefs.edit().putString("queue", JSONArray(list.filterNot { it.state == "Preparing" }.map { it.json() }).toString()).apply()
    }
    @Synchronized private fun edit(id: String, persist: Boolean = true, change: (Transfer) -> Transfer) =
        save(jobs.value.map { if (it.id == id) change(it) else it }, persist)
    @Synchronized private fun add(item: Transfer) = save(jobs.value + item)
    private fun partial(id: String) = File(root, id + ".part")

    fun import(uris: List<Uri>) {
        val peer = session()?.pc?.pin.orEmpty()
        scope.launch(Dispatchers.IO) {
            for (uri in uris.distinct()) {
                val id = UUID.randomUUID().toString()
                try {
                    require(uri.scheme == "content") { "Select a shared document or photo" }
                    val info = app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { row ->
                        if (row.moveToFirst()) {
                            val column = row.getColumnIndex(OpenableColumns.SIZE)
                            val length = if (column >= 0 && !row.isNull(column)) row.getLong(column) else 0L
                            (row.getString(0) ?: "shared-file") to length
                        } else null
                    } ?: ("shared-file" to 0L)
                    val (name, length) = info
                    synchronized(this@Transfers) {
                        save(jobs.value + Transfer(id, peer, name, true, size = length, state = "Preparing"), false)
                    }
                    val sha = MessageDigest.getInstance("SHA-256")
                    val source = app.contentResolver.openInputStream(uri) ?: throw IOException("Could not open " + name)
                    source.use { src -> partial(id).outputStream().use { dst ->
                        val buf = ByteArray(Link.CHUNK)
                        var written = 0L
                        var lastUpdate = SystemClock.elapsedRealtime()
                        while (true) {
                            ensureActive()
                            if (jobs.value.none { it.id == id }) break
                            val n = src.read(buf); if (n < 0) break
                            dst.write(buf, 0, n); sha.update(buf, 0, n)
                            written += n
                            val now = SystemClock.elapsedRealtime()
                            if (now - lastUpdate >= 250) {
                                edit(id, false) { it.copy(bytes = written) }
                                lastUpdate = now
                            }
                        }
                    } }
                    val digest = sha.digest().joinToString("") { "%02x".format(it) }
                    synchronized(this@Transfers) {
                        if (jobs.value.any { it.id == id }) {
                            edit(id) { it.copy(sha = digest, size = partial(id).length(), bytes = 0,
                                state = when {
                                    peer.isEmpty() -> "Choose PC"
                                    saved(peer) -> "Queued"
                                    else -> "Canceled" // The PC was forgotten while staging this file.
                                }) }
                            drain()
                        } else partial(id).delete()
                    }
                } catch (e: Exception) {
                    synchronized(this@Transfers) { save(jobs.value.filterNot { it.id == id }, false) }
                    partial(id).delete()
                    if (e is CancellationException) throw e
                    notice(e.message ?: "Could not read shared document")
                }
            }
        }
    }

    fun setFolder(uri: Uri) {
        try {
            app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            folder.value = uri.toString()
            prefs.edit().putString("folder", folder.value).apply()
            synchronized(this) {
                save(jobs.value.map {
                    if (!it.upload && !it.published && it.state in listOf("Choose folder", "Queued", "Paused", "Overwrite?"))
                        it.copy(dest = folder.value, state = "Queued", replace = false) else it
                })
            }
            drain()
        } catch (e: Exception) { notice(e.message ?: "Folder permission unavailable") }
    }

    @Synchronized fun offers(s: Session, array: JSONArray) {
        val now = mutableSetOf<String>()
        for (i in 0 until array.length()) {
            val item = array.getJSONObject(i)
            val remote = item.getString("id")
            val delivery = item.getString("delivery")
            now += delivery
            if (delivery !in offered && jobs.value.none { it.pin == s.pc.pin && it.delivery == delivery })
                enqueue(s, remote, item.getString("name"), delivery)
        }
        offered = now
    }
    private fun enqueue(s: Session, id: String, name: String, delivery: String) {
        add(Transfer(UUID.randomUUID().toString(), s.pc.pin, name, false, remote = id, dest = folder.value,
            state = if (folder.value.isEmpty()) "Choose folder" else "Queued", delivery = delivery))
        drain()
    }
    @Synchronized fun retrieve(pin: String?, selected: List<Listing>) {
        val s = session() ?: return
        if (pin != s.pc.pin) return
        // Rows selected on other pages are kept by ID. The host resolves every ID again at download.
        val batch = planRetrieval(pin, selected.mapTo(hashSetOf()) { it.id }, selected, jobs.value, folder.value)
        if (batch.isEmpty()) return
        save(jobs.value + batch)
        drain()
    }

    private var listingTask: Job? = null
    private var requestId = 0L
    val page = MutableStateFlow(FilePage())

    @Synchronized internal fun browse(query: String, order: FileOrder, start: Int = 0, refresh: Boolean = false, debounce: Boolean = false) {
        val s = session() ?: return
        val id = ++requestId
        listingTask?.cancel()
        listingBusy.value = true
        listingError.value = ""
        listingTask = scope.launch(Dispatchers.IO) {
            try {
                if (debounce) delay(250)
                val available = mutableListOf<Listing>()
                var offset = start
                var info = FilePage()
                do {
                    ensureActive()
                    val request = if (s.paged) Link.msg("browse", "start", offset, "order", order.name,
                        "query", query, "refresh", refresh) else Link.msg("list", "start", offset)
                    val reply = routes.lane(s, "files").use { link ->
                        val closer = launch(start = CoroutineStart.UNDISPATCHED) {
                            try { awaitCancellation() } finally { runCatching { link.abort() } }
                        }
                        try { ensureActive(); link.request(request) }
                        finally { closer.cancel() }
                    }
                    val items = reply.getJSONArray("items")
                    require(items.length() <= FilePage.SIZE)
                    repeat(items.length()) { i ->
                        val o = items.getJSONObject(i)
                        available += Listing(o.getString("id"), o.getString("name"), o.getLong("size"))
                    }
                    val next = reply.optInt("next", -1)
                    if (s.paged) {
                        info = FilePage(reply.getInt("start"), next, reply.getInt("total"))
                        // The share may have changed since the user chose this page.
                        require(info.start == offset || info.start == 0)
                        require(info.start >= 0 && info.total >= info.start &&
                            items.length() == minOf(FilePage.SIZE, info.total - info.start))
                        require(next == (info.offset(info.current + 1) ?: -1)) { "Invalid file list offset" }
                        break
                    }
                    require(next < 0 || next > offset) { "Invalid file list offset" }
                    offset = next
                } while (offset >= 0 && session() === s)
                synchronized(this@Transfers) {
                    if (session() === s && requestId == id) {
                        listing.value = available.distinctBy { it.id }
                        page.value = info
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                synchronized(this@Transfers) {
                    if (session() === s && requestId == id) {
                        listing.value = emptyList()
                        page.value = FilePage()
                        listingError.value = e.message ?: "File list unavailable"
                    }
                }
            } finally {
                synchronized(this@Transfers) {
                    if (session() === s && requestId == id) listingBusy.value = false
                }
            }
        }
    }

    fun connected() {
        val pin = session()?.pc?.pin ?: return
        synchronized(this) { save(jobs.value.map { if (it.pin == pin && it.state == "Paused") it.copy(state = "Queued") else it }) }
        drain()
    }
    @Synchronized fun disconnected() {
        val stale = running?.second
        if (stale != null) scope.launch(Dispatchers.IO) { runCatching { stale.abort() } }
        requestId++
        listingTask?.cancel()
        page.value = FilePage()
        offered = emptySet(); listing.value = emptyList(); listingBusy.value = false; listingError.value = ""
        save(jobs.value.map { if (it.state == "Running") it.copy(state = "Paused") else it })
    }
    fun retry(id: String, overwrite: Boolean = false) {
        val s = session() ?: return
        edit(id) {
            if (it.pin.isNotBlank() && it.pin != s.pc.pin) it
            else it.copy(pin = s.pc.pin, state = if (!it.upload && it.dest.isEmpty() && folder.value.isEmpty()) "Choose folder" else "Queued",
                replace = overwrite, dest = it.dest.ifBlank { folder.value })
        }
        drain()
    }
    @Synchronized internal fun cancelPending(pin: String) {
        save(jobs.value.map {
            if (it.pin == pin && it.state in listOf("Running", "Paused", "Queued")) it.copy(state = "Canceled") else it
        })
    }
    @Synchronized fun cancel(id: String) {
        if (jobs.value.any { it.id == id && it.state == "Preparing" }) {
            save(jobs.value.filterNot { it.id == id }, false)
            return
        }
        edit(id) { it.copy(state = "Canceled") }
        val link = running?.takeIf { it.first == id }?.second
        scope.launch(Dispatchers.IO) { runCatching { link?.abort() } }
    }
    fun remove(id: String) {
        val job = jobs.value.firstOrNull { it.id == id && it.state in listOf("Done", "Canceled") } ?: return
        scope.launch(Dispatchers.IO) {
            try {
                if (job.delivery.isNotEmpty() && job.state == "Canceled") receipt(session() ?: return@launch, job.delivery)
                synchronized(this@Transfers) {
                    if (running?.first != id && job in jobs.value) {
                        save(jobs.value.filterNot { it.id == id }); partial(id).delete()
                    }
                }
            } catch (e: Exception) { notice(e.message ?: "Could not withdraw offer") }
        }
    }

    private fun receipt(s: Session, delivery: String) {
        routes.lane(s, "files").use { it.request(Link.msg("received", "delivery", delivery)) }
    }

    private fun drain() { queued.trySend(Unit) }

    private fun drainQueue() {
        while (scope.isActive) {
            val s = session() ?: return
            val j = synchronized(this) {
                val next = jobs.value.firstOrNull { it.pin == s.pc.pin && it.state == "Queued" } ?: return
                edit(next.id) { it.copy(state = "Running", progressKnown = false, bytesPerSecond = 0) }
                next
            }
            try { execute(s, j) }
            catch (_: Link.Conflict) { edit(j.id) { if (it.state == "Running") it.copy(state = "Overwrite?") else it } }
            catch (e: Exception) {
                edit(j.id) { if (it.state == "Running") it.copy(state = "Paused") else it }
                if (jobs.value.firstOrNull { it.id == j.id }?.state == "Paused") notice(e.message ?: "Transfer interrupted")
            } finally { running = null }
        }
    }

    private fun active(s: Session, j: Transfer) {
        if (session() !== s || jobs.value.none { it.id == j.id && it.state == "Running" }) throw InterruptedIOException("Transfer paused")
    }
    private fun execute(s: Session, j: Transfer) {
        active(s, j)
        if (j.published) {
            if (j.delivery.isNotEmpty()) receipt(s, j.delivery)
            edit(j.id) { it.copy(state = "Done", bytes = it.size) }; partial(j.id).delete()
            return
        }
        var lastBytes = -1L
        var last = 0L
        var rate = 0L
        val report = Link.Progress { bytes, total ->
            active(s, j)
            val now = SystemClock.elapsedRealtime()
            val interval = now - last
            if (lastBytes < 0 || interval >= 400 || bytes == total) {
                if (lastBytes >= 0 && interval > 0) {
                    val sample = ((bytes - lastBytes).coerceAtLeast(0) * 1000.0 / interval).toLong()
                    rate = if (rate == 0L) sample else (rate * 0.5 + sample * 0.5).toLong()
                }
                edit(j.id, false) { it.copy(bytes = bytes, size = total, bytesPerSecond = rate, progressKnown = true) }
                lastBytes = bytes
                last = now
            }
        }
        val part = partial(j.id)
        val tree = if (j.upload) null else DocumentFile.fromTreeUri(app, Uri.parse(j.dest))
            ?: throw IOException("Choose a writable destination folder")
        if (tree != null) {
            val dest = tree.findFile(j.name)
            val backup = tree.findFile(".lex-" + j.id + ".previous")
            if (dest != null && j.sha.isNotEmpty() && dest.isFile && dest.length() == j.size &&
                app.contentResolver.openInputStream(dest.uri)?.use { Link.digest(it) } == j.sha) {
                backup?.delete()
                edit(j.id) { it.copy(published = true) }
                if (j.delivery.isNotEmpty()) receipt(s, j.delivery)
                edit(j.id) { it.copy(state = "Done", bytes = it.size) }; part.delete()
                return
            }
            if (backup != null && (dest != null || !backup.renameTo(j.name))) {
                throw IOException("Prior copy preserved as " + backup.name + ". Check the receive folder before resuming.")
            }
            if (!j.replace && tree.findFile(j.name) != null) throw Link.Conflict()
        }
        routes.lane(s, "files").use { link ->
            running = j.id to link; active(s, j)
            if (j.upload) part.inputStream().use { link.upload(it, j.name, j.size, j.sha, j.replace, report) }
            else {
                link.download(part, j.remote, j.sha, { name, sha, size ->
                    if (name != j.name || name.isBlank() || name.any { it == '/' || it == '\\' || it.code < 32 } || name in listOf(".", ".."))
                        throw IOException("Invalid download name")
                    edit(j.id) { it.copy(sha = sha, size = size) }
                }, report)
                publish(tree!!, j, part, s)
            }
        }
        if (!j.upload) edit(j.id) { it.copy(published = true) }
        if (j.delivery.isNotEmpty()) receipt(s, j.delivery)
        edit(j.id) { it.copy(state = "Done", bytes = it.size) }
        part.delete()
        notice("Verified " + j.name)
    }

    private fun publish(tree: DocumentFile, j: Transfer, part: File, s: Session) {
        val old = tree.findFile(j.name)
        if (old != null && !j.replace) throw Link.Conflict()
        val stageName = ".lex-" + j.id + ".part.bin"
        val temp = tree.findFile(stageName) ?: tree.createFile("application/octet-stream", stageName) ?: throw IOException("Folder cannot create files")
        var committed = false
        var backup = false
        try {
            val output = app.contentResolver.openOutputStream(temp.uri, "wt") ?: throw IOException("Could not write destination")
            output.use { dst -> part.inputStream().use { src ->
                val buf = ByteArray(Link.CHUNK)
                while (true) { active(s, j); val n = src.read(buf); if (n < 0) break; dst.write(buf, 0, n) }
            } }
            val expected = jobs.value.first { it.id == j.id }.sha
            val actual = app.contentResolver.openInputStream(temp.uri)?.use { Link.digest(it) }
            if (actual != expected) throw IOException("Destination verification failed")
            active(s, j)
            if (old != null) {
                if (!old.isFile || !old.renameTo(".lex-" + j.id + ".previous")) throw IOException("Provider cannot safely replace this file")
                backup = true
            } else if (tree.findFile(j.name) != null) throw Link.Conflict()
            if (!temp.renameTo(j.name) || temp.name != j.name) throw IOException("Choose a folder that preserves file names when renaming")
            committed = true
            if (backup) old?.delete()
        } finally {
            if (!committed) { temp.delete(); if (backup) old?.renameTo(j.name) }
        }
    }
}
