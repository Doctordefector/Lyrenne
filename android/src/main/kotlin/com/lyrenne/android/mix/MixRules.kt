package com.lyrenne.android.mix

import com.lyrenne.android.playback.Track
import java.time.LocalDate
import java.time.Month
import java.time.temporal.ChronoUnit
import kotlin.math.ln
import kotlin.random.Random

/** How a mix leans: how much of it is songs the listener has never played. */
enum class MixBlend(val label: String, val newShare: Float, val hint: String) {
    FAMILIAR("Familiar", 0.2f, "Mostly songs you know, with a few new ones"),
    BALANCED("Balanced", 0.5f, "Half songs you know, half you have not heard"),
    DISCOVER("Discover", 0.8f, "Mostly new, with a few you know to hold it together"),
}

/** A song the listener already has a history with, on this phone or another device. */
data class KnownSong(
    val track: Track,
    val liked: Boolean,
    val playCount: Int,
    /** Roughly when it last played, or null when that is not known. */
    val lastPlayedMs: Long?,
)

data class MixInput(
    /** Liked and played songs a mix may reuse. */
    val known: List<KnownSong>,
    /** Heard lately on any device: what the listener is tired of. */
    val heardLately: Set<String>,
    /** Everything already heard or saved, on any device. A "new" song is in none of it. */
    val knownIds: Set<String>,
    /** YouTube's radio for each seed, each in YouTube's own order. */
    val radios: List<List<Track>>,
    /** Songs the last few mixes used, so pressing the button again gives something else. */
    val recentMixIds: Set<String>,
    val blend: MixBlend,
    val size: Int = MIX_SIZE,
    val nowMs: Long,
)

/** One song of a mix. [isNew] marks a song the listener has never played. */
data class MixEntry(val track: Track, val isNew: Boolean)

/** [entries] in playing order. */
data class Mix(val entries: List<MixEntry>, val newCount: Int) {
    val tracks: List<Track> get() = entries.map { it.track }
}

const val MIX_SIZE = 40

/** A mix never holds more than this many songs by one artist, known and new together. */
const val MIX_ARTIST_CAP = 2

/** A song that is not liked has to have been played this often to count as one you like. */
const val MIX_MIN_PLAYS = 2

private const val DAY_MS = 86_400_000.0

/**
 * The rules of a mix, ported from the desktop's MixBuilder so both apps build the same kind of
 * mix. Pure: the songs, the clock and the dice all come in, so the tests can pin every rule.
 *
 * The complaint this answers is "my playlist is repetitive and I do not know what to play". So
 * the known half is not the most played songs, which is the playlist again. It is weighted toward
 * songs the listener likes and has not heard for a while, and anything heard lately is left out
 * unless there is nothing else.
 */
object MixRules {

    /** First artist of a credit line ("A, B & C", "A feat. B"), for the per-artist cap. */
    fun primaryArtist(artist: String): String =
        artist.lowercase().split(",", "&", " feat", " ft.", " x ", ";").first().trim()

    /** Two uploads of one recording (album track and single, say) share this. */
    fun recordingKey(track: Track): String =
        primaryArtist(track.artist) + "|" + track.title.lowercase().substringBefore(" (").substringBefore(" [").trim()

    fun eligible(s: KnownSong) = s.liked || s.playCount >= MIX_MIN_PLAYS

