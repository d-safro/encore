package dev.safro.encore.wear.playback

import dev.safro.encore.wear.data.Account
import dev.safro.encore.wear.subsonic.SubsonicException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Plays heard without a network reach the play history of the server they were heard from. */
class ScrobblesTest {
    private var kept = emptySet<String>()
    private var account: Account? = Account("https://music.example.com", "alice", "pw")
    private val sent = mutableListOf<String>()
    private var answer: (String) -> Exception? = { null }
    private val scrobbles = Scrobbles({ kept }, { kept = it }, { account }, { id, _ -> answer(id)?.let { throw it }; sent += id })

    private fun send() = runBlocking { scrobbles.send() }

    @Test fun playsHeardOfflineGoOutOnceOnline() {
        answer = { IOException("offline") }
        scrobbles.add("b", 1_000)
        scrobbles.add("a", 2_000)
        assertTrue(send())
        assertEquals(2, kept.size)
        answer = { null }
        assertFalse(send())
        assertEquals(listOf("b", "a"), sent) // as they were heard
        assertTrue(kept.isEmpty())
    }

    @Test fun aSongTheServerDoesNotKnowHoldsNothingBack() {
        scrobbles.add("gone", 1_000)
        scrobbles.add("a", 2_000)
        answer = { if (it == "gone") SubsonicException(70, "not found") else null }
        assertFalse(send())
        assertEquals(listOf("a"), sent)
        assertTrue(kept.isEmpty())
    }

    @Test fun oneThatIsRefusedIsKeptAndTheNextStillGoes() {
        scrobbles.add("odd", 1_000)
        scrobbles.add("a", 2_000)
        answer = { if (it == "odd") SubsonicException(0, "Server answered 500") else null }
        assertTrue(send())
        assertEquals(listOf("a"), sent)
        assertEquals(1, kept.size)
    }

    @Test fun playsOfAnotherServerWaitForIt() {
        val first = account
        scrobbles.add("old", 1_000)
        account = Account("https://other.example.com", "bob@example.com", "pw")
        scrobbles.add("new", 2_000)
        assertFalse(send())
        assertEquals(listOf("new"), sent)
        account = first
        assertFalse(send())
        assertEquals(listOf("new", "old"), sent)
        assertTrue(kept.isEmpty())
    }

    @Test fun playsKeptByAnOlderVersionStillGo() {
        kept = setOf("a@1700000000000")
        assertFalse(send())
        assertEquals(listOf("a"), sent)
        assertTrue(kept.isEmpty())
    }

    @Test fun aPlayAddedWhileSendingStays() {
        scrobbles.add("a", 1_000)
        answer = { scrobbles.add("b", 2_000); null }
        send()
        assertEquals(listOf("b"), kept.map { it.substringBefore('@') })
    }

    @Test fun signedOutNothingIsSent() {
        account = null
        scrobbles.add("a", 1_000)
        assertFalse(send())
        assertEquals(1, kept.size)
    }
}
