package com.lyrenne.android.auth

import android.annotation.SuppressLint
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import com.metrolist.innertube.YouTube
import timber.log.Timber

/**
 * Sign in to YouTube Music in a WebView, then keep its cookie. Far simpler than the desktop's
 * browser hand-off: on Android the cookie jar is ours to read. Done once SAPISID shows up on
 * music.youtube.com, which only a signed-in session carries.
 */
class SignInActivity : ComponentActivity() {
    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        CookieManager.getInstance().setAcceptCookie(true)
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                val cookie = CookieManager.getInstance().getCookie(MUSIC_URL) ?: return
                if ("SAPISID=" in cookie && url.startsWith(MUSIC_URL)) {
                    Timber.i("Signed in")
                    AccountStore.save(this@SignInActivity, cookie)
                    YouTube.cookie = cookie
                    // The new account gets its own visitor ID and DATASYNC_ID on the next request
                    Session.reset()
                    setResult(RESULT_OK)
                    finish()
                }
            }
        }
        setContentView(web)
        web.loadUrl("https://accounts.google.com/ServiceLogin?continue=$MUSIC_URL")
    }

    private companion object {
        const val MUSIC_URL = "https://music.youtube.com"
    }
}
