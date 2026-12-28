package dev.safro.encore.wear.net

import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * The app's requests, each over the [network] the watch is on now. OkHttp keeps connections open and sends the next
 * request to the same server over one of those, whichever network it was made on: with Wi-Fi up, song after song
 * would still come over the slow Bluetooth link. So a network's connections are used only while it's the one.
 */
class NetworkCalls(private var client: OkHttpClient, private val network: () -> Any?) : Call.Factory {
    private var on = network()

    override fun newCall(request: Request): Call = client().newCall(request)

    @Synchronized
    private fun client(): OkHttpClient {
        val now = network()
        if (now != on) {
            on = now
            client.connectionPool.evictAll() // the idle ones; a song still coming over the old network goes on
            client = client.newBuilder().connectionPool(ConnectionPool()).build()
        }
        return client
    }
}
