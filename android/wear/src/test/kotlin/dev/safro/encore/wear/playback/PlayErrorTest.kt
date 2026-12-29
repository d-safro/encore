package dev.safro.encore.wear.playback

import androidx.media3.common.PlaybackException
import org.junit.Assert.assertEquals
import org.junit.Test

class PlayErrorTest {
    // the player's own message for all of these is "Source error"
    @Test fun saysInPlainWordsWhyASongDoesNotPlay() {
        assertEquals("Can't reach the server", playError(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED))
        assertEquals("Can't reach the server", playError(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT))
        assertEquals("Couldn't play this song", playError(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS))
        assertEquals("Couldn't play this song", playError(PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED))
    }
}
