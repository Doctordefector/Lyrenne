# The Lyrenne look (2026 facelift)

One visual language for Lyrenne on Android and iPad (and later desktop). Written as a spec: an
engineer or agent should be able to build any screen from this file alone. Values are in dp/pt
(1 dp = 1 pt). Where a platform needs a different API, the mapping table at the end says which.

## What we are going for

YouTube Music (2026) splits its player: cover on top, up-next queue below, lyrics demoted to the
background. Spotify (2026) put line-by-line lyrics under the cover. Both treat lyrics as a side
dish. **Lyrenne leads with lyrics and lets the cover colour the whole room.** That, plus the bronze,
is what should make a screenshot recognisable as Lyrenne from across a room.

**Familiar first.** Lyrenne must feel instantly comfortable to anyone who has used a music app:
the structure (bottom tabs, mini player, swipe-up player, shelves of covers, standard gestures
and touch sizes) follows the conventions people already know. What makes it Lyrenne is the
surface, not unusual navigation: colour, type, the lyrics-first player and the cover-tinted room.
If a choice makes the app stand out but slower or stranger to use, the familiar choice wins.

Five rules decide every argument:

1. **Lyrics are the hero.** The player shows live lyrics without a tap. Full-screen lyrics are one
   tap away and are the most polished screen in the app.
2. **The cover colours the room.** Player surfaces take their hues from the album art. Lyrenne
   decides the brightness, never the cover, so text is always legible.
3. **Bronze is the signature.** Warm near-black, a bronze fill, gold text. Never Spotify green,
   never YouTube red, never Material purple.
4. **Quiet chrome, loud content.** No outlines, almost no dividers, big type, generous space. Cards
   are separated by tone, not by borders.
5. **Motion means something.** Movement follows the music (backdrop, art breathing) and stops when
   the music stops. Nothing animates just to animate.

Do not copy: Spotify's or YouTube's logos, colours, fonts, icon shapes or exact layouts, and
nothing from Metrolist's Android app. Patterns (a mini player, a sheet, shelves) are common
property; their look is ours.

## Colour

### Base palette (dark, the default)

| Token | Hex | Use |
|---|---|---|
| `background` | `#121110` | Page |
| `surface` | `#181715` | Sheets |
| `surfaceContainerLow` | `#161513` | Bottom bar base |
| `surfaceContainer` | `#1D1B19` | Cards, tiles |
| `surfaceContainerHigh` | `#2A2622` | Search field, pressed cards |
| `surfaceContainerHighest` | `#332E29` | Slider track |
| `onSurface` | `#ECE8E2` | Primary text (14.7:1) |
| `onSurfaceVariant` | `#C7C0B6` | Secondary text |
| `bronze` | `#A37C43` | Fills only (logo ring, selected pill fill). Never text |
| `gold` (`primary`) | `#E3C089` | Accent text, icons, the Play button fill, progress |
| `onPrimary` | `#2A1B06` | Icon/text on gold |
| `primaryContainer` | `#4A3819` | Selected chip background |
| `outlineVariant` | `#3A3530` | The rare divider |
| `error` | `#F2B8B5` | Error text |

Light theme exists on desktop (Cyprus flag: copper ink `#9A4A00`, olive `#4E5B31`). Mobile ships
dark first; light is a later task and must re-check every contrast.

### Art tint (the "room colour")

Every player surface (mini player, Now Playing, lyrics card, collection headers, the Thor deck)
is tinted from the current cover:

