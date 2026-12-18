package com.example.musicplayer

data class PlaybackSnapshot(
    val queue: List<Song>,
    val currentIndex: Int,
    val positionMs: Long,
    val isPlaying: Boolean = false
) {
    val currentSong: Song?
        get() = queue.getOrNull(currentIndex)
}
