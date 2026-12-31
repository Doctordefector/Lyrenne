package com.lyrenne.android.ui

import androidx.compose.runtime.mutableStateOf
import com.lyrenne.android.playback.PlayerHub
import com.lyrenne.android.playback.Track
import com.lyrenne.desktop.search.SearchRanking
import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.AlbumItem
import com.metrolist.innertube.models.ArtistItem
import com.metrolist.innertube.models.PlaylistItem
import com.metrolist.innertube.models.SongItem
import com.metrolist.innertube.models.YTItem
import com.metrolist.innertube.pages.HomePage
import kotlinx.coroutines.launch

/** What screens show and open, decoupled from innertube's types. */
sealed interface Item {
    val title: String
    val subtitle: String?
    val artUrl: String?

    data class Song(val track: Track) : Item {
        override val title get() = track.title
        override val subtitle get() = track.artist
        override val artUrl get() = track.artUrl
    }

    data class Collection(
        val kind: Kind,
        val id: String,
        override val title: String,
        override val subtitle: String?,
        override val artUrl: String?,
    ) : Item

    enum class Kind { Album, Playlist, Artist }
}

data class Shelf(val title: String, val items: List<Item>)

data class CollectionPage(
    val title: String,
    val subtitle: String,
    val artUrl: String?,
    val round: Boolean,
    val songs: List<Track>,
    /** An artist's other sections (albums, singles, videos, similar artists) as shelves. */
    val shelves: List<Shelf> = emptyList(),
    /** Title of the songs list when it is one section among others ("Top songs"). */
    val songsTitle: String? = null,
    /** More pages of songs are still loading (a long playlist, Liked Music). */
    val loadingMore: Boolean = false,
    /** False when paging stopped early (a failed page): the list may be missing songs. */
    val complete: Boolean = true,
    /** The listener's own playlist, whose cover they can change. */
    val editable: Boolean = false,
)

/** Where the current queue came from, for "Playing from" on the player. */
object PlaySource {
    val label = mutableStateOf("")

    private val scope = kotlinx.coroutines.MainScope()

    /** [source]: the collection's key, when more of it may still be loading ([loadFor]). */
    fun play(queue: List<Track>, start: Int, from: String, source: String? = null) {
        label.value = from
        PlayerHub.playQueue(queue, start, source)
    }

    /** An album's, playlist's or Downloads' Shuffle button: shuffle on, and go. */
    fun shuffle(queue: List<Track>, from: String, source: String? = null) {
        label.value = from
        PlayerHub.playShuffled(queue, source)
    }

    /**
     * Loads a collection for a screen. Leaving the screen stops it, unless [source] is what is
     * playing: the queue, and shuffle with it, wants all of the list.
     */
    suspend fun loadFor(source: String, load: suspend () -> Unit) {
        val job = scope.launch { load() }
        try {
            job.join()
        } catch (e: kotlinx.coroutines.CancellationException) {
            if (!PlayerHub.isPlayingFrom(source)) job.cancel()
            throw e
        }
    }

    /** No network at all: autoplay and radio do not try. */
    fun offline(): Boolean {
        val cm = com.lyrenne.android.LyrenneApp.instance.getSystemService(android.net.ConnectivityManager::class.java) ?: return false
        return cm.activeNetwork == null
    }
}

object Catalog {
    // innertube returns the "," and "&" between artists as artist entries of their own
    private fun names(list: List<String>) =
        list.map { it.trim() }.filter { n -> n.any { it.isLetterOrDigit() } }.joinToString(", ")

    fun SongItem.toTrack() = Track(
        id = id,
        title = title,
        artist = names(artists.map { it.name }),
        artUrl = thumbnail,
        durationMs = (duration ?: 0) * 1000L,
    )

    fun toItem(item: YTItem): Item? = when (item) {
        is SongItem -> Item.Song(item.toTrack())
        is AlbumItem -> Item.Collection(Item.Kind.Album, item.browseId, item.title, names(item.artists.orEmpty().map { it.name }).ifBlank { item.year?.toString() }, item.thumbnail)
        is PlaylistItem -> Item.Collection(Item.Kind.Playlist, item.id, item.title, item.author?.name, item.thumbnail)
        is ArtistItem -> Item.Collection(Item.Kind.Artist, item.id, item.title, "Artist", item.thumbnail)
        else -> null
    }

    data class Home(val chips: List<HomePage.Chip>, val shelves: List<Shelf>, val continuation: String?)

    private fun shelvesOf(page: HomePage) = page.sections.mapNotNull { s ->
        val items = s.items.mapNotNull(::toItem)
        if (items.isEmpty()) null else Shelf(s.title, items)
    }

    suspend fun home(params: String? = null): Result<Home> {
        // Home is the first thing asked for at launch: without this it raced the session, and went
        // out before the account's IDs and rotated cookies were in place
        if (YouTube.cookie != null) com.lyrenne.android.auth.Session.ensure()
        return YouTube.home(params = params).map { page ->
            Home(chips = page.chips.orEmpty(), shelves = shelvesOf(page), continuation = page.continuation)
        }
    }

    /** The next page of the home feed, appended under what is already shown. */
    suspend fun homeMore(home: Home): Result<Home> {
        val token = home.continuation ?: return Result.success(home)
        return YouTube.home(continuation = token).map { page ->
            val seen = home.shelves.map { it.title }.toSet()
            home.copy(shelves = home.shelves + shelvesOf(page).filter { it.title !in seen }, continuation = page.continuation)
        }
    }

