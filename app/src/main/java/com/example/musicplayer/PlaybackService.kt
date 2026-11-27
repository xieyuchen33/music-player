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
        // 1. 创建真正的播放器
        val player = ExoPlayer.Builder(this).build()
        player.repeatMode = Player.REPEAT_MODE_ALL // 循环模式

        // 监听播放状态的变化
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                super.onIsPlayingChanged(isPlaying)
                // 只要播放状态变了，立刻去刷新桌面小组件
                updateWidgetUI(isPlaying)
            }
        })

        // 2. 把播放器绑定到 MediaSession 上
        mediaSession = MediaSession.Builder(this, player).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    // 🚀 核心修改：接收来自桌面小组件和系统的各类指令
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        mediaSession?.let { session ->
            val player = session.player
            when (intent?.action) {
                // 兼容旧版本的小组件指令
                "ACTION_TOGGLE_FROM_WIDGET", "ACTION_TOGGLE_PLAY" -> {
                    if (player.isPlaying) {
                        player.pause()
                    } else {
                        if (player.mediaItemCount > 0) player.play()
                    }
                }
                "ACTION_PREV" -> {
                    if (player.mediaItemCount > 0) player.seekToPreviousMediaItem()
                }
                "ACTION_NEXT" -> {
                    if (player.mediaItemCount > 0) player.seekToNextMediaItem()
                }
            }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    // 当用户从后台任务列表划掉 App 时触发
    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        mediaSession?.player?.stop()
        mediaSession?.player?.release()
        stopSelf()
    }

    // 统一刷新桌面小组件 UI 的方法
    private fun updateWidgetUI(isPlaying: Boolean) {
        val appWidgetManager = AppWidgetManager.getInstance(this)
        val thisWidget = ComponentName(this, MusicWidgetProvider::class.java)
        val allWidgetIds = appWidgetManager.getAppWidgetIds(thisWidget)
        for (appWidgetId in allWidgetIds) {
            MusicWidgetProvider.updateAppWidget(this, appWidgetManager, appWidgetId, isPlaying)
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