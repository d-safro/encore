package dev.safro.encore.wear

import android.content.Context
import android.os.SystemClock
import dev.safro.encore.wear.data.AccountStore
import dev.safro.encore.wear.data.Hearts
import dev.safro.encore.wear.data.NowPlayingStore
import dev.safro.encore.wear.data.SettingsStore
import dev.safro.encore.wear.downloads.DownloadStore
import dev.safro.encore.wear.net.NetworkCalls
import dev.safro.encore.wear.net.Networks
import dev.safro.encore.wear.net.ServerRouter
import dev.safro.encore.wear.phone.PhoneLink
import dev.safro.encore.wear.subsonic.SubsonicClient
import dev.safro.encore.wear.subsonic.SubsonicUrls
import dev.safro.encore.wear.ui.ArtLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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

    init {
        networks.onChange = { router.networkChanged() }
    }

    val client = SubsonicClient({ accounts.current }, router::base, http)
    val downloads = DownloadStore(File(app.filesDir, "downloads"))
    val hearts = Hearts(client, scope)
    val nowPlaying = NowPlayingStore(app, prefs)
    val phone = PhoneLink(app, scope)
    val art = ArtLoader(app, client, http)

    companion object {
        @Volatile private var instance: Graph? = null

        fun get(context: Context): Graph =
            instance ?: synchronized(this) { instance ?: Graph(context.applicationContext).also { instance = it } }
    }
}
