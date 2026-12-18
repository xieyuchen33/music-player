package com.example.musicplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackSnapshotTest {

    private val queue = listOf(
        Song(1L, "一", "甲", "/music/1.mp3", 1000L),
        Song(2L, "二", "乙", "/music/2.mp3", 2000L)
    )

    @Test
    fun currentSong_returnsTrackAtCurrentIndex() {
        val snapshot = PlaybackSnapshot(queue, currentIndex = 1, positionMs = 500L)
        assertEquals(queue[1], snapshot.currentSong)
    }

    @Test
    fun currentSong_returnsNullForInvalidIndex() {
        assertNull(PlaybackSnapshot(queue, currentIndex = -1, positionMs = 0L).currentSong)
        assertNull(PlaybackSnapshot(queue, currentIndex = 2, positionMs = 0L).currentSong)
    }
}
