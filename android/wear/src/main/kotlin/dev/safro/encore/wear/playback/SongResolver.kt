package dev.safro.encore.wear.playback

import dev.safro.encore.wear.data.Settings
import dev.safro.encore.wear.net.NetKind
import java.io.File

/**
 * Where a song plays from when it starts: the copy on the watch if it's downloaded (no network needed), else
 * a stream at the quality set for the network the watch is on (Wi-Fi: wifiFormat / wifiBitrate; LTE or the
 * phone's connection: mobileFormat / mobileBitrate, as on the phone).
 */
class SongResolver(
    private val downloaded: (String) -> File?,
    private val streamUrl: suspend (songId: String, format: String, bitrate: Int) -> String,
    private val network: () -> NetKind,
    private val settings: () -> Settings,
) {
    fun quality(net: NetKind, s: Settings = settings()): Pair<String, Int> = streamQuality(net, s)

    /**
     * A song playing once. The player opens it again to carry on after a dropped connection (and when you seek),
     * asking for the rest from where it was: only the same file has that. So what the first opening picked, the
     * copy on the watch or the stream's quality, stays for as long as the song plays, also when the watch is on
     * another network by then or has finished downloading it. The next song picks for itself.
     */
    inner class Play {
        private var copy: File? = null
        private var picked: Pair<String, Int>? = null

        /** A file path ("file://…") or the stream's URL. */
        suspend fun resolve(songId: String): String {
            if (picked == null && copy == null) copy = downloaded(songId)
            copy?.let { return "file://" + it.absolutePath }
            val (format, bitrate) = picked ?: quality(network()).also { picked = it }
            return streamUrl(songId, format, bitrate)
        }
    }

    fun isDownloaded(songId: String) = downloaded(songId) != null
}

/** The format and kbps a stream is asked for on [net]. */
internal fun streamQuality(net: NetKind, s: Settings): Pair<String, Int> =
    if (net == NetKind.WIFI) s.wifiFormat to s.wifiBitrate else s.mobileFormat to s.mobileBitrate
