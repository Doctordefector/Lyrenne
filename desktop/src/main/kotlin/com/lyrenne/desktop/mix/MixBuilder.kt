package com.lyrenne.desktop.mix

import com.lyrenne.desktop.playback.SongInfo
import kotlin.math.ln
import kotlin.random.Random

/** How a mix leans: how much of it is songs the listener has never played. */
enum class MixBlend(val label: String, val newShare: Float, val hint: String) {
    FAMILIAR("Familiar", 0.2f, "Mostly songs you know, with a few new ones"),
    BALANCED("Balanced", 0.5f, "Half songs you know, half you have not heard"),
    DISCOVER("Discover", 0.8f, "Mostly new, with a few you know to hold it together")
}

/** A song the listener already has a history with, here or on another device. */
data class KnownSong(
    val song: SongInfo,
    val liked: Boolean,
    val playCount: Int,
    /** When it last played on this computer, or null when that is not known. */
    val lastPlayedMs: Long?
)

data class MixInput(
    /** Liked and played songs a mix may reuse. */
    val known: List<KnownSong>,
    /** Heard in the last few days on any device: what the listener is tired of. */
    val heardLately: Set<String>,
    /** Everything already heard or saved, on any device. A "new" song is in none of it. */
    val knownIds: Set<String>,
    /** YouTube's radio for each seed, each in YouTube's own order. */
    val radios: List<List<SongInfo>>,
    /** Songs the last few mixes used, so pressing the button again gives something else. */
    val recentMixIds: Set<String>,
    val blend: MixBlend,
    val size: Int = MIX_SIZE,
    val nowMs: Long
)

/** [songs] in playing order. The new ones carry [SongInfo.suggested], which the queue labels. */
data class Mix(val songs: List<SongInfo>, val newCount: Int)

const val MIX_SIZE = 40

/** A mix never holds more than this many songs by one artist, known and new together. */
internal const val MIX_ARTIST_CAP = 2

/** A song that is not liked has to have been played this often to count as one you like. */
internal const val MIX_MIN_PLAYS = 2

private const val DAY_MS = 86_400_000.0

/**
 * Builds a mix out of what the listener knows and what YouTube's radios suggest. Pure: the songs,
 * the clock and the dice all come in, so the tests can pin every rule.
 *
 * The complaint this answers is "my playlist is repetitive and I do not know what to play". So
 * the known half is not the most played songs, which is the playlist again. It is weighted toward
 * songs the listener likes and has not heard for a while, and anything heard in the last few days
 * is left out unless there is nothing else.
 */
object MixBuilder {

    /** First artist of a credit line ("A, B & C", "A feat. B"), for the per-artist cap. */
    internal fun primaryArtist(artist: String): String =
        artist.lowercase().split(",", "&", " feat", " ft.", " x ", ";").first().trim()

    /** Two uploads of one recording (album track and single, say) share this. */
    internal fun recordingKey(song: SongInfo): String =
        primaryArtist(song.artist) + "|" + song.title.lowercase().substringBefore(" (").substringBefore(" [").trim()

    private fun eligible(s: KnownSong) = s.liked || s.playCount >= MIX_MIN_PLAYS

    /**
     * How much a known song wants to be in the mix: how well liked it is, times how long it has
     * rested. Played yesterday counts for little, a month ago for full, and the bonus stops
     * growing after two months so a forgotten song does not crowd out everything else.
     */
    internal fun familiarWeight(s: KnownSong, nowMs: Long): Double {
        val affinity = (if (s.liked) 1.0 else 0.0) + ln(1.0 + s.playCount)
        val days = s.lastPlayedMs?.let { (nowMs - it) / DAY_MS } ?: 60.0
        val rest = (days / 30.0).coerceIn(0.15, 2.0)
        return (0.5 + affinity) * rest
    }

    /** Weighted order without replacement: heavier songs tend to come first, never always. */
    private fun <T> weightedOrder(items: List<T>, random: Random, weight: (T) -> Double): List<T> =
        items.map { it to -ln(1.0 - random.nextDouble()) / weight(it).coerceAtLeast(1e-6) }
            .sortedBy { it.second }
            .map { it.first }

