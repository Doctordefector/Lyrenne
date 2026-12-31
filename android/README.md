# Lyrenne for Android

Lyrenne's own Android app. Not a Metrolist fork: no code, screens, layout or strings from
upstream's `app/`. It shares only what the desktop already shares (the UI-less innertube, lrclib,
kugou and betterlyrics modules) plus Lyrenne's own desktop code, file by file
(`syncSharedSources` in `build.gradle.kts`; today `LyricsParser`, `LyricsSource`, `LyricsCache`, `KoreanRomanizer` and `SearchRanking`). Same palette as the
desktop: bronze on warm near-black.

The pitch: **the music app for weird hardware.** Phones with lights on the back, handhelds with two
screens, foldables, e-ink. Mainstream players ignore all of it.

## Build

```
# once: Android SDK (platform 36, build-tools 36.0.0), and a local.properties with sdk.dir
./gradlew :android:fetchGlyphSdk      # optional: Nothing's Glyph SDK (not committed, see below)
./gradlew :android:assembleDebug      # android/build/outputs/apk/debug/android-debug.apk
./gradlew :android:testDebugUnitTest
```

The module is opt-in (`settings.gradle.kts`): it is included only when `local.properties` names an
SDK or `LYRENNE_ANDROID=1`. GitHub runners all set `ANDROID_HOME`, and the desktop workflows must
configure exactly as before.

## What is built (0.1.0)

