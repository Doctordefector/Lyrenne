package com.lyrenne.android.mix

import com.lyrenne.android.settings.Prefs
import com.lyrenne.android.ui.Catalog
import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.SongItem
import com.metrolist.innertube.models.WatchEndpoint
import com.metrolist.innertube.pages.HistoryPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.time.Instant
import java.time.ZoneId
import kotlin.random.Random

/**
 * Gathers what [MixRules] needs and hands back a mix: the account's liked songs, its YouTube
 * Music history (where plays on every device show up, this phone has no play log of its own),
 * and YouTube's radio for a handful of the listener's own songs.
 *
 * Read only: nothing here writes to the YouTube account. Every request is one the YouTube Music
 * app makes itself, and a mix costs a small, fixed number of them: the liked pages and one history
 * page (both kept for ten minutes, so Another costs only radios) and at most [MAX_SEEDS] radios,
 * three at a time. Nothing runs unless someone asks for a mix.
 */
object MixMaker {
    sealed interface Outcome {
        data class Ready(val mix: Mix) : Outcome
        data class Failed(val message: String, val needsSignIn: Boolean = false) : Outcome
    }

    const val MAX_SEEDS = 6
    private const val CACHE_TTL_MS = 10 * 60_000L
    /** How far down YouTube's history counts as "heard lately". It lists plays, newest first. */
    private const val HEARD_LATELY_REMOTE = 40
    private const val REMEMBERED_MIXES = 3
    /** Liked Music comes 100 songs a page; ten pages is plenty to pick 40 songs from. */
    private const val LIKED_PAGES = 10
    private const val DAY_MS = 86_400_000L

    /** YouTube's radio for a song. */
    internal var radioFor: suspend (videoId: String) -> List<SongItem> = { id ->
        YouTube.next(WatchEndpoint(videoId = id, playlistId = "RDAMVM$id")).getOrNull()?.items.orEmpty()
    }

    /** The account's liked songs, newest first. */
    internal var likedSongs: suspend () -> List<SongItem> = {
        val first = YouTube.playlist("LM").getOrThrow()
        val songs = first.songs.toMutableList()
        var cont = first.songsContinuation ?: first.continuation
        var pages = 1
        while (cont != null && pages < LIKED_PAGES) {
            val next = YouTube.playlistContinuation(cont).getOrNull() ?: break
            songs += next.songs
            cont = next.continuation
            pages++
        }
        songs
    }

    /** The account's YouTube Music history, newest section first. */
    internal var remoteHistory: suspend () -> List<HistoryPage.HistorySection> = {
        YouTube.musicHistory().getOrThrow().sections.orEmpty()
    }

    private class Cached<T>(val account: String, val at: Long, val value: T)

    private val cacheLock = Mutex()
    private var likedCache: Cached<List<SongItem>>? = null
    private var historyCache: Cached<List<HistoryPage.HistorySection>>? = null

    private suspend fun <T> cached(
        get: () -> Cached<T>?,
        put: (Cached<T>) -> Unit,
        account: String,
        now: Long,
        isEmpty: (T) -> Boolean,
        fetch: suspend () -> T,
    ): T {
        cacheLock.withLock { get()?.let { if (it.account == account && now - it.at < CACHE_TTL_MS) return it.value } }
        val value = fetch()
        // An empty answer is not kept: it is more often a failed read than an empty library
        if (!isEmpty(value)) cacheLock.withLock { put(Cached(account, now, value)) }
        return value
    }

    /** How many radios a blend needs: each gives a few dozen songs, most of them already known. */
    fun seedCount(blend: MixBlend): Int = when (blend) {
        MixBlend.FAMILIAR -> 3
        MixBlend.BALANCED -> 5
        MixBlend.DISCOVER -> MAX_SEEDS
    }

