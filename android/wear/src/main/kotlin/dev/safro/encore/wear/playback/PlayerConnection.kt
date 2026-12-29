package dev.safro.encore.wear.playback

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.Util
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import dev.safro.encore.wear.Graph
import dev.safro.encore.wear.subsonic.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** What the watch's player screen shows. */
data class PlayerState(
    val song: Song? = null,
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val hasNext: Boolean = false,
    val hasPrevious: Boolean = false,
    val queue: List<Song> = emptyList(),
    val index: Int = -1,
    /** Playing was asked for, but there are no headphones to play on. */
    val needsHeadphones: Boolean = false,
    val error: String? = null,
)

/** The screens' handle on PlaybackService (a Media3 MediaController). */
class PlayerConnection(private val context: Context, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state.asStateFlow()
    private var controller: MediaController? = null
    private var ticker: Job? = null
    private var reopening: Job? = null

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = refresh()
    }

    suspend fun connect(): MediaController {
        controller?.let { return it }
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val c = MediaController.Builder(context, token).buildAsync().await()
        c.addListener(listener)
        controller = c
        refresh()
        return c
    }

    fun release() {
        ticker?.cancel()
        controller?.removeListener(listener)
        controller?.release()
        controller = null
    }

    /** Keeps the position moving on screen while [watching]. */
    fun tick(watching: Boolean) {
        ticker?.cancel()
        if (!watching) return
        ticker = scope.launch {
            while (isActive) {
                refresh()
                delay(500)
            }
        }
    }

    private fun refresh() {
        val c = controller ?: return
        val items = (0 until c.mediaItemCount).map { SongItems.toSong(c.getMediaItemAt(it)) }
        _state.value = PlayerState(
            song = c.currentMediaItem?.let(SongItems::toSong),
            // (isPlaying is false while the song still loads)
            playing = c.isPlaying || (c.playWhenReady && c.playbackState == Player.STATE_BUFFERING &&
                c.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE),
            buffering = c.playbackState == Player.STATE_BUFFERING,
            positionMs = c.currentPosition.coerceAtLeast(0),
            durationMs = length(c),
            hasNext = c.hasNextMediaItem(),
            hasPrevious = c.hasPreviousMediaItem() || c.currentPosition > 3000,
            queue = items,
            index = c.currentMediaItemIndex,
            needsHeadphones = c.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_UNSUITABLE_AUDIO_OUTPUT,
            error = c.playerError?.let { playError(it.errorCode) },
        )
    }

    fun play(songs: List<Song>, start: Int = 0, shuffle: Boolean = false) {
        if (songs.isEmpty()) return
        scope.launch {
            val c = connect()
            val g = Graph.get(context)
            val list = if (shuffle) songs.shuffled() else songs
            val items: List<MediaItem> = list.map { s ->
                val art = s.coverArt.takeIf { it.isNotEmpty() }?.let { runCatching { Uri.parse(g.client.coverArtUrl(it, 300).toString()) }.getOrNull() }
                SongItems.toItem(s, art)
            }
            c.setMediaItems(items, if (shuffle) 0 else start.coerceIn(0, items.lastIndex), 0)
            c.prepare()
            c.play()
        }
    }

    private fun with(f: (MediaController) -> Unit) { scope.launch { f(connect()); refresh() } }

    /** As Media3's own play button: at the queue's end the last song starts again, after an error it's tried again. */
    fun toggle() = with { Util.handlePlayPauseButtonAction(it) }

    /** [with], for going to another song or place: a player that gave up on a song only goes on when it's prepared again. */
    private fun move(f: (MediaController) -> Unit) = with {
        f(it)
        if (it.playbackState == Player.STATE_IDLE && it.mediaItemCount > 0) it.prepare()
    }

    fun next() = move { it.seekToNextMediaItem() }
    fun previous() = move { it.seekToPrevious() }
    fun seekTo(ms: Long) = move { goTo(it, ms) }
    fun skipBy(ms: Long) = move {
        when (val to = skipTarget(it.currentPosition.coerceAtLeast(0), ms, length(it), it.hasNextMediaItem())) {
            null -> it.seekToNextMediaItem()
            else -> goTo(it, to)
        }
    }

    /** The song's length: the player's, or (it doesn't know a stream's that's still being converted) the server's. */
    private fun length(c: Player): Long = c.duration.takeIf { it > 0 } ?: c.currentMediaItem?.mediaMetadata?.durationMs ?: 0

    private fun goTo(c: MediaController, ms: Long) {
        when {
            c.isCurrentMediaItemSeekable -> c.seekTo(ms)
            ms <= 0 -> c.seekTo(c.currentMediaItemIndex, 0) // starting over always works
            reopening?.isActive != true -> reopening = scope.launch { reopenAt(c, ms) }
        }
    }

    /**
     * To [ms] in a stream that was still being converted when it was opened: the player can't move in that one, but
     * once the server has all of it, it can in the same stream opened again. Until then nothing happens.
     */
    private suspend fun reopenAt(c: MediaController, ms: Long) {
        val g = Graph.get(context)
        val id = c.currentMediaItem?.mediaId ?: return
        g.networks.acquire() // the player lets go of the network for a moment
        try {
            val ready = g.downloads.fileFor(id) != null || runCatching {
                val (format, bitrate) = streamQuality(g.networks.kind(), g.settings.current)
                g.client.streamSeekable(id, format, bitrate)
            }.getOrDefault(false)
            if (!ready || controller !== c || c.currentMediaItem?.mediaId != id) return
            c.stop()
            c.seekTo(c.currentMediaItemIndex, ms)
            c.prepare()
            delay(2000)
        } finally {
            g.networks.release()
        }
    }

    fun skipTo(index: Int) = move { it.seekTo(index, 0) }
}

/** Why a song doesn't play, in words short enough for the player screen ([code]: the player's own). */
internal fun playError(code: Int) = when (code) {
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "Can't reach the server"
    else -> "Couldn't play this song"
}
