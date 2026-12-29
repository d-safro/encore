package dev.safro.encore.wear.downloads

import dev.safro.encore.wear.subsonic.Song
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** Subsonic servers refuse a song with status 200 and a short text: that text was kept as the song. */
class RefusedDownloadTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var server: MockWebServer
    private val refusal = """{"subsonic-response":{"status":"failed","version":"1.16.1","error":{"code":70,"message":"File not found"}}}"""

    @Before fun start() { server = MockWebServer(); server.start() }
    @After fun stop() { server.close() }

    private fun dest() = File(tmp.root, "music/s-1.opus")

    private fun download(type: String?, body: String) = runCatching {
        val r = MockResponse.Builder().body(body)
        if (type != null) r.addHeader("Content-Type", type)
        server.enqueue(r.build())
        RangeDownloader(OkHttpClient()).download(server.url("/rest/stream?id=s-1"), dest())
    }

    @Test fun aRefusalIsNotKeptAsTheSong() {
        for (type in listOf("application/json", "application/json; charset=utf-8", "text/xml", "application/xml")) {
            assertTrue(type, download(type, refusal).exceptionOrNull() is PermanentDownloadException)
            assertFalse(type, dest().exists())
        }
    }

    @Test fun aRefusalDoesNotSpoilWhatHasArrived() {
        dest().parentFile!!.mkdirs()
        RangeDownloader.partFile(dest()).writeText("first half")
        download("application/json", refusal)
        assertEquals("first half", RangeDownloader.partFile(dest()).readText())
    }

    @Test fun aWifiSignInPageMeansAnotherTry() {
        val e = download("text/html; charset=utf-8", "<html>Welcome to our Wi-Fi</html>").exceptionOrNull()
        assertTrue(e is IOException && e !is PermanentDownloadException)
        assertFalse(dest().exists())
    }

    @Test fun musicOfAnyKindIsKept() {
        for (type in listOf("audio/ogg", "application/ogg", "application/octet-stream", "video/mp4", null)) {
            assertEquals(type, 5L, download(type, "music").getOrThrow())
            dest().delete()
        }
    }

    @Test fun oneKeptBeforeIsDownloadedAgain() {
        val old = DownloadStore(tmp.root)
        old.add("album", "a", "Album", "", listOf(Song("1", "One"), Song("2", "Two")))
        old.musicDir.mkdirs()
        File(old.musicDir, "1.opus").writeText(refusal)
        old.songDone("1", "1.opus", refusal.length.toLong())
        File(old.musicDir, "2.opus").writeBytes(ByteArray(3_000))
        old.songDone("2", "2.opus", 3_000)

        val store = DownloadStore(tmp.root)
        assertNull(store.fileFor("1")) // streams meanwhile
        assertFalse(File(store.musicDir, "1.opus").exists()) // a file that's there isn't fetched again
        assertEquals(1, store.current.doneCount(store.collection("album:a")!!))
        assertTrue(store.fileFor("2")!!.exists())
    }
}
