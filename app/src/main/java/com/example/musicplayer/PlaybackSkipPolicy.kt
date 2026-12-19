package com.example.musicplayer

import androidx.annotation.OptIn
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi

/**
 * 单曲循环时，手动上一首/下一首都只重启当前曲目。
 *
 * 这里只改变播放位置，不改变 playWhenReady：播放中会继续播放，暂停时仍保持暂停。
 */
@OptIn(UnstableApi::class)
@Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
class RepeatOneRestartPlayer(player: Player) : ForwardingPlayer(player) {
    override fun seekToNextMediaItem() {
        if (!restartCurrentInSingleLoop()) super.seekToNextMediaItem()
    }

    override fun seekToPreviousMediaItem() {
        if (!restartCurrentInSingleLoop()) super.seekToPreviousMediaItem()
    }

    override fun seekToNext() {
        if (!restartCurrentInSingleLoop()) super.seekToNext()
    }

    override fun seekToPrevious() {
        if (!restartCurrentInSingleLoop()) super.seekToPrevious()
    }

    override fun next() {
        if (!restartCurrentInSingleLoop()) super.next()
    }

    override fun previous() {
        if (!restartCurrentInSingleLoop()) super.previous()
    }

    override fun seekToNextWindow() {
        if (!restartCurrentInSingleLoop()) super.seekToNextWindow()
    }

    override fun seekToPreviousWindow() {
        if (!restartCurrentInSingleLoop()) super.seekToPreviousWindow()
    }
}

/** 页面和小组件按钮统一使用：单曲循环时重启当前曲目，其他模式保持原切歌语义。 */
fun Player.skipToNextOrRestart() {
    if (!restartCurrentInSingleLoop() && hasNextMediaItem()) seekToNextMediaItem()
}

fun Player.skipToPreviousOrRestart() {
    if (!restartCurrentInSingleLoop() && hasPreviousMediaItem()) seekToPreviousMediaItem()
}

private fun Player.restartCurrentInSingleLoop(): Boolean {
    if (repeatMode != Player.REPEAT_MODE_ONE || shuffleModeEnabled || mediaItemCount == 0) return false
    seekTo(currentMediaItemIndex, 0L)
    return true
}
