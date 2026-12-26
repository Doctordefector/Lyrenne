package com.lyrenne.android.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.lyrenne.android.BuildConfig
import com.lyrenne.android.settings.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import timber.log.Timber
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val version: String, val notes: String, val apkUrl: String) : UpdateState
    data class Downloading(val version: String, val percent: Int) : UpdateState
    data class Ready(val version: String, val file: File) : UpdateState
    /** [retry] is the update whose download failed; null when the check itself did. */
    data class Failed(val message: String, val retry: Available? = null) : UpdateState
}

/**
 * Updates from GitHub releases, the same place Obtainium reads, so both always agree.
 *
 * The transport is the trust chain only for getting the file: HTTPS, and only GitHub hosts on
 * every redirect hop (the desktop updater's rule). The real guarantee is Android's: an update
 * installs only when it carries the same signing key as the installed app.
 */
object Updater {
    /** Android releases live in their own repository, so the desktop updater's "latest" stays desktop. */
    const val RELEASES_REPO = "Doctordefector/Lyrenne-Android"
    private const val CHECK_EVERY_MS = 12 * 60 * 60 * 1000L
    private const val RETRY_AFTER_MS = 10 * 60 * 1000L
    private const val REMIND_AFTER_MS = 3 * 24 * 60 * 60 * 1000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()
    private var lastCheck = 0L

    /** Whenever the app comes to the front: at most twice a day, quietly. */
    fun checkInBackground() {
        // Forgotten once it runs out, which is also what redraws a Home that stayed open all along
        val snoozed = Prefs.updateSnoozed.value
        if (snoozed.isNotEmpty() && !isSnoozed(snoozed, snoozed.substringBefore('@'))) Prefs.updateSnoozed.set("")
        if (System.currentTimeMillis() - lastCheck < CHECK_EVERY_MS) return
        // Never throws away a download, running or finished
        if (_state.value is UpdateState.Downloading || _state.value is UpdateState.Ready) return
        check()
    }

    fun check() {
        lastCheck = System.currentTimeMillis()
        // An update already found stays on screen while we look again
        val known = _state.value as? UpdateState.Available
        if (known == null) _state.value = UpdateState.Checking
        scope.launch {
            val found = runCatching {
                val body = get("https://api.github.com/repos/$RELEASES_REPO/releases/latest")
                val json = Json.parseToJsonElement(body).jsonObject
                val tag = json["tag_name"]?.jsonPrimitive?.content.orEmpty()
                val notes = json["body"]?.jsonPrimitive?.content.orEmpty()
                val apk = json["assets"]?.jsonArray?.map { it.jsonObject }
                    ?.firstOrNull { it["name"]?.jsonPrimitive?.content?.endsWith(".apk") == true }
                    ?.get("browser_download_url")?.jsonPrimitive?.content
                if (apk != null && isNewer(tag, BuildConfig.VERSION_NAME)) UpdateState.Available(tag.removePrefix("v"), notes, apk)
                else UpdateState.UpToDate
            }.getOrElse {
                Timber.w("Update check: ${it.message}")
                // Opened offline: look again soon, not in half a day
                lastCheck = System.currentTimeMillis() - CHECK_EVERY_MS + RETRY_AFTER_MS
                // No releases yet (404) is not an error a listener should see
                if ("404" in (it.message ?: "")) UpdateState.UpToDate else known ?: UpdateState.Failed("Could not check for updates")
            }
            // A download may have been started from the known update meanwhile; it wins
            _state.update { if (it == known || it == UpdateState.Checking) found else it }
        }
    }

    fun download(context: Context) {
        val s = _state.value.let { it as? UpdateState.Available ?: (it as? UpdateState.Failed)?.retry } ?: return
        val dir = File(context.cacheDir, "updates").apply { deleteRecursively(); mkdirs() }
        val target = File(dir, "lyrenne-${s.version}.apk")
        // Before the coroutine, so a second tap finds nothing to start
        _state.value = UpdateState.Downloading(s.version, 0)
        scope.launch {
            _state.value = runCatching {
                val conn = open(s.apkUrl)
                val total = conn.contentLengthLong.takeIf { it > 0 }
                conn.inputStream.use { input ->
                    target.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        var done = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            if (total != null) _state.value = UpdateState.Downloading(s.version, (done * 100 / total).toInt())
                        }
                    }
                }
                UpdateState.Ready(s.version, target)
            }.getOrElse {
                Timber.w("Update download: ${it.message}")
                target.delete()
                UpdateState.Failed("Download failed. Try again in a moment.", retry = s)
            }
        }
    }

    /**
     * Hands the APK to Android's installer. The first time, Android asks the user to allow
     * Lyrenne to install apps; that settings page opens instead, and the button works after.
     */
    fun install(context: Context) {
        val s = _state.value as? UpdateState.Ready ?: return
        if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", s.file)
        context.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    /** "Later" on Home's banner, as kept in Prefs: the version and when it was put off. */
    fun snooze(version: String, now: Long = System.currentTimeMillis()) = "$version@$now"

    /** Put off means a few days, and only for that version: nobody should stay on an old one for good. */
    fun isSnoozed(snoozed: String, version: String, now: Long = System.currentTimeMillis()): Boolean {
        val at = snoozed.substringAfter('@', "").toLongOrNull() ?: return false
        return snoozed.substringBefore('@') == version && now - at in 0 until REMIND_AFTER_MS
    }

    /** True when [tag] (v0.2.0, 0.2.0, android-v0.2.0) is a higher version than [current]. */
    fun isNewer(tag: String, current: String): Boolean {
        fun parts(v: String) = v.substringAfterLast('v').substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val a = parts(tag)
        val b = parts(current)
        if (a.all { it == 0 }) return false
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** HTTPS and GitHub only, checked on the first URL and every redirect hop. */
    fun requireTrusted(url: String) {
        val uri = URI(url)
        val host = uri.host?.lowercase().orEmpty()
        require(uri.scheme == "https") { "Update URL is not HTTPS" }
        require(host == "github.com" || host.endsWith(".github.com") || host.endsWith(".githubusercontent.com")) {
            "Update URL is not on GitHub"
        }
    }

    private fun open(start: String): HttpURLConnection {
        var url = start
        repeat(6) {
            requireTrusted(url)
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("Accept", "application/vnd.github+json, application/octet-stream")
                setRequestProperty("User-Agent", "Lyrenne-Android/${BuildConfig.VERSION_NAME}")
            }
            when (conn.responseCode) {
                in 300..399 -> {
                    val next = conn.getHeaderField("Location") ?: error("Redirect without a location")
                    conn.disconnect()
                    url = URI(url).resolve(next).toString()
                }
                in 200..299 -> return conn
                else -> error("HTTP ${conn.responseCode}")
            }
        }
        error("Too many redirects")
    }

    private fun get(url: String): String = open(url).run { inputStream.bufferedReader().use { it.readText() }.also { disconnect() } }
}
