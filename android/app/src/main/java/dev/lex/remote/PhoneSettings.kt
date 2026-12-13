package dev.lex.remote

import android.app.Application
import android.app.NotificationManager
import android.content.SharedPreferences
import android.media.AudioManager
import android.media.RingtoneManager
import android.os.BatteryManager
import android.os.Build
import android.os.SystemClock
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject

// Only local user choices go here. A QR code or a PC status update must never grant these options.
internal data class PcOptions(
    val nickname: String = "", val start: Page = Page.Touchpad,
    val battery: Boolean = false, val ring: Boolean = false
) {
    fun entry(permissions: Int): Page = when {
        permissions and start.permission == start.permission -> start
        permissions and 1 != 0 -> Page.Touchpad
        else -> Page.Controls
    }

    fun save(prefs: SharedPreferences, pin: String) {
        prefs.edit().putString("nickname.$pin", nickname).putString("start.$pin", start.name)
            .putBoolean("battery.$pin", battery).putBoolean("ring.$pin", ring).apply()
    }

    companion object {
        fun read(prefs: SharedPreferences, pin: String): PcOptions {
            val saved = prefs.getString("start.$pin", null)
            return PcOptions(prefs.getString("nickname.$pin", "").orEmpty(),
                Page.entries.find { it.name == saved } ?: Page.Touchpad,
                prefs.getBoolean("battery.$pin", false), prefs.getBoolean("ring.$pin", false))
        }
    }
}

internal class PhoneSettings(private val app: Application, private val scope: CoroutineScope) {
    val ringing = MutableStateFlow(false)
    private var sound: Job? = null
    @Volatile private var nextRing = 0L

    private fun audible(): Boolean {
        val audio = app.getSystemService(AudioManager::class.java)
        return audio.ringerMode == AudioManager.RINGER_MODE_NORMAL && audio.getStreamVolume(AudioManager.STREAM_RING) > 0 &&
            app.getSystemService(NotificationManager::class.java).currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL
    }

    fun ping(local: Boolean, settings: PcOptions): JSONObject {
        val ping = Link.msg("ping")
        if (settings.battery) {
            val battery = app.getSystemService(BatteryManager::class.java)
            val percent = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            if (percent in 0..100) ping.put("battery", percent).put("charging", battery.isCharging)
        }
        if (local && settings.ring && (ringing.value || SystemClock.elapsedRealtime() >= nextRing) && audible())
            ping.put("canRing", true)
        return ping
    }

    @Synchronized fun ring(requested: Boolean) {
        if (!requested) {
            sound?.cancel()
            return
        }
        if (sound?.isCompleted == false || SystemClock.elapsedRealtime() < nextRing || !audible()) return
        // A stuck request cannot turn the bounded alert into a continuous ringtone.
        nextRing = SystemClock.elapsedRealtime() + 30_000
        sound = scope.launch(Dispatchers.IO) {
            val tone = runCatching { RingtoneManager.getRingtone(app,
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)) }.getOrNull() ?: return@launch
            try {
                ensureActive()
                if (Build.VERSION.SDK_INT >= 28) tone.isLooping = true
                tone.play()
                ringing.value = true
                delay(15_000)
            } catch (_: RuntimeException) {
                // A ringtone can disappear or be silenced by Android.
            } finally {
                ringing.value = false
                runCatching { tone.stop() }
            }
        }
    }
}