    suspend fun search(query: String, filter: YouTube.SearchFilter): Result<List<Item>> =
        YouTube.search(query, filter).map { r ->
            SearchRanking.results(query, r.items.mapNotNull(::toItem), { it.title }, { "${it.title} ${it.subtitle.orEmpty()}" })
        }

    /**
     * A collection page. A playlist (Liked Music included) is followed to its last page:
     * [onUpdate] gets the page as each batch of songs arrives, so the list grows on screen
     * instead of stopping at YouTube's first hundred.
     */
    suspend fun collection(c: Item.Collection, onUpdate: (CollectionPage) -> Unit = {}): Result<CollectionPage> = when (c.kind) {
        Item.Kind.Album -> YouTube.album(c.id).map { p ->
            CollectionPage(
                title = p.album.title,
                subtitle = listOfNotNull(names(p.album.artists.orEmpty().map { it.name }).ifBlank { null }, p.album.year?.toString(), "${p.songs.size} songs").joinToString(" · "),
                artUrl = p.album.thumbnail ?: c.artUrl,
                round = false,
                // Album tracks often come without art; the album's cover stands in
                songs = p.songs.map { s -> s.toTrack().let { if (it.artUrl == null) it.copy(artUrl = p.album.thumbnail) else it } },
            )
        }
        Item.Kind.Playlist -> runCatching {
            val p = YouTube.playlist(c.id).getOrThrow()
            var token = p.songsContinuation ?: p.continuation
            var anonymous = false
            // The owner's view of a playlist with voting on stops at 100 songs with no next page,
            // while the signed-out view pages normally (desktop issue #20)
            if (token == null && p.songs.size >= 100) {
                YouTube.playlist(c.id, anonymous = true).getOrNull()?.let { a -> a.songsContinuation ?: a.continuation }?.let { token = it; anonymous = true }
            }
            fun page(songs: List<SongItem>, more: Boolean) = CollectionPage(
                title = p.playlist.title,
                subtitle = listOfNotNull(p.playlist.author?.name, "${songs.size}${if (more) "+" else ""} songs").joinToString(" · "),
                artUrl = p.playlist.thumbnail?.ifBlank { null } ?: c.artUrl,
                round = false,
                songs = songs.map { it.toTrack() },
                loadingMore = more,
                editable = p.playlist.isEditable,
            )
            val all = Paging.all(
                ListPage(p.songs, token), maxPages = MAX_PLAYLIST_PAGES,
                fetch = { t -> YouTube.playlistContinuation(t, anonymous).getOrNull()?.let { ListPage(it.songs, it.continuation) } },
                onProgress = { songs, more -> onUpdate(page(songs, more)) },
            )
            page(all.items, false).copy(complete = all.complete)
        }
        Item.Kind.Artist -> YouTube.artist(c.id).map { p ->
            // The first section of songs is the artist's top songs; every other section (albums,
            // singles, videos, playlists, fans also like) becomes a shelf under them
            val songSection = p.sections.firstOrNull { s -> s.items.isNotEmpty() && s.items.all { it is SongItem } }
            CollectionPage(
                title = p.artist.title,
                subtitle = listOfNotNull("Artist", p.monthlyListenerCount ?: p.subscriberCountText).joinToString(" · "),
                artUrl = p.artist.thumbnail ?: c.artUrl,
                round = true,
                songs = songSection?.items.orEmpty().filterIsInstance<SongItem>().map { it.toTrack() },
                shelves = p.sections.filter { it !== songSection }.mapNotNull { s ->
                    s.items.mapNotNull(::toItem).takeIf { it.isNotEmpty() }?.let { Shelf(s.title, it) }
                },
                songsTitle = songSection?.title,
            )
        }
    }

    suspend fun libraryPlaylists(): Result<List<Item>> = library("FEmusic_liked_playlists")

    /** What YouTube would complete a half-typed search to. */
    suspend fun suggestions(query: String): Result<List<String>> =
        YouTube.searchSuggestions(query).map { SearchRanking.suggestions(query, it.queries) }

    /** A library tab by its browse id (liked playlists, saved albums, followed artists), every page. */
    suspend fun library(browseId: String): Result<List<Item>> = runCatching {
        val first = YouTube.library(browseId).getOrThrow()
        Paging.all(
            ListPage(first.items, first.continuation), maxPages = 60,
            fetch = { t -> YouTube.libraryContinuation(t).getOrNull()?.let { ListPage(it.items, it.continuation) } },
        ).items.mapNotNull(::toItem)
    }

    // The last answer per screen, so a tab switch or Back shows it in the first frame (and the
    // list's saved scroll position has rows to land on) instead of a skeleton and a refetch.
    // ponytail: LRU of 40 screens in memory; a disk cache is the next step if cold starts drag
    private val memo = object : LinkedHashMap<String, Pair<Long, Any>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, Any>>) = size > 40
    }

    @Suppress("UNCHECKED_CAST")
    @Synchronized
    fun <T> cached(key: String, maxAgeMs: Long = Long.MAX_VALUE): T? =
        memo[key]?.takeIf { System.currentTimeMillis() - it.first < maxAgeMs }?.second as T?

    @Synchronized
    fun keep(key: String, value: Any) { memo[key] = System.currentTimeMillis() to value }

    /** Another account (or none) sees other music: called on sign-in and sign-out. */
    @Synchronized
    fun forget() = memo.clear()

    /** About 20,000 songs: far past any real playlist, short of looping forever. */
    private const val MAX_PLAYLIST_PAGES = 200

    val likedMusic = Item.Collection(Item.Kind.Playlist, "LM", "Liked Music", "Your likes", null)
}
