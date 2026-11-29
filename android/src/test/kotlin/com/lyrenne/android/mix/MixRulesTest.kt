package com.lyrenne.android.mix

import com.lyrenne.android.playback.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import kotlin.random.Random

class MixRulesTest {
    private val now = 1_800_000_000_000L
    private val day = 86_400_000L

    private fun track(id: String, artist: String = "Artist $id", title: String = "Song $id") =
        Track(id = id, title = title, artist = artist, artUrl = null, durationMs = 200_000)

    private fun known(id: String, liked: Boolean = true, plays: Int = 3, daysAgo: Int? = 40, artist: String = "Artist $id") =
        KnownSong(track(id, artist), liked, plays, daysAgo?.let { now - it * day })

    private fun input(
        known: List<KnownSong>,
        radios: List<List<Track>>,
        blend: MixBlend = MixBlend.BALANCED,
        size: Int = 20,
        heardLately: Set<String> = emptySet(),
        recent: Set<String> = emptySet(),
    ) = MixInput(
        known = known, heardLately = heardLately, knownIds = known.mapTo(HashSet()) { it.track.id },
        radios = radios, recentMixIds = recent, blend = blend, size = size, nowMs = now,
    )

    private val library = (1..60).map { known("k$it") }
    private val radios = listOf((1..50).map { track("a$it") }, (1..50).map { track("b$it") })

    @Test
    fun `a blend sets how much of the mix is new`() {
        for (blend in MixBlend.entries) {
            val mix = MixRules.build(input(library, radios, blend), Random(1))
            assertEquals(20, mix.entries.size)
            assertEquals(Math.round(20 * blend.newShare), mix.newCount)
            assertEquals(mix.newCount, mix.entries.count { it.isNew })
        }
        assertEquals(listOf(0.2f, 0.5f, 0.8f), MixBlend.entries.map { it.newShare })
    }

    @Test
    fun `a full size mix is forty songs`() {
        val big = (1..120).map { known("k$it") }
        val mix = MixRules.build(input(big, radios, size = MIX_SIZE), Random(1))
        assertEquals(40, mix.entries.size)
        assertEquals(20, mix.newCount)
    }

    @Test
    fun `new songs are never ones already heard, saved or just mixed`() {
        val radio = listOf(listOf(track("k1"), track("k2"), track("used"), track("n1"), track("n2")))
        val mix = MixRules.build(input(library, radio, MixBlend.DISCOVER, size = 10, recent = setOf("used")), Random(2))
        val fresh = mix.entries.filter { it.isNew }.map { it.track.id }
        assertEquals(setOf("n1", "n2"), fresh.toSet())
    }

    @Test
    fun `songs heard lately wait until nothing rested is left`() {
        val lately = (1..30).map { "k$it" }.toSet()
        val mix = MixRules.build(input(library, emptyList(), MixBlend.FAMILIAR, size = 20, heardLately = lately), Random(3))
        assertEquals(20, mix.entries.size)
        assertTrue("rested songs fill the mix first", mix.entries.none { it.track.id in lately })

        // A library smaller than the mix still fills it, lately heard or not
        val small = MixRules.build(input(library.take(10), emptyList(), size = 10, heardLately = lately), Random(3))
        assertEquals(10, small.entries.size)
    }

    @Test
    fun `songs the last mixes used wait like songs heard lately`() {
        val recent = (1..30).map { "k$it" }.toSet()
        val mix = MixRules.build(input(library, emptyList(), MixBlend.FAMILIAR, size = 20, recent = recent), Random(3))
        assertTrue(mix.entries.none { it.track.id in recent })
    }

    @Test
    fun `a song played once and not liked is not a favourite`() {
        val once = listOf(known("once", liked = false, plays = 1), known("twice", liked = false, plays = 2), known("liked", plays = 0))
        val mix = MixRules.build(input(once, emptyList(), size = 10), Random(4))
        assertEquals(setOf("twice", "liked"), mix.entries.map { it.track.id }.toSet())
    }

    @Test
    fun `no artist takes more than two places, and one recording appears once`() {
        val sameArtist = (1..20).map { known("k$it", artist = "One Band") }
        val radio = listOf((1..20).map { track("n$it", artist = "One Band feat. Guest $it") })
        val mix = MixRules.build(input(sameArtist, radio, size = 10), Random(5))
        assertEquals(MIX_ARTIST_CAP, mix.entries.size)

        val twins = listOf(known("album", artist = "Band").let { it.copy(track = it.track.copy(title = "Hit")) })
        val single = listOf(listOf(track("single", artist = "Band", title = "Hit (Remastered 2011)")))
        val one = MixRules.build(input(twins, single, size = 10), Random(5))
        assertEquals(1, one.entries.size)
    }

