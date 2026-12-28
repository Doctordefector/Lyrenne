package com.lyrenne.desktop.art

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
    fun `video stills stay 16 by 9 for the square crop`() {
        // mqdefault is the true 16:9 frame squareCropFriendly picks; hqdefault would bring the black bars back
        val mq = "https://i.ytimg.com/vi/dQw4w9WgXcQ/mqdefault.jpg"
        assertEquals(mq, ArtUrl.sized(mq, 800))
        assertEquals(mq, ArtUrl.sized("https://i.ytimg.com/vi/dQw4w9WgXcQ/default.jpg?sqp=abc", 800))
        val small = "https://i.ytimg.com/vi/dQw4w9WgXcQ/default.jpg"
        assertEquals(small, ArtUrl.sized(small, 100))
    }

    @Test
    fun `a video still drawn large asks for the 1280 wide copy`() {
        val mq = "https://i.ytimg.com/vi/dQw4w9WgXcQ/mqdefault.jpg"
        assertEquals("https://i.ytimg.com/vi/dQw4w9WgXcQ/hq720.jpg", ArtUrl.sharperStill(mq, 400))
        assertNull(ArtUrl.sharperStill(mq, 48))
        assertNull(ArtUrl.sharperStill("https://lh3.googleusercontent.com/abc=w800-h800-l90-rj", 800))
    }

    @Test
    fun `unknown hosts and nulls pass through`() {
        assertNull(ArtUrl.sized(null, 500))
        assertEquals("https://example.com/a=w60-h60", ArtUrl.sized("https://example.com/a=w60-h60", 500))
        assertEquals("file:///C:/Music/cover.jpg", ArtUrl.sized("file:///C:/Music/cover.jpg", 500))
    }

    @Test
    fun `steps round up and cap`() {
        assertEquals(120, ArtUrl.step(1))
        assertEquals(544, ArtUrl.step(300))
        assertEquals(1200, ArtUrl.step(5000))
    }
}
