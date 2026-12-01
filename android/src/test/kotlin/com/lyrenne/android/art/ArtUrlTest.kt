package com.lyrenne.android.art

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ArtUrlTest {
    @Test
    fun `a small square cover is asked for at the drawn size`() {
        val url = "https://lh3.googleusercontent.com/abc_DEF-123=w60-h60-l90-rj"
        assertEquals("https://lh3.googleusercontent.com/abc_DEF-123=w1200-h1200-l90-rj", ArtUrl.sized(url, 1080))
        assertEquals("https://lh3.googleusercontent.com/abc_DEF-123=w226-h226-l90-rj", ArtUrl.sized(url, 140))
    }

    @Test
    fun `a wide image keeps its shape`() {
        val url = "https://lh3.googleusercontent.com/xyz=w400-h225-p-l90-rj"
        assertEquals("https://lh3.googleusercontent.com/xyz=w544-h306-l90-rj", ArtUrl.sized(url, 500))
    }

    @Test
    fun `artist images sized with s keep their other flags`() {
        val url = "https://yt3.ggpht.com/abc=s88-c-k-c0x00ffffff-no-rj"
        assertEquals("https://yt3.ggpht.com/abc=s544-c-k-c0x00ffffff-no-rj", ArtUrl.sized(url, 400))
        val gu = "https://yt3.googleusercontent.com/abc=s120"
        assertEquals("https://yt3.googleusercontent.com/abc=s1200", ArtUrl.sized(gu, 2000))
    }

    @Test
    fun `small video stills go up to hqdefault, big ones stay`() {
        assertEquals(
            "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg",
            ArtUrl.sized("https://i.ytimg.com/vi/dQw4w9WgXcQ/mqdefault.jpg?sqp=abc&rs=def", 800),
        )
        val sd = "https://i.ytimg.com/vi/dQw4w9WgXcQ/sddefault.jpg?sqp=abc"
        assertEquals(sd, ArtUrl.sized(sd, 800))
        val small = "https://i.ytimg.com/vi/dQw4w9WgXcQ/default.jpg"
        assertEquals(small, ArtUrl.sized(small, 120))
    }

    @Test
    fun `unknown hosts and nulls pass through`() {
        assertNull(ArtUrl.sized(null, 500))
        assertEquals("https://example.com/a=w60-h60", ArtUrl.sized("https://example.com/a=w60-h60", 500))
        assertEquals("file:///data/cover.jpg", ArtUrl.sized("file:///data/cover.jpg", 500))
    }

    @Test
    fun `steps round up and cap`() {
        assertEquals(120, ArtUrl.step(1))
        assertEquals(544, ArtUrl.step(300))
        assertEquals(1200, ArtUrl.step(5000))
    }
}
