package com.lyrenne.desktop.mix

import com.lyrenne.desktop.playback.SongInfo
import com.lyrenne.desktop.sync.ReportGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class MixBuilderTest {
    private val now = 1_800_000_000_000L
    private val day = 86_400_000L

    private fun song(id: String, artist: String = "Artist $id", title: String = "Song $id") =
        SongInfo(id = id, title = title, artist = artist, thumbnailUrl = null)

    private fun known(id: String, liked: Boolean = true, plays: Int = 3, daysAgo: Int? = 40, artist: String = "Artist $id") =
        KnownSong(song(id, artist), liked, plays, daysAgo?.let { now - it * day })

    private fun input(
        known: List<KnownSong>,
        radios: List<List<SongInfo>>,
        blend: MixBlend = MixBlend.BALANCED,
        size: Int = 20,
        heardLately: Set<String> = emptySet(),
        recent: Set<String> = emptySet()
    ) = MixInput(
        known = known, heardLately = heardLately, knownIds = known.mapTo(HashSet()) { it.song.id },
        radios = radios, recentMixIds = recent, blend = blend, size = size, nowMs = now
    )

    private val library = (1..60).map { known("k$it") }
    private val radios = listOf((1..50).map { song("a$it") }, (1..50).map { song("b$it") })

    @Test
    fun `a blend sets how much of the mix is new`() {
        for (blend in MixBlend.entries) {
            val mix = MixBuilder.build(input(library, radios, blend), Random(1))
            assertEquals(20, mix.songs.size)
            assertEquals(Math.round(20 * blend.newShare), mix.newCount)
            assertEquals(mix.newCount, mix.songs.count { it.suggested })
        }
    }

    @Test
    fun `new songs are never ones already heard, saved or just mixed`() {
        val radio = listOf(listOf(song("k1"), song("k2"), song("used"), song("n1"), song("n2")))
        val mix = MixBuilder.build(input(library, radio, MixBlend.DISCOVER, size = 10, recent = setOf("used")), Random(2))
        val fresh = mix.songs.filter { it.suggested }.map { it.id }
        assertEquals(setOf("n1", "n2"), fresh.toSet())
    }

    @Test
    fun `songs heard lately wait until nothing rested is left`() {
        val lately = (1..30).map { "k$it" }.toSet()
        val mix = MixBuilder.build(input(library, emptyList(), MixBlend.FAMILIAR, size = 20, heardLately = lately), Random(3))
        assertEquals(20, mix.songs.size)
        assertTrue("rested songs fill the mix first", mix.songs.none { it.id in lately })

        // A library smaller than the mix still fills it, lately heard or not
        val small = MixBuilder.build(input(library.take(10), emptyList(), size = 10, heardLately = lately), Random(3))
        assertEquals(10, small.songs.size)
    }

    @Test
    fun `a song played once and not liked is not a favourite`() {
        val once = listOf(known("once", liked = false, plays = 1), known("twice", liked = false, plays = 2), known("liked", plays = 0))
        val mix = MixBuilder.build(input(once, emptyList(), size = 10), Random(4))
        assertEquals(setOf("twice", "liked"), mix.songs.map { it.id }.toSet())
    }

    @Test
    fun `no artist takes more than two places, and one recording appears once`() {
        val sameArtist = (1..20).map { known("k$it", artist = "One Band") }
        val radio = listOf((1..20).map { song("n$it", artist = "One Band feat. Guest $it") })
        val mix = MixBuilder.build(input(sameArtist, radio, size = 10), Random(5))
        assertEquals(MIX_ARTIST_CAP, mix.songs.size)

        val twins = listOf(known("album", artist = "Band").let { it.copy(song = it.song.copy(title = "Hit")) })
        val single = listOf(listOf(song("single", artist = "Band", title = "Hit (Remastered 2011)")))
        val one = MixBuilder.build(input(twins, single, size = 10), Random(5))
        assertEquals(1, one.songs.size)
    }

    @Test
    fun `whichever side runs short, the other fills the mix`() {
        val mix = MixBuilder.build(input(library, listOf(listOf(song("n1"))), MixBlend.DISCOVER), Random(6))
        assertEquals(20, mix.songs.size)
        assertEquals(1, mix.newCount)
    }

    @Test
    fun `a rested favourite outweighs one played yesterday`() {
        val rested = known("rested", plays = 10, daysAgo = 45)
        val yesterday = known("yesterday", plays = 10, daysAgo = 1)
        assertTrue(MixBuilder.familiarWeight(rested, now) > 4 * MixBuilder.familiarWeight(yesterday, now))
        // Liked on another device and never played here counts as rested, not as unknown
        assertTrue(MixBuilder.familiarWeight(known("phone", plays = 0, daysAgo = null), now) > MixBuilder.familiarWeight(yesterday.copy(playCount = 0), now))
    }

    @Test
    fun `the mix opens on a known song and spaces the new ones`() {
        val knowns = (1..5).map { song("k$it") }
        val news = (1..5).map { song("n$it").copy(suggested = true) }
        val order = MixBuilder.spread(knowns, news)
        assertEquals(10, order.size)
        assertFalse(order.first().suggested)
        assertTrue("no two new songs in a row at half and half", order.zipWithNext().none { (a, b) -> a.suggested && b.suggested })
        assertEquals(knowns + news, MixBuilder.spread(knowns, news).sortedBy { it.suggested })
    }

    @Test
    fun `seeds are one per artist, differ between presses, and need a history`() {
        val pool = (1..40).map { known("k$it", daysAgo = if (it <= 10) 2 else 60, artist = "Artist ${it % 20}") }
        val first = MixBuilder.pickSeeds(pool, 6, now, Random(7))
        val second = MixBuilder.pickSeeds(pool, 6, now, Random(8))
        assertEquals(6, first.size)
        assertEquals(6, first.map { MixBuilder.primaryArtist(it.artist) }.toSet().size)
        assertTrue(first.map { it.id } != second.map { it.id })
        assertTrue(MixBuilder.pickSeeds(emptyList(), 6, now, Random(7)).isEmpty())
    }

    @Test
    fun `the same dice give the same mix`() {
        val a = MixBuilder.build(input(library, radios), Random(9)).songs.map { it.id }
        val b = MixBuilder.build(input(library, radios), Random(9)).songs.map { it.id }
        val c = MixBuilder.build(input(library, radios), Random(10)).songs.map { it.id }
        assertEquals(a, b)
        assertTrue(a != c)
    }

    @Test
    fun `the report gate stops bursts and caps the hour`() {
        val gate = ReportGate(maxPerHour = 3, minGapMs = 15_000)
        assertTrue(gate.allow(0))
        assertFalse("too soon after the last", gate.allow(10_000))
        assertTrue(gate.allow(20_000))
        assertTrue(gate.allow(40_000))
        assertFalse("over the hourly limit", gate.allow(60_000))
        assertTrue("the first has aged out an hour later", gate.allow(3_600_000))
    }

    @Test
    fun `mix names and seed counts`() {
        assertTrue(MixMaker.defaultName(now).matches(Regex("Mix \\d{1,2} [A-Z][a-z]{2}")))
        assertTrue(MixBlend.entries.all { MixMaker.seedCount(it) in 1..MixMaker.MAX_SEEDS })
    }
}
