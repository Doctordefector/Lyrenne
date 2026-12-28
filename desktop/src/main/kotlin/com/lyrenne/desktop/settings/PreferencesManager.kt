package com.lyrenne.desktop.settings

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Properties

/**
 * Streaming quality. [bitrate] is the target the player picks the nearest stream to. YouTube
 * serves no 320 kbps audio: free accounts top out at Opus around 130 to 160 kbps, Premium adds
 * 256 kbps AAC. The labels used to promise 192/256/320 kbps, and a download (always the best
 * stream offered) measuring 128 kbps read as a bug (issue #26).
 */
enum class AudioQuality(val displayName: String, val bitrate: Int) {
    LOW("Standard (about 128 kbps)", 128),
    MEDIUM("High (about 160 kbps)", 192),
    HIGH("Higher (256 kbps with Premium)", 256),
    BEST("Best available", 320)
}

enum class ThemeMode {
    LIGHT, DARK, SYSTEM
}

enum class ProxyType {
    HTTP, SOCKS
}

enum class LibraryViewMode {
    LIST, GRID
}

enum class LyricsPosition {
    LEFT, CENTER, RIGHT
}

data class AppPreferences(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val audioQuality: AudioQuality = AudioQuality.HIGH,
    val skipSilence: Boolean = false,
    val normalizeAudio: Boolean = true,
    val persistQueue: Boolean = true,
    val showLyrics: Boolean = true,
    val cacheSize: Long = 500L * 1024 * 1024, // 500 MB default
    val downloadPath: String? = null,
    val discordRpcEnabled: Boolean = false,
    // Off by default: enabling it writes the only file Lyrenne puts outside its own folder.
    val windowsMediaAppName: Boolean = true,
    val lastFmEnabled: Boolean = false,
    val lastFmApiKey: String? = null,
    val lastFmSecret: String? = null,
    val lastFmSessionKey: String? = null,
    val lastFmUsername: String? = null,
    val notificationsEnabled: Boolean = true,
    val minimizeToTray: Boolean = true,
    /** Open in the taskbar instead of showing the window. */
    val startMinimized: Boolean = false,
    /** Show the round always-on-top player while the main window is minimized or in the tray. */
    val floatingPlayer: Boolean = false,
    /** Where the floating player was last left, in dp. Null until it has been moved. */
    val floatingPlayerX: Int? = null,
    val floatingPlayerY: Int? = null,
    // --- Game Mode ---
    /** Global hotkeys and the in-game overlay, stored under `gameMode.*` keys. */
    val gameMode: com.lyrenne.desktop.gamemode.GameModePrefs = com.lyrenne.desktop.gamemode.GameModePrefs(),
    val volume: Float = 1f,
    val isMuted: Boolean = false,
    val volumeBeforeMute: Float = 1f,
    // Equalizer
    val eqEnabled: Boolean = false,
    val eqPreset: String? = null, // null = custom
    val eqPreamp: Float = 12f,
    val eqBands: List<Float> = List(10) { 0f }, // 10-band gains in dB (-20 to +20)
    // Playback extras
    val playbackSpeed: Float = 1.0f,           // 0.25x - 3.0x
    /** VLC audio device id, empty for the system default (issue #25). */
    val audioOutputDevice: String = "",
    val crossfadeSec: Int = 0,                 // 0 = off, 1-12 seconds
    val autoplay: Boolean = true,              // queue similar songs when the queue runs out
    // Privacy
    val pauseListenHistory: Boolean = false,
    val reportPlaysToYouTube: Boolean = false, // add finished songs to the account's YouTube history
    val pauseSearchHistory: Boolean = false,
    // Content
    val contentCountry: String = "system",     // ISO 3166-1 alpha-2 or "system"
    val contentLanguage: String = "system",    // ISO 639-1 or "system"
    val hideExplicit: Boolean = false,
    val quickPicks: Boolean = true,            // show Quick picks section on home
    val homeRandomize: Boolean = false,        // shuffle home section order
    // Network proxy
    val proxyEnabled: Boolean = false,
    val proxyType: ProxyType = ProxyType.HTTP,
    val proxyHost: String = "",
    val proxyPort: Int = 8080,
    val proxyUsername: String = "",
    val proxyPassword: String = "",
    // Library
    val libraryViewMode: LibraryViewMode = LibraryViewMode.LIST,
    val libraryTab: String = "Liked",          // the Library tab last open (a LibraryTab name)
    val autoDownloadOnLike: Boolean = false,
    val checkUpdatesOnLaunch: Boolean = true,
    val autoSyncOnStartup: Boolean = true,
    // Lyrics display
    val lyricsTextSize: Float = 16f,           // sp, 12-32
    val lyricsPosition: LyricsPosition = LyricsPosition.LEFT,
    val lyricsClickToSeek: Boolean = true,
    val lyricsRomanize: Boolean = true,         // reading under lines in other scripts
    val lyricsSourcesOff: Set<String> = emptySet(), // LyricsSource names; kept as "off" so a new source starts on
    val lyricsFocus: Boolean = false,           // soften the lines not being sung
    val reduceMotion: Boolean = false,          // hold the glow, covers and bars still
    val dockSlots: String = "Lyrics,Queue",     // the two panel buttons pinned on the player dock (DockSlot names)
    // Car / USB export
    val carExportDualMono: Boolean = false,     // fold L+R together for tracks mastered on one side
    // One-off safety backup written before sync first deletes local library state
    val syncPruneBackupDone: Boolean = false,
    // First-run setup wizard. See the note in loadPreferences() about existing installs.
    val onboardingCompleted: Boolean = false,
    // --- Sound and scrobbling ---
    /** ListenBrainz user token; scrobbling is on while one is saved. */
    val listenBrainzToken: String? = null,
    val listenBrainzUsername: String? = null,
    /** Off by default: it asks a third party (sponsor.ajay.app) about what is playing. */
    val sponsorBlockEnabled: Boolean = false,
    /** SponsorBlock category names to skip. */
    val sponsorBlockCategories: Set<String> = setOf("music_offtopic", "sponsor", "selfpromo"),
    // --- Stage and Rewind ---
    val rewindReminders: Boolean = true,        // offer a Rewind when a year or a busy month closes
    val rewindPromptsSeen: Set<String> = emptySet(), // offers already made, e.g. "year-2026"
)

