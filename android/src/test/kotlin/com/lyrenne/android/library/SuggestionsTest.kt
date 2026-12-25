package com.lyrenne.android.library

import com.metrolist.innertube.models.response.GetSearchSuggestionsResponse
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class SuggestionsTest {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    @Test fun `suggestions are read in both layouts YouTube sends`() {
        val rows = """[{"searchSuggestionRenderer":{"suggestion":{"runs":[{"text":"daft p"},{"text":"unk"}]},"navigationEndpoint":{}}}]"""
        val old = """{"contents":[{"searchSuggestionsSectionRenderer":{"contents":$rows}},{"somethingNewRenderer":{}}]}"""
        val new = """{"contents":[{"sectionListRenderer":{"contents":[{"musicShelfRenderer":{"contents":$rows}},{"musicShelfRenderer":{}}]}}]}"""
        for (answer in listOf(old, new)) {
            val found = json.decodeFromString<GetSearchSuggestionsResponse>(answer).rows
            assertEquals(answer, listOf("daft punk"), found.map { r -> r.searchSuggestionRenderer!!.suggestion.runs!!.joinToString("") { it.text } })
        }
    }
}
