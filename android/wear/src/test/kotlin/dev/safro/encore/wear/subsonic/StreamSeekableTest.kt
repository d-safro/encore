package dev.safro.encore.wear.subsonic

import dev.safro.encore.wear.data.Account
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Skipping in a stream the server is still converting only works once it has all of it. */
class StreamSeekableTest {
    @Test fun onlyAStreamTheServerSendsPartsOf() {
        MockWebServer().use { server ->
            server.start()
            val client = SubsonicClient({ Account("x", "alice", "pw") }, { server.url("/").toString() }, OkHttpClient())
            fun seekable() = runBlocking { client.streamSeekable("s1", "opus", 128) }
            server.enqueue(MockResponse.Builder().addHeader("Content-Type", "audio/ogg").chunkedBody("what there is so far", 5).build())
            assertFalse(seekable())
            server.enqueue(MockResponse.Builder().code(206).addHeader("Content-Range", "bytes 0-0/3023399").body("O").build())
            assertTrue(seekable())
            server.takeRequest()
            val asked = server.takeRequest()
            assertEquals("bytes=0-0", asked.headers["Range"])
            assertEquals("opus", asked.url.queryParameter("format"))
            assertEquals("128", asked.url.queryParameter("maxBitRate"))
        }
    }
}