object PreferencesManager {
    private val _preferences = MutableStateFlow(AppPreferences())
    val preferences: StateFlow<AppPreferences> = _preferences.asStateFlow()

    private val prefsFile: File get() = com.lyrenne.desktop.AppPaths.preferencesFile

    /** See the read in [loadPreferences] for why this is not "windowsMediaAppName". */
    private const val WINDOWS_MEDIA_NAME_KEY = "windowsMediaShortcut"

    /** See the read in [loadPreferences] for why this is not "autoLoadRadio". */
    private const val AUTOPLAY_KEY = "autoplay"

    fun initialize() {
        loadPreferences()
    }

    private fun loadPreferences() {
        try {
            if (prefsFile.exists()) {
                val props = Properties()
                prefsFile.inputStream().use { props.load(it) }

                _preferences.value = AppPreferences(
                    themeMode = props.getProperty("themeMode")?.let {
                        try { ThemeMode.valueOf(it) } catch (_: Exception) { null }
                    } ?: ThemeMode.SYSTEM,
                    audioQuality = props.getProperty("audioQuality")?.let {
                        try { AudioQuality.valueOf(it) } catch (_: Exception) { null }
                    } ?: AudioQuality.HIGH,
                    skipSilence = props.getProperty("skipSilence")?.toBoolean() ?: false,
                    normalizeAudio = props.getProperty("normalizeAudio")?.toBoolean() ?: true,
                    persistQueue = props.getProperty("persistQueue")?.toBoolean() ?: true,
                    showLyrics = props.getProperty("showLyrics")?.toBoolean() ?: true,
                    cacheSize = props.getProperty("cacheSize")?.toLongOrNull() ?: (500L * 1024 * 1024),
                    downloadPath = props.getProperty("downloadPath"),
                    discordRpcEnabled = props.getProperty("discordRpcEnabled")?.toBoolean() ?: false,
                    // Read from a new key on purpose. 2.12.0 stored this under "windowsMediaAppName"
                    // with an off default that nearly nobody changed, so that key records the
                    // default rather than a choice; every 2.12.0 install would otherwise keep
                    // "Unknown app". Starting a fresh key turns it on once for everyone, and a
                    // choice made from here on is kept.
                    windowsMediaAppName = props.getProperty(WINDOWS_MEDIA_NAME_KEY)?.toBoolean() ?: true,
                    lastFmEnabled = props.getProperty("lastFmEnabled")?.toBoolean() ?: false,
                    lastFmApiKey = props.getProperty("lastFmApiKey"),
                    lastFmSecret = props.getProperty("lastFmSecret"),
                    lastFmSessionKey = props.getProperty("lastFmSessionKey"),
                    lastFmUsername = props.getProperty("lastFmUsername"),
                    notificationsEnabled = props.getProperty("notificationsEnabled")?.toBoolean() ?: true,
                    minimizeToTray = props.getProperty("minimizeToTray")?.toBoolean() ?: true,
                    startMinimized = props.getProperty("startMinimized")?.toBoolean() ?: false,
                    floatingPlayer = props.getProperty("floatingPlayer")?.toBoolean() ?: false,
                    floatingPlayerX = props.getProperty("floatingPlayerX")?.toIntOrNull(),
                    floatingPlayerY = props.getProperty("floatingPlayerY")?.toIntOrNull(),
                    // --- Game Mode ---
                    gameMode = com.lyrenne.desktop.gamemode.GameModePrefs.load(props),
                    volume = props.getProperty("volume")?.toFloatOrNull()?.coerceIn(0f, 1f) ?: 1f,
                    isMuted = props.getProperty("isMuted")?.toBoolean() ?: false,
                    volumeBeforeMute = props.getProperty("volumeBeforeMute")?.toFloatOrNull()?.coerceIn(0f, 1f) ?: 1f,
                    eqEnabled = props.getProperty("eqEnabled")?.toBoolean() ?: false,
                    eqPreset = props.getProperty("eqPreset"),
                    eqPreamp = props.getProperty("eqPreamp")?.toFloatOrNull()?.coerceIn(-20f, 20f) ?: 12f,
                    eqBands = props.getProperty("eqBands")?.split(",")
                        ?.mapNotNull { it.trim().toFloatOrNull()?.coerceIn(-20f, 20f) }
                        ?.takeIf { it.size == 10 } ?: List(10) { 0f },
                    playbackSpeed = props.getProperty("playbackSpeed")?.toFloatOrNull()?.coerceIn(0.25f, 3f) ?: 1f,
                    audioOutputDevice = props.getProperty("audioOutputDevice").orEmpty(),
                    crossfadeSec = props.getProperty("crossfadeSec")?.toIntOrNull()?.coerceIn(0, 12) ?: 0,
                    // A new key for the same reason as windowsMediaShortcut. Up to 2.13.0 this was
                    // "autoLoadRadio", off by default and written on every save, so that key holds
                    // the old default rather than anyone's choice. The setting also never worked
                    // for a song played on its own, which is most plays (issue #12).
                    autoplay = props.getProperty(AUTOPLAY_KEY)?.toBoolean() ?: true,
                    pauseListenHistory = props.getProperty("pauseListenHistory")?.toBoolean() ?: false,
                    reportPlaysToYouTube = props.getProperty("reportPlaysToYouTube")?.toBoolean() ?: false,
                    pauseSearchHistory = props.getProperty("pauseSearchHistory")?.toBoolean() ?: false,
                    contentCountry = props.getProperty("contentCountry") ?: "system",
                    contentLanguage = props.getProperty("contentLanguage") ?: "system",
                    hideExplicit = props.getProperty("hideExplicit")?.toBoolean() ?: false,
                    quickPicks = props.getProperty("quickPicks")?.toBoolean() ?: true,
                    homeRandomize = props.getProperty("homeRandomize")?.toBoolean() ?: false,
                    proxyEnabled = props.getProperty("proxyEnabled")?.toBoolean() ?: false,
                    proxyType = props.getProperty("proxyType")?.let {
                        try { ProxyType.valueOf(it) } catch (_: Exception) { null }
                    } ?: ProxyType.HTTP,
                    proxyHost = props.getProperty("proxyHost") ?: "",
                    proxyPort = props.getProperty("proxyPort")?.toIntOrNull()?.coerceIn(1, 65535) ?: 8080,
                    proxyUsername = props.getProperty("proxyUsername") ?: "",
                    proxyPassword = props.getProperty("proxyPassword") ?: "",
                    libraryViewMode = props.getProperty("libraryViewMode")?.let {
                        try { LibraryViewMode.valueOf(it) } catch (_: Exception) { null }
                    } ?: LibraryViewMode.LIST,
                    libraryTab = props.getProperty("libraryTab") ?: "Liked",
                    autoDownloadOnLike = props.getProperty("autoDownloadOnLike")?.toBoolean() ?: false,
                    checkUpdatesOnLaunch = props.getProperty("checkUpdatesOnLaunch")?.toBoolean() ?: true,
                    autoSyncOnStartup = props.getProperty("autoSyncOnStartup")?.toBoolean() ?: true,
                    lyricsTextSize = props.getProperty("lyricsTextSize")?.toFloatOrNull()?.coerceIn(12f, 32f) ?: 16f,
                    lyricsPosition = props.getProperty("lyricsPosition")?.let {
                        try { LyricsPosition.valueOf(it) } catch (_: Exception) { null }
                    } ?: LyricsPosition.LEFT,
                    lyricsClickToSeek = props.getProperty("lyricsClickToSeek")?.toBoolean() ?: true,
                    lyricsRomanize = props.getProperty("lyricsRomanize")?.toBoolean() ?: true,
                    lyricsSourcesOff = props.getProperty("lyricsSourcesOff")
                        ?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet() ?: emptySet(),
                    lyricsFocus = props.getProperty("lyricsFocus")?.toBoolean() ?: false,
                    reduceMotion = props.getProperty("reduceMotion")?.toBoolean() ?: false,
                    dockSlots = props.getProperty("dockSlots") ?: "Lyrics,Queue",
                    carExportDualMono = props.getProperty("carExportDualMono")?.toBoolean() ?: false,
                    syncPruneBackupDone = props.getProperty("syncPruneBackupDone")?.toBoolean() ?: false,
                    // Defaults to TRUE here, unlike the data class, and that asymmetry is the
                    // whole migration. Reaching this line means preferences.properties already
                    // existed, so the app has been run before and its owner does not need a
                    // first-run wizard. A genuinely fresh install has no file, skips this block
                    // entirely, and gets the data class default of false.
                    onboardingCompleted = props.getProperty("onboardingCompleted")?.toBoolean() ?: true,
                    // --- Sound and scrobbling ---
                    listenBrainzToken = props.getProperty("listenBrainzToken")?.takeIf { it.isNotBlank() },
                    listenBrainzUsername = props.getProperty("listenBrainzUsername"),
                    sponsorBlockEnabled = props.getProperty("sponsorBlockEnabled")?.toBoolean() ?: false,
                    sponsorBlockCategories = props.getProperty("sponsorBlockCategories")
                        ?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet()
                        ?: setOf("music_offtopic", "sponsor", "selfpromo"),
                    // --- Stage and Rewind ---
                    rewindReminders = props.getProperty("rewindReminders")?.toBoolean() ?: true,
                    rewindPromptsSeen = props.getProperty("rewindPromptsSeen")?.split(',')
                        ?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet() ?: emptySet(),
                )
            }
        } catch (e: Exception) {
            Timber.e("Failed to load preferences: ${e.message}")
        }
    }

