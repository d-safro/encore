package dev.safro.encore.wear.downloads

import dev.safro.encore.wear.subsonic.Song
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
enum class DownloadState { QUEUED, DOWNLOADING, DONE, FULL, FAILED }

/** An album or playlist kept on the watch. */
@Serializable
data class Collection(
    val id: String,
    /** "album" or "playlist" */
    val kind: String,
    val name: String,
    val coverArt: String = "",
    val songIds: List<String> = emptyList(),
    val state: DownloadState = DownloadState.QUEUED,
    val error: String = "",
    /** The playlist's [dev.safro.encore.wear.subsonic.Playlist.filledAt] when these were its songs. */
    val filledAt: String = "",
) {
    val key get() = "$kind:$id"
}

@Serializable
data class KeptSong(val song: Song, val file: String = "", val bytes: Long = 0, val done: Boolean = false)

@Serializable
data class Downloads(val collections: List<Collection> = emptyList(), val songs: Map<String, KeptSong> = emptyMap()) {
    fun songsOf(c: Collection) = c.songIds.mapNotNull { songs[it] }
    fun doneCount(c: Collection) = songsOf(c).count { it.done }
}

/**
 * What's downloaded to the watch: albums and playlists, and the songs in them (a song in two of them is kept
 * once). Kept as JSON next to the music in the app's own storage.
 */
class DownloadStore(private val dir: File) {
    private val json = Json { ignoreUnknownKeys = true }
    private val file = File(dir, "downloads.json")
    val musicDir = File(dir, "music")
    private val _state = MutableStateFlow(load())
    val state: StateFlow<Downloads> = _state.asStateFlow()
    val current get() = _state.value

    private fun load(): Downloads {
        val d = runCatching { json.decodeFromString(Downloads.serializer(), file.readText()) }.getOrDefault(Downloads())
        // up to 1.30 a server's refusal (under 200 bytes of text) was kept as the song: that one is still to be downloaded
        return d.copy(songs = d.songs.mapValues { (_, k) ->
            if (!k.done || k.bytes >= NOT_A_SONG) k else k.copy(done = false, bytes = 0).also { deleteFiles(k) }
        })
    }

    @Synchronized
    private fun change(f: (Downloads) -> Downloads) {
        val next = f(_state.value)
        dir.mkdirs()
        val tmp = File(dir, "downloads.json.tmp")
        tmp.writeText(json.encodeToString(Downloads.serializer(), next))
        tmp.renameTo(file)
        _state.value = next
    }

    fun collection(key: String) = current.collections.firstOrNull { it.key == key }

    fun add(kind: String, id: String, name: String, coverArt: String, songs: List<Song>, filledAt: String = "") = change { d ->
        val c = Collection(id, kind, name, coverArt, songs.map { it.id }.distinct(), filledAt = filledAt)
        val kept = d.songs.toMutableMap()
        for (s in songs) kept[s.id] = kept[s.id]?.copy(song = s) ?: KeptSong(s)
        d.copy(collections = d.collections.filter { it.key != c.key } + c, songs = kept)
    }

    /**
     * A kept album or playlist as the server has it now: new songs join it, and what's no longer in it goes from the
     * watch. Returns whether something of it is still to be downloaded.
     */
    fun update(key: String, name: String, coverArt: String, songs: List<Song>, filledAt: String = ""): Boolean {
        val c = collection(key) ?: return false
        val ids = songs.map { it.id }.distinct()
        // "100 random songs" are others each time it's asked: that's no news, or all of them would be fetched again
        if (filledAt.isNotEmpty() && filledAt == c.filledAt && ids.size == c.songIds.size) return missing(key)
        // (a list that came back empty is no reason to throw the music away)
        if (ids.isNotEmpty() && (ids != c.songIds || name != c.name || filledAt != c.filledAt)) change { d ->
            val kept = d.songs + songs.associate { s -> s.id to (d.songs[s.id]?.copy(song = s) ?: KeptSong(s)) }
            val done = ids.all { kept[it]?.done == true }
            needed(d.copy(
                collections = d.collections.map {
                    if (it.key != key) it
                    // (one that's downloading now goes on with the new songs)
                    else it.copy(name = name, coverArt = coverArt, songIds = ids, filledAt = filledAt, error = "", state = when {
                        it.state == DownloadState.DOWNLOADING -> it.state
                        done -> DownloadState.DONE
                        else -> DownloadState.QUEUED
                    })
                },
                songs = kept,
            ))
        }
        return missing(key)
    }

    /** Is something of it still to be downloaded? */
    fun missing(key: String) = collection(key)?.let { current.doneCount(it) < it.songIds.size } ?: false

    /** Removes it, and the files of songs no other download needs. */
    fun remove(key: String) = change { d -> needed(d.copy(collections = d.collections.filter { it.key != key })) }

    /** Without the songs (and their files) that nothing kept needs any more. */
    private fun needed(d: Downloads): Downloads {
        val needed = d.collections.flatMap { it.songIds }.toSet()
        return d.copy(songs = d.songs.filter { (id, k) ->
            (id in needed).also { keep -> if (!keep) deleteFiles(k) }
        })
    }

    private fun deleteFiles(k: KeptSong) {
        if (k.file.isEmpty()) return
        val f = File(musicDir, k.file)
        f.delete()
        RangeDownloader.partFile(f).delete()
    }

    fun setState(key: String, state: DownloadState, error: String = "") = change { d ->
        d.copy(collections = d.collections.map { if (it.key == key) it.copy(state = state, error = error) else it })
    }

    fun songDone(id: String, fileName: String, bytes: Long) = change { d ->
        // (taken out of the download while it was arriving)
        val k = d.songs[id] ?: return@change d.also { File(musicDir, fileName).delete() }
        d.copy(songs = d.songs + (id to k.copy(file = fileName, bytes = bytes, done = true)))
    }

    fun songStarted(id: String, fileName: String) = change { d ->
        val k = d.songs[id] ?: return@change d
        d.copy(songs = d.songs + (id to k.copy(file = fileName)))
    }

    /** The downloaded file of a song, if it's complete. */
    fun fileFor(songId: String): File? {
        val k = current.songs[songId] ?: return null
        if (!k.done || k.file.isEmpty()) return null
        return File(musicDir, k.file).takeIf { it.exists() }
    }

    /** What the downloads take on the watch now, including parts still arriving. */
    fun usedBytes(): Long = musicDir.listFiles()?.sumOf { it.length() } ?: 0L

    /** File name for a song: its id made safe, and the format it arrives in. */
    fun fileName(song: Song, format: String): String {
        val ext = if (format == "raw") song.suffix.ifEmpty { "audio" } else format
        return song.id.replace(Regex("[^A-Za-z0-9._-]"), "_") + "." + ext.replace(Regex("[^A-Za-z0-9]"), "")
    }

    private companion object {
        const val NOT_A_SONG = 1024L
    }
}
