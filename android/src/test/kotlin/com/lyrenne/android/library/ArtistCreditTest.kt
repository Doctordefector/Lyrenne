package com.lyrenne.android.library

import com.metrolist.innertube.models.Artist
import com.metrolist.innertube.models.BrowseEndpoint
import com.metrolist.innertube.models.MusicResponsiveListItemRenderer.FlexColumn
import com.metrolist.innertube.models.NavigationEndpoint
import com.metrolist.innertube.models.Run
import com.metrolist.innertube.models.Runs
import com.metrolist.innertube.pages.PageHelper
import org.junit.Assert.assertEquals
import org.junit.Test

/** Rows as YouTube sent them on 2026-12-25. Commas, play counts and half names used to come out as artists. */
class ArtistCreditTest {
    private fun text(s: String) = Run(s, null)
    private fun link(s: String, id: String) = Run(s, NavigationEndpoint(browseEndpoint = BrowseEndpoint(browseId = id)))
    private fun column(vararg runs: Run) =
        FlexColumn(FlexColumn.MusicResponsiveListItemFlexColumnRenderer(Runs(runs.toList())))

    private fun artists(vararg columns: FlexColumn, known: List<Artist> = emptyList()) =
        PageHelper.extractArtists(PageHelper.metadataRuns(listOf(column(text("Title"))) + columns), known)

    @Test
    fun `commas, the word for and, and the play count are not artists`() {
        val expected = listOf(Artist("Daft Punk", "UC1"), Artist("Pharrell Williams", "UC2"), Artist("Nile Rodgers", "UC3"))
        for ((and, plays) in listOf(" & " to "1.9bn plays", " und " to "1,9\u00a0Mrd.\u00a0Wiedergaben", " και " to "1,9\u00a0δισ. αναπαραγωγές")) {
            assertEquals(
                expected,
                artists(
                    column(text("Titel"), text(" • "), link("Daft Punk", "UC1"), text(", "), link("Pharrell Williams", "UC2"), text(and), link("Nile Rodgers", "UC3")),
                    column(text(plays)),
                ),
            )
        }
    }

    @Test
    fun `a linked name is never cut`() =
        assertEquals(
            listOf(Artist("Throttle", "UC1"), Artist("Earth, Wind & Fire", "UC2")),
            artists(column(link("Throttle", "UC1"), text(" & "), link("Earth, Wind & Fire", "UC2")), column(text("1.5bn plays"))),
        )

    @Test
    fun `an unlinked artist among linked ones stays`() =
        assertEquals(
            listOf(Artist("Raga", "UC1"), Artist("Seysey", null), Artist("UZIII", "UC2")),
            artists(column(link("Raga", "UC1"), text(", "), text("Seysey"), text(" & "), link("UZIII", "UC2"))),
        )

    @Test
    fun `a row under an artist's top result belongs to that artist`() {
        val known = listOf(Artist("Daft Punk", "UC1"))
        assertEquals(known, artists(column(text("Titel"), text(" • "), text("7:10")), column(text("308\u00a0Mio.\u00a0Wiedergaben")), known = known))
        assertEquals(emptyList<Artist>(), artists(column(text("Song"), text(" • "), text("7:10")), column(text("1.2bn plays"))))
    }
}