    @Test
    fun `primary artist and recording key read credit lines`() {
        assertEquals("a", MixRules.primaryArtist("A, B & C"))
        assertEquals("a", MixRules.primaryArtist("A feat. B"))
        assertEquals("a", MixRules.primaryArtist("A & B"))
        assertEquals(
            MixRules.recordingKey(track("1", "Band", "Hit")),
            MixRules.recordingKey(track("2", "Band, Other", "Hit [Official Audio]")),
        )
    }

    @Test
    fun `whichever side runs short, the other fills the mix`() {
        val mix = MixRules.build(input(library, listOf(listOf(track("n1"))), MixBlend.DISCOVER), Random(6))
        assertEquals(20, mix.entries.size)
        assertEquals(1, mix.newCount)

        // No known songs at all: all new
        val allNew = MixRules.build(input(emptyList(), radios, MixBlend.FAMILIAR), Random(6))
        assertEquals(20, allNew.entries.size)
        assertTrue(allNew.entries.all { it.isNew })
    }

    @Test
    fun `a rested favourite outweighs one played yesterday`() {
        val rested = known("rested", plays = 10, daysAgo = 45)
        val yesterday = known("yesterday", plays = 10, daysAgo = 1)
        assertTrue(MixRules.familiarWeight(rested, now) > 4 * MixRules.familiarWeight(yesterday, now))
        // Liked on another device and never played counts as rested, not as unknown
        assertTrue(MixRules.familiarWeight(known("phone", plays = 0, daysAgo = null), now) > MixRules.familiarWeight(yesterday.copy(playCount = 0), now))
        // The rest bonus stops growing after two months
        assertEquals(MixRules.familiarWeight(known("x", daysAgo = 60), now), MixRules.familiarWeight(known("x", daysAgo = 600), now), 1e-9)
    }

    @Test
    fun `the mix opens on a known song and spaces the new ones`() {
        val knowns = (1..5).map { MixEntry(track("k$it"), false) }
        val news = (1..5).map { MixEntry(track("n$it"), true) }
        val order = MixRules.spread(knowns, news)
        assertEquals(10, order.size)
        assertFalse(order.first().isNew)
        assertTrue("no two new songs in a row at half and half", order.zipWithNext().none { (a, b) -> a.isNew && b.isNew })
        assertEquals(knowns + news, order.sortedBy { it.isNew })

        val built = MixRules.build(input(library, radios, MixBlend.DISCOVER), Random(11))
        assertFalse("a Discover mix still opens on a known song", built.entries.first().isNew)
    }

    @Test
    fun `seeds are one per artist, differ between presses, and need a history`() {
        val pool = (1..40).map { known("k$it", daysAgo = if (it <= 10) 2 else 60, artist = "Artist ${it % 20}") }
        val first = MixRules.pickSeeds(pool, 6, now, Random(7))
        val second = MixRules.pickSeeds(pool, 6, now, Random(8))
        assertEquals(6, first.size)
        assertEquals(6, first.map { MixRules.primaryArtist(it.artist) }.toSet().size)
        assertTrue(first.map { it.id } != second.map { it.id })
        assertTrue(MixRules.pickSeeds(emptyList(), 6, now, Random(7)).isEmpty())
    }

    @Test
    fun `the same dice give the same mix`() {
        val a = MixRules.build(input(library, radios), Random(9)).entries.map { it.track.id }
        val b = MixRules.build(input(library, radios), Random(9)).entries.map { it.track.id }
        val c = MixRules.build(input(library, radios), Random(10)).entries.map { it.track.id }
        assertEquals(a, b)
        assertTrue(a != c)
    }

    @Test
    fun `history headings give a rough age`() {
        val today = LocalDate.of(2026, 11, 29)
        assertEquals(0.0, MixRules.historyDaysAgo("Today", 0, today), 0.0)
        assertEquals(1.0, MixRules.historyDaysAgo("Yesterday", 1, today), 0.0)
        assertTrue(MixRules.historyDaysAgo("Last week", 3, today) in 7.0..14.0)
        // A month name, with or without its year, is about the middle of that month
        assertEquals(228.0, MixRules.historyDaysAgo("April 2026", 5, today), 0.0)
        assertEquals(228.0, MixRules.historyDaysAgo("April", 5, today), 0.0)
        // Without a year, a month later than this one is last year's
        assertTrue(MixRules.historyDaysAgo("December", 6, today) > 300)
        // A heading in another language falls back on its place in the list
        assertEquals(21.0, MixRules.historyDaysAgo("Hace tiempo", 3, today), 0.0)
    }

    @Test
    fun `recent mixes keep the last three`() {
        var stored = ""
        for (i in 1..4) stored = MixRules.rememberMix(stored, listOf("m${i}a", "m${i}b"), 3)
        assertEquals(setOf("m2a", "m2b", "m3a", "m3b", "m4a", "m4b"), MixRules.recentMixIds(stored))
        assertTrue(MixRules.recentMixIds("").isEmpty())
    }
}
