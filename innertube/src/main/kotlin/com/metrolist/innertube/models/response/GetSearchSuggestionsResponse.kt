package com.metrolist.innertube.models.response

import com.metrolist.innertube.models.SearchSuggestionsSectionRenderer
import kotlinx.serialization.Serializable

@Serializable
data class GetSearchSuggestionsResponse(
    val contents: List<Content>?,
) {
    /** Every suggestion, in either layout YouTube sends. */
    val rows: List<SearchSuggestionsSectionRenderer.Content>
        get() = contents.orEmpty().flatMap { c ->
            c.searchSuggestionsSectionRenderer?.contents
                ?: c.sectionListRenderer?.contents.orEmpty().flatMap { it.musicShelfRenderer?.contents.orEmpty() }
        }

    @Serializable
    data class Content(
        val searchSuggestionsSectionRenderer: SearchSuggestionsSectionRenderer?,
        /** The layout some visitors get since December 2026: the same rows, inside ordinary shelves. */
        val sectionListRenderer: SectionList?,
    )

    @Serializable
    data class SectionList(val contents: List<Section>?) {
        @Serializable
        data class Section(val musicShelfRenderer: SearchSuggestionsSectionRenderer?)
    }
}
