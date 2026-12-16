package com.example.musicplayer

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

class PlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val player = ExoPlayer.Builder(this).build()

        // 🚀 默认：顺序播放（按列表顺序，最后一首播完回到第一首）
        player.repeatMode = Player.REPEAT_MODE_ALL
        player.shuffleModeEnabled = false

        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                super.onIsPlayingChanged(isPlaying)
                updateWidgetUI(isPlaying)
                saveCurrentStateAsync()
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                super.onMediaItemTransition(mediaItem, reason)
                updateWidgetUI(player.isPlaying)
                saveCurrentStateAsync()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                super.onPlaybackStateChanged(playbackState)
                if (playbackState == Player.STATE_READY) {
                    saveCurrentStateAsync()
                }
            }
        })

        mediaSession = MediaSession.Builder(this, player).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        mediaSession?.let { session ->
            val player = session.player
            when (intent?.action) {
                "ACTION_TOGGLE_FROM_WIDGET", "ACTION_TOGGLE_PLAY" -> {
                    if (player.isPlaying) player.pause() else if (player.mediaItemCount > 0) player.play()
                }
                "ACTION_PREV" -> if (player.mediaItemCount > 0) player.seekToPreviousMediaItem()
                "ACTION_NEXT" -> if (player.mediaItemCount > 0) player.seekToNextMediaItem()
            }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        saveCurrentStateBlocking()
        mediaSession?.player?.stop()
        mediaSession?.player?.release()
        stopSelf()
    }

    private fun saveCurrentStateAsync() {
        val player = mediaSession?.player ?: return
        if (player.mediaItemCount == 0) return
        val queue = buildSongQueue(player)
        val index = player.currentMediaItemIndex
        val pos = player.currentPosition

        Thread {
            runBlocking(Dispatchers.IO) {
                PrefsManager(applicationContext).savePlaybackState(queue, index, pos)
            }
        }.start()
    }

    private fun saveCurrentStateBlocking() {
        val player = mediaSession?.player ?: return
        if (player.mediaItemCount == 0) return
        val queue = buildSongQueue(player)
        val index = player.currentMediaItemIndex
        val pos = player.currentPosition

        runBlocking(Dispatchers.IO) {
            PrefsManager(applicationContext).savePlaybackState(queue, index, pos)
        }
    }

    private fun buildSongQueue(player: Player): List<Song> {
        val list = mutableListOf<Song>()
        for (i in 0 until player.mediaItemCount) {
            val item = player.getMediaItemAt(i)
            val extras = item.mediaMetadata.extras
            list.add(
                Song(
                    id = extras?.getLong("song_id", 0L) ?: 0L,
                    title = item.mediaMetadata.title?.toString() ?: "未知歌曲",
                    artist = item.mediaMetadata.artist?.toString() ?: "未知歌手",
                    path = item.localConfiguration?.uri?.toString() ?: "",
                    duration = extras?.getLong("song_duration", 30000L) ?: 30000L
                )
            )
        }
        return list
    }

    private fun updateWidgetUI(isPlaying: Boolean) {
        val currentTitle = mediaSession?.player?.currentMediaItem?.mediaMetadata?.title?.toString() ?: "未知歌曲"
        val appWidgetManager = AppWidgetManager.getInstance(this)
        val thisWidget = ComponentName(this, MusicWidgetProvider::class.java)
        val allWidgetIds = appWidgetManager.getAppWidgetIds(thisWidget)
        for (appWidgetId in allWidgetIds) {
            MusicWidgetProvider.updateAppWidget(this, appWidgetManager, appWidgetId, isPlaying, currentTitle)
        }
    }

    override fun onDestroy() {
        saveCurrentStateBlocking()
        mediaSession?.run {
            player.release()
            release()
            mediaSession = null
        }
        super.onDestroy()
    }
}