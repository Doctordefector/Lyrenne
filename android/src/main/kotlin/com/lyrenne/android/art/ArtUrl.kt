package com.lyrenne.android.art

/**
 * Asks YouTube's image servers for art at the size it is drawn. The URLs innertube hands out are
 * whatever the list it came from needed: a Liked Music row carries a 60 or 120 px cover, and that
 * same URL used to be stretched over a full-width player, which is why covers looked blurry.
 *
 * Google's image hosts resize on request through the suffix after `=`, so the size is rewritten
 * there. Sizes are rounded up to a few steps, so a cover drawn at 47 dp and at 48 dp shares one
 * cache entry. Anything not recognised is returned unchanged.
 */
object ArtUrl {
    /** The steps a request is rounded up to, in pixels. 1200 is where YouTube's own covers top out. */
    private val STEPS = intArrayOf(120, 226, 544, 800, 1200)

    private val SIZED_WH = Regex("""^(https://(?:lh\d|yt\d)\.(?:googleusercontent|ggpht)\.com/.+)=w(\d+)-h(\d+)[^/]*$""")
    private val SIZED_S = Regex("""^(https://(?:lh\d|yt\d)\.(?:googleusercontent|ggpht)\.com/.+)=s(\d+)([^/]*)$""")
    private val YTIMG = Regex("""^https://i\d?\.ytimg\.com/vi(?:_webp)?/([\w-]+)/(default|mqdefault)\.(?:jpg|webp)(?:\?.*)?$""")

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
            // Keeps the shape: a 16:9 video still stays 16:9
            val (nw, nh) = if (w >= h) want to (want.toLong() * h / w).toInt() else (want.toLong() * w / h).toInt() to want
            return "${m.groupValues[1]}=w$nw-h$nh-l90-rj"
        }
        SIZED_S.matchEntire(url)?.let { m ->
            return "${m.groupValues[1]}=s$want${m.groupValues[3]}"
        }
        // A music video's frame: the small stills go up to hqdefault, which every video has
        // (maxresdefault and sddefault are missing on many, and a 404 shows no cover at all)
        if (want > 180) YTIMG.matchEntire(url)?.let { m ->
            return "https://i.ytimg.com/vi/${m.groupValues[1]}/hqdefault.jpg"
        }
        return url
    }
}
