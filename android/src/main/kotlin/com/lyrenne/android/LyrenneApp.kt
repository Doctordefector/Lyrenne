package com.lyrenne.android

import android.app.Application
import com.lyrenne.android.auth.AccountStore
import com.lyrenne.android.hardware.DeviceProfile
import com.metrolist.innertube.YouTube
import timber.log.Timber

class LyrenneApp : Application() {
    override fun onCreate() {
        super.onCreate()
        instance = this
        Timber.plant(Timber.DebugTree())
        com.lyrenne.android.settings.Prefs.init(this)
        AccountStore.load(this)?.let { YouTube.cookie = it }
        DeviceProfile.init(this)
        Timber.i("Lyrenne ${BuildConfig.VERSION_NAME} on ${DeviceProfile.current.value}")
    }

    companion object {
        lateinit var instance: LyrenneApp
            private set
    }
}
