package dev.safro.encore

import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import com.ryanheise.audioservice.AudioService

/**
 * Lets the phone sleep while the music is paused. audio_service's player service keeps the processor awake from the
 * moment music starts, and on pause gives that up only together with being a foreground service. Encore stays one:
 * without it Android may end the app, and since Android 12 doesn't let just any Play bring it back (one from the
 * watch's remote, or by itself after a call). So only the wake lock is given back here; the service takes it again
 * as music starts.
 *
 * Not at once: the player also pauses by itself and carries on, for two minutes at most (a song you don't have that
 * the server is still getting). And not while songs download: Android keeps the app running for those, but not the
 * processor.
 */
internal object PausedSleep {
    private const val AFTER_MS = 5 * 60_000L
    private val main = Handler(Looper.getMainLooper())

    private val letSleep = Runnable {
        if (DownloadService.downloading) return@Runnable playerChanged() // later, then
        try {
            val service = service()
            if (service != null && !service.isPlaying) {
                val lock = field("wakeLock").get(service) as PowerManager.WakeLock
                if (lock.isHeld) lock.release()
            }
        } catch (e: Exception) {
            Log.w("Encore", "Could not let the phone sleep while paused: $e")
        }
    }

    // (audio_service has no way to ask for this; the names are kept in proguard-rules.pro)
    private fun service() = field("instance").get(null) as AudioService?

    private fun field(name: String) = AudioService::class.java.getDeclaredField(name).apply { isAccessible = true }

    /** Music started or was paused (main thread, as the service itself). */
    fun playerChanged() {
        main.removeCallbacks(letSleep)
        main.postDelayed(letSleep, AFTER_MS)
    }

    /** Encore is set to play, also while it's still loading the song (its media session says only that it loads, then). */
    fun setToPlay(): Boolean = try {
        service()?.isPlaying == true
    } catch (e: Exception) {
        Log.w("Encore", "Could not tell if the player is set to play: $e")
        false
    }
}