    /**
     * Songs to ask YouTube for radios of. Half come from what has been playing in the last three
     * weeks, so the mix follows the listener's current taste; the rest from the whole collection,
     * so it is not only that. One per artist, and different on every press.
     */
    fun pickSeeds(known: List<KnownSong>, count: Int, nowMs: Long, random: Random): List<SongInfo> {
        val pool = known.filter(::eligible)
        val current = pool.filter { it.lastPlayedMs != null && nowMs - it.lastPlayedMs < 21 * DAY_MS }
        val picked = LinkedHashMap<String, SongInfo>()
        fun take(from: List<KnownSong>, n: Int) {
            var left = n
            for (s in weightedOrder(from, random) { 1.0 + ln(1.0 + it.playCount) + if (it.liked) 1.0 else 0.0 }) {
                if (left == 0) break
                if (picked.putIfAbsent(primaryArtist(s.song.artist), s.song) == null) left--
            }
        }
        take(current, count / 2)
        take(pool, count - picked.size)
        return picked.values.toList()
    }

    fun build(input: MixInput, random: Random): Mix {
        val wantNew = Math.round(input.size * input.blend.newShare).coerceIn(0, input.size)
        val wantKnown = input.size - wantNew

        val perArtist = HashMap<String, Int>()
        val usedIds = HashSet<String>()
        val usedRecordings = HashSet<String>()
        fun admit(song: SongInfo): Boolean {
            val artist = primaryArtist(song.artist)
            if (song.id in usedIds || recordingKey(song) in usedRecordings) return false
            if ((perArtist[artist] ?: 0) >= MIX_ARTIST_CAP) return false
            usedIds += song.id
            usedRecordings += recordingKey(song)
            perArtist[artist] = (perArtist[artist] ?: 0) + 1
            return true
        }

        // Known songs: rested ones first, by weight. The ones heard lately, or used by the last
        // mixes, only fill what is left, so a small library still gets a full mix.
        val pool = input.known.filter(::eligible)
        val (tired, rested) = pool.partition { it.song.id in input.heardLately || it.song.id in input.recentMixIds }
        val knownOrder = weightedOrder(rested, random) { familiarWeight(it, input.nowMs) } +
            weightedOrder(tired, random) { familiarWeight(it, input.nowMs) }

        // New songs: one from each radio in turn, so no seed decides the whole mix. Sampled from
        // a window three times the need rather than the top, because the top of every radio is
        // the same handful of hits.
        val fresh = buildList {
            val longest = input.radios.maxOfOrNull { it.size } ?: 0
            for (i in 0 until longest) for (radio in input.radios) radio.getOrNull(i)?.let(::add)
        }.filter { it.id !in input.knownIds && it.id !in input.recentMixIds }.distinctBy { it.id }
        val freshOrder = fresh.take(wantNew * 3).shuffled(random) + fresh.drop(wantNew * 3)

        val news = ArrayList<SongInfo>()
        val knowns = ArrayList<SongInfo>()
        val freshIt = freshOrder.iterator()
        val knownIt = knownOrder.iterator()
        while (news.size < wantNew && freshIt.hasNext()) freshIt.next().let { if (admit(it)) news += it.copy(suggested = true) }
        while (knowns.size < wantKnown && knownIt.hasNext()) knownIt.next().song.let { if (admit(it)) knowns += it }
        // Whichever side ran short, the other makes up
        while (news.size + knowns.size < input.size && knownIt.hasNext()) knownIt.next().song.let { if (admit(it)) knowns += it }
        while (news.size + knowns.size < input.size && freshIt.hasNext()) freshIt.next().let { if (admit(it)) news += it.copy(suggested = true) }

        return Mix(spread(knowns, news), news.size)
    }

    /**
     * New songs spaced evenly through the known ones, opening on a known song when there is one:
     * a run of strangers is where people give up on a mix.
     */
    internal fun spread(knowns: List<SongInfo>, news: List<SongInfo>): List<SongInfo> {
        val total = knowns.size + news.size
        if (news.isEmpty() || knowns.isEmpty()) return knowns + news
        val k = knowns.iterator()
        val n = news.iterator()
        return buildList {
            for (i in 0 until total) {
                val newDue = (i + 1).toLong() * news.size / total > i.toLong() * news.size / total
                when {
                    newDue && n.hasNext() -> add(n.next())
                    k.hasNext() -> add(k.next())
                    else -> add(n.next())
                }
            }
        }
    }
}