| Piece | Where |
|---|---|
| Playback: Media3 ExoPlayer in a MediaSessionService, streams resolved lazily per item (`lyrenne://song/<id>`), same client chain and one-byte check as the desktop | `playback/` |
| One shared player state for every surface (phone, second screen, lights) | `PlayerHub` |
| Search and play, sign in through a WebView (cookie kept in plain text, the desktop's rule) | `MainActivity`, `auth/` |
| Synced lyrics, tap a line to seek. Sources, picker, cache and parser are the desktop's; each source can be switched off, and a button in full-screen lyrics looks a song up again | `lyrics/`, `ui/Surfaces.kt` |
| Wide layout (landscape handheld, tablet, open foldable): search beside a lyrics deck | `MainActivity` |
| **Second screen**: the deck on a handheld's other display, as a non-focusable Presentation so the game keeps the controller; Activity fallback when the display is taken | `screens/` |
| **Bottom-screen deck**: pages for lyrics, a big control pad with Lyrenne's own volume (the Thor's bottom-screen gain ignores the volume keys), the queue and a visualizer, under a slim now-playing header. Opens by itself when playback starts on a dual-screen handheld (`deckAutoOpen`, Android 12+, from the service, never an activity launch), and follows the display away and back | `screens/deck/` |
| **Stage on a bigger extra screen**: Pocket DS, Retroid Duo and the add-on make the small bottom screen main, so their top screen gets cover, lyric line and visualizer instead of the deck (`screenRoleFor`) | `screens/deck/` |
| **No audio focus on dual-screen handhelds**, so the game's sound keeps playing | `PlaybackService` |
| **Glyph light show**: on strip phones three lights, one per kind of sound. **Words** blinks on each sung word (on the word itself when the lyrics are word-timed), **beat** on the pulse a listener taps along to, drums or not (tempo and phase followed live, carried through bars where the drums drop out), **notes** on instrument notes. A small sound classifier trained on separated stems of real songs tells voice, drum and note apart; it listens to the audio before it plays, synced to the audible clock, and runs only while a Glyph reader is on. Phone (3) matrix shows the cover breathing with the beat inside a progress ring. 30 fps, released on pause so Nothing OS gets its lights back | `glyph/GlyphKeys.kt`, `glyph/BeatTracker.kt`, `audio/SoundClasses.kt`, `tools/glyph-eval/`, `src/nothing/` |
| **The glow**: the playing cover's colours behind every page, swelling with the music; cards are thin glass, the player card and tab bar draw the glow again inside themselves so lists never show through. Loudness is a peak per 33 ms from the audio tap (no FFT, no classifier). 15 frames a second behind pages, 30 in the player, on one grid with the seek bar and lyrics (`pacedFrame`), which used to run at the screen's full rate; still in battery saver, with animations off and on low-memory phones | `ui/components/Glow.kt`, `audio/LevelFollower.kt` |
| **Audio tap**: our own decoded PCM through a TeeAudioProcessor into a 2048-point FFT every 512 samples: spectral flux in a kick band and a snare/hat band (onsets, not loudness), a centre-panned voice-band measure (mid minus side, 300 Hz to 3.4 kHz against the rest), band levels for the visualizer. Latency compensated, no microphone permission | `audio/AudioTap.kt`, `audio/Spectrum.kt` |
| **Glyph Toy** (Phone (3), Phone (4a) Pro): "Lyrenne" in the Glyph Button carousel, cover pulsing in a progress ring, long-press for next, a still note and ring on the always-on display. Its manifest entry is merged only when the SDK is present | `glyph/GlyphToy.kt`, `src/nothing/` |
| **Instant skips**: the next song's stream is found while this one plays and its first seconds buffered; found streams are kept until near expiry (desktop issue #37) | `playback/StreamUrls.kt`, `PlaybackService.lookUpNext` |
| **Update banner** on Home when a new version is out, put off for three days by its cross | `update/UpdateBanner.kt` |
| **Live lyrics** (Android 16, opt-in `liveLyrics`): the sung line as a promoted ongoing notification, reposted only when the line changes | `surfaces/LiveLyrics.kt` |
| **Status-bar lyrics on rooted phones** (opt-in `statusBarLyrics`): the song with word timing to Lyricon's provider SDK | `surfaces/StatusBarLyrics.kt` |
| **Quick Settings tile**: play/pause, song as subtitle, long-press opens Lyrenne | `surfaces/PlaybackTileService.kt` |
| **Downloads**: a download button on every album and playlist and in every song's menu; a queue on disk (`downloads.json`) that survives a reboot, partial files named by byte count so a resume can only ever continue the same stream, ranged 4 MB chunks, two at a time, three retries then Retry; a foreground service while it drains; files in app-specific storage. The player prefers the file wherever the song is queued, online or not (desktop `mediaFor`). Library, Downloads: progress, cancel, retry, play all | `download/`, `ui/screens/DownloadsTab.kt` |
| **Song menu** on every song row, tile and queue row (the ⋮ or a long press): play next, add to queue, start radio, like, download, add to playlist (or a new one), share | `ui/components/SongMenu.kt` |
| **Queue screen**: the song playing and everything still to come; drag to reorder, remove, clear; autoplay's picks under their own heading | `ui/player/QueueScreen.kt` |
| **Queue rules** (desktop "Autoplay"): shuffle takes the whole list, songs before the playing one too, and off puts it back in order; a list started while still loading gets the rest, repeat (kept across restarts), add to queue goes in front of autoplay's picks, Start radio, autoplay when the queue runs out (off until switched on, Repeat All holds it back only on a chosen list) | `playback/PlayerHub.kt`, `playback/QueueRules.kt` |
| **Playlist covers**: ⋮ on the listener's own playlists, Change cover / Remove cover. The system photo picker (no permission), a crop square, then YouTube, so every device shows it; YouTube first, shown here once it took it (desktop `PlaylistCovers`) | `library/PlaylistCovers.kt`, `art/CoverCrop.kt`, `ui/components/PlaylistCoverMenu.kt` |
| **Likes**: the heart on the player and in the menu; kept on the phone and pushed to YouTube on the listener's tap (desktop `YouTubeWrites` rule: never rolled back), learned from Liked Music when it loads | `library/Likes.kt` |
| **Sleep timer and speed** in the player's ⋮ (15 min to 1 h 30, end of song; 0.5x to 2x) | `ui/player/PlayerMenu.kt` |
| **Search suggestions and history**: completions while typing, recent searches remembered (hold one to forget it, Clear, or pause history in Settings) | `ui/screens/Screens.kt`, `library/SearchHistory.kt` |
| **Artist pages**: top songs, then every other section (albums, singles, videos, playlists, fans also like) as shelves | `ui/Catalog.kt` |
| **Lyrics timing** per song (a quarter second at a time, "0.5 s earlier"), applied where lyrics are published so the deck, Live Update and status bar follow; **romanized lyrics** under Korean, Cyrillic, Greek, Chinese and other lines | `lyrics/LyricsOffsets.kt`, `lyrics/Romanizer.kt` |
| **Unfolded foldables** (Honor Magic V6 and friends): pages and tabs on the left half, Now Playing always on the right, split at the hinge Android reports. The hinge is also what tells them from a Thor's bottom screen, nearly the same size. Pages are moved, not rebuilt, when the layout changes, so folding mid-search loses nothing | `ui/AppShell.kt`, `hardware/Posture.kt` |
| **Half-fold mode**: stood on a table like a laptop, Now Playing opens with lyrics (or the queue) above the hinge and controls below; opening it flat goes back | `ui/player/TabletopPlayer.kt` |