    /**
     * How much a known song wants to be in the mix: how well liked it is, times how long it has
     * rested. Played yesterday counts for little, a month ago for full, and the bonus stops
     * growing after two months so a forgotten song does not crowd out everything else.
     */
    fun familiarWeight(s: KnownSong, nowMs: Long): Double {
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
    fun pickSeeds(known: List<KnownSong>, count: Int, nowMs: Long, random: Random): List<Track> {
        val pool = known.filter(::eligible)
        val current = pool.filter { it.lastPlayedMs != null && nowMs - it.lastPlayedMs < 21 * DAY_MS }
        val picked = LinkedHashMap<String, Track>()
        fun take(from: List<KnownSong>, n: Int) {
            var left = n
            for (s in weightedOrder(from, random) { 1.0 + ln(1.0 + it.playCount) + if (it.liked) 1.0 else 0.0 }) {
                if (left <= 0) break
                if (picked.putIfAbsent(primaryArtist(s.track.artist), s.track) == null) left--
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
        fun admit(track: Track): Boolean {
            val artist = primaryArtist(track.artist)
            if (track.id in usedIds || recordingKey(track) in usedRecordings) return false
            if ((perArtist[artist] ?: 0) >= MIX_ARTIST_CAP) return false
            usedIds += track.id
            usedRecordings += recordingKey(track)
            perArtist[artist] = (perArtist[artist] ?: 0) + 1
            return true
        }

        // Known songs: rested ones first, by weight. The ones heard lately, or used by the last
        // mixes, only fill what is left, so a small library still gets a full mix.
        val pool = input.known.filter(::eligible)
        val (tired, rested) = pool.partition { it.track.id in input.heardLately || it.track.id in input.recentMixIds }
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

        val news = ArrayList<Track>()
        val knowns = ArrayList<Track>()
        val freshIt = freshOrder.iterator()
        val knownIt = knownOrder.iterator()
        while (news.size < wantNew && freshIt.hasNext()) freshIt.next().let { if (admit(it)) news += it }
        while (knowns.size < wantKnown && knownIt.hasNext()) knownIt.next().track.let { if (admit(it)) knowns += it }
        // Whichever side ran short, the other makes up
        while (news.size + knowns.size < input.size && knownIt.hasNext()) knownIt.next().track.let { if (admit(it)) knowns += it }
        while (news.size + knowns.size < input.size && freshIt.hasNext()) freshIt.next().let { if (admit(it)) news += it }

        return Mix(spread(knowns.map { MixEntry(it, false) }, news.map { MixEntry(it, true) }), news.size)
    }

    /**
     * New songs spaced evenly through the known ones, opening on a known song when there is one:
     * a run of strangers is where people give up on a mix.
     */
    fun spread(knowns: List<MixEntry>, news: List<MixEntry>): List<MixEntry> {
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

    /**
     * About how many days ago a section of the account's YouTube history was. The history has no
     * dates, only headings ("Today", "Last week", "October 2026"), and this phone keeps no play
     * log of its own, so the heading is the only clock there is for how long a song has rested.
     * A heading this does not know (another language, say) falls back on its place in the list:
     * sections come newest first, roughly a week apart.
     */
    fun historyDaysAgo(title: String, sectionIndex: Int, today: LocalDate): Double {
        val t = title.trim().lowercase()
        when (t) {
            "today" -> return 0.0
            "yesterday" -> return 1.0
            "this week" -> return 4.0
            "last week" -> return 10.0
            "this month" -> return 15.0
            "last month" -> return 45.0
            "this year" -> return 120.0
            "last year" -> return 400.0
        }
        val words = t.split(' ', ',').filter { it.isNotBlank() }
        val month = words.firstNotNullOfOrNull { w -> Month.entries.firstOrNull { w.length >= 3 && it.name.lowercase().startsWith(w) } }
        if (month != null) {
            val year = words.firstNotNullOfOrNull { w -> w.toIntOrNull()?.takeIf { it in 1900..9999 } }
                ?: if (month.value <= today.monthValue) today.year else today.year - 1
            val mid = LocalDate.of(year, month, 15)
            return ChronoUnit.DAYS.between(mid, today).toDouble().coerceAtLeast(7.0)
        }
        return sectionIndex * 7.0
    }

    /**
     * The stored record of recent mixes with [ids] added as the newest, keeping the last [keep].
     * One mix per line, ids comma separated (video ids never hold either character).
     */
    fun rememberMix(stored: String, ids: List<String>, keep: Int): String =
        (stored.lines().filter { it.isNotBlank() } + ids.joinToString(",")).takeLast(keep).joinToString("\n")

    /** Every song the stored recent mixes used. */
    fun recentMixIds(stored: String): Set<String> =
        stored.lines().flatMap { it.split(',') }.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
}
