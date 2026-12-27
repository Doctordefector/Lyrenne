package com.lyrenne.android

import android.app.Application
import com.lyrenne.android.auth.AccountStore
import com.lyrenne.android.hardware.DeviceProfile
import com.metrolist.innertube.YouTube
import kotlinx.coroutines.launch
import timber.log.Timber

class LyrenneApp : Application(), coil3.SingletonImageLoader.Factory {
    override fun onCreate() {
        super.onCreate()
        instance = this
        Timber.plant(Timber.DebugTree())
        com.lyrenne.android.settings.Prefs.init(this)
        AccountStore.load(this)?.let { YouTube.cookie = it }
        // Browse as the account whenever there is one. Off, which is innertube's default, Home came
        // back as the feed every signed-out visitor gets: the same shelves for everybody, every day
        YouTube.useLoginForBrowse = true
        // Ready before the first song, so the first play does not wait on it
        @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
        kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.IO) { com.lyrenne.android.auth.Session.ensure() }
        DeviceProfile.init(this)
        com.lyrenne.android.download.Downloads.init(this)
        com.lyrenne.android.library.Likes.init(this)
        com.lyrenne.android.lyrics.LyricsOffsets.init(this)
        com.lyrenne.android.lyrics.LyricsRepository.init(this)
        Timber.i("Lyrenne ${BuildConfig.VERSION_NAME} on ${DeviceProfile.current.value}")
    }

    /** Every image goes through [com.lyrenne.android.art.ArtSizeInterceptor], so covers are fetched at the size they are drawn. */
    override fun newImageLoader(context: coil3.PlatformContext): coil3.ImageLoader =
        coil3.ImageLoader.Builder(context)
            .components { add(com.lyrenne.android.art.ArtSizeInterceptor()) }
            .build()

    companion object {
        lateinit var instance: LyrenneApp
            private set
    }
}
