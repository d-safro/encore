package dev.safro.encore.wear.phone

import dev.safro.encore.wearlink.NowPlaying
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class PhoneLostTest {
    @Test fun theSongStandsStillOnceThePhoneIsGone() {
        // the phone's clock is an hour ahead of the watch's
        val song = NowPlaying(title = "A", mediaId = "1", playing = true, positionMs = 10_000, durationMs = 200_000, updatedAt = 3_600_000)
        val s = PhoneState(reachable = true, nowPlaying = song, receivedAt = 5_000).lost(now = 25_000)
        assertEquals(false, s.reachable)
        assertEquals("A", s.nowPlaying.title)
        assertFalse(s.nowPlaying.playing)
        assertEquals(30_000, s.nowPlaying.positionMs)
        assertEquals(30_000, s.nowPlaying.positionAt(9_999_999)) // and doesn't run on
        assertEquals(30_000, s.lost(now = 60_000).nowPlaying.positionMs)
    }
}
