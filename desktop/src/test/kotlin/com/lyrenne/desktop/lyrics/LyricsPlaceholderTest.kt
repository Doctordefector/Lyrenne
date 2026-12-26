package com.lyrenne.desktop.lyrics

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsPlaceholderTest {
    @Test
    fun `KuGou instrumental notices are not lyrics`() {
        assertTrue(LyricsPlaceholder.isNotice(listOf("纯音乐，请欣赏")))
        assertTrue(LyricsPlaceholder.isNotice(listOf("", "此歌曲为没有填词的纯音乐，请您欣赏", "")))
        assertTrue(LyricsPlaceholder.isNotice(listOf("作曲 : John Coltrane", "纯音乐，请欣赏")))
    }

    @Test
    fun `the notice as KuGou sends it, LRC with tags`() {
        val lrc = "[ar:John Coltrane]\n[ti:Naima]\n[00:00.00]纯音乐，请欣赏\n"
        assertTrue(LyricsPlaceholder.isNotice(lrc))
    }

    @Test
    fun `real lyrics stay`() {
        assertFalse(LyricsPlaceholder.isNotice(listOf("울 엄마 귀한 자식 Baby", "직업은 댄스 가수 Baby")))
        assertFalse(LyricsPlaceholder.isNotice(listOf("我爱纯音乐", "第二行", "第三行", "第四行")))
        assertFalse(LyricsPlaceholder.isNotice(emptyList()))
        assertFalse(LyricsPlaceholder.isNotice("[00:01.00]Hello\n[00:03.00]It's me\n"))
    }
}
