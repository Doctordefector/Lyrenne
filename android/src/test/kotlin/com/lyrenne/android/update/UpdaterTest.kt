package com.lyrenne.android.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdaterTest {
    @Test
    fun comparesVersionsNumerically() {
        assertTrue(Updater.isNewer("v0.2.0", "0.1.0"))
        assertTrue(Updater.isNewer("v0.10.0", "0.9.3"))
        assertTrue(Updater.isNewer("android-v1.0.0", "0.9.9"))
        assertTrue(Updater.isNewer("v0.1.1", "0.1"))
        assertFalse(Updater.isNewer("v0.1.0", "0.1.0"))
        assertFalse(Updater.isNewer("v0.0.9", "0.1.0"))
        assertFalse(Updater.isNewer("nightly", "0.1.0"))
    }

    @Test
    fun laterHidesOnlyThatVersionForThreeDays() {
        val day = 24 * 60 * 60 * 1000L
        val snoozed = Updater.snooze("0.9.0", now = 10 * day)
        assertTrue(Updater.isSnoozed(snoozed, "0.9.0", now = 12 * day))
        assertFalse(Updater.isSnoozed(snoozed, "0.9.0", now = 13 * day))
        assertFalse(Updater.isSnoozed(snoozed, "0.9.1", now = 11 * day))
        assertFalse(Updater.isSnoozed("", "0.9.0", now = 11 * day))
    }

    @Test
    fun onlyHttpsGithubIsTrusted() {
        Updater.requireTrusted("https://github.com/Doctordefector/Lyrenne-Android/releases/download/v0.2.0/a.apk")
        Updater.requireTrusted("https://objects.githubusercontent.com/github-production-release-asset/x")
        Updater.requireTrusted("https://api.github.com/repos/x/y/releases/latest")
        for (bad in listOf(
            "http://github.com/x.apk",
            "https://github.com.evil.example/x.apk",
            "https://evilgithubusercontent.com/x.apk",
            "https://example.com/x.apk",
        )) {
            assertTrue(bad, runCatching { Updater.requireTrusted(bad) }.isFailure)
        }
    }
}
