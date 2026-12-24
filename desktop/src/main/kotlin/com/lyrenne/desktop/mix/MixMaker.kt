package com.lyrenne.desktop.mix

import com.lyrenne.desktop.auth.AuthManager
import com.lyrenne.desktop.db.DatabaseHelper
import com.lyrenne.desktop.playback.SongInfo
import com.lyrenne.desktop.playback.toPlayerSongInfo
import com.lyrenne.desktop.settings.PreferencesManager
import com.lyrenne.desktop.sync.YouTubeWrites
import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.SongItem
import com.metrolist.innertube.models.WatchEndpoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import timber.log.Timber
import kotlin.random.Random

/**
 * Gathers what [MixBuilder] needs and hands back a mix: the library and play history on this
 * computer, YouTube's history for the account (which is where plays on the phone and the iPad
 * show up), and YouTube's radio for a handful of the listener's own songs.
 *
 * Every request here is one the YouTube Music web player makes itself, and a mix costs a fixed,
 * small number of them: one history page (kept for ten minutes) and at most [MAX_SEEDS] radios,
 * three at a time. Nothing runs unless the Mix button is pressed.
 */
object MixMaker {
    sealed class Outcome {
        data class Ready(val mix: Mix) : Outcome()
        data class Failed(val message: String) : Outcome()
    }

    data class Saved(val playlistId: String, val name: String, val onYouTube: Boolean, val failures: Int)

    internal const val MAX_SEEDS = 6
    private const val HISTORY_TTL_MS = 10 * 60_000L
    /** How far down YouTube's history counts as "heard lately". It lists plays, newest first. */
    private const val HEARD_LATELY_REMOTE = 40
    private const val HEARD_LATELY_LOCAL_MS = 3 * 86_400_000L
    private const val REMEMBERED_MIXES = 3

    /** YouTube's radio for a song. Swapped out by tests. */
    internal var radioFor: suspend (videoId: String) -> List<SongItem> = { id ->
        YouTube.next(WatchEndpoint(videoId = id, playlistId = "RDAMVM$id")).getOrNull()?.items.orEmpty()
    }

    /** The account's YouTube Music history, newest first. Swapped out by tests. */
    internal var remoteHistory: suspend () -> List<SongItem> = {
        YouTube.musicHistory().getOrNull()?.sections.orEmpty().flatMap { it.songs }
    }

    private var historyCache: Triple<String, Long, List<SongItem>>? = null
    private val recentMixes = ArrayDeque<Set<String>>()

    private suspend fun accountHistory(): List<SongItem> {
        val auth = AuthManager.authState.value
        if (!auth.isLoggedIn) return emptyList()
        val account = auth.accountId.orEmpty()
        val now = System.currentTimeMillis()
        historyCache?.let { (who, at, songs) -> if (who == account && now - at < HISTORY_TTL_MS) return songs }
        val songs = runCatching { remoteHistory() }
            .onFailure { Timber.w("Mix: YouTube history not read: ${it.message}") }
            .getOrDefault(emptyList())
            .filterNot { it.isEpisode }
        // An empty answer is not kept: it is more often a failed read than an empty history.
        if (songs.isNotEmpty()) historyCache = Triple(account, now, songs)
        return songs
    }

    /** How many radios a blend needs: each gives a few dozen songs, most of them already known. */
    internal fun seedCount(blend: MixBlend): Int = when (blend) {
        MixBlend.FAMILIAR -> 3
        MixBlend.BALANCED -> 5
        MixBlend.DISCOVER -> MAX_SEEDS
    }

