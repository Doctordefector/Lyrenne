package com.lyrenne.android

import android.app.Application
import com.lyrenne.android.auth.AccountStore
import com.lyrenne.android.hardware.DeviceProfile
import com.metrolist.innertube.YouTube
import kotlinx.coroutines.launch
import timber.log.Timber

class LyrenneApp : Application() {
    override fun onCreate() {
        super.onCreate()
        instance = this
        Timber.plant(Timber.DebugTree())
        com.lyrenne.android.settings.Prefs.init(this)
        AccountStore.load(this)?.let { YouTube.cookie = it }
        // Ready before the first song, so the first play does not wait on it
        @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
        kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.IO) { com.lyrenne.android.auth.Session.ensure() }
        DeviceProfile.init(this)
        com.lyrenne.android.download.Downloads.init(this)
        com.lyrenne.android.library.Likes.init(this)
        com.lyrenne.android.lyrics.LyricsOffsets.init(this)
        Timber.i("Lyrenne ${BuildConfig.VERSION_NAME} on ${DeviceProfile.current.value}")
    }

    companion object {
        lateinit var instance: LyrenneApp
            private set
    }
}