    // Synchronized: setters run on the UI thread and on IO threads (Listen Together, media keys).
    @Synchronized
    private fun savePreferences() {
        try {
            val props = Properties()
            val prefs = _preferences.value

            props.setProperty("themeMode", prefs.themeMode.name)
            props.setProperty("audioQuality", prefs.audioQuality.name)
            props.setProperty("skipSilence", prefs.skipSilence.toString())
            props.setProperty("normalizeAudio", prefs.normalizeAudio.toString())
            props.setProperty("persistQueue", prefs.persistQueue.toString())
            props.setProperty("showLyrics", prefs.showLyrics.toString())
            props.setProperty("cacheSize", prefs.cacheSize.toString())
            prefs.downloadPath?.let { props.setProperty("downloadPath", it) }
            props.setProperty("discordRpcEnabled", prefs.discordRpcEnabled.toString())
            props.setProperty(WINDOWS_MEDIA_NAME_KEY, prefs.windowsMediaAppName.toString())
            props.setProperty("lastFmEnabled", prefs.lastFmEnabled.toString())
            prefs.lastFmApiKey?.let { props.setProperty("lastFmApiKey", it) }
            prefs.lastFmSecret?.let { props.setProperty("lastFmSecret", it) }
            prefs.lastFmSessionKey?.let { props.setProperty("lastFmSessionKey", it) }
            prefs.lastFmUsername?.let { props.setProperty("lastFmUsername", it) }
            props.setProperty("notificationsEnabled", prefs.notificationsEnabled.toString())
            props.setProperty("minimizeToTray", prefs.minimizeToTray.toString())
            props.setProperty("startMinimized", prefs.startMinimized.toString())
            props.setProperty("floatingPlayer", prefs.floatingPlayer.toString())
            prefs.floatingPlayerX?.let { props.setProperty("floatingPlayerX", it.toString()) }
            prefs.floatingPlayerY?.let { props.setProperty("floatingPlayerY", it.toString()) }
            // --- Game Mode ---
            prefs.gameMode.store(props)
            props.setProperty("volume", prefs.volume.toString())
            props.setProperty("isMuted", prefs.isMuted.toString())
            props.setProperty("volumeBeforeMute", prefs.volumeBeforeMute.toString())
            props.setProperty("eqEnabled", prefs.eqEnabled.toString())
            prefs.eqPreset?.let { props.setProperty("eqPreset", it) }
            props.setProperty("eqPreamp", prefs.eqPreamp.toString())
            props.setProperty("eqBands", prefs.eqBands.joinToString(","))
            props.setProperty("playbackSpeed", prefs.playbackSpeed.toString())
            props.setProperty("audioOutputDevice", prefs.audioOutputDevice)
            props.setProperty("crossfadeSec", prefs.crossfadeSec.toString())
            props.setProperty(AUTOPLAY_KEY, prefs.autoplay.toString())
            props.setProperty("pauseListenHistory", prefs.pauseListenHistory.toString())
            props.setProperty("reportPlaysToYouTube", prefs.reportPlaysToYouTube.toString())
            props.setProperty("pauseSearchHistory", prefs.pauseSearchHistory.toString())
            props.setProperty("contentCountry", prefs.contentCountry)
            props.setProperty("contentLanguage", prefs.contentLanguage)
            props.setProperty("hideExplicit", prefs.hideExplicit.toString())
            props.setProperty("quickPicks", prefs.quickPicks.toString())
            props.setProperty("homeRandomize", prefs.homeRandomize.toString())
            props.setProperty("proxyEnabled", prefs.proxyEnabled.toString())
            props.setProperty("proxyType", prefs.proxyType.name)
            props.setProperty("proxyHost", prefs.proxyHost)
            props.setProperty("proxyPort", prefs.proxyPort.toString())
            props.setProperty("proxyUsername", prefs.proxyUsername)
            props.setProperty("proxyPassword", prefs.proxyPassword)
            props.setProperty("libraryViewMode", prefs.libraryViewMode.name)
            props.setProperty("libraryTab", prefs.libraryTab)
            props.setProperty("autoDownloadOnLike", prefs.autoDownloadOnLike.toString())
            props.setProperty("checkUpdatesOnLaunch", prefs.checkUpdatesOnLaunch.toString())
            props.setProperty("autoSyncOnStartup", prefs.autoSyncOnStartup.toString())
            props.setProperty("lyricsTextSize", prefs.lyricsTextSize.toString())
            props.setProperty("lyricsPosition", prefs.lyricsPosition.name)
            props.setProperty("lyricsClickToSeek", prefs.lyricsClickToSeek.toString())
            props.setProperty("lyricsRomanize", prefs.lyricsRomanize.toString())
            props.setProperty("lyricsSourcesOff", prefs.lyricsSourcesOff.sorted().joinToString(","))
            props.setProperty("lyricsFocus", prefs.lyricsFocus.toString())
            props.setProperty("reduceMotion", prefs.reduceMotion.toString())
            props.setProperty("dockSlots", prefs.dockSlots)
            props.setProperty("carExportDualMono", prefs.carExportDualMono.toString())
            props.setProperty("syncPruneBackupDone", prefs.syncPruneBackupDone.toString())
            props.setProperty("onboardingCompleted", prefs.onboardingCompleted.toString())
            // --- Sound and scrobbling ---
            prefs.listenBrainzToken?.let { props.setProperty("listenBrainzToken", it) }
            prefs.listenBrainzUsername?.let { props.setProperty("listenBrainzUsername", it) }
            props.setProperty("sponsorBlockEnabled", prefs.sponsorBlockEnabled.toString())
            props.setProperty("sponsorBlockCategories", prefs.sponsorBlockCategories.sorted().joinToString(","))
            // --- Stage and Rewind ---
            props.setProperty("rewindReminders", prefs.rewindReminders.toString())
            props.setProperty("rewindPromptsSeen", prefs.rewindPromptsSeen.sorted().joinToString(","))

            // Write a sibling temp file and rename over the real one, so a crash mid-write
            // can never leave a truncated file (which would load as all defaults).
            val tmp = File(prefsFile.parentFile, prefsFile.name + ".tmp")
            tmp.outputStream().use { props.store(it, "Lyrenne Preferences") }
            try {
                Files.move(tmp.toPath(), prefsFile.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), prefsFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (e: Exception) {
            Timber.e("Failed to save preferences: ${e.message}")
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        _preferences.value = _preferences.value.copy(themeMode = mode)
        savePreferences()
    }

    fun setAudioQuality(quality: AudioQuality) {
        _preferences.value = _preferences.value.copy(audioQuality = quality)
        savePreferences()
    }

    fun setSkipSilence(enabled: Boolean) {
        _preferences.value = _preferences.value.copy(skipSilence = enabled)
        savePreferences()
    }

    fun setNormalizeAudio(enabled: Boolean) {
        _preferences.value = _preferences.value.copy(normalizeAudio = enabled)
        savePreferences()
    }

    fun setPersistQueue(enabled: Boolean) {
        _preferences.value = _preferences.value.copy(persistQueue = enabled)
        savePreferences()
    }

    fun setShowLyrics(enabled: Boolean) {
        _preferences.value = _preferences.value.copy(showLyrics = enabled)
        savePreferences()
    }

    fun setCacheSize(sizeBytes: Long) {
        _preferences.value = _preferences.value.copy(cacheSize = sizeBytes)
        savePreferences()
    }

    fun setOnboardingCompleted(completed: Boolean) {
        _preferences.value = _preferences.value.copy(onboardingCompleted = completed)
        savePreferences()
    }

    fun setSyncPruneBackupDone(done: Boolean) {
        _preferences.value = _preferences.value.copy(syncPruneBackupDone = done)
        savePreferences()
    }

    fun setCarExportDualMono(enabled: Boolean) {
        _preferences.value = _preferences.value.copy(carExportDualMono = enabled)
        savePreferences()
    }

    fun setDownloadPath(path: String?) {
        _preferences.value = _preferences.value.copy(downloadPath = path)
        savePreferences()
    }

    fun setDiscordRpcEnabled(enabled: Boolean) {
        _preferences.value = _preferences.value.copy(discordRpcEnabled = enabled)
        savePreferences()
    }

    fun setWindowsMediaAppName(enabled: Boolean) {
        _preferences.value = _preferences.value.copy(windowsMediaAppName = enabled)
        savePreferences()
    }

    fun setLastFmEnabled(enabled: Boolean) {
        _preferences.value = _preferences.value.copy(lastFmEnabled = enabled)
        savePreferences()
    }

    fun setLastFmCredentials(apiKey: String?, secret: String?, sessionKey: String?, username: String?) {
        _preferences.value = _preferences.value.copy(
            lastFmApiKey = apiKey,
            lastFmSecret = secret,
            lastFmSessionKey = sessionKey,
            lastFmUsername = username
        )
        savePreferences()
    }

    fun setNotificationsEnabled(enabled: Boolean) {
        _preferences.value = _preferences.value.copy(notificationsEnabled = enabled)
        savePreferences()
    }

    fun setStartMinimized(enabled: Boolean) {
        _preferences.value = _preferences.value.copy(startMinimized = enabled)
        savePreferences()
    }

    fun setFloatingPlayer(enabled: Boolean) {
        _preferences.value = _preferences.value.copy(floatingPlayer = enabled)
        savePreferences()
    }

    fun setFloatingPlayerPosition(x: Int, y: Int) {
        if (_preferences.value.floatingPlayerX == x && _preferences.value.floatingPlayerY == y) return
        _preferences.value = _preferences.value.copy(floatingPlayerX = x, floatingPlayerY = y)
        savePreferences()
    }

    // --- Game Mode ---
    fun updateGameMode(change: (com.lyrenne.desktop.gamemode.GameModePrefs) -> com.lyrenne.desktop.gamemode.GameModePrefs) {
        synchronized(this) {
            _preferences.value = _preferences.value.copy(gameMode = change(_preferences.value.gameMode))
        }
        savePreferences()
    }

    fun setMinimizeToTray(enabled: Boolean) {
        _preferences.value = _preferences.value.copy(minimizeToTray = enabled)
        savePreferences()
    }

    /** [persist] = false while a slider is being dragged; the drag end persists once. */
    fun setVolume(volume: Float, persist: Boolean = true) {
        _preferences.value = _preferences.value.copy(volume = volume.coerceIn(0f, 1f))
        if (persist) savePreferences()
    }

    fun setMuted(muted: Boolean) {
        _preferences.value = _preferences.value.copy(isMuted = muted)
        savePreferences()
    }

    fun setVolumeBeforeMute(volume: Float) {
        _preferences.value = _preferences.value.copy(volumeBeforeMute = volume.coerceIn(0f, 1f))
        savePreferences()
    }

    fun setEqEnabled(enabled: Boolean) {
        _preferences.value = _preferences.value.copy(eqEnabled = enabled)
        savePreferences()
    }

    fun setEqPreset(preset: String?) {
        _preferences.value = _preferences.value.copy(eqPreset = preset)
        savePreferences()
    }

    fun setEqPreamp(preamp: Float) {
        _preferences.value = _preferences.value.copy(eqPreamp = preamp.coerceIn(-20f, 20f))
        savePreferences()
    }

    fun setEqBands(bands: List<Float>) {
        _preferences.value = _preferences.value.copy(
            eqBands = bands.map { it.coerceIn(-20f, 20f) },
            eqPreset = null // custom when bands changed manually
        )
        savePreferences()
    }

    fun setEqBand(index: Int, gain: Float) {
        val bands = _preferences.value.eqBands.toMutableList()
        if (index in bands.indices) {
            bands[index] = gain.coerceIn(-20f, 20f)
            _preferences.value = _preferences.value.copy(
                eqBands = bands,
                eqPreset = null
            )
            savePreferences()
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        _preferences.value = _preferences.value.copy(playbackSpeed = speed.coerceIn(0.25f, 3f))
        savePreferences()
    }

    fun setAudioOutputDevice(id: String) {
        _preferences.value = _preferences.value.copy(audioOutputDevice = id)
        savePreferences()
    }

    fun setCrossfadeSec(sec: Int) {
        _preferences.value = _preferences.value.copy(crossfadeSec = sec.coerceIn(0, 12))
        savePreferences()
    }

    fun setAutoplay(enabled: Boolean) {
        _preferences.value = _preferences.value.copy(autoplay = enabled)
        savePreferences()
    }

    fun setReportPlaysToYouTube(enabled: Boolean) {
        _preferences.value = _preferences.value.copy(reportPlaysToYouTube = enabled)
        savePreferences()
    }

    fun setPauseListenHistory(paused: Boolean) {
        _preferences.value = _preferences.value.copy(pauseListenHistory = paused)
        savePreferences()
    }

    fun setPauseSearchHistory(paused: Boolean) {
        _preferences.value = _preferences.value.copy(pauseSearchHistory = paused)
        savePreferences()
    }

    fun setContentCountry(country: String) {
        _preferences.value = _preferences.value.copy(contentCountry = country)
        savePreferences()
    }

    fun setContentLanguage(language: String) {
        _preferences.value = _preferences.value.copy(contentLanguage = language)
        savePreferences()
    }

    fun setHideExplicit(hide: Boolean) {
        _preferences.value = _preferences.value.copy(hideExplicit = hide)
        savePreferences()
    }

    fun setQuickPicks(enabled: Boolean) {
        _preferences.value = _preferences.value.copy(quickPicks = enabled)
        savePreferences()
    }

    fun setHomeRandomize(enabled: Boolean) {
        _preferences.value = _preferences.value.copy(homeRandomize = enabled)
        savePreferences()
    }

    fun setProxyEnabled(enabled: Boolean) {
        _preferences.value = _preferences.value.copy(proxyEnabled = enabled)
        savePreferences()
    }

    fun setProxyConfig(type: ProxyType, host: String, port: Int, username: String, password: String) {
        _preferences.value = _preferences.value.copy(
            proxyType = type,
            proxyHost = host,
            proxyPort = port.coerceIn(1, 65535),
            proxyUsername = username,
            proxyPassword = password
        )
        savePreferences()
    }

    fun setLibraryTab(tab: String) {
        if (_preferences.value.libraryTab == tab) return
        _preferences.value = _preferences.value.copy(libraryTab = tab)
        savePreferences()
    }

    fun setLibraryViewMode(mode: LibraryViewMode) {
        _preferences.value = _preferences.value.copy(libraryViewMode = mode)
        savePreferences()
    }

    fun setAutoDownloadOnLike(enabled: Boolean) {
        _preferences.value = _preferences.value.copy(autoDownloadOnLike = enabled)
        savePreferences()
    }

    fun setCheckUpdatesOnLaunch(enabled: Boolean) {
        _preferences.value = _preferences.value.copy(checkUpdatesOnLaunch = enabled)
        savePreferences()
    }

    fun setAutoSyncOnStartup(enabled: Boolean) {
        _preferences.value = _preferences.value.copy(autoSyncOnStartup = enabled)
        savePreferences()
    }

    fun setLyricsTextSize(size: Float) {
        _preferences.value = _preferences.value.copy(lyricsTextSize = size.coerceIn(12f, 32f))
        savePreferences()
    }

    fun setLyricsPosition(position: LyricsPosition) {
        _preferences.value = _preferences.value.copy(lyricsPosition = position)
        savePreferences()
    }

    fun setLyricsClickToSeek(enabled: Boolean) {
        _preferences.value = _preferences.value.copy(lyricsClickToSeek = enabled)
        savePreferences()
    }

    // --- Stage and Rewind ---
    fun setRewindReminders(enabled: Boolean) {
        _preferences.value = _preferences.value.copy(rewindReminders = enabled)
        savePreferences()
    }

    fun markRewindPromptSeen(key: String) {
        _preferences.value = _preferences.value.copy(rewindPromptsSeen = _preferences.value.rewindPromptsSeen + key)
        savePreferences()
    }

    fun setDockSlots(slots: String) {
        _preferences.value = _preferences.value.copy(dockSlots = slots)
        savePreferences()
    }

    fun setLyricsFocus(enabled: Boolean) {
        _preferences.value = _preferences.value.copy(lyricsFocus = enabled)
        savePreferences()
    }

    fun setReduceMotion(enabled: Boolean) {
        _preferences.value = _preferences.value.copy(reduceMotion = enabled)
        savePreferences()
    }

    fun setLyricsRomanize(enabled: Boolean) {
        _preferences.value = _preferences.value.copy(lyricsRomanize = enabled)
        savePreferences()
    }

    fun setLyricsSource(source: String, enabled: Boolean) {
        val off = _preferences.value.lyricsSourcesOff
        _preferences.value = _preferences.value.copy(lyricsSourcesOff = if (enabled) off - source else off + source)
        savePreferences()
    }

    // --- Sound and scrobbling ---
    fun setListenBrainz(token: String?, username: String?) {
        _preferences.value = _preferences.value.copy(listenBrainzToken = token?.trim()?.takeIf { it.isNotEmpty() }, listenBrainzUsername = username)
        savePreferences()
    }

    fun setSponsorBlockEnabled(enabled: Boolean) {
        _preferences.value = _preferences.value.copy(sponsorBlockEnabled = enabled)
        savePreferences()
    }

    fun setSponsorBlockCategory(category: String, enabled: Boolean) {
        val current = _preferences.value.sponsorBlockCategories
        _preferences.value = _preferences.value.copy(sponsorBlockCategories = if (enabled) current + category else current - category)
        savePreferences()
    }

    fun getDownloadDirectory(): File {
        val customPath = _preferences.value.downloadPath
        if (customPath != null) {
            val customDir = File(customPath)
            if (customDir.exists() || customDir.mkdirs()) {
                return customDir
            }
        }

        // Default: Downloads next to the app (portable), ~/Music/Lyrenne otherwise
        val baseDir = com.lyrenne.desktop.AppPaths.defaultDownloadsDir
        baseDir.mkdirs()
        return baseDir
    }

    fun getCacheDirectory(): File {
        val cacheDir = com.lyrenne.desktop.AppPaths.cacheDir
        cacheDir.mkdirs()
        return cacheDir
    }

    fun clearCache(): Long {
        val cacheDir = getCacheDirectory()
        var clearedBytes = 0L

        cacheDir.walkTopDown().forEach { file ->
            if (file.isFile) {
                clearedBytes += file.length()
                file.delete()
            }
        }

        return clearedBytes
    }

    fun getCacheUsage(): Long {
        val cacheDir = getCacheDirectory()
        return cacheDir.walkTopDown()
            .filter { it.isFile }
            .sumOf { it.length() }
    }
}
