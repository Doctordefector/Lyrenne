package com.lyrenne.android.playback

import kotlin.random.Random

/** Repeat as Lyrenne shows it; maps onto Media3's REPEAT_MODE_* by ordinal. */
enum class Repeat { Off, One, All }

/**
 * The queue's rules, pure so they are unit tested; [PlayerHub] applies them to the player. Most
 * follow the desktop's Autoplay section in the root CLAUDE.md.
 */
object QueueRules {
    /**
     * Where "Add to queue" puts songs: in front of the first autoplay pick after the current song,
     * so a song the listener queues never waits behind fifty suggestions; at the end otherwise.
     */
    fun addIndex(ids: List<String>, current: Int, autoplay: Set<String>): Int {
        for (i in (current + 1).coerceAtLeast(0) until ids.size) if (ids[i] in autoplay) return i
        return ids.size
    }

    /** "Play next": straight after the current song (the start of an empty queue). */
    fun nextIndex(current: Int, size: Int): Int = (current + 1).coerceIn(0, size)

    /**
     * Shuffle reorders the songs still to come and leaves the current song and the ones already
     * played where they are, so the queue on screen is the order that really plays. Returns the
     * new order of the upcoming part as indexes into [ids].
     */
    fun shuffleUpcoming(size: Int, current: Int, random: Random = Random.Default): List<Int> =
        ((current + 1).coerceAtLeast(0) until size).shuffled(random)

    /** Shuffle on when a list starts: the chosen song first, the rest in random order. */
    fun shuffleFrom(size: Int, start: Int, random: Random = Random.Default): List<Int> =
        listOf(start) + (0 until size).filter { it != start }.shuffled(random)

    /**
     * Turning shuffle off: the upcoming songs go back into the order they had in [original];
     * songs added since shuffle came on (not in [original]) follow, in their present order.
     */
    fun unshuffle(upcoming: List<String>, original: List<String>): List<String> {
        val rank = HashMap<String, Int>()
        original.forEachIndexed { i, id -> rank.putIfAbsent(id, i) }
        val (known, added) = upcoming.partition { it in rank }
        return known.sortedBy { rank.getValue(it) } + added
    }

    /** Songs from a radio worth appending: not already queued, each once. */
    fun radioAdditions(queued: List<String>, radio: List<Track>): List<Track> {
        val seen = queued.toHashSet()
        return radio.filter { seen.add(it.id) }
    }

    /**
     * Fetch more songs now? Only with autoplay on, on the last song of the queue (fetched while it
     * plays: a radio lookup takes seconds, too long a silence to leave until it ends). Repeat One
     * always holds it back; Repeat All holds it back only on a list the listener chose, not on a
     * song played on its own or a radio (desktop issue #19).
     */
    fun shouldAutoplay(enabled: Boolean, current: Int, size: Int, repeat: Repeat, openEnded: Boolean): Boolean =
        enabled && size > 0 && current == size - 1 && repeat != Repeat.One && (repeat == Repeat.Off || openEnded)

    /** Index of the first autoplay pick after [current], or -1: where the queue screen draws its header. */
    fun autoplayStart(ids: List<String>, current: Int, autoplay: Set<String>): Int {
        for (i in (current + 1).coerceAtLeast(0) until ids.size) if (ids[i] in autoplay) return i
        return -1
    }
}
