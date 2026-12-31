package com.lyrenne.desktop.download

import com.lyrenne.desktop.playback.SongInfo
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class MatchExistingFilesTest {
    private fun song(id: String, title: String) =
        SongInfo(id = id, title = title, artist = "Artist", thumbnailUrl = null)

    private fun match(songs: List<SongInfo>, vararg names: String) =
        DownloadManager.matchExistingFiles(songs, names.map { File(it) }).mapValues { it.value.name }

    @Test
    fun linksByNameAndById() {
        assertEquals(mapOf("a" to "Artist - One.m4a"), match(listOf(song("a", "One")), "Artist - One.m4a"))
        assertEquals(mapOf("a" to "a.m4a"), match(listOf(song("a", "One")), "a.m4a"))
    }

    @Test
    fun leavesAmbiguousNamesAlone() {
        val none = emptyMap<String, String>()
        assertEquals(none, match(listOf(song("a", "One"), song("b", "One")), "Artist - One.m4a"))
        assertEquals(none, match(listOf(song("a", "One")), "Artist - One.m4a", "Artist - One (2).m4a"))
    }
}
