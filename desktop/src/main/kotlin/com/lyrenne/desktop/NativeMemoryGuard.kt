package com.lyrenne.desktop

import timber.log.Timber
import java.lang.management.ManagementFactory

/**
 * Collects garbage when the process grows far past its last collected size (issue #29).
 *
 * Every decoded cover is a Skia bitmap in native memory, owned by a Java object of a few dozen
 * bytes. The native side is freed only when GC finds that object unreachable, and a 512 MB heap
 * holding 50 MB never needs a GC, so scrolling a long playlist piled up native memory: measured
 * headless, 857 rows scrolled through twice took private bytes from 309 MB to 1019 MB with the
 * heap at 54 MB, and one GC brought it back to 392 MB. Real users reported 3 GB.
 *
 * `-XX:+ExplicitGCInvokesConcurrent` (build.gradle.kts) makes the collection concurrent, so the
 * UI does not pause for it.
 * ponytail: a poll on private bytes; a hook on Coil/Skia allocations would be exact but invasive.
 */
object NativeMemoryGuard {
    private const val GROWTH_BYTES = 256L * 1024 * 1024
    private const val POLL_MS = 5_000L

    fun start() {
        val os = ManagementFactory.getOperatingSystemMXBean() as? com.sun.management.OperatingSystemMXBean ?: return
        Thread({
            var baseline = os.committedVirtualMemorySize
            while (true) {
                Thread.sleep(POLL_MS)
                val now = os.committedVirtualMemorySize
                if (now - baseline > GROWTH_BYTES) {
                    System.gc()
                    Thread.sleep(1_000) // cleaners free the native side after the collection
                    baseline = os.committedVirtualMemorySize
                    Timber.d("Memory guard: ${now shr 20} MB -> ${baseline shr 20} MB")
                } else if (now < baseline) {
                    baseline = now
                }
            }
        }, "lyrenne-memory-guard").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
    }
}
