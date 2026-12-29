package dev.safro.encore.wear.downloads

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.safro.encore.wear.Graph
import dev.safro.encore.wear.R
import dev.safro.encore.wear.subsonic.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Downloads one album or playlist to the watch, song by song. A song cut off halfway resumes where it
 * stopped on the next try (WorkManager retries with back-off, on Wi-Fi only unless you allowed mobile data).
 */
class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val g = Graph.get(applicationContext)
        val key = inputData.getString(KEY) ?: return Result.failure()
        val store = g.downloads
        val c = store.collection(key) ?: return Result.success() // removed meanwhile
        val s = g.settings.current
        val capBytes = s.downloadCapMb.toLong() shl 20
        store.setState(key, DownloadState.DOWNLOADING)
        runCatching { setForeground(foregroundInfo(c.name)) }
        g.networks.acquire()
        try {
            val downloader = RangeDownloader(g.http)
            val got = try {
                fetchMissing(store, key, { store.fileName(it, s.downloadFormat) }) { song, dest ->
                    val url = g.client.downloadUrl(song.id, s.downloadFormat, s.downloadBitrate)
                    withContext(Dispatchers.IO) {
                        downloader.download(
                            url, dest,
                            room = { more -> store.usedBytes() + more <= capBytes },
                            stopped = { isStopped },
                        )
                    }
                } ?: return Result.success() // removed meanwhile
            } catch (e: OverCapException) {
                store.setState(key, DownloadState.FULL, "Storage cap reached")
                return Result.failure()
            }
            if (got.later && runAttemptCount < TRIES) {
                store.setState(key, DownloadState.QUEUED, "${got.failed} songs couldn't be downloaded yet")
                return Result.retry()
            }
            store.setState(
                key, if (store.missing(key)) DownloadState.FAILED else DownloadState.DONE,
                if (got.failed > 0) "${got.failed} songs couldn't be downloaded" else "",
            )
            return Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            if (runAttemptCount < TRIES) {
                store.setState(key, DownloadState.QUEUED, "Waiting for the network")
                return Result.retry()
            }
            store.setState(key, DownloadState.FAILED, "Couldn't reach the server")
            return Result.failure()
        } catch (e: Exception) {
            store.setState(key, DownloadState.FAILED, e.message ?: "Download failed")
            return Result.failure()
        } finally {
            g.networks.release()
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo("Encore")

    private fun foregroundInfo(name: String): ForegroundInfo {
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW))
        val n = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_encore)
            .setContentTitle("Downloading")
            .setContentText(name)
            .setOngoing(true)
            .setSilent(true)
            .build()
        return ForegroundInfo(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    companion object {
        const val KEY = "collection"
        private const val TRIES = 20
        private const val CHANNEL = "downloads"
        private const val NOTIFICATION_ID = 2001

        fun workName(key: String) = "download:$key"

        fun enqueue(context: Context, key: String, wifiOnly: Boolean, policy: ExistingWorkPolicy = ExistingWorkPolicy.KEEP) {
            val req = OneTimeWorkRequestBuilder<DownloadWorker>()
                .setInputData(workDataOf(KEY to key))
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                        .setRequiresStorageNotLow(true)
                        .build(),
                )
                .setBackoffCriteria(androidx.work.BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .addTag("download")
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(workName(key), policy, req)
        }

        /** What's missing of [key], now: a try that failed may be up to 5 hours from its next one. */
        fun again(g: Graph, key: String) {
            val running = g.downloads.collection(key)?.state == DownloadState.DOWNLOADING
            enqueue(g.app, key, g.settings.current.downloadWifiOnly, if (running) ExistingWorkPolicy.KEEP else ExistingWorkPolicy.REPLACE)
        }

        /** The app opened: kept playlists follow the server's, and downloads that stopped go on. */
        suspend fun refresh(g: Graph) {
            for (c in g.downloads.current.collections) {
                // (no answer offline. The name too: another server may have another playlist under this id)
                if (c.kind == "playlist") runCatching { g.client.playlist(c.id) }.getOrNull()?.takeIf { it.name == c.name }
                    ?.let { g.downloads.update(c.key, it.name, it.coverArt, it.songs, it.filledAt) }
                // (over the cap: that needs room first)
                if (g.downloads.missing(c.key) && g.downloads.collection(c.key)?.state != DownloadState.FULL) again(g, c.key)
            }
        }

        fun cancel(context: Context, key: String) = WorkManager.getInstance(context).cancelUniqueWork(workName(key))
    }
}

/** What [fetchMissing] left: how many songs [failed], and whether another try [later] may still get some. */
internal data class Fetched(val failed: Int, val later: Boolean)

/** One song at a time, over all downloads: two that both miss the same song would write into the same file. */
private val fetching = Mutex()

/**
 * [fetch]es the songs of [key] that aren't on the watch yet, one by one. One that fails by itself is skipped and
 * doesn't keep the others waiting. Null: the download was removed meanwhile.
 */
internal suspend fun fetchMissing(store: DownloadStore, key: String, fileName: (Song) -> String, fetch: suspend (Song, File) -> Long): Fetched? {
    val failed = mutableSetOf<String>()
    var later = false
    while (true) {
        fetching.withLock {
            // looked up each time: a playlist may get new songs while it downloads
            val c = store.collection(key) ?: return null
            val kept = store.current.songsOf(c).firstOrNull { !it.done && it.song.id !in failed } ?: return Fetched(failed.size, later)
            val name = kept.file.ifEmpty { fileName(kept.song) }
            store.songStarted(kept.song.id, name)
            try {
                store.songDone(kept.song.id, name, fetch(kept.song, File(store.musicDir, name)))
            } catch (e: PermanentDownloadException) {
                failed += kept.song.id
            } catch (e: ServerFailedException) {
                failed += kept.song.id
                later = true
            }
        }
    }
}
