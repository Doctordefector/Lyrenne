package com.lyrenne.desktop.sync

import com.lyrenne.desktop.AppPaths
import com.lyrenne.desktop.auth.AuthManager
import com.lyrenne.desktop.settings.PreferencesManager
import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.ArtistItem
import com.metrolist.innertube.models.BrowseEndpoint
import com.metrolist.innertube.models.PlaylistItem
import com.metrolist.innertube.models.PodcastItem
import com.metrolist.innertube.models.SongItem
import com.metrolist.innertube.models.WatchEndpoint
import com.metrolist.innertube.models.YTItem
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Dev tool, off unless asked for: every read the screens make, against YouTube, signed in (with the dev
 * credentials.json) and signed out. Reads only. Writes what came back to build/reads-<label>.txt, so a change
 * to the request code can be compared with the code before it.
 *
 *   LYRENNE_READS=before ./gradlew :desktop:test --tests '*YouTubeReadsLiveCheck*' -PliveAccount
 */
class YouTubeReadsLiveCheck {
    private val out = StringBuilder()
    private val failed = mutableListOf<String>()

    private suspend fun <T> read(name: String, optional: Boolean = false, call: suspend () -> Result<T>, tell: (T) -> String): T? {
        val started = System.currentTimeMillis()
        val result = runCatching { call().getOrThrow() }
        val said = result.map(tell).getOrElse { "FAILED ${it::class.simpleName}: ${it.message?.take(120)}" }
        if (result.isFailure && !optional) failed += name
        out.appendLine("$name | $said")
        println("$name | $said | ${System.currentTimeMillis() - started} ms")
        return result.getOrNull()
    }

    private fun kinds(items: List<YTItem>) = items.groupingBy { it::class.simpleName }.eachCount().entries.sortedBy { it.key }.joinToString { "${it.key}=${it.value}" }
    private fun List<YTItem>.ids(n: Int = 5) = take(n).joinToString(",") { it.id }