    suspend fun make(blend: MixBlend, random: Random = Random.Default): Outcome = withContext(Dispatchers.IO) {
        val cookie = YouTube.cookie
        if (cookie.isNullOrBlank()) {
            return@withContext Outcome.Failed(
                "Sign in to make a mix. Mix is built from your likes and what you have played on YouTube Music.",
                needsSignIn = true,
            )
        }
        try {
            val now = System.currentTimeMillis()
            val account = cookie.hashCode().toString()
            val liked = runCatching {
                cached({ likedCache }, { likedCache = it }, account, now, { it.isEmpty() }) { likedSongs() }
            }.onFailure { if (it is CancellationException) throw it; Timber.w("Mix: liked songs not read: ${it.message}") }
                .getOrDefault(emptyList())
                .filterNot { it.isEpisode }
            val sections = runCatching {
                cached({ historyCache }, { historyCache = it }, account, now, { s -> s.all { it.songs.isEmpty() } }) { remoteHistory() }
            }.onFailure { if (it is CancellationException) throw it; Timber.w("Mix: YouTube history not read: ${it.message}") }
                .getOrDefault(emptyList())

            val mix = assemble(liked, sections, blend, now, random) ?: return@withContext Outcome.Failed(
                "Like or play a few songs first, so there is something to build a mix from."
            )
            if (mix.entries.isEmpty()) {
                return@withContext Outcome.Failed("Couldn't find enough songs for a mix. Try again in a moment.")
            }
            Prefs.mixRecent.set(MixRules.rememberMix(Prefs.mixRecent.value, mix.tracks.map { it.id }, REMEMBERED_MIXES))
            Timber.i("Mix: ${mix.entries.size} songs, ${mix.newCount} new (${blend.name})")
            Outcome.Ready(mix)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.e(e, "Mix failed")
            Outcome.Failed("Couldn't build a mix. Check your connection and try again.")
        }
    }

    /** Builds the known songs, fetches the radios and runs the rules. Null: nothing to seed from. */
    private suspend fun assemble(
        liked: List<SongItem>,
        sections: List<HistoryPage.HistorySection>,
        blend: MixBlend,
        now: Long,
        random: Random,
    ): Mix? {
        val today = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()
        // The history lists each song once, at its latest play, newest first
        val history = sections.flatMapIndexed { i, section ->
            val playedAt = now - (MixRules.historyDaysAgo(section.title, i, today) * DAY_MS).toLong()
            section.songs.filterNot { it.isEpisode }.map { it to playedAt }
        }
        val lastPlayed = HashMap<String, Long>().apply { history.forEach { (s, at) -> putIfAbsent(s.id, at) } }

        val known = LinkedHashMap<String, KnownSong>()
        with(Catalog) {
            liked.forEach { s -> known.putIfAbsent(s.id, KnownSong(s.toTrack(), liked = true, playCount = 0, lastPlayedMs = lastPlayed[s.id])) }
            // A song in the history adds one play: enough to keep it out of "new", and a
            // favourite only with a like too, the desktop's rule for plays on another device
            history.groupBy { it.first.id }.forEach { (id, plays) ->
                val had = known[id]
                known[id] = had?.copy(playCount = had.playCount + plays.size)
                    ?: KnownSong(plays.first().first.toTrack(), liked = false, playCount = plays.size, lastPlayedMs = lastPlayed[id])
            }
        }

        val heardLately = history.take(HEARD_LATELY_REMOTE).mapTo(HashSet()) { it.first.id }
        val knownList = known.values.toList()
        // With no likes yet the history alone still says what the listener is into, so it can
        // seed radios even though none of it counts as a favourite
        val seeds = MixRules.pickSeeds(knownList, seedCount(blend), now, random).ifEmpty {
            MixRules.pickSeeds(knownList.map { it.copy(playCount = maxOf(it.playCount, MIX_MIN_PLAYS)) }, seedCount(blend), now, random)
        }
        if (seeds.isEmpty()) return null

        val gate = Semaphore(3)
        val radios = coroutineScope {
            seeds.map { seed ->
                async {
                    gate.withPermit {
                        val items = try {
                            radioFor(seed.id)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Timber.w("Mix: radio for ${seed.id} failed: ${e.message}")
                            emptyList()
                        }
                        with(Catalog) { items.filterNot { it.isEpisode }.map { it.toTrack() } }
                    }
                }
            }.awaitAll()
        }
        if (radios.all { it.isEmpty() }) Timber.w("Mix: no radio answered, building from known songs only")

        return MixRules.build(
            MixInput(
                known = knownList,
                heardLately = heardLately,
                knownIds = known.keys.toSet(),
                radios = radios,
                recentMixIds = MixRules.recentMixIds(Prefs.mixRecent.value),
                blend = blend,
                nowMs = now,
            ),
            random,
        )
    }
}
