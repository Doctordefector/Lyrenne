package com.lyrenne.android.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Routing only: ICU is Android's, so a fake stands in and records which transform was asked for. */
class RomanizerTest {
    private val asked = mutableListOf<String>()
    private val r = Romanizer { id, text -> asked += id; "<$id:$text>" }

    @Test
    fun latinLinesGetNothing() {
        assertTrue(r.romanize(listOf("Hello there", "1, 2, 3")).isEmpty())
    }

    @Test
    fun hangulUsesTheSharedKoreanRomanizerNotIcu() {
        val out = r.romanize(listOf("사랑해"))
        assertEquals("saranghae", out["사랑해"])
        assertTrue(asked.isEmpty())
    }

    @Test
    fun cyrillicPicksTheLanguageFromItsLetters() {
        r.romanize(listOf("Привіт, як справи"))
        assertTrue(asked.all { it.startsWith("Ukrainian-Latin/BGN") })
        asked.clear()
        r.romanize(listOf("Привет мир"))
        assertTrue(asked.all { it.startsWith("Russian-Latin/BGN") })
    }

    @Test
    fun japaneseKanjiLinesAreLeftAloneRatherThanReadAsChinese() {
        val out = r.romanize(listOf("ありがとう", "東京の空"))
        assertTrue(out.containsKey("ありがとう"))
        assertNull(out["東京の空"])
    }

    @Test
    fun chineseWithoutKanaGoesThroughAnyLatin() {
        r.romanize(listOf("我爱你"))
        assertEquals(listOf("Any-Latin; NFC"), asked)
    }

    @Test
    fun scriptsWithoutWrittenVowelsGetNothing() {
        assertFalse(Romanizer.needsRomanization("مرحبا"))
        assertFalse(Romanizer.needsRomanization("שלום"))
        assertTrue(r.romanize(listOf("مرحبا")).isEmpty())
    }

    @Test
    fun aMissingTransformMeansNoReading() {
        val none = Romanizer { _, _ -> null }
        assertTrue(none.romanize(listOf("Привет", "我爱你")).isEmpty())
    }
}
