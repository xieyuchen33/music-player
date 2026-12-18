package com.example.musicplayer

import android.app.NotificationChannel
import android.app.NotificationManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private var sleepTimerJob: Job? = null
    private var isTaskRemoved = false
    private var isRestoring = true
    private var isShuttingDown = false
    private var widgetPlaceholderActive = false

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val persistenceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val saveRequests = Channel<PersistenceRequest>(Channel.CONFLATED)
    private var progressSaveJob: Job? = null
    private val pendingWidgetActions = mutableListOf<String>()

    private sealed class PersistenceRequest {
        data class SaveSnapshot(val snapshot: PlaybackSnapshot) : PersistenceRequest()
        object MarkStopped : PersistenceRequest()
    }

    companion object {
        @Volatile
        var sleepTimerEndTime: Long = 0L

        const val ACTION_TOGGLE_PLAY = "ACTION_TOGGLE_PLAY"
        const val ACTION_TOGGLE_FROM_WIDGET = "ACTION_TOGGLE_FROM_WIDGET"
        const val ACTION_PREV = "ACTION_PREV"
        const val ACTION_NEXT = "ACTION_NEXT"
        const val ACTION_START_SLEEP_TIMER = "ACTION_START_SLEEP_TIMER"
        const val ACTION_CANCEL_SLEEP_TIMER = "ACTION_CANCEL_SLEEP_TIMER"

        private const val TAG = "PlaybackService"
        private const val PROGRESS_SAVE_INTERVAL_MS = 5_000L
        private const val WIDGET_CHANNEL_ID = "widget_command_channel"
        private const val WIDGET_PLACEHOLDER_NOTIFICATION_ID = 2002

        val widgetActions = setOf(ACTION_TOGGLE_PLAY, ACTION_TOGGLE_FROM_WIDGET, ACTION_PREV, ACTION_NEXT)
    }

    override fun onCreate() {
        super.onCreate()
        val player = ExoPlayer.Builder(this).build()

        // 默认列表循环：按列表顺序播放，播完最后一首回到第一首。
        player.repeatMode = Player.REPEAT_MODE_ALL
        player.shuffleModeEnabled = false

        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isShuttingDown) return
                updateWidgetUI(isPlaying)
                enqueueStateSave(isPlayingOverride = isPlaying)
                updateProgressSaveLoop(isPlaying)
            }

            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
                if (isShuttingDown) return
                updateWidgetUI(player.isPlaying)
                enqueueStateSave()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (isShuttingDown) return
                if (playbackState == Player.STATE_READY) {
                    enqueueStateSave()
                }
            }

            override fun onEvents(player: Player, events: Player.Events) {
                if (isShuttingDown) return
                if (events.contains(Player.EVENT_POSITION_DISCONTINUITY)) {
                    enqueueStateSave()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (isShuttingDown) return
                updateWidgetUI(false)
                enqueueStateSave(isPlayingOverride = false)
            }
        })

        startPersistenceConsumer()
        val session = MediaSession.Builder(this, player).build()
        mediaSession = session
        // MediaSessionService 只会在 Controller 绑定时自动登记会话；小组件直接启动服务时没有
        // 这个绑定过程，必须显式 addSession，Media3 才能接管通知并在播放时转入前台。
        addSession(session)

        // 恢复放到带生命周期的协程里完成，onCreate 不再阻塞主线程。
        restoreSavedState()
    }

    /** 所有保存请求由同一个消费协程按顺序写入，CONFLATED 保证积压时只保留最新快照。 */
    private fun startPersistenceConsumer() {
        val prefs = PrefsManager(applicationContext)
        persistenceScope.launch {
            try {
                for (request in saveRequests) {
                    try {
                        when (request) {
                            is PersistenceRequest.SaveSnapshot -> prefs.savePlaybackState(request.snapshot)
                            PersistenceRequest.MarkStopped -> {
                                val saved = prefs.getPlaybackState()
                                if (saved != null && saved.isPlaying) {
                                    prefs.savePlaybackState(saved.copy(isPlaying = false))
                                }
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e(TAG, "保存播放状态失败", e)
                    }
                }
            } finally {
                persistenceScope.cancel()
            }
        }
    }

    private fun restoreSavedState() {
        serviceScope.launch {
            val saved = try {
                withContext(Dispatchers.IO) {
                    PrefsManager(applicationContext).getPlaybackState()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "读取上次播放状态失败", e)
                null
            }
            if (isShuttingDown) return@launch

            val session = mediaSession
            if (session == null) {
                isRestoring = false
                return@launch
            }
            val player = session.player

            if (player.mediaItemCount == 0 && saved != null && saved.queue.isNotEmpty()) {
                val index = saved.currentIndex.coerceIn(saved.queue.indices)
                val duration = saved.queue[index].duration
                val position = if (duration > 0L) {
                    saved.positionMs.coerceIn(0L, duration)
                } else {
                    saved.positionMs.coerceAtLeast(0L)
                }
                player.setMediaItems(saved.queue.toMediaItems(), index, position)
                player.prepare()
                updateWidgetUI(false)
                // 进程重建后保持暂停，并修正上次异常退出可能遗留的“正在播放”标记。
                enqueueStateSave(isPlayingOverride = false)
            } else if (saved == null && player.mediaItemCount == 0) {
                updateWidgetUI(false)
            }

            isRestoring = false
            val pending = pendingWidgetActions.toList()
            pendingWidgetActions.clear()
            pending.forEach { action -> applyWidgetAction(session, action) }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        val session = mediaSession
        if (session != null && action in widgetActions) {
            // 桌面小组件通过 PendingIntent.getForegroundService 触发，服务必须立即进入前台。
            // Media3 在暂停状态下不会主动进入前台，所以先用临时通知满足系统 5 秒约束；
            // 若命令最终开始播放，Media3 会用同一个通知 ID 接管为正常的媒体通知。
            if (!session.player.playWhenReady) {
                showWidgetPlaceholderNotification(session.player)
                widgetPlaceholderActive = true
            }
            if (isRestoring) {
                pendingWidgetActions.add(action!!)
            } else {
                applyWidgetAction(session, action!!)
            }
            return super.onStartCommand(intent, flags, startId)
        }

        when (action) {
            ACTION_START_SLEEP_TIMER -> {
                val millis = intent?.getLongExtra("EXTRA_MILLIS", 0L) ?: 0L
                if (millis > 0) startSleepTimer(millis)
            }

            ACTION_CANCEL_SLEEP_TIMER -> cancelSleepTimer()
        }
        return super.onStartCommand(intent, flags, startId)
    }

    private fun showWidgetPlaceholderNotification(player: Player) {
        val notificationManager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            WIDGET_CHANNEL_ID,
            "音乐播放控制",
            NotificationManager.IMPORTANCE_LOW
        ).apply { setShowBadge(false) }
        notificationManager.createNotificationChannel(channel)

        val title = player.currentMediaItem?.mediaMetadata?.title?.toString()?.takeIf { it.isNotBlank() }
        val text = if (title != null) {
            "$title · 正在处理桌面小组件操作…"
        } else {
            "正在处理桌面小组件操作…"
        }
        val notification = NotificationCompat.Builder(this, WIDGET_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_music_note)
            .setContentTitle("音乐播放器")
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setSilent(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                WIDGET_PLACEHOLDER_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(WIDGET_PLACEHOLDER_NOTIFICATION_ID, notification)
        }
    }

    private fun applyWidgetAction(session: MediaSession, action: String) {
        val player = session.player
        when (action) {
            ACTION_TOGGLE_PLAY, ACTION_TOGGLE_FROM_WIDGET -> {
                if (player.isPlaying) {
                    player.pause()
                } else if (player.mediaItemCount > 0) {
                    player.play()
                }
            }

            ACTION_PREV -> if (player.mediaItemCount > 0 && player.hasPreviousMediaItem()) {
                player.seekToPreviousMediaItem()
            }

            ACTION_NEXT -> if (player.mediaItemCount > 0 && player.hasNextMediaItem()) {
                player.seekToNextMediaItem()
            }
        }

        if (widgetPlaceholderActive) {
            widgetPlaceholderActive = false
            if (!player.playWhenReady && !player.isPlaying) {
                // 暂停状态下的上一首/下一首/空队列命令已完成，不保留临时前台通知。
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            } else {
                // 播放已开始，Media3 将用自己的媒体通知 ID 接管前台；清掉临时占位通知。
                serviceScope.launch {
                    delay(1_000L)
                    getSystemService(NotificationManager::class.java)
                        .cancel(WIDGET_PLACEHOLDER_NOTIFICATION_ID)
                }
            }
        }

        if (player.mediaItemCount == 0) {
            // 没有可恢复的歌单时，不留下空的常驻前台通知。
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun startSleepTimer(durationMs: Long) {
        sleepTimerJob?.cancel()
        sleepTimerEndTime = System.currentTimeMillis() + durationMs
        sleepTimerJob = serviceScope.launch {
            delay(durationMs)
            sleepTimerEndTime = 0L
            mediaSession?.player?.pause()
        }
    }

    private fun cancelSleepTimer() {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        sleepTimerEndTime = 0L
    }

    private fun updateProgressSaveLoop(isPlaying: Boolean) {
        progressSaveJob?.cancel()
        progressSaveJob = null
        if (!isPlaying) return

        progressSaveJob = serviceScope.launch {
            while (isActive) {
                delay(PROGRESS_SAVE_INTERVAL_MS)
                if (mediaSession?.player?.isPlaying == true) {
                    enqueueStateSave()
                }
            }
        }
    }

    private fun enqueueStateSave(isPlayingOverride: Boolean? = null): Boolean {
        val player = mediaSession?.player ?: return false
        if (player.mediaItemCount == 0) return false

        val queue = buildSongQueue(player)
        val index = player.currentMediaItemIndex.coerceIn(queue.indices)
        val snapshot = PlaybackSnapshot(
            queue = queue,
            currentIndex = index,
            positionMs = player.currentPosition.coerceAtLeast(0L),
            isPlaying = isPlayingOverride ?: player.isPlaying
        )
        return saveRequests.trySend(PersistenceRequest.SaveSnapshot(snapshot)).isSuccess
    }

    private fun persistStoppedState() {
        if (!enqueueStateSave(isPlayingOverride = false)) {
            saveRequests.trySend(PersistenceRequest.MarkStopped)
        }
    }

    private fun buildSongQueue(player: Player): List<Song> {
        return List(player.mediaItemCount) { index -> player.getMediaItemAt(index).toSong() }
    }

    private fun updateWidgetUI(isPlaying: Boolean) {
        val metadata = mediaSession?.player?.currentMediaItem?.mediaMetadata
        val title = metadata?.title?.toString()?.takeIf { it.isNotBlank() } ?: "暂无播放歌曲"
        val artist = metadata?.artist?.toString()?.takeIf { it.isNotBlank() } ?: ""
        val appWidgetManager = AppWidgetManager.getInstance(this)
        val thisWidget = ComponentName(this, MusicWidgetProvider::class.java)
        val allWidgetIds = appWidgetManager.getAppWidgetIds(thisWidget)
        for (appWidgetId in allWidgetIds) {
            MusicWidgetProvider.updateAppWidget(
                this,
                appWidgetManager,
                appWidgetId,
                isPlaying,
                title,
                artist
            )
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        isTaskRemoved = true
        isShuttingDown = true

        // 保留“划掉最近任务就停止播放”的产品行为，但先把暂停状态写入并同步桌面小组件。
        persistStoppedState()
        updateWidgetUI(false)

        pendingWidgetActions.clear()
        progressSaveJob?.cancel()
        cancelSleepTimer()

        mediaSession?.player?.stop()
        mediaSession?.player?.release()
        stopSelf()
    }

    override fun onDestroy() {
        if (!isTaskRemoved) {
            isShuttingDown = true
            persistStoppedState()
            updateWidgetUI(false)
        }

        saveRequests.close()
        if (!isTaskRemoved) {
            progressSaveJob?.cancel()
            cancelSleepTimer()
        }
        serviceScope.cancel()

        val session = mediaSession
        mediaSession = null
        if (session != null) {
            if (!isTaskRemoved) {
                session.player.release()
            }
            session.release()
        }
        super.onDestroy()
    }
}
