package dev.safro.encore.wear.data

import android.content.Context
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import dev.safro.encore.wear.data.NowPlayingStore.Companion.PAUSED_STALE_MS
import dev.safro.encore.wear.data.NowPlayingStore.Companion.PHONE_STALE_MS
import dev.safro.encore.wear.data.NowPlayingStore.Companion.until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What a killed Encore left behind for the tile and the watch face. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NowPlayingLeftoverTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = context.getSharedPreferences("t", Context.MODE_PRIVATE)
    private val own = NowPlayingStore.Info("A", "X", playing = true, onPhone = false)
    private val phone = NowPlayingStore.Info("B", "Y", playing = true, onPhone = true)

    @Test fun theWatchsOwnSongGoesWithItsPlayer() {
        NowPlayingStore(context, prefs).set(own)
        val next = NowPlayingStore(context, prefs) // the process was killed, a new one started
        assertNull(next.current())
        assertNull(prefs.getString("npTitle", null))
        next.set(own) // and a new player shows again
        assertEquals(own, next.current())
    }

    @Test fun thePhonesSongStaysForItsFiveMinutes() {
        NowPlayingStore(context, prefs).set(phone)
        assertEquals(phone, NowPlayingStore(context, prefs).current())
        prefs.edit { putLong("npAt", System.currentTimeMillis() - PHONE_STALE_MS - 1) }
        assertNull(NowPlayingStore(context, prefs).current())
        assertNull(prefs.getString("npTitle", null))
    }

    @Test fun theWatchFaceIsToldWhenToStopShowingIt() {
        assertEquals(1_000 + PHONE_STALE_MS, until(phone, phoneAt = 1_000, now = 200_000))
        assertEquals(200_000 + PAUSED_STALE_MS, until(own.copy(playing = false), phoneAt = 0, now = 200_000))
        assertNull(until(own, phoneAt = 0, now = 200_000))
        assertNull(until(null, phoneAt = 0, now = 200_000))
    }
}