    private suspend fun everything(who: String, signedIn: Boolean) {
        read("$who search songs", call = { YouTube.search("daft punk get lucky", YouTube.SearchFilter.FILTER_SONG) }) { "${kinds(it.items)} ${it.items.ids()} more=${it.continuation != null} full=${it.items.filterIsInstance<SongItem>().count { s -> s.duration != null && s.album != null && s.artists.isNotEmpty() }}" }
        read("$who search videos", call = { YouTube.search("daft punk", YouTube.SearchFilter.FILTER_VIDEO) }) { "${kinds(it.items)} video=${it.items.count { v -> v is SongItem && v.isVideoSong }}" }
        read("$who search artists", call = { YouTube.search("daft punk", YouTube.SearchFilter.FILTER_ARTIST) }) { "${kinds(it.items)} ${it.items.ids(1)}" }
        read("$who search playlists", call = { YouTube.search("daft punk", YouTube.SearchFilter.FILTER_COMMUNITY_PLAYLIST) }) { kinds(it.items) }
        val shows = read("$who search podcasts", call = { YouTube.search("science", YouTube.SearchFilter.FILTER_PODCAST) }) { kinds(it.items) }
        read("$who search all", call = { YouTube.searchSummary("daft punk") }) { s -> s.summaries.joinToString { "${it.title}:${it.items.size}" } }
        read("$who suggestions", call = { YouTube.searchSuggestions("daft p") }) { "${it.queries.take(3)} items=${it.recommendedItems.size}" }
        read("$who album", call = { YouTube.album("MPREb_K8qWMWVqXGi") }, optional = true) { "${it.album.title} songs=${it.songs.size}" }
        val artist = read("$who artist", call = { YouTube.artist("UCRr1xG_2WIDs18a6cIiCxeA") }) { a -> "${a.artist.title} ${a.sections.map { "${it.title}:${it.items.size}" }}" }
        artist?.sections?.firstOrNull { it.title == "Albums" }?.moreEndpoint?.let { more ->
            read("$who artist albums", call = { YouTube.artistItems(more) }) { "${it.title} ${it.items.size}" }
        }
        artist?.sections?.flatMap { it.items }?.filterIsInstance<com.metrolist.innertube.models.AlbumItem>()?.firstOrNull()?.let { a ->
            read("$who artist's album", call = { YouTube.album(a.browseId) }) { "${it.album.title} songs=${it.songs.size} art=${it.songs.count { s -> s.thumbnail.isNotBlank() }}" }
        }
        val long = read("$who playlist", call = { YouTube.playlist("PLrAXtmErZgOeiKm4sgNOknGvNjby9efdf") }, optional = true) { "${it.playlist.title} ${it.songs.size}" }
        val radio = read("$who radio", call = { YouTube.next(WatchEndpoint(videoId = "dQw4w9WgXcQ", playlistId = "RDAMVMdQw4w9WgXcQ")) }) { "songs=${it.items.size} first=${it.items.first().id} lyrics=${it.lyricsEndpoint != null} more=${it.continuation != null}" }
        radio?.continuation?.let { c -> read("$who radio more", call = { YouTube.next(radio.endpoint, c) }) { "songs=${it.items.size > 5}" } }
        radio?.lyricsEndpoint?.let { l -> read("$who lyrics", call = { YouTube.lyrics(l) }) { "chars=${it?.length}" } }
        read("$who queue", call = { YouTube.queue(listOf("dQw4w9WgXcQ", "fJ9rUzIMcZQ")) }) { it.ids() }
        radio?.lyricsEndpoint?.let { l -> read("$who timed lyrics", call = { YouTube.timedLyrics(l) }) { "lines=${it?.lines()?.size} ${it?.lines()?.take(3)}" } }
        val home = read("$who home", call = { YouTube.home() }) { "sections=${it.sections.size} chips=${it.chips?.size} more=${it.continuation != null} items=${it.sections.sumOf { s -> s.items.size } > 20}" }
        home?.continuation?.let { c -> read("$who home more", call = { YouTube.home(c) }) { "sections=${it.sections.isNotEmpty()}" } }
        read("$who explore", call = { YouTube.explore() }) { "albums=${it.newReleaseAlbums.size} moods=${it.moodAndGenres.size}" }
        val moods = read("$who moods", call = { YouTube.moodAndGenres() }) { m -> m.map { "${it.title}:${it.items.size}" }.toString() }
        moods?.firstOrNull()?.items?.firstOrNull()?.let { m -> read("$who a mood", call = { YouTube.browse(m.endpoint.browseId, m.endpoint.params) }) { "sections=${it.items.size}" } }
        read("$who charts", call = { YouTube.browse("FEmusic_charts", null) }) { "sections=${it.items.size}" }
        shows?.items?.filterIsInstance<PodcastItem>()?.firstOrNull()?.let { p -> read("$who podcast", call = { YouTube.podcast(p.id) }) { "episodes=${it.episodes.isNotEmpty()}" } }
        // No cookie and an invented one would both answer 200: this is what tells a live session apart
        if (!signedIn) return
        read("$who account", call = { YouTube.accountInfo() }) { "name=${it.name.isNotBlank()} picture=${it.thumbnailUrl != null}" }
        read("$who liked", call = { YouTube.playlist("LM") }) { "songs=${it.songs.size} total=${it.playlist.songCountText} more=${it.songsContinuation != null}" }
            ?.songsContinuation?.let { c -> read("$who liked more", call = { YouTube.playlistContinuation(c) }) { "songs=${it.songs.size}" } }
        val lists = read("$who playlists", call = { YouTube.library("FEmusic_liked_playlists") }) { "${kinds(it.items)} mine=${it.items.count { p -> p is PlaylistItem && p.isEditable }}" }
        lists?.items?.filterIsInstance<PlaylistItem>()?.filter { it.isEditable }?.maxByOrNull { it.songCountText?.filter(Char::isDigit)?.toIntOrNull() ?: 0 }?.let { p ->
            read("$who own playlist", call = { YouTube.playlist(p.id) }) { "songs=${it.songs.size} editable=${it.playlist.isEditable} total=${it.playlist.songCountText} entries=${it.songs.count { s -> s.setVideoId != null }}" }
            read("$who own playlist, signed out", optional = true, call = { YouTube.playlist(p.id, anonymous = true) }) { "songs=${it.songs.size}" }
        }
        read("$who artists", call = { YouTube.library("FEmusic_library_corpus_artists") }) { "${kinds(it.items)} more=${it.continuation != null}" }
            ?.let { l -> l.continuation?.let { c -> read("$who artists more", call = { YouTube.libraryContinuation(c) }) { kinds(it.items) } } }
        read("$who albums", optional = true, call = { YouTube.library("FEmusic_liked_albums") }) { kinds(it.items) }
        read("$who history", call = { YouTube.musicHistory() }) { h -> "sections=${h.sections?.isNotEmpty()} songs=${(h.sections?.sumOf { it.songs.size } ?: 0) > 50}" }
    }

    @Test
    fun everyRead(): Unit = runBlocking {
        assumeTrue(System.getProperty("liveAccount") != null)
        PreferencesManager.initialize()
        if (AppPaths.credentialsFile.exists()) {
            AuthManager.loadFromDisk()
            everything("in", signedIn = true)
        }
        YouTube.cookie = null
        YouTube.dataSyncId = null
        YouTube.useLoginForBrowse = false
        YouTube.visitorData = YouTube.visitorData().getOrThrow()
        everything("out", signedIn = false)
        File("build/reads-${System.getenv("LYRENNE_READS") ?: "now"}.txt").writeText(out.toString())
        assertEquals("reads that failed", emptyList<String>(), failed)
    }
}
