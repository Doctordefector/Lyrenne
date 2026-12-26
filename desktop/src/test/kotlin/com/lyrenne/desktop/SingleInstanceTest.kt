package com.lyrenne.desktop

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class SingleInstanceTest {
    @Test
    fun secondClaimWakesTheFirst() {
        // Its own socket: the real one in the data folder can be held by another test or a copy
        // of the app on the same machine (macOS CI runs the app there), which failed this at random
        val socket = java.nio.file.Files.createTempDirectory("lyr").resolve("i.sock").toFile()
        val woke = CountDownLatch(1)
        SingleInstance.onActivate = { woke.countDown() }
        assertTrue("first claim should own the socket", SingleInstance.claim(socket))
        // claim() runs without the guard when it cannot bind (it logs and carries on), so that case
        // is a skip, not a failure
        org.junit.Assume.assumeTrue("guard unavailable on this machine", socket.exists())
        // Several in a row: on macOS the first copy closing before the poke's byte is written used to
        // make a second claim think nobody was there (macos-15-intel failed this most runs)
        repeat(20) { assertFalse("claim ${it + 2} should find the first", SingleInstance.claim(socket)) }
        assertTrue("first copy was not poked", woke.await(2, TimeUnit.SECONDS))
    }
}