    suspend fun make(blend: MixBlend, random: Random = Random.Default): Outcome = withContext(Dispatchers.IO) {
        try {
            val now = System.currentTimeMillis()
            val hideExplicit = PreferencesManager.preferences.value.hideExplicit
            val artists = DatabaseHelper.getAllSongArtistNames()
            val liked = DatabaseHelper.getLikedSongsOnce()
            val stats = DatabaseHelper.getMostPlayedSongs(0, now)
            val events = DatabaseHelper.getAllEvents() // newest first
            val lastPlayed = HashMap<String, Long>().apply { events.forEach { putIfAbsent(it.songId, it.timestamp) } }
            val history = accountHistory()

            val known = LinkedHashMap<String, KnownSong>()
            liked.filterNot { it.isLocal == 1L || (hideExplicit && it.explicit == 1L) }.forEach { s ->
                known[s.id] = KnownSong(
                    SongInfo(
                        id = s.id, title = s.title, artist = artists[s.id] ?: s.albumName ?: "Unknown Artist",
                        thumbnailUrl = s.thumbnailUrl, album = s.albumName, duration = s.duration.toInt()
                    ),
                    liked = true, playCount = 0, lastPlayedMs = lastPlayed[s.id]
                )
            }
            stats.forEach { s ->
                val had = known[s.id]
                known[s.id] = had?.copy(playCount = s.playCount.toInt()) ?: KnownSong(
                    SongInfo(
                        id = s.id, title = s.title, artist = artists[s.id] ?: s.albumName ?: "Unknown Artist",
                        thumbnailUrl = s.thumbnailUrl, album = s.albumName, duration = s.duration.toInt()
                    ),
                    liked = false, playCount = s.playCount.toInt(), lastPlayedMs = lastPlayed[s.id]
                )
            }
            // Plays from the phone and the iPad: known here only through the account's history.
            // YouTube lists each song once, at its latest play, so it adds one play: enough to
            // keep the song out of "new", and a favourite only with a like or a play here too.
            history.groupBy { it.id }.forEach { (id, plays) ->
                val had = known[id]
                val song = plays.first()
                if (had != null) known[id] = had.copy(playCount = had.playCount + plays.size)
                else if (!(hideExplicit && song.explicit)) {
                    known[id] = KnownSong(song.toPlayerSongInfo(), liked = false, playCount = plays.size, lastPlayedMs = null)
                }
            }

            val heardLately = history.take(HEARD_LATELY_REMOTE).mapTo(HashSet()) { it.id }
            events.filter { now - it.timestamp < HEARD_LATELY_LOCAL_MS }.mapTo(heardLately) { it.songId }
            val knownIds = HashSet(known.keys).apply {
                addAll(lastPlayed.keys)
                history.mapTo(this) { it.id }
            }

            val seeds = MixBuilder.pickSeeds(known.values.toList(), seedCount(blend), now, random)
            if (seeds.isEmpty()) {
                return@withContext Outcome.Failed("Like or play a few songs first, so there is something to build a mix from.")
            }
            val gate = Semaphore(3)
            val radios = coroutineScope {
                seeds.map { seed ->
                    async {
                        gate.withPermit {
                            runCatching { radioFor(seed.id) }.getOrDefault(emptyList())
                                .filterNot { it.isEpisode || (hideExplicit && it.explicit) }
                                .map { it.toPlayerSongInfo() }
                        }
                    }
                }.awaitAll()
            }
            if (radios.all { it.isEmpty() } && blend != MixBlend.FAMILIAR) {
                Timber.w("Mix: no radio answered, building from known songs only")
            }

            val mix = MixBuilder.build(
                MixInput(
                    known = known.values.toList(),
                    heardLately = heardLately,
                    knownIds = knownIds,
                    radios = radios,
                    recentMixIds = synchronized(recentMixes) { recentMixes.flatten().toSet() },
                    blend = blend,
                    nowMs = now
                ),
                random
            )
            if (mix.songs.isEmpty()) return@withContext Outcome.Failed("Couldn't find enough songs for a mix. Try again in a moment.")
            synchronized(recentMixes) {
                recentMixes.addLast(mix.songs.mapTo(HashSet()) { it.id })
                while (recentMixes.size > REMEMBERED_MIXES) recentMixes.removeFirst()
            }
            Timber.i("Mix: ${mix.songs.size} songs, ${mix.newCount} new, from ${seeds.size} seeds (${blend.name})")
            Outcome.Ready(mix)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.e(e, "Mix failed")
            Outcome.Failed("Couldn't build a mix: ${e.message?.take(120) ?: "unknown error"}")
        }
    }

    /**
     * Saves a mix as a playlist: on YouTube when signed in, which is how it reaches the phone and
     * the iPad, and here either way. Songs go up one at a time and in order, like a playlist import.
     */
    suspend fun save(mix: Mix, name: String, onProgress: (Int) -> Unit = {}): Saved = withContext(Dispatchers.IO) {
        val id = YouTubeWrites.createPlaylist(name)
        val remote = YouTubeWrites.isRemote(id)
        DatabaseHelper.transaction {
            mix.songs.forEachIndexed { i, s ->
                DatabaseHelper.insertSong(
                    id = s.id, title = s.title, duration = s.duration,
                    thumbnailUrl = s.thumbnailUrl, albumName = s.album
                )
                if (DatabaseHelper.getArtistNamesForSong(s.id) == "Unknown Artist") {
                    s.artist.split(", ").filter { it.isNotBlank() }.forEachIndexed { pos, a ->
                        val artistId = "unknown_${a.hashCode()}"
                        DatabaseHelper.insertArtistIfMissing(artistId, a)
                        DatabaseHelper.insertSongArtistMap(s.id, artistId, pos)
                    }
                }
                DatabaseHelper.addSongToPlaylist(id, s.id, i)
            }
        }
        var failures = 0
        if (remote) {
            for ((i, s) in mix.songs.withIndex()) {
                if (runCatching { com.lyrenne.desktop.sync.YouTubeEdits.live.addToPlaylist(id, s.id).getOrThrow() }.isFailure) failures++
                onProgress(i + 1)
                delay(200)
            }
        }
        Saved(id, name, remote, failures)
    }

    /** "Mix 28 Nov": short, and sorts by date among the playlists. */
    fun defaultName(nowMs: Long = System.currentTimeMillis()): String {
        val date = java.time.Instant.ofEpochMilli(nowMs).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        return "Mix " + date.format(java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.ENGLISH))
    }
}
