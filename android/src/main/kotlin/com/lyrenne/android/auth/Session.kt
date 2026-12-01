package com.lyrenne.android.auth

import com.metrolist.innertube.YouTube
import kotlinx.coroutines.Dispatchers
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
 * refuses past the first 512 KB. Fetched once per launch and again after the account changes.
 */
object Session {
    private val lock = Mutex()
    private var readyFor: String? = null

    /** Makes sure the current account (or no account) has its visitor ID. Cheap once done. */
    suspend fun ensure() {
        val key = YouTube.cookie.orEmpty()
        if (readyFor == key && YouTube.visitorData != null) return
        lock.withLock {
            if (readyFor == key && YouTube.visitorData != null) return
            withContext(Dispatchers.IO) {
                val page = YouTube.cookie?.let { pageConfig(it) }.orEmpty()
                YouTube.visitorData = page["visitorData"]
                    ?: YouTube.visitorData().onFailure { Timber.w("Visitor ID: ${it.message}") }.getOrNull()
                YouTube.dataSyncId = page["DATASYNC_ID"]?.let { raw ->
                    // The desktop's rule: "id||" keeps the id, "a||b" keeps b
                    if ("||" !in raw) raw else raw.substringBefore("||").takeIf { raw.endsWith("||") } ?: raw.substringAfter("||")
                }
            }
            Timber.i("Session: visitor ${YouTube.visitorData != null}, data sync ${YouTube.dataSyncId != null}")
            if (YouTube.visitorData != null) readyFor = key
        }
    }

    /** Forget the old account's IDs, so the next [ensure] fetches the new account's. */
    fun reset() {
        readyFor = null
        YouTube.visitorData = null
        YouTube.dataSyncId = null
    }

    /** visitorData and DATASYNC_ID from music.youtube.com's ytcfg, loaded with the cookie. */
    private fun pageConfig(cookie: String): Map<String, String> = try {
        val html = (URL("https://music.youtube.com").openConnection() as HttpURLConnection).run {
            setRequestProperty("Cookie", cookie)
            setRequestProperty("User-Agent", BROWSER_UA)
            connectTimeout = 8000
            readTimeout = 8000
            try { inputStream.bufferedReader().readText() } finally { disconnect() }
        }
        buildMap {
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
