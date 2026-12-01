package com.lyrenne.android.art

import coil3.intercept.Interceptor
import coil3.request.ImageResult
import coil3.size.pxOrElse

/**
 * Rewrites every art request to the size Coil is about to draw it at ([ArtUrl.sized]), so one
 * Track.artUrl serves a 44 dp row and a full-screen cover alike, each sharp. Runs before Coil's
 * engine, so the memory and disk caches key on the sized URL and a small copy never stands in
 * for a big one.
 */
class ArtSizeInterceptor : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val url = chain.request.data as? String ?: return chain.proceed()
        val size = chain.size
        val px = maxOf(size.width.pxOrElse { 0 }, size.height.pxOrElse { 0 }).takeIf { it > 0 } ?: UNKNOWN_SIZE_PX
        val sized = ArtUrl.sized(url, px)
        if (sized == url) return chain.proceed()
        return chain.withRequest(chain.request.newBuilder().data(sized).build()).proceed()
    }

    private companion object {
        /** No size to go by (a request that draws at its own size): a cover big enough for a player. */
        const val UNKNOWN_SIZE_PX = 800
    }
}
