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
            updateAppWidget(context, appWidgetManager, appWidgetId, false)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        // 将收到的所有指令统统丢给后台服务处理
        if (intent.action == "ACTION_TOGGLE_PLAY" ||
            intent.action == "ACTION_PREV" ||
            intent.action == "ACTION_NEXT") {

            val serviceIntent = Intent(context, PlaybackService::class.java).apply {
                action = intent.action // 把动作原封不动传过去
            }
            context.startService(serviceIntent)
        }
    }

    companion object {
        fun updateAppWidget(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, isPlaying: Boolean) {
            val views = RemoteViews(context.packageName, R.layout.widget_layout)

            if (isPlaying) {
                views.setTextViewText(R.id.tvWidgetSong, "正在播放音乐")
                views.setTextViewText(R.id.btnWidgetPlayPause, "⏸")
            } else {
                views.setTextViewText(R.id.tvWidgetSong, "已暂停播放")
                views.setTextViewText(R.id.btnWidgetPlayPause, "▶")
            }

            // 绑定三个按钮的点击事件
            views.setOnClickPendingIntent(R.id.btnWidgetPlayPause, getPendingIntent(context, "ACTION_TOGGLE_PLAY", 1))
            views.setOnClickPendingIntent(R.id.btnWidgetPrev, getPendingIntent(context, "ACTION_PREV", 2))
            views.setOnClickPendingIntent(R.id.btnWidgetNext, getPendingIntent(context, "ACTION_NEXT", 3))

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        // 辅助方法：快速生成 PendingIntent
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