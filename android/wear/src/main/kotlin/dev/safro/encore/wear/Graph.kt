package dev.safro.encore.wear

import android.content.Context
import android.os.SystemClock
import androidx.core.content.edit
import dev.safro.encore.wear.data.AccountStore
import dev.safro.encore.wear.data.Hearts
import dev.safro.encore.wear.data.NowPlayingStore
import dev.safro.encore.wear.data.SettingsStore
import dev.safro.encore.wear.downloads.DownloadStore
import dev.safro.encore.wear.net.NetworkCalls
import dev.safro.encore.wear.net.Networks
import dev.safro.encore.wear.net.ServerRouter
import dev.safro.encore.wear.phone.PhoneLink
import dev.safro.encore.wear.playback.ScrobbleWorker
import dev.safro.encore.wear.playback.Scrobbles
import dev.safro.encore.wear.subsonic.SubsonicClient
import dev.safro.encore.wear.subsonic.SubsonicUrls
import dev.safro.encore.wear.ui.ArtLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/** Everything the watch app shares between its screens, player, tile, complication and workers. */
class Graph private constructor(val app: Context) {
    val prefs = app.getSharedPreferences("encore", Context.MODE_PRIVATE)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val accounts = AccountStore(prefs)
    val settings = SettingsStore(prefs)
    val networks = Networks(app)

    val http: Call.Factory = NetworkCalls(
        OkHttpClient.Builder()
            .socketFactory(networks.socketFactory)
            .dns(networks.dns)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build(),
        networks::current,
    )

    val router = ServerRouter(
        account = { accounts.current },
        network = networks::kind,
        probe = { address, a ->
            withContext(Dispatchers.IO) {
                runCatching {
                    val ping = http.newCall(Request.Builder().url(SubsonicUrls.build(address, "ping", a)).build())
                    ping.timeout().timeout(3, TimeUnit.SECONDS)
                    ping.execute().use { it.code == 200 && it.body.string().contains("\"ok\"") }
                }.getOrDefault(false)
            }
        },
        clock = SystemClock::elapsedRealtime,
    )

    val client = SubsonicClient({ accounts.current }, router::base, http)
    val downloads = DownloadStore(File(app.filesDir, "downloads"))
    val hearts = Hearts(client, scope)
    val nowPlaying = NowPlayingStore(app, prefs)
    val phone = PhoneLink(app, scope)
    val art = ArtLoader(app, client, http)
    val scrobbles = Scrobbles(
        load = { prefs.getStringSet(PENDING, emptySet()) ?: emptySet() },
        save = { prefs.edit { putStringSet(PENDING, it) } },
        account = { accounts.current },
        submit = { id, at -> client.scrobble(id, true, at) },
    )

    init {
        networks.onChange = {
            router.networkChanged()
            scope.launch { sendPlays() } // heard offline: maybe there's a network now
        }
        scope.launch { accounts.account.collect { if (sendPlays()) ScrobbleWorker.enqueue(app) } }
    }

    /** The plays still waiting, to the server. Returns whether some are left to try again. */
    suspend fun sendPlays(): Boolean = settings.current.scrobble && scrobbles.send()

    /** A play that counted: to the server now, or kept until it answers. */
    fun played(songId: String) {
        if (!settings.current.scrobble) return
        scrobbles.add(songId, System.currentTimeMillis())
        scope.launch { if (sendPlays()) ScrobbleWorker.enqueue(app) }
    }

    companion object {
        private const val PENDING = "pendingScrobbles"

        @Volatile private var instance: Graph? = null

        fun get(context: Context): Graph =
            instance ?: synchronized(this) { instance ?: Graph(context.applicationContext).also { instance = it } }
    }
}
