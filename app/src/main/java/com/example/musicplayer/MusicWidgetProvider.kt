package com.example.musicplayer

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.RemoteViews
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MusicWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        if (appWidgetIds.isEmpty()) return
        val pendingResult = goAsync()

        // 系统刷新/重新添加小组件时，从主 App 的持久化快照恢复真实状态，而不是固定显示占位文案。
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            var snapshot: PlaybackSnapshot? = null
            try {
                snapshot = PrefsManager(context.applicationContext).getPlaybackState()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "读取小组件播放快照失败", e)
            }

            try {
                withContext(Dispatchers.Main.immediate) {
                    val song = snapshot?.currentSong
                    for (appWidgetId in appWidgetIds) {
                        updateAppWidget(
                            context = context,
                            appWidgetManager = appWidgetManager,
                            appWidgetId = appWidgetId,
                            isPlaying = snapshot?.isPlaying == true,
                            songTitle = song?.title ?: "",
                            artist = song?.artist ?: ""
                        )
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "刷新小组件失败", e)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private const val TAG = "MusicWidgetProvider"

        fun updateAppWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int,
            isPlaying: Boolean,
            songTitle: String,
            artist: String
        ) {
            val views = RemoteViews(context.packageName, R.layout.widget_layout)

            val hasSong = songTitle.isNotBlank()
            views.setTextViewText(
                R.id.tvWidgetSong,
                if (hasSong) songTitle else "点击打开音乐播放器"
            )
            views.setTextViewText(
                R.id.tvWidgetArtist,
                when {
                    !hasSong -> "还没有可继续的歌曲"
                    artist.isBlank() -> "未知歌手"
                    else -> artist
                }
            )

            if (isPlaying) {
                views.setImageViewResource(R.id.btnWidgetPlayPause, android.R.drawable.ic_media_pause)
            } else {
                views.setImageViewResource(R.id.btnWidgetPlayPause, android.R.drawable.ic_media_play)
            }

            // 点歌名或空白区域：任务栈还在时回到原页面；任务不存在时启动主页。
            val openAppPendingIntent = getOpenAppPendingIntent(context)
            views.setOnClickPendingIntent(R.id.widgetRoot, openAppPendingIntent)
            views.setOnClickPendingIntent(R.id.tvWidgetSong, openAppPendingIntent)
            views.setOnClickPendingIntent(R.id.tvWidgetArtist, openAppPendingIntent)

            views.setOnClickPendingIntent(
                R.id.btnWidgetPlayPause,
                getControlPendingIntent(context, PlaybackService.ACTION_TOGGLE_PLAY, 1)
            )
            views.setOnClickPendingIntent(
                R.id.btnWidgetPrev,
                getControlPendingIntent(context, PlaybackService.ACTION_PREV, 2)
            )
            views.setOnClickPendingIntent(
                R.id.btnWidgetNext,
                getControlPendingIntent(context, PlaybackService.ACTION_NEXT, 3)
            )

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        private fun getOpenAppPendingIntent(context: Context): PendingIntent {
            // 获取系统标准的启动 Intent（等价于点击桌面 App 图标）。
            val intent = context.packageManager
                .getLaunchIntentForPackage(context.packageName)
                ?.apply {
                    // 保留已有任务栈；如果任务不存在则启动 MainActivity。
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                }
                ?: Intent(context, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }

            return PendingIntent.getActivity(
                context,
                100,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun getControlPendingIntent(
            context: Context,
            actionStr: String,
            requestCode: Int
        ): PendingIntent {
            // 用户点击小组件时通过前台服务 PendingIntent 启动，不再在 BroadcastReceiver 中直接 startService。
            val intent = Intent(context, PlaybackService::class.java).apply {
                action = actionStr
            }
            return PendingIntent.getForegroundService(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }
}
