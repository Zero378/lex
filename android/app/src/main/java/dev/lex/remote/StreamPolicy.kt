package dev.lex.remote

internal enum class Quality(val title: String) {
    Auto("Auto"), Detail("High detail"), Low("Low data")
}

internal data class ScreenOptions(val monitor: Int, val quality: Quality)

internal data class StreamStats(val imagesPerSecond: Float, val jpegBytesPerSecond: Long)

// Adapt slowly upwards, quickly downwards. Metadata-only replies give no estimate of image throughput.
internal class StreamPolicy(local: Boolean) {
    private val sizes = intArrayOf(640, 960, 1280)
    private var level = if (local) 2 else 1
    private var slow = 0
    private var fast = 0

    fun edge(quality: Quality): Int = when (quality) {
        Quality.Auto -> sizes[level]
        Quality.Detail -> 1920
        Quality.Low -> 640
    }

    fun delivered(quality: Quality, bytes: Int, elapsedMs: Long) {
        if (quality != Quality.Auto) {
            slow = 0
            fast = 0
            return
        }
        if (bytes == 0) return
        slow = if (elapsedMs >= 350) slow + 1 else 0
        fast = if (elapsedMs <= 175) fast + 1 else 0
        if (slow >= 2 || fast >= 8) {
            level = (level + if (slow >= 2) -1 else 1).coerceIn(sizes.indices)
            slow = 0
            fast = 0
        }
    }
}

internal class PictureMeter(private var since: Long) {
    private var pictures = 0
    private var payload = 0L
    fun sample(bytes: Int, now: Long): StreamStats? {
        if (bytes > 0) pictures++
        payload += bytes
        val elapsed = now - since
        if (elapsed < 1500) return null
        val stats = StreamStats(pictures * 1000f / elapsed, payload * 1000L / elapsed)
        since = now
        pictures = 0
        payload = 0
        return stats
    }
}
