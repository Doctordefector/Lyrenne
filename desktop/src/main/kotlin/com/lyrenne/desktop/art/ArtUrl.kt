package com.lyrenne.desktop.art

import coil3.intercept.Interceptor
import coil3.network.HttpException
import coil3.request.ErrorResult
import coil3.request.ImageResult
import coil3.size.pxOrElse

/**
 * Asks YouTube's image servers for art at the size it is drawn. The URLs innertube hands out are
 * whatever the list they came from needed: a Liked Music row carries a 60 or 120 px cover, and
 * that same URL used to be stretched over the player, Stage and detail headers, which is why big
 * covers looked soft.
 *
 * Google's image hosts resize on request through the suffix after `=`, so the size is rewritten
 * there. Sizes round up to a few steps, so a cover drawn at 47 dp and at 48 dp shares one cache
 * entry. Anything not recognised comes back unchanged. The Android app does the same
 * (`android/.../art/ArtUrl.kt`), and the iPad app's `sized()`.
 */
object ArtUrl {
    /** The steps a request rounds up to, in pixels. 1200 is where YouTube's own covers top out. */
    private val STEPS = intArrayOf(120, 226, 544, 800, 1200)

    private val SIZED_WH = Regex("""^(https://(?:lh\d|yt\d)\.(?:googleusercontent|ggpht)\.com/.+)=w(\d+)-h(\d+)[^/]*$""")
    private val SIZED_S = Regex("""^(https://(?:lh\d|yt\d)\.(?:googleusercontent|ggpht)\.com/.+)=s(\d+)([^/]*)$""")
    private val YTIMG_DEFAULT = Regex("""^https://i\d?\.ytimg\.com/vi(?:_webp)?/([\w-]+)/default\.(?:jpg|webp)(?:\?.*)?$""")

    /** The step [px] rounds up to. */
    fun step(px: Int): Int = STEPS.firstOrNull { it >= px } ?: STEPS.last()

    /** [url] asking for at least [px] pixels on its longer side, or [url] itself when it cannot be resized. */
    fun sized(url: String?, px: Int): String? {
        if (url == null || px <= 0) return url
        val want = step(px)
        SIZED_WH.matchEntire(url)?.let { m ->
            val w = m.groupValues[2].toIntOrNull() ?: return url
            val h = m.groupValues[3].toIntOrNull() ?: return url
            if (w <= 0 || h <= 0) return url
            // Keeps the shape: a 16:9 banner stays 16:9
            val (nw, nh) = if (w >= h) want to (want.toLong() * h / w).toInt() else (want.toLong() * w / h).toInt() to want
            return "${m.groupValues[1]}=w$nw-h$nh-l90-rj"
        }
        SIZED_S.matchEntire(url)?.let { m ->
            return "${m.groupValues[1]}=s$want${m.groupValues[3]}"
        }
        // A music video's frame. Desktop crops these square from mqdefault, the true 16:9 still
        // (see squareCropFriendly); hqdefault and sddefault are 4:3 with black bars, so unlike
        // Android this only lifts the 120 px `default` up to mqdefault, which every video has.
        if (want > 120) YTIMG_DEFAULT.matchEntire(url)?.let { m ->
            return "https://i.ytimg.com/vi/${m.groupValues[1]}/mqdefault.jpg"
        }
        return url
    }

    private val YTIMG_MQ = Regex("""^https://i\d?\.ytimg\.com/vi(?:_webp)?/([\w-]+)/mqdefault\.(?:jpg|webp)$""")

    /** Height of an mqdefault still, so the most a square crop of one can fill without stretching. */
    private const val MQ_HEIGHT = 180

    /**
     * The 1280x720 copy of a music video's still, when [url] is its 320x180 one and it is drawn
     * larger than that; null otherwise. Same true 16:9 frame, no black bars, but older and
     * low-resolution videos have none (a 404), so the caller must be ready to go back to [url].
     */
    fun sharperStill(url: String, px: Int): String? {
        if (px <= MQ_HEIGHT) return null
        val id = YTIMG_MQ.matchEntire(url)?.groupValues?.get(1) ?: return null
        return "https://i.ytimg.com/vi/$id/hq720.jpg"
    }
}

/**
 * Rewrites every art request to the size Coil is about to draw it at ([ArtUrl.sized]), so one
 * thumbnail URL serves a 40 dp row and a full-window Stage cover alike, each sharp. Runs before
 * Coil's fetchers, so the memory and disk caches key on the sized URL and a small copy never
 * stands in for a big one.
 */
class ArtSizeInterceptor : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val url = chain.request.data as? String ?: return chain.proceed()
        val size = chain.size
        val px = maxOf(size.width.pxOrElse { 0 }, size.height.pxOrElse { 0 }).takeIf { it > 0 } ?: UNKNOWN_SIZE_PX
        val sized = ArtUrl.sized(url, px) ?: url
        ArtUrl.sharperStill(sized, px)?.takeIf { it !in missing }?.let { still ->
            val result = chain.withRequest(chain.request.newBuilder().data(still).build()).proceed()
            if (result !is ErrorResult) return result
            // Only a real "no such picture" is remembered; offline must not cost the sharp one later
            if ((result.throwable as? HttpException)?.response?.code == 404) missing += still
        }
        if (sized == url) return chain.proceed()
        return chain.withRequest(chain.request.newBuilder().data(sized).build()).proceed()
    }

    /** Stills YouTube has no large copy of, so each is asked for once a session. */
    private val missing: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    private companion object {
        /** No size to go by (a request drawn at its own size): a cover big enough for the player. */
        const val UNKNOWN_SIZE_PX = 800
    }
}
