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
            // 默认显示未知歌曲
            updateAppWidget(context, appWidgetManager, appWidgetId, false, "点击控制音乐")
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == "ACTION_TOGGLE_PLAY" ||
            intent.action == "ACTION_PREV" ||
            intent.action == "ACTION_NEXT") {

            val serviceIntent = Intent(context, PlaybackService::class.java).apply {
                action = intent.action
            }
            context.startService(serviceIntent)
        }
    }

    companion object {
        // 🚀 核心改动：增加了 songTitle 参数
        fun updateAppWidget(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, isPlaying: Boolean, songTitle: String) {
            val views = RemoteViews(context.packageName, R.layout.widget_layout)

            // 更新显示的文字和图标
            if (isPlaying) {
                views.setTextViewText(R.id.tvWidgetSong, songTitle) // 显示歌名
                views.setTextViewText(R.id.btnWidgetPlayPause, "⏸")
            } else {
                views.setTextViewText(R.id.tvWidgetSong, songTitle) // 暂停时也显示歌名
                views.setTextViewText(R.id.btnWidgetPlayPause, "▶")
            }

            // 绑定按钮
            views.setOnClickPendingIntent(R.id.btnWidgetPlayPause, getPendingIntent(context, "ACTION_TOGGLE_PLAY", 1))
            views.setOnClickPendingIntent(R.id.btnWidgetPrev, getPendingIntent(context, "ACTION_PREV", 2))
            views.setOnClickPendingIntent(R.id.btnWidgetNext, getPendingIntent(context, "ACTION_NEXT", 3))

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        private fun getPendingIntent(context: Context, actionStr: String, requestCode: Int): PendingIntent {
            val intent = Intent(context, MusicWidgetProvider::class.java).apply {
                action = actionStr
            }
            return PendingIntent.getBroadcast(
                context, requestCode, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }
}