package com.example.musicplayer

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

class MusicWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (appWidgetId in appWidgetIds) {
            updateAppWidget(context, appWidgetManager, appWidgetId, false, "点击控制音乐")
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == "ACTION_TOGGLE_PLAY" ||
            intent.action == "ACTION_PREV" ||
            intent.action == "ACTION_NEXT"
        ) {
            val serviceIntent = Intent(context, PlaybackService::class.java).apply {
                action = intent.action
            }
            context.startService(serviceIntent)
        }
    }

    companion object {
        fun updateAppWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int,
            isPlaying: Boolean,
            songTitle: String
        ) {
            val views = RemoteViews(context.packageName, R.layout.widget_layout)

            views.setTextViewText(R.id.tvWidgetSong, songTitle.ifBlank { "点击控制音乐" })

            if (isPlaying) {
                views.setImageViewResource(R.id.btnWidgetPlayPause, android.R.drawable.ic_media_pause)
            } else {
                views.setImageViewResource(R.id.btnWidgetPlayPause, android.R.drawable.ic_media_play)
            }

            // 🚀 点歌名/空白区域：模拟桌面点击 App 图标
            // 后台还在任务栈 → 恢复到之前页面；任务被划掉 → 启动 MainActivity
            val openAppPendingIntent = getOpenAppPendingIntent(context)
            views.setOnClickPendingIntent(R.id.widgetRoot, openAppPendingIntent)
            views.setOnClickPendingIntent(R.id.tvWidgetSong, openAppPendingIntent)

            views.setOnClickPendingIntent(
                R.id.btnWidgetPlayPause,
                getPendingIntent(context, "ACTION_TOGGLE_PLAY", 1)
            )
            views.setOnClickPendingIntent(
                R.id.btnWidgetPrev,
                getPendingIntent(context, "ACTION_PREV", 2)
            )
            views.setOnClickPendingIntent(
                R.id.btnWidgetNext,
                getPendingIntent(context, "ACTION_NEXT", 3)
            )

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        private fun getOpenAppPendingIntent(context: Context): PendingIntent {
            // 获取系统标准的启动 Intent（等价于点击桌面 App 图标）
            val intent = context.packageManager
                .getLaunchIntentForPackage(context.packageName)
                ?.apply {
                    // 保留已有任务栈；如果任务不存在则启动 MainActivity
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

        private fun getPendingIntent(context: Context, actionStr: String, requestCode: Int): PendingIntent {
            val intent = Intent(context, MusicWidgetProvider::class.java).apply {
                action = actionStr
            }
            return PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }
}