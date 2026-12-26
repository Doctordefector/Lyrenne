package com.lyrenne.desktop.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchRankingTest {
    private fun rank(query: String, vararg titles: String) = SearchRanking.results(query, titles.toList(), { it.substringBefore('|') }, { it })

    @Test fun `the reported suggestions put edits last`() = assertEquals(
        listOf("right now na na na", "right now", "right now now", "right now na na na slowed", "right now (drill instrumental) zana beatz", "right now na na na remix"),
        SearchRanking.suggestions("right now", listOf("right now na na na slowed", "right now na na na", "right now (drill instrumental) zana beatz", "right now", "right now na na na remix", "right now now")),
    )

    @Test fun `an original goes above its edits and nothing else moves`() = assertEquals(
        listOf("Right Now (Na Na Na)|Akon", "Right Now|Rihanna", "Right Now (Slowed + Reverb)|x", "Right Now - Remix|y", "Lonely|Akon"),
        rank("right now", "Right Now (Slowed + Reverb)|x", "Right Now (Na Na Na)|Akon", "Right Now - Remix|y", "Right Now|Rihanna", "Lonely|Akon"),
    )

    @Test fun `edits asked for stay where YouTube put them`() {
        val list = arrayOf("Right Now (Slowed)|x", "Right Now|Akon")
        assertEquals(list.toList(), rank("right now slowed", *list))
        assertEquals(list.toList(), rank("right now slow", *list))
        assertEquals(list.toList(), rank("right now s", *list))
    }

    @Test fun `a search that fits nothing by its words is left alone`() {
        val list = arrayOf("Yesterday (Remix)|x", "Yesterday|The Beatles")
        assertEquals(list.toList(), rank("beatels", *list))
        assertEquals(list.toList(), rank("", *list))
    }

    @Test fun `titles that only sound like edits are not`() {
        for (t in listOf("Cover Me Up", "Blow My Cover", "Remix to the Soul", "Instrumental Love", "Bass Down Low")) assertFalse(t, SearchRanking.isEdit("song", t))
        for (t in listOf("Halo (Cover)", "Halo - Instrumental", "Halo [Remix]", "Halo sped up", "Halo (8D Audio)", "Halo karaoke version", "Halo (Made Famous by Beyonce)")) assertTrue(t, SearchRanking.isEdit("halo", t))
    }

    @Test fun `accents and apostrophes do not matter`() =
        assertEquals(listOf("Don’t Señorita|A", "Dont Senorita (Slowed)|B"), rank("dont senorita", "Dont Senorita (Slowed)|B", "Don’t Señorita|A"))
}
