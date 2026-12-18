package com.example.musicplayer

import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata

private const val EXTRA_SONG_ID = "song_id"
private const val EXTRA_SONG_DURATION = "song_duration"
private const val DEFAULT_SONG_DURATION = 30_000L

fun Song.toMediaItem(): MediaItem {
    val extras = Bundle().apply {
        putLong(EXTRA_SONG_ID, id)
        putLong(EXTRA_SONG_DURATION, duration)
    }
    return MediaItem.Builder()
        .setUri(path)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artist)
                .setExtras(extras)
                .build()
        )
        .build()
}

fun List<Song>.toMediaItems(): List<MediaItem> = map { it.toMediaItem() }

fun MediaItem.toSong(): Song {
    val extras = mediaMetadata.extras
    return Song(
        id = extras?.getLong(EXTRA_SONG_ID, 0L) ?: 0L,
        title = mediaMetadata.title?.toString()?.takeIf { it.isNotBlank() } ?: "未知歌曲",
        artist = mediaMetadata.artist?.toString()?.takeIf { it.isNotBlank() } ?: "未知歌手",
        path = localConfiguration?.uri?.toString() ?: "",
        duration = extras?.getLong(EXTRA_SONG_DURATION, DEFAULT_SONG_DURATION)
            ?: DEFAULT_SONG_DURATION
    )
}
