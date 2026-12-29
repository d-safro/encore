package dev.safro.encore.wear.downloads

import dev.safro.encore.wear.subsonic.Song
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** A kept playlist follows the server's, and a download that stopped goes on. */
class DownloadUpdateTest {
    @get:Rule val tmp = TemporaryFolder()
    private val key = "playlist:p"

    private fun songs(vararg ids: String) = ids.map { Song(it, "Song $it") }

    private fun kept(vararg ids: String, done: List<String> = ids.toList()) = DownloadStore(tmp.root).apply {
        add("playlist", "p", "Run", "", songs(*ids))
        musicDir.mkdirs()
        for (id in done) {
            File(musicDir, "$id.opus").writeBytes(ByteArray(3_000))
            songDone(id, "$id.opus", 3_000)
        }
        setState(key, if (done.size == ids.size) DownloadState.DONE else DownloadState.FAILED)
    }

    /** What the worker does, with [fetch] in place of the server. */
    private fun run(store: DownloadStore, fetch: suspend (Song) -> Long = { 3_000 }) =
        runBlocking { fetchMissing(store, key, { "${it.id}.opus" }) { song, _ -> fetch(song) } }

    @Test fun newSongsJoinAndTheOldOnesStay() {
        val store = kept("1", "2")
        assertTrue(store.update(key, "Run", "", songs("3", "1", "2")))
        assertEquals(DownloadState.QUEUED, store.collection(key)!!.state)
        assertEquals(listOf("3", "1", "2"), store.collection(key)!!.songIds)
        assertTrue(store.fileFor("1")!!.exists())
        val asked = mutableListOf<String>()
        run(store) { asked += it.id; 3_000 }
        assertEquals(listOf("3"), asked)
        assertFalse(store.missing(key))
    }

    @Test fun songsTakenOutLeaveUnlessAnotherDownloadNeedsThem() {
        val store = kept("1", "2", "3")
        store.add("album", "a", "Album", "", songs("3"))
        assertFalse(store.update(key, "Run", "", songs("1")))
        assertEquals(DownloadState.DONE, store.collection(key)!!.state)
        assertFalse(File(store.musicDir, "2.opus").exists())
        assertNull(store.current.songs["2"])
        assertTrue(store.fileFor("3")!!.exists())
    }

    @Test fun anEmptyAnswerThrowsNothingAway() {
        val store = kept("1", "2")
        assertFalse(store.update(key, "Run", "", emptyList()))
        assertEquals(2, store.collection(key)!!.songIds.size)
        assertTrue(store.fileFor("1")!!.exists())
    }

    @Test fun theSamePlaylistStillTellsWhatIsMissing() {
        assertTrue(kept("1", "2", done = listOf("1")).update(key, "Run", "", songs("1", "2")))
        assertFalse(DownloadStore(tmp.root).update("playlist:gone", "Gone", "", songs("1")))
    }

    @Test fun aSongTheServerCannotMakeDoesNotStopTheRest() {
        val store = kept("1", "2", "3", done = emptyList())
        val got = run(store) { if (it.id == "1") throw ServerFailedException("500") else 3_000 }
        assertEquals(Fetched(failed = 1, later = true), got)
        assertEquals(2, store.current.doneCount(store.collection(key)!!))
        assertEquals(Fetched(1, false), run(store) { throw PermanentDownloadException("404") })
    }

    @Test fun songsAddedWhileItDownloadsAreFetchedToo() {
        val store = kept("1", done = emptyList())
        run(store) { if (it.id == "1") store.update(key, "Run", "", songs("1", "2")); 3_000 }
        assertFalse(store.missing(key))
        assertEquals(2, store.collection(key)!!.songIds.size)
    }

    @Test fun removedMeanwhile() {
        val store = kept("1", "2", done = emptyList())
        assertNull(run(store) { store.remove(key); 3_000 })
    }

    @Test fun aBusyServerIsNotTheSongsFault() {
        MockWebServer().use { server ->
            server.start()
            fun error(code: Int): Throwable? {
                server.enqueue(MockResponse.Builder().code(code).build())
                return runCatching { RangeDownloader(OkHttpClient()).download(server.url("/s"), File(tmp.root, "s")) }.exceptionOrNull()
            }
            assertTrue(error(500) is ServerFailedException)
            for (code in listOf(429, 502, 503, 504)) error(code).let { assertTrue("$code", it is IOException && it !is ServerFailedException) }
            assertTrue(error(404) is PermanentDownloadException)
        }
    }
}