Verified on an Android 15 emulator with a simulated 1240x1080 second display (the Thor's bottom
screen size, `adb shell settings put global overlay_display_devices "1240x1080/240"`): search,
lyrics, the deck on the second display, the refused-stream message. **Not verified:** signed-in
playback (signed out, YouTube's CDN answers 403 from this network, the same as on desktop), and
anything on a real Thor, Nothing phone or foldable.

Foldables were checked on an emulator with the Magic V6's inner screen (2172x2352 at 480 dpi). The
Android 15 image reports its hinge without a state, so set it by hand:
`adb shell settings put global display_features "fold-[1086,0,1086,2352]-half-opened"` (or `-flat`),
and `adb shell wm user-rotation lock 1` to turn the hinge across the window.

Android can do one thing the desktop cannot: generate PoTokens with BotGuard in a WebView. That
would let the web clients play signed out. Worth doing once sign-in is proven.

## Feature parity (2026-11-29)

Compared against MetroList's Android app (`app/`, read for what it offers, never for how it looks)
and the Lyrenne desktop app (root `CLAUDE.md`). Built in this round, in this order: downloads,
song menu, queue screen, shuffle and repeat, likes, sleep timer, speed, autoplay and Start radio,
search suggestions and history, artist sections, lyrics timing, romanization (table above).

### Still missing, ranked (most wanted first)
1. **Local library database.** Today Library reads YouTube live: no offline browsing of likes,
   albums or playlists unless downloaded, no sort, filter or search inside the library, and Liked
   Music shows its first page only. A Room (or SQLDelight, to share desktop's `Lyrenne.sq`) store
   synced like the desktop's `LibrarySync` would unlock most of the rows below.
2. **Listening history and stats.** No local play log yet, so no Recently played, no stats, no
   Rewind, and Mix sees only YouTube's history. The desktop's `Event` table and `RewindCalculator`
   are the model.
3. **Go to album / artist from a song.** `Track` carries no album or artist ids, so the menu and
   the player cannot link to them. Needs the ids carried through `Catalog.toTrack`.
4. **Playlist editing**: remove a song, reorder, rename, delete, create from Library; save an
   album; follow an artist. The innertube calls exist (`removeFromPlaylist` needs `setVideoId`).
5. **Scrobbling and play reporting**: Last.fm, ListenBrainz (the desktop's queue-on-disk rules),
   and the opt-in, capped report of plays to YouTube (desktop "Counting plays on YouTube").
6. **Audio extras**: loudness normalization, skip silence, crossfade, SponsorBlock (off by
   default), AutoEQ profiles into the equalizer.
7. **Explore**: new releases, charts, moods and genres; podcasts.
8. **Music recognition** (the UI-less `shazamkit` module; needs the microphone permission).
9. **Downloads, round two**: Wi-Fi only, quality choice, a storage location choice, download a
   whole artist, auto-download liked songs.
10. **Settings parity**: hide explicit, content region and language, proxy, backup and restore,
    the desktop's MetroList import (Move in), several accounts.
11. **Lyrics, round two**: Japanese kanji readings (needs a dictionary, about 45 MB on desktop),
    manual lyrics search and editing.
12. **Listen Together** and **Lyrenne Link** (phone remote for the PC, OBS overlay from the phone).
13. **Home-screen widget**, Android Auto (a browse tree in the MediaLibraryService).

### Not verified in this round
Signed-out YouTube refuses streams from this network, so on the emulator nothing could be heard
and no download could finish: the first chunk arrived, then the CDN answered 403, exactly as
playback does. Verified on the emulator: suggestions, results with the menu, the menu itself, a
download entering the queue, surviving an app restart, cancel; Now Playing with shuffle, repeat,
the heart and the ⋮ sheet; the queue screen's drag, remove and autoplay heading; romanized
Korean lyrics. Not verified at all: a finished download playing offline, a like or an
add-to-playlist reaching YouTube, autoplay appending (needs a song that plays to its end), the
Glyph lights on a real Nothing phone (unit tested with synthetic audio, and scored offline on 11 real songs, see
`tools/glyph-eval/README.md`).

## Can we build the ideas? (researched 2026-11-29)

### AYN Thor bottom screen: yes, with standard APIs
- The bottom screen (3.92", 1240x1080) is an ordinary secondary display with `FLAG_PRESENTATION`
  ("Screen-2", id 4 today; match by name and flags, never id). Android 13. No AYN SDK exists.
- Emulators (Azahar, melonDS) use exactly what we use: a `Presentation` with
  `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL`. The Thor runs per-display focus, so a normal
  Activity on the bottom screen steals the gamepad when touched; the Presentation does not.
- Users can already pin any app to a screen (long-press, Screen Launch), so Lyrenne on the bottom
  screen works even without our code. Our extra: game on top keeps focus, sound and controller.
- Known Thor quirks to handle:
  - **Separate bottom-screen volume.** AYN applies its own gain (`secondary_screen_volume_level`,
    0 to 15) to apps shown on the bottom screen; the volume keys do not change it. Needs a
    Lyrenne volume slider on the deck, or Shizuku to link it.
  - **Audio focus**: a music app on the bottom screen silences the game. Handled (no focus on
    dual-screen handhelds).
  - One presentation per display: if an emulator owns the bottom screen, we fall back.
- Same code covers the AYANEO Pocket DS, Retroid Pocket Duo and the Retroid dual-screen add-on.
  Note the Pocket DS and the add-on make the *bottom* screen primary, so "other screen" is the top.

### Nothing Glyphs: yes, better than expected
- Glyph Developer Kit 2.0 is one AAR for strips and matrix. **No API key needed on Android 16+**
  (Nothing OS 4); `NothingKey=test` stays in the manifest as recommended.
- `setFrameColors(int[])` sets every zone's brightness (0 to 4095), no throttle (one dev measured
  ~2000 updates/s). Real audio-reactive lighting at 30 to 60 fps works.
- Phone (3) matrix 25x25 (and Phone (4a) Pro 13x13): `setAppMatrixFrame` from a normal app, or a
  **Glyph Toy** (a service the user picks with the Glyph Button; long-press and AOD events).
- Our edge over Nothing's own visualiser: it uses Android's Visualizer (8-bit, ~20 fps, "feels
  random"); we read our own full-quality audio, and since we have the track we can even
  precompute it so the same song always lights the same way.
- **License caveat (needs your call):** Nothing's SDK license bans commercial use without
  permission and bans redistributing the AAR. Lyrenne is free, and the AAR is fetched at build
  time, never committed. But GPL-3 plus a proprietary AAR inside the APK is a grey area. Options:
  ship it as is (what other GPL apps like ViMusic do), ask GDKsupport@nothing.tech, or keep the
  Glyph build a separate download.

### Game on top, music on the bottom: yes
That is the Presentation above plus the audio-focus rule. Ideas for the bottom screen while
gaming: lyrics, a big skip/like pad, a queue you can thumb through, a visualiser, "what is this
song" recognition, a sleep timer for late sessions.

## Ambitious extras worth doing (ranked by wow per effort)
1. **Lyrics as a Live Update** (Android 16+): the current line on the lock screen and as a status
   bar chip. Media notifications are excluded from Live Updates and Play policy discourages this,
   so mainstream apps cannot. We are not on Play. Small.
2. **Status bar lyrics on rooted phones**: Lyricon provider SDK, SuperLyricApi, Lyric Getter. One
   integration reaches every LSPosed status-bar-lyrics module. Small.
3. **Foldable tabletop mode**: built, see the table above.
4. **Lyrics over games without a second screen**: picture-in-picture lyrics window (no
   permission) and a quick-settings tile to toggle it. Small to medium.
5. **Full gamepad / D-pad navigation**: every handheld, plus Google TV, keyboard phones (Clicks
   Communicator), car rotary knobs. Medium, and it unlocks a lot.
6. **Galaxy Z Flip cover-screen lyrics widget** (`display="sub_screen"`). Small to medium.
7. **E-ink mode** (Boox, Bigme, Mudita Kompakt): black on white, no animation, lyrics that step
   line by line. Small to medium.
8. **Glyph Toy for Phone (3)**: "Lyrenne" in the Glyph Button carousel; cover art, scrolling
   title, long-press to skip, AOD now-playing icon. Small, on top of what exists.
9. **Quest / Galaxy XR panel**: no Play services dependency, device-code login, pairs with
   Lyrenne VR. Small.
10. **Lyrenne Link from the phone**: the desktop's LAN remote and OBS overlay protocol, so the
    phone remotes the PC and the PC's overlay can show the phone's song. Medium.

Not worth it now: Android Automotive (Play only), Xiaomi HyperIsland (needs Xiaomi approval),
Wear OS app (system media controls already reach the watch), bit-perfect USB (YouTube audio is
lossy anyway), Chromecast (needs Play services).

**Heads-up on distribution:** Google's developer verification goes global in January 2027.
Unverified apps still install through a slower "advanced flow" or ADB; F-Droid leans on
reproducible builds. Worth registering as a developer early, or planning F-Droid properly.

## Roadmap
1. **Playable daily driver**: Home feed, queue screen, downloads and settings are in; library
   sync and the desktop's five-provider lyrics chain (move `LyricsManager` into the shared list)
   are next (see Feature parity).
2. **Hardware wave 1** (on real devices): Thor deck with its own volume slider and big buttons,
   Glyph Toy, foldable layouts, Live Update lyrics.
3. **Shared core**: once more than a handful of desktop files are shared, move them into a
   `core` module both apps depend on (Listen Together, Mix, Rewind, Link protocol).
4. **Hardware wave 2**: gamepad navigation, PiP lyrics, cover-screen widget, e-ink, XR.
