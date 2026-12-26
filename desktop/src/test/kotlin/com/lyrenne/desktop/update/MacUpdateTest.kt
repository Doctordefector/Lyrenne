package com.lyrenne.desktop.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** The macOS updater picks its DMG and swaps Lyrenne.app with a shell script after quitting. */
class MacUpdateTest {

    private val assets = listOf(
        "Lyrenne-2.27.0-macos-arm64.dmg", "Lyrenne-2.27.0-macos-arm64.dmg.sig",
        "Lyrenne-2.27.0-macos-x64.dmg", "Lyrenne-2.27.0-macos-x64.dmg.sig",
        "Lyrenne-2.27.0-portable.zip",
    )

    @Test fun `picks the dmg for this architecture`() {
        assertEquals("Lyrenne-2.27.0-macos-arm64.dmg", AutoUpdater.macAssetName(assets, "aarch64"))
        assertEquals("Lyrenne-2.27.0-macos-x64.dmg", AutoUpdater.macAssetName(assets, "x86_64"))
        assertNull(AutoUpdater.macAssetName(listOf("Lyrenne-2.27.0-portable.zip"), "aarch64"))
    }

    @Test fun `shell quoting survives quotes and dollars`() {
        assertEquals("'/Users/a'\\''b/\$HOME'", AutoUpdater.shQuote("/Users/a'b/\$HOME"))
    }

    private fun runScript(dir: File, newExists: Boolean): File {
        val app = File(dir, "Lyrenne's \$Apps/Lyrenne.app").apply { mkdirs() }
        File(app, "version").writeText("old")
        val staged = File(app.parentFile, ".Lyrenne-update.app")
        if (newExists) { staged.mkdirs(); File(staged, "version").writeText("new") }
        val bin = File(dir, "bin").apply { mkdirs() }
        val opened = File(dir, "opened")
        File(bin, "open").apply {
            writeText("#!/bin/sh\necho \"\$1\" > ${AutoUpdater.shQuote(opened.path)}\n")
            setExecutable(true)
        }
        val script = File(dir, "update.sh")
        // A pid that has already exited, so the wait loop ends at once.
        val gone = ProcessBuilder("true").start().apply { waitFor() }.pid()
        script.writeText(AutoUpdater.buildMacUpdateScript(gone, staged.path, app.path, File(dir, "log").path))
        val pb = ProcessBuilder("/bin/sh", script.path).redirectErrorStream(true)
        pb.environment()["PATH"] = bin.path + ":" + System.getenv("PATH")
        val proc = pb.start()
        proc.inputStream.readAllBytes()
        assertEquals(0, proc.waitFor())
        assertEquals(app.path, opened.readText().trim())
        assertFalse("script deletes itself", script.exists())
        assertFalse(File(app.parentFile, ".Lyrenne-previous.app").exists())
        return app
    }

    @Test fun `swap replaces the bundle and relaunches it`() {
        assumeFalse(System.getProperty("os.name").startsWith("Windows"))
        val dir = Files.createTempDirectory("macupdate").toFile()
        try {
            val app = runScript(dir, newExists = true)
            assertEquals("new", File(app, "version").readText())
            assertFalse(File(app.parentFile, ".Lyrenne-update.app").exists())
        } finally { dir.deleteRecursively() }
    }

    @Test fun `failed swap keeps the old bundle`() {
        assumeFalse(System.getProperty("os.name").startsWith("Windows"))
        val dir = Files.createTempDirectory("macupdate").toFile()
        try {
            val app = runScript(dir, newExists = false)
            assertTrue(app.isDirectory)
            assertEquals("old", File(app, "version").readText())
        } finally { dir.deleteRecursively() }
    }
}
