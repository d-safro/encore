package dev.safro.encore.wear.net

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class NetworkCallsTest {
    private val server = MockWebServer()
    private var net: String? = "Bluetooth"
    private val http = NetworkCalls(OkHttpClient()) { net }

    @Before fun start() {
        server.start()
        repeat(4) { server.enqueue(MockResponse.Builder().body("x".repeat(200_000)).build()) }
    }

    @After fun stop() = server.close()

    private fun open(song: Int): Response =
        http.newCall(Request.Builder().url(server.url("/song$song")).build()).execute()

    private fun play(song: Int) = open(song).use { it.body.string() }

    /** The connection each request so far came over: 0 the first one, 1 the next... */
    private fun connections(n: Int) = List(n) { server.takeRequest().connectionIndex }

    @Test fun oneNetworkOneConnection() {
        for (i in 1..3) play(i)
        assertEquals(listOf(0, 0, 0), connections(3))
    }

    @Test fun onceWifiIsUpTheNextSongsUseIt() {
        val first = open(1)
        first.body.source().readByteArray(1000)
        net = "Wi-Fi" // in the middle of song 1, which goes on as it is
        assertEquals(199_000, first.use { it.body.byteStream().readBytes().size })
        play(2)
        play(3)
        assertEquals(listOf(0, 1, 1), connections(3))
    }

    @Test fun backOnThePhonesConnection() {
        net = "Wi-Fi"
        play(1)
        net = null
        play(2)
        net = "Bluetooth"
        play(3)
        assertEquals(listOf(0, 1, 2), connections(3))
    }
}
