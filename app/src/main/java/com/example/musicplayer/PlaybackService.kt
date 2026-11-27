package com.example.musicplayer

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

class PlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val player = ExoPlayer.Builder(this).build()
        player.repeatMode = Player.REPEAT_MODE_ALL

        // 🚀 核心改动：监听器加上 onMediaItemTransition
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                super.onIsPlayingChanged(isPlaying)
                updateWidgetUI(isPlaying)
            }

            // 当切歌时，也要刷新小组件的文字
            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
                super.onMediaItemTransition(mediaItem, reason)
                updateWidgetUI(player.isPlaying)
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
        mediaSession?.player?.stop()
        mediaSession?.player?.release()
        stopSelf()
    }

    // 🚀 核心改动：获取当前歌名，并传给小组件
    private fun updateWidgetUI(isPlaying: Boolean) {
        val currentTitle = mediaSession?.player?.currentMediaItem?.mediaMetadata?.title?.toString() ?: "未知歌曲"

        val appWidgetManager = AppWidgetManager.getInstance(this)
        val thisWidget = ComponentName(this, MusicWidgetProvider::class.java)
        val allWidgetIds = appWidgetManager.getAppWidgetIds(thisWidget)
        for (appWidgetId in allWidgetIds) {
            // 把 isPlaying 和 currentTitle 一起传过去
            MusicWidgetProvider.updateAppWidget(this, appWidgetManager, appWidgetId, isPlaying, currentTitle)
        }
    }

    override fun onDestroy() {
        mediaSession?.run {
            player.release()
            release()
            mediaSession = null
        }
        super.onDestroy()
    }
}