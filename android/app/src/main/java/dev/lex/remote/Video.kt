package dev.lex.remote

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.Surface
import kotlinx.coroutines.*
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

// Decode straight to a Surface. Callbacks also drain the final frame when the PC becomes idle.
private class VideoDecoder(surface: Surface, val width: Int, val height: Int) : Closeable {
    private val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_VP8)
    private val thread = HandlerThread("Lex video").apply { start() }
    private val buffers = LinkedBlockingQueue<Int>()
    private val error = AtomicReference<Exception?>()
    @Volatile private var closing = false

    init {
        try {
            codec.setCallback(object : MediaCodec.Callback() {
                override fun onInputBufferAvailable(codec: MediaCodec, index: Int) { buffers.offer(index) }
                override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
                    if (!closing) try { codec.releaseOutputBuffer(index, true) }
                    catch (e: Exception) { error.set(e) }
                }
                override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) {}
                override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) { error.set(e) }
            }, Handler(thread.looper))
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_VP8, width, height)
            format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 2 * 1024 * 1024)
            codec.configure(format, surface, null, 0)
            codec.start()
        } catch (e: Exception) { close(); throw e }
    }

    fun queue(data: ByteArray?) {
        error.get()?.let { throw it }
        if (data == null) return
        val i = buffers.poll(1500, TimeUnit.MILLISECONDS) ?: error("Video decoder stalled")
        val buffer = checkNotNull(codec.getInputBuffer(i))
        buffer.clear()
        buffer.put(data)
        codec.queueInputBuffer(i, 0, data.size, System.nanoTime() / 1000, 0)
    }

    override fun close() {
        closing = true
        try { codec.release() } finally { thread.quitSafely() }
    }
}

internal suspend fun RemoteModel.watchVideo(surface: Surface, rendered: AtomicInteger, monitor: Int, fps: Int, compact: () -> Boolean) =
    withContext(Dispatchers.IO) {
        val s = session ?: return@withContext
        val generation = streamGeneration.incrementAndGet()
        clearScreen()
        val link = routes.lane(s, "screen")
        val closer = launch(start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { runCatching { link.abort() } }
        }
        var decoder: VideoDecoder? = null
        try {
            val ping = (pingMs.value ?: if (s.target.route == "Local") 15L else 80L).coerceIn(0, 250)
            link.startVideo(monitor, fps, (2 + (ping * fps / 1000).toInt()).coerceIn(2, 8))
            var seq = 1
            var since = SystemClock.elapsedRealtime()
            var bytes = 0L
            var noOutputSince = since
            var presented = false
            rendered.set(0)
            while (isActive && session === s && streamGeneration.get() == generation) {
                val packet = link.videoPacket(seq)
                ensureActive()
                if (session !== s || streamGeneration.get() != generation) break
                val h = packet.header()
                val now = SystemClock.elapsedRealtime()
                if (h.getString("op") == "paused") {
                    screenPaused.value = true
                    image.value = null
                    streamStats.value = null
                    decoder?.close()
                    decoder = null
                    rendered.set(0)
                    since = now
                    noOutputSince = now
                    bytes = 0
                } else {
                    val w = h.getInt("width")
                    val height = h.getInt("height")
                    val payload = packet.bytes()
                    if (decoder == null || decoder.width != w || decoder.height != height) {
                        require(payload != null && payload[0].toInt() and 1 == 0) { "Missing video key frame" }
                        // The PC changed capture size on a keyframe. Keep the authenticated stream and Surface.
                        decoder?.close()
                        decoder = null
                        presented = false
                        rendered.set(0)
                        bytes = 0
                        since = now
                        decoder = VideoDecoder(surface, w, height)
                        noOutputSince = now
                    }
                    decoder.queue(payload)
                    bytes += payload?.size ?: 0
                    // Keep the old texture covered after a pause or monitor switch until new pixels arrive.
                    if (!presented) {
                        if (rendered.get() == 0) {
                            if (now - noOutputSince >= 2500) error("Video decoder produced no picture")
                            link.videoAck(seq++, compact())
                            continue
                        }
                        presented = true
                    }
                    val pointer = h.optJSONObject("pointer")?.let {
                        it.getInt("x").coerceIn(0, 10000) / 10000f to it.getInt("y").coerceIn(0, 10000) / 10000f
                    }
                    ensureActive()
                    if (session !== s || streamGeneration.get() != generation) break
                    val elapsed = now - since
                    if (elapsed >= 1500) {
                        val count = rendered.getAndSet(0)
                        if (count > 0 || bytes == 0L) noOutputSince = now
                        else if (now - noOutputSince >= 3000) throw IOException("No decoded video frames")
                        streamStats.value = StreamStats(count * 1000f / elapsed, bytes * 1000 / elapsed, fps)
                        since = now
                        bytes = 0
                    }
                    image.value = ScreenImage(null, h.getJSONArray("monitors").strings(), h.getInt("monitor"), pointer, w, height)
                    screenPaused.value = false
                }
                link.videoAck(seq++, compact())
            }
        } finally {
            closer.cancel()
            if (generation == streamGeneration.get()) clearScreen()
            decoder?.close()
            link.close()
        }
    }
