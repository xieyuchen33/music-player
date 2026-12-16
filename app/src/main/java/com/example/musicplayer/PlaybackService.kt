package com.example.musicplayer

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.os.CountDownTimer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private var sleepTimer: CountDownTimer? = null
    private var isTaskRemoved = false

    companion object {
        @Volatile
        var sleepTimerEndTime: Long = 0L
    }

    override fun onCreate() {
        super.onCreate()
        val player = ExoPlayer.Builder(this).build()

        // 默认顺序播放：列表顺序，播完回第一首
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

        // 🚀 服务启动时恢复上次队列、当前歌曲和进度（不自动播放）
        restoreSavedState(player)
    }

    private fun restoreSavedState(player: Player) {
        if (player.mediaItemCount > 0) return

        val prefs = PrefsManager(applicationContext)
        val queue = runBlocking { prefs.getSavedQueue() }
        if (queue.isEmpty()) return

        val savedIndex = runBlocking { prefs.getSavedIndex() }.coerceIn(0, queue.size - 1)
        val savedPosition = runBlocking { prefs.getSavedPosition() }.coerceAtLeast(0L)

        val items = queue.map { song ->
            val extras = Bundle().apply {
                putLong("song_id", song.id)
                putLong("song_duration", song.duration)
            }
            MediaItem.Builder()
                .setUri(song.path)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(song.title)
                        .setArtist(song.artist)
                        .setExtras(extras)
                        .build()
                ).build()
        }

        player.setMediaItems(items, savedIndex, savedPosition)
        player.prepare()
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

                "ACTION_START_SLEEP_TIMER" -> {
                    val millis = intent.getLongExtra("EXTRA_MILLIS", 0L)
                    if (millis > 0) startSleepTimer(millis)
                }
                "ACTION_CANCEL_SLEEP_TIMER" -> {
                    cancelSleepTimer()
                }
            }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    private fun startSleepTimer(durationMs: Long) {
        sleepTimer?.cancel()
        sleepTimerEndTime = System.currentTimeMillis() + durationMs
        sleepTimer = object : CountDownTimer(durationMs, 1000) {
            override fun onTick(millisUntilFinished: Long) {}
            override fun onFinish() {
                sleepTimerEndTime = 0L
                mediaSession?.player?.pause()
            }
        }.start()
    }

    private fun cancelSleepTimer() {
        sleepTimer?.cancel()
        sleepTimer = null
        sleepTimerEndTime = 0L
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        saveCurrentStateBlocking()
        isTaskRemoved = true

        sleepTimer?.cancel()
        sleepTimer = null
        sleepTimerEndTime = 0L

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
        // 只有不是任务划掉触发的销毁才再保存一次，避免释放后位置变 0 覆盖已保存进度
        if (!isTaskRemoved) {
            saveCurrentStateBlocking()
        }
        sleepTimer?.cancel()
        sleepTimer = null
        sleepTimerEndTime = 0L
        mediaSession?.run {
            player.release()
            release()
            mediaSession = null
        }
        super.onDestroy()
    }
}