package com.lyrenne.android.auth

import android.content.Context
import androidx.core.content.edit

/**
 * The signed-in YouTube cookie. Stored in plain text on purpose, the same rule as the desktop's
 * credentials.json: no encryption or obfuscation layer.
 */
object AccountStore {
    private const val FILE = "account"
    private const val KEY_COOKIE = "cookie"

    fun load(context: Context): String? =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY_COOKIE, null)

    fun save(context: Context, cookie: String?) {
        com.lyrenne.android.ui.Catalog.forget()
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit {
            if (cookie == null) remove(KEY_COOKIE) else putString(KEY_COOKIE, cookie)
        }
    }

    /** The same account's cookie, rotated by Google: nothing cached is stale, so nothing is forgotten. */
    fun update(context: Context, cookie: String) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit { putString(KEY_COOKIE, cookie) }
    }
}
