package com.lyrenne.desktop.art

import coil3.ColorImage
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.decode.DataSource
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.network.HttpException
import coil3.network.NetworkResponse
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.Collections

/** Large video stills through a real ImageLoader, with the network replaced by [answer]. */
class ArtSizeInterceptorTest {
    private val mq = "https://i.ytimg.com/vi/dQw4w9WgXcQ/mqdefault.jpg"
    private val hq = "https://i.ytimg.com/vi/dQw4w9WgXcQ/hq720.jpg"
    private val asked = Collections.synchronizedList(ArrayList<String>())
    private var answer: (String) -> Exception? = { null }

    private val loader = ImageLoader.Builder(PlatformContext.INSTANCE)
        .memoryCache(null)
        .components {
            add(ArtSizeInterceptor())
            add(Fetcher.Factory<coil3.Uri> { data, _, _ ->
                Fetcher {
                    asked += data.toString()
                    answer(data.toString())?.let { throw it }
                    ImageFetchResult(ColorImage(), isSampled = false, dataSource = DataSource.NETWORK)
                }
            })
        }
        .build()

    private fun load(px: Int) = runBlocking {
        loader.execute(ImageRequest.Builder(PlatformContext.INSTANCE).data(mq).size(px).build())
    }

    @Test
    fun `a large cover uses the sharp still, a row keeps the small one`() {
        assertTrue(load(400) is SuccessResult)
        assertTrue(load(40) is SuccessResult)
        assertEquals(listOf(hq, mq), asked)
    }

    @Test
    fun `a video without a sharp still falls back, and is asked once`() {
        answer = { if (it == hq) HttpException(NetworkResponse(code = 404)) else null }
        assertTrue(load(400) is SuccessResult)
        assertTrue(load(400) is SuccessResult)
        assertEquals(listOf(hq, mq, mq), asked)
    }

    @Test
    fun `a network failure falls back but is tried again`() {
        answer = { if (it == hq) IOException("offline") else null }
        assertTrue(load(400) is SuccessResult)
        answer = { null }
        load(400)
        assertEquals(listOf(hq, mq, hq), asked)
    }
}