1. Downscale the cover to 64x64. Skip pixels with saturation under 0.25 or value under 0.2
   (near-greys carry a faint hue that is not the cover's colour: a silver helmet reads blue).
   Build a 12-bin hue histogram, each remaining pixel weighted by saturation squared times value.
2. Take up to three hues: the top bin, then the next two bins at least 2 bins away from any chosen.
   No usable hue (a greyscale cover): use bronze's hue, 36 degrees.
3. **Keep the hue, replace saturation and brightness** (HSV):

| Surface | Saturation | Value |
|---|---|---|
| Mini player dock | 0.45 | 0.22 |
| Now Playing backdrop blobs | 0.45 to 0.75 | at most 0.36 |
| Lyrics card | 0.40 | 0.30 |
| Collection header gradient top | 0.50 | 0.34, fading to `background` over 360 dp |

4. Text on any tinted surface is `onSurface` `#ECE8E2`; dim text is the same at 60% alpha. With
   value capped at 0.36 this stays at or above 4.5:1. Never put gold text on a tinted surface
   bluer than 200 degrees without checking contrast.
5. Colour changes between songs cross-fade over 600 ms.

### The page glow and glass

The room colour does not stop at the player. One soft glow in the playing cover's hues lies behind the whole app, and
everything over it is thin glass.

- **Glow:** three wide radial lights (the backdrop blobs' colours) on slow paths, at most 40% over `background`: a tint in the room, not a light show (74% was tried and was too much). No blur, no
  bitmap. Nothing playing yet: bronze's hue.
- **Glass:** cards, pills, fields and the rail are their usual container colour at 45%. No outline.
- **Floating glass** (player card, tab bar) sits over scrolling lists, so it must not be see-through: it paints `background`,
  then the same glow again at its own place in the window, then its tint at 45% and a 2.5% white sheen from the top. Never a live blur.
- **It moves with the music:** loudness, measured against the song's own recent average (`LevelFollower`), swells the light's
  strength and reach and speeds its drift. Unknown loudness: one slow breath every 8 s.
- **What it may cost:** 15 frames a second behind pages, 30 in the player, on one shared grid with the seek bar and lyrics. None while
  paused, off screen, behind the open player, in battery saver / Low Power Mode, with animations off, on a low-memory phone, or
  on a PC without a graphics card.
- **Text on it stays at 4.5:1 for every hue** (`GlowContrastTest` on desktop and Android). Dim text on floating glass is 80%, not 60%.

## Type

**Plus Jakarta Sans** (SIL Open Font License, bundled, not downloaded at runtime), variable weight.
Warm, modern, readable at lyric sizes, and not what either big app uses.

| Role | Size / line | Weight | Tracking |
|---|---|---|---|
| Display (Home greeting) | 34 / 40 | 800 | -0.5 |
| Headline (screen and collection titles) | 28 / 34 | 800 | -0.4 |
| Player title | 24 / 30 | 700 | -0.3 |
| Section title (shelves) | 20 / 26 | 700 | -0.2 |
| Title M (rows, tiles) | 16 / 22 | 600 | 0 |
| Body | 15 / 22 | 400 | 0 |
| Secondary (artists, meta) | 14 / 20 | 500 | 0, `onSurfaceVariant` |
| Label (pills, times) | 12 / 16 | 600 | +0.2 |
| **Lyrics, phone** | 28 / 35 | 800 | -0.3 |
| **Lyrics, tablet / iPad** | 36 / 45 | 800 | -0.4 |
| Lyrics card (in player) | 20 / 26 | 800 | -0.2 |
| Romanization under a line | 60% of the line | 500 italic | 0 |

Numbers in times use tabular figures.

## Shape, depth, spacing

- Radii: 6 (small art in rows), 12 (tiles, cards, large art), 20 (mini player dock, sheets, lyrics
  card), 28 (search field), full (Play button, artist avatars, pills).
- Large art gets one shadow: blur 24, y offset 12, black at 35%. Nothing else casts a shadow.
- 4-point grid. Screen gutter 20. Gap between shelf tiles 14. Gap between sections 28. Row height
  60 (art 48). Tile width on phones 156.
- Minimum touch target 48 (56 on the handheld deck).

## Icons

Rounded, filled when active, outlined when idle. Android: Material Symbols Rounded. iPad: SF
Symbols `.fill` variants. 24 default, 28 in the mini player, 32 for transport, 36 inside the Play
button.

## Motion

| Thing | How |
|---|---|
| Now Playing open/close | Sheet slides from the mini player, spring (damping ratio 0.85, medium stiffness). Drag down to dismiss, velocity aware |
| Backdrop | 3 soft blobs of the art hues drifting slowly (one loop ~40 s), drawn at 30 fps max. Paused while the music is paused or the screen is hidden |
| Art | Scales to 0.94 when paused, 1.0 when playing, 400 ms ease. Cross-fades on song change, 300 ms |
| Lyrics scroll | Current line held at one third of the height, spring scroll |
| Colour | Every art-tint change cross-fades 600 ms |
| Reduced motion | Backdrop becomes a static two-stop gradient; no art scale; scroll jumps |

## Navigation shell

**Phone portrait:** bottom bar with three tabs: **Home, Search, Library**. Height 64, background
floating glass (above), no top border, labels always shown, selected icon
filled in gold with a `primaryContainer` pill behind it.

**Mini player dock:** floats 8 above the bar, inset 8 from the screen edges, height 64, radius 20,
art-tinted. Contents: art 44 (radius 6), title (Title M) over artist (Secondary), Play/Pause and
Next on the right. A 2-dp gold progress hairline runs along the bottom edge inside the radius.
Tap opens Now Playing; swipe left/right skips; swipe up opens Now Playing. Swipe down folds it, down again closes the song. In Now Playing: cover left/right changes songs, down leaves.

**Unfolded foldable:** the phone's pages and bottom bar on the left half, Now Playing as a permanent
pane on the right, split at the hinge. Half folded on a table: Now Playing full screen, lyrics
above the hinge, controls below, nothing drawn across it.

**Wide (landscape handheld, tablet, iPad):** a slim navigation rail on the left
(72 wide) replaces the bottom bar, and Now Playing becomes a permanent right pane at 40% width
from 840 dp. From 1200 dp the queue is a third column.

## Screens

### Now Playing (phone)

Top to bottom, over the art-tint backdrop:

1. Top bar: chevron-down (close), centered "Playing from" plus the source (album, playlist,
   "Search"), overflow menu.
2. Cover: square, width = screen width - 56, radius 12, the art shadow. Breathes with play/pause.
3. Title row: title (Player title, one line, marquee if long) over artist (Secondary, 70% alpha);
   like button on the right.
4. Seek: 4-dp track in white at 20%, played part in `#ECE8E2`; the thumb appears only while
   touched; elapsed and remaining times under the ends (Label, tabular).
5. Transport: shuffle, previous, **Play** (72 circle, gold fill, dark icon), next, repeat. Active
   shuffle/repeat are gold with a small dot under them.
6. **Lyrics card** (radius 20, art-tinted): label "Lyrics" plus an expand icon, then four live lines
   in Lyrics card type, the current one full white, the rest 50%. Tap expands to full lyrics.
   No synced lyrics: the card shows plain lyrics' first lines; none at all: the card hides.
7. **Up next card** (radius 20, `surfaceContainer` at 60% over the backdrop): the next three songs
   as compact rows, "Queue" opens the full queue sheet.

The content scrolls as one column; the cover shrinks and fades as the cards come up.

### Full-screen lyrics (the hero screen)

- The cover shrinks into a 56 thumbnail in the top bar next to title and artist (a shared-element
  move from the player).
- Lyrics fill the screen in Lyrics type, left aligned, 28 side gutter.
- **Karaoke fill** when the provider has word timing: the current line is drawn dim, then again
  in full white clipped to the sung part, with a soft 12-dp gradient edge inside the word being
  sung. Without word timing the whole line lights at once.
- Past lines 40%, upcoming lines 60%, background vocals at 70% size under their line.
- Touching or scrolling pauses auto-follow; after 4 s idle, or a tap on a "Back to now" pill, it
  springs back. Tap a line to seek there.
- Bottom: a compact transport row (previous, Play 56, next) and the seek hairline.

### Home

- Header: time-of-day greeting in Display ("Good evening"), the account avatar (32, circle) on the
  right. Signed out, the avatar is a "Sign in" text button in gold.
- Mood chips from YouTube's home feed as a horizontal row of pills (`surfaceContainer`; selected
  `primaryContainer` with gold text).
- **First section as a quick grid:** 2 columns x 4 rows of compact tiles, each art 52 (radius 6
  on the left side) plus a two-line title on `surfaceContainer`, radius 12, height 60. Tapping a
  song plays it with its shelf as the queue.
- Every other section is a shelf: section title (Section title type, with "More" in gold on the
  right when there is a link), horizontal tiles 156 wide: art 156x156 radius 12 (circle for
  artists), title up to two lines (Title M), subtitle one line (Secondary).
- Pull to refresh. While loading: skeleton tiles, a slow shimmer in `surfaceContainerHigh`.

### Collection (album / playlist / artist)

- Art-tint gradient header fading into the page over 360.
- Art 220 centered (artists: circle), title in Headline, a meta line (artist, year, song count,
  length), then an action row: **Play** (56 gold circle), Shuffle, Download, overflow.
- Track rows 60: number or art, title, artist, duration, overflow. The playing row shows an
  animated three-bar equalizer in gold instead of its number.
- A top bar fades in with the title once the header scrolls away.

### Search

- Pinned search field: radius 28, `surfaceContainerHigh`, no outline, magnifier on the left,
  placeholder "Songs, artists, lyrics you half remember".
- Filter pills under it: Songs, Albums, Artists, Playlists.
- Idle: recent searches as pills, then a grid of "browse" tiles (moods/genres from YouTube) with
  art-tint backgrounds, 2 columns, height 96, radius 12, title bottom-left in Title M.
- Results use the same rows and tiles as everywhere else.

### Library

- Three pills, like the desktop: **Liked, Playlists, Downloads** (more behind "More").
- Signed out: one hero card (radius 20, bronze-tinted) explaining that sign-in brings your
  library and playback, with a gold "Sign in" button.

## Hardware surfaces inherit the look

- **Second screen deck (AYN Thor bottom screen, 1240x1080):** art-tint background, lyrics in
  Lyrics card type at 22, Pad buttons 72 with the gold Play. Big targets, no small text under 14.
- **Glyph lights:** no UI colour, but the Glyph settings screen uses the same cards and pills.
- **Live Update / status bar lyrics:** system styled; only the text content is ours.

## Platform mapping

| Spec | Android (Jetpack Compose) | iPad (SwiftUI) |
|---|---|---|
| Tokens | `ui/theme/LyrenneTheme.kt` colour scheme + `LyrenneTokens` | `Theme.swift`: `Color` extensions + a `LyrenneTokens` enum |
| Font | `res/font/plus_jakarta_sans.ttf`, `FontVariation.weight` | Bundle the TTF, `UIAppFonts` in Info.plist, `Font.custom("PlusJakartaSans", size:).weight()` |
| Art tint | Coil bitmap, 64x64 histogram (own code) | `CGImage` downsample + same histogram (own code, same numbers) |
| Backdrop | `Canvas` + `withFrameNanos`, 30 fps cap | `TimelineView(.animation(minimumInterval: 1/30))` + `Canvas` |
| Sheet | `AnimatedVisibility` + `draggable` / `AnchoredDraggable` | `.fullScreenCover` or custom `matchedGeometryEffect` overlay |
| Shared art move | `SharedTransitionLayout` | `matchedGeometryEffect` |
| Karaoke clip | draw text twice, `clipRect` | `Text` twice, `.mask` with a gradient rectangle |
| Icons | Material Symbols Rounded | SF Symbols `.fill` |
| Wide layout | `BoxWithConstraints` at 840 / 1200 | `horizontalSizeClass == .regular`, `GeometryReader` widths |
| Reduced motion | `Settings.Global.ANIMATOR_DURATION_SCALE == 0` | `@Environment(\.accessibilityReduceMotion)` |
