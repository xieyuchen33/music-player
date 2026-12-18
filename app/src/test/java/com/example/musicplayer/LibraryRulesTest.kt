package com.example.musicplayer

import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryRulesTest {

    private fun song(id: Long, path: String = "/music/$id.mp3") = Song(
        id = id,
        title = "歌曲$id",
        artist = "歌手$id",
        path = path,
        duration = 180_000L
    )

    @Test
    fun mergeSongs_keepsExistingOrderAndFirstCopyForDuplicatePath() {
        val first = song(1)
        val second = song(2)
        val third = song(3)
        val changedFirst = first.copy(title = "新标题")

        val merged = LibraryRules.mergeSongs(
            existing = listOf(first, second),
            incoming = listOf(second.copy(title = "重复项"), third, changedFirst)
        )

        assertEquals(listOf(first, second, third), merged)
    }

    @Test
    fun mergeSongs_ignoresBlankPaths() {
        val valid = song(1)
        val blank = song(2, path = "   ")

        assertEquals(listOf(valid), LibraryRules.mergeSongs(emptyList(), listOf(valid, blank)))
    }

    @Test
    fun removeSong_removesEveryEntryWithSamePath() {
        val keep = song(1)
        val removed = song(2)

        assertEquals(
            listOf(keep),
            LibraryRules.removeSong(listOf(keep, removed, removed.copy(id = 99)), removed.path)
        )
    }

    @Test
    fun searchHistory_trimsMovesDuplicateToFrontAndCapsAtEight() {
        val existing = listOf("周杰伦", "晴天", "林俊杰")

        assertEquals(
            listOf("晴天", "周杰伦", "林俊杰"),
            SearchHistoryRules.record(existing, "  晴天  ")
        )

        val nine = (1..9).map { "关键词$it" }
        val recorded = SearchHistoryRules.record(nine, "最新")
        assertEquals(8, recorded.size)
        assertEquals("最新", recorded.first())
        assertEquals("关键词7", recorded.last())
    }

    @Test
    fun searchHistory_ignoresBlankKeyword() {
        val existing = listOf("已有")
        assertEquals(existing, SearchHistoryRules.record(existing, "   "))
    }
}
