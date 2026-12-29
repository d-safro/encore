package dev.safro.encore

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.media.MediaBrowserServiceCompat
import com.ryanheise.audioservice.AudioService

/**
 * Keeps Encore running while songs download with the app in the background, with a quiet "Downloading"
 * notification (like Spotify). The downloading itself happens in the app (DownloadsNotifier); this only stops
 * Android from pausing the app meanwhile. Started and stopped from Dart over the "encore/system" channel.
 *
 * Swiped away, Encore goes on downloading: its Dart side lives for as long as audio_service's player service does,
 * which ends with the app's window unless music has played, so this service holds on to that one.
 */
class DownloadService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    private val player = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {}
        override fun onServiceDisconnected(name: ComponentName?) {}
    }
    private var holdsPlayer = false

    // Android keeps the app running for this service, but not the processor once the screen is off
    private var awake: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        holdsPlayer = try {
            val i = Intent(this, AudioService::class.java).setAction(MediaBrowserServiceCompat.SERVICE_INTERFACE)
            bindService(i, player, Context.BIND_AUTO_CREATE)
        } catch (e: Exception) {
            false
        }
        awake = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "encore:downloads")
            .apply { acquire(AWAKE_MS) }
    }

    override fun onDestroy() {
        awake?.let { if (it.isHeld) it.release() }
        try {
            unbindService(player)
        } catch (e: IllegalArgumentException) {
            // it wasn't held
        }
        super.onDestroy()
    }

    /** Encore was swiped away. Without its player service nothing downloads any more: don't say that it does. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (holdsPlayer) return
        last = -1 // (the next start of the app says how many there are)
        stop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val count = intent?.getIntExtra("count", 0) ?: 0
        if (count <= 0) {
            stop()
            return START_NOT_STICKY
        }
        try {
            ServiceCompat.startForeground(
                this, ID, notification(count),
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
            )
        } catch (e: Exception) {
            stopSelf() // not allowed right now (e.g. started from the background): downloads go on while the app is open
        }
        return START_NOT_STICKY // after Android stops it, the app carries on from where it stopped when opened
    }

    // Android 15 allows data-sync work 6 hours a day: then the app pauses, and carries on when opened
    override fun onTimeout(startId: Int, fgsType: Int) = stop()

    private fun stop() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun notification(count: Int): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shown while songs download"
                    setShowBadge(false)
                })
        }
        val open = PendingIntent.getActivity(
            this, 0, packageManager.getLaunchIntentForPackage(packageName),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_encore)
            .setContentTitle("Downloading")
            .setContentText(if (count == 1) "1 song to go" else "$count songs to go")
            .setProgress(0, 0, true)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(open)
            .build()
    }

    companion object {
        private const val ID = 4207
        private const val AWAKE_MS = 6 * 3600_000L // at most; Dart ends this service minutes after nothing arrives any more
        private const val CHANNEL = "dev.safro.encore.downloads"
        private var last = -1

        /** Songs are downloading, also when Android didn't allow this service just then. */
        var downloading = false
            private set

        /** [count] songs still to download; 0 stops the service. */
        fun update(context: Context, count: Int) {
            downloading = count > 0
            if (count == last) return
            val wasRunning = last > 0
            last = count
            val i = Intent(context, DownloadService::class.java).putExtra("count", count)
            try {
                if (count > 0 && !wasRunning) {
                    androidx.core.content.ContextCompat.startForegroundService(context, i)
                } else if (count > 0 || wasRunning) {
                    context.startService(i) // update the count, or stop
                }
            } catch (e: Exception) {
                last = -1 // not allowed from the background: try again next time
            }
        }
    }
}
