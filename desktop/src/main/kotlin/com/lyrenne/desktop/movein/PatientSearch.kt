package com.lyrenne.desktop.movein

import com.metrolist.innertubex.InnerTubeHttpException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * A search that tells "YouTube has no such song" apart from "YouTube would not answer".
 *
 * A long import sends a search or two per song, and YouTube answers a burst of those with 403 or
 * 429 for a while. When it does, every worker sharing this object waits out one pause together,
 * rather than each hammering on. Once the pauses are used up, [refused] is set and the remaining
 * searches fail at once: more requests only make the block last longer. Other errors get two retries.
 */
class PatientSearch(
    private val search: suspend (query: String, videos: Boolean) -> List<Candidate>,
    private val isRefusal: (Throwable) -> Boolean = ::isYouTubeRefusal,
    private val wait: suspend (Long) -> Unit = { delay(it) },
    private val onPause: (Boolean) -> Unit = {},
) {
    class RefusedException(cause: Throwable?) : Exception("YouTube is refusing searches", cause)

    private val gate = Mutex()
    @Volatile private var round = 0
    @Volatile private var pausesUsed = 0
    @Volatile var refused = false
        private set

    suspend fun find(query: String, videos: Boolean): List<Candidate> {
        var failures = 0
        while (true) {
            val seen = gate.withLock { round } // waits here while another worker sits out a pause
            if (refused) throw RefusedException(null)
            try {
                val found = search(query, videos)
                if (seen == round) pausesUsed = 0
                return found
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isRefusal(e)) {
                    pauseOnce(seen)
                    if (refused) throw RefusedException(e)
                } else {
                    if (++failures > 2) throw e
                    wait(RETRY_MS * failures)
                }
            }
        }
    }

    /** One pause per refused round, however many workers were refused in it. */
    private suspend fun pauseOnce(seen: Int) = gate.withLock {
        if (seen != round || refused) return@withLock
        if (pausesUsed >= PAUSES_MS.size) {
            refused = true
            return@withLock
        }
        round++
        onPause(true)
        try {
            wait(PAUSES_MS[pausesUsed++])
        } finally {
            onPause(false)
        }
    }

    companion object {
        private const val RETRY_MS = 1000L
        internal val PAUSES_MS = listOf(15_000L, 45_000L)

        fun isYouTubeRefusal(e: Throwable) = e is InnerTubeHttpException && e.status.value in setOf(403, 429)
    }
}
