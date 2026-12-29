package dev.safro.encore.wear.playback

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.safro.encore.wear.Graph
import dev.safro.encore.wear.data.Account
import dev.safro.encore.wear.subsonic.SubsonicException
import dev.safro.encore.wear.subsonic.SubsonicUrls
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit

/**
 * Plays that counted, on their way to the server's play history: written down at once, and kept until the
 * server they were heard from has them (pendingScrobbles: "song@time@account"; ones from before the account
 * was written down have no third part, and go to the server signed in to now).
 */
class Scrobbles(
    private val load: () -> Set<String>,
    private val save: (Set<String>) -> Unit,
    private val account: () -> Account?,
    private val submit: suspend (songId: String, timeMs: Long) -> Unit,
) {
    private val sending = Mutex()

    private class Entry(val text: String) {
        private val parts = text.split('@', limit = 3)
        val songId = parts[0]
        val at = parts.getOrNull(1)?.toLongOrNull() ?: 0
        val account = parts.getOrNull(2)
    }

    private fun key(a: Account) = SubsonicUrls.normalize(a.server) + " " + a.user

    fun add(songId: String, timeMs: Long) = change { waiting ->
        val e = "$songId@$timeMs" + (account()?.let { "@" + key(it) } ?: "")
        (waiting + e).sortedBy { Entry(it).at }.takeLast(MOST).toSet()
    }

    @Synchronized private fun change(f: (Set<String>) -> Set<String>) = save(f(load()))

    /** Sends the plays of the account signed in to now, the oldest first. Returns whether some are left to try again. */
    suspend fun send(): Boolean = sending.withLock {
        val now = key(account() ?: return false)
        val mine = load().map(::Entry).filter { it.account == null || it.account == now }.sortedBy { it.at }
        var refused = 0
        for (e in mine) {
            if (account()?.let(::key) != now) return true // switched meanwhile
            try {
                submit(e.songId, e.at)
            } catch (x: CancellationException) {
                throw x
            } catch (x: SubsonicException) {
                when (x.code) {
                    NOT_FOUND -> {} // the server doesn't have this song (any more): it never will be counted
                    // something about this one, or a server in trouble: the next may still go through
                    0 -> if (++refused < TOLERATED) continue else return true
                    else -> return true // not signed in, say
                }
            } catch (x: Exception) {
                return true // no network
            }
            change { it - e.text }
        }
        refused > 0
    }

    private companion object {
        const val MOST = 500
        const val NOT_FOUND = 70
        const val TOLERATED = 20
    }
}

/** Sends the plays still waiting once the watch is online, also when Encore isn't open by then. */
class ScrobbleWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val left = Graph.get(applicationContext).sendPlays()
        return if (left && runAttemptCount < 20) Result.retry() else Result.success()
    }

    companion object {
        fun enqueue(context: Context) {
            val req = OneTimeWorkRequestBuilder<ScrobbleWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("scrobbles", ExistingWorkPolicy.KEEP, req)
        }
    }
}
