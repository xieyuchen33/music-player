package com.example.musicplayer

import org.junit.Assert.assertEquals
import org.junit.Test

class LyricsProcessorTest {

    @Test
    fun cleanTitle_removesBracketsFeaturingAndVersionSuffix() {
        assertEquals("晴天", LyricsProcessor.cleanTitle("晴天 (Live) [Remastered]"))
        assertEquals("Shape of You", LyricsProcessor.cleanTitle("Shape of You - Remastered"))
        assertEquals("夜曲", LyricsProcessor.cleanTitle("夜曲（现场版）"))
        assertEquals("See You Again", LyricsProcessor.cleanTitle("See You Again feat. Charlie Puth"))
    }

    @Test
    fun toPlainLyrics_removesMetadataTimestampsBomAndBlankLines() {
        val raw = "\uFEFF[ti:晴天]\r\n[ar:周杰伦]\r\n" +
            "[00:00.00]故事的小黄花\r\n" +
            "[00:04.23][00:10.00]从出生那年就飘着\r\n" +
            "[00:20.00]\r\n\r\n"

        assertEquals(
            "故事的小黄花\n从出生那年就飘着",
            LyricsProcessor.toPlainLyrics(raw)
        )
    }

    @Test
    fun toPlainLyrics_keepsPlainLyricsWithoutTimestamps() {
        assertEquals(
            "第一句\n第二句",
            LyricsProcessor.toPlainLyrics(" 第一句 \n\n 第二句 ")
        )
    }
}
