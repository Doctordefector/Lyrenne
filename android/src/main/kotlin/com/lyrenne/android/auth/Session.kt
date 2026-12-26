package com.lyrenne.android.auth

import com.metrolist.innertube.YouTube
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.net.HttpURLConnection
import java.net.URL

/**
 * The visitor ID (and, signed in, the account's DATASYNC_ID) innertube sends with every request,
 * the same pair the desktop sets at sign-in. Without a visitor ID YouTube answers most players
 * with "Sign in to confirm you're not a bot", and the players left over hand out URLs the CDN
 * refuses past the first 512 KB. Fetched once per launch, again after the account changes, and
 * every [REFRESH_MS].
 *
 * The same page load also keeps the sign-in alive, the desktop's refreshSession rule: Google
 * rotates the session cookies, and a cookie stored at sign-in and never updated ages until YouTube
 * stops honouring it. That does not fail loudly: players still answer, but their URLs 403, so
 * downloads sat spinning and songs would not play until a sign-out and sign-in. The page's
 * Set-Cookie headers are folded back into the stored cookie, and LOGGED_IN false marks the
 * session [expired] so the app can say so.
 */
object Session {
    private val lock = Mutex()
    private var readyFor: String? = null
    private var readyAt = 0L
    private const val REFRESH_MS = 6L * 60 * 60 * 1000

    private val _expired = MutableStateFlow(false)
    /** YouTube said the stored sign-in is no longer good. Cleared by signing in again. */
    val expired: StateFlow<Boolean> = _expired.asStateFlow()

    private fun fresh(key: String) =
        readyFor == key && YouTube.visitorData != null && System.currentTimeMillis() - readyAt < REFRESH_MS

    /** Makes sure the current account (or no account) has its visitor ID. Cheap once done. */
    suspend fun ensure() {
        if (fresh(YouTube.cookie.orEmpty())) return
        lock.withLock {
            val key = YouTube.cookie.orEmpty()
            if (fresh(key)) return
            withContext(Dispatchers.IO) {
                val page = YouTube.cookie?.let { cookie ->
                    pageConfig(cookie).also { cfg -> applyRotation(cookie, cfg) }
                }.orEmpty()
                YouTube.visitorData = page["visitorData"]
                    ?: YouTube.visitorData().onFailure { Timber.w("Visitor ID: ${it.message}") }.getOrNull()
                // Which of the browser's Google accounts this is; the wrong one gets generic content
                page["SESSION_INDEX"]?.let { YouTube.authUser = it }
                YouTube.dataSyncId = page["DATASYNC_ID"]?.let { raw ->
                    // The desktop's rule: "id||" keeps the id, "a||b" keeps b
                    if ("||" !in raw) raw else raw.substringBefore("||").takeIf { raw.endsWith("||") } ?: raw.substringAfter("||")
                }
            }
            Timber.i("Session: visitor ${YouTube.visitorData != null}, data sync ${YouTube.dataSyncId != null}")
            if (YouTube.visitorData != null) { readyFor = YouTube.cookie.orEmpty(); readyAt = System.currentTimeMillis() }
        }
    }

    /** Checks the sign-in again now: a 403 is often the first sign of rotated cookies. */
    suspend fun refresh() {
        markStale()
        ensure()
    }

    /** Makes the next [ensure] check the sign-in again, for callers that cannot suspend. */
    fun markStale() { readyFor = null }

    /**
     * Folds the page's rotated cookies into the stored one, or marks the session expired. An
     * unreachable page (no LOGGED_IN) changes nothing: no network is not a dead sign-in.
     */
    private fun applyRotation(cookie: String, cfg: Map<String, String>) {
        when (cfg["LOGGED_IN"]) {
            "false" -> {
                Timber.w("Session: YouTube says the stored sign-in expired")
                _expired.value = true
            }
            "true" -> {
                _expired.value = false
                val merged = mergeCookies(cookie, cfg["setCookies"].orEmpty().split('\n'))
                if (merged != cookie && YouTube.cookie == cookie) {
                    YouTube.cookie = merged
                    runCatching { AccountStore.update(com.lyrenne.android.LyrenneApp.instance, merged) }
                    Timber.i("Session: refreshed the stored sign-in")
                }
            }
        }
    }

    /**
     * Set-Cookie headers folded into a cookie string, the way a browser would. Only cookies already
     * held are updated and blank values (deletions) are skipped, so a signed-out answer can never
     * wipe the sign-in. Same rule as the desktop's AuthManager.mergeCookies.
     */
    internal fun mergeCookies(current: String, setCookies: List<String>): String {
        val jar = LinkedHashMap<String, String>()
        for (part in current.split(";")) {
            val eq = part.indexOf('=')
            if (eq > 0) jar[part.substring(0, eq).trim()] = part.substring(eq + 1).trim()
        }
        for (header in setCookies) {
            val pair = header.substringBefore(';')
            val eq = pair.indexOf('=')
            if (eq <= 0) continue
            val name = pair.substring(0, eq).trim()
            val value = pair.substring(eq + 1).trim()
            if (name !in jar || value.isEmpty() || value == "\"\"") continue
            jar[name] = value
        }
        return jar.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    /** Forget the old account's IDs, so the next [ensure] fetches the new account's. */
    fun reset() {
        readyFor = null
        _expired.value = false
        YouTube.visitorData = null
        YouTube.dataSyncId = null
        YouTube.authUser = "0"
    }

    /**
     * visitorData, DATASYNC_ID, SESSION_INDEX and LOGGED_IN from music.youtube.com's ytcfg, loaded with the cookie,
     * plus the response's Set-Cookie headers joined by newlines under "setCookies".
     */
    private fun pageConfig(cookie: String): Map<String, String> = try {
        var setCookies = emptyList<String>()
        val html = (URL("https://music.youtube.com").openConnection() as HttpURLConnection).run {
            setRequestProperty("Cookie", cookie)
            setRequestProperty("User-Agent", BROWSER_UA)
            connectTimeout = 8000
            readTimeout = 8000
            try {
                inputStream.bufferedReader().readText().also {
                    setCookies = headerFields.entries.filter { it.key?.equals("Set-Cookie", ignoreCase = true) == true }.flatMap { it.value }
                }
            } finally { disconnect() }
        }
        buildMap {
            put("setCookies", setCookies.joinToString("\n"))
            Regex(""""LOGGED_IN"\s*:\s*(true|false)""").find(html)?.let { put("LOGGED_IN", it.groupValues[1]) }
            Regex(""""SESSION_INDEX"\s*:\s*"?(\d+)""").find(html)?.let { put("SESSION_INDEX", it.groupValues[1]) }
            Regex(""""visitorData"\s*:\s*"([^"]+)"""").find(html)?.let { put("visitorData", it.groupValues[1]) }
            Regex(""""DATASYNC_ID"\s*:\s*"([^"]+)"""").find(html)?.let { put("DATASYNC_ID", it.groupValues[1]) }
        }
    } catch (e: Exception) {
        Timber.w("Session: music.youtube.com config failed: ${e.message}")
        emptyMap()
    }

    private const val BROWSER_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/137.0.0.0 Safari/537.36"
}
