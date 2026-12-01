package com.lyrenne.android.lyrics

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsPlaceholderTest {
    @Test
    fun kugouInstrumentalNoticesAreNotLyrics() {
        assertTrue(LyricsPlaceholder.isNotice(listOf("纯音乐，请欣赏")))
        assertTrue(LyricsPlaceholder.isNotice(listOf("", "此歌曲为没有填词的纯音乐，请您欣赏", "")))
        assertTrue(LyricsPlaceholder.isNotice(listOf("作曲 : John Coltrane", "纯音乐，请欣赏")))
    }

    @Test
    fun realLyricsStay() {
        assertFalse(LyricsPlaceholder.isNotice(listOf("울 엄마 귀한 자식 Baby", "직업은 댄스 가수 Baby")))
        assertFalse(LyricsPlaceholder.isNotice(listOf("我爱纯音乐", "第二行", "第三行", "第四行")))
        assertFalse(LyricsPlaceholder.isNotice(emptyList()))
    }
}
