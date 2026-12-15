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

            // 🚀 使用纯白系统媒体图标，避免 Emoji 橙色底
            if (isPlaying) {
                views.setImageViewResource(R.id.btnWidgetPlayPause, android.R.drawable.ic_media_pause)
            } else {
                views.setImageViewResource(R.id.btnWidgetPlayPause, android.R.drawable.ic_media_play)
            }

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