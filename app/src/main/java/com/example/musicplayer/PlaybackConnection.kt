package com.example.musicplayer

import android.app.Activity
import android.content.ComponentName
import android.util.Log
import android.view.View
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.android.material.snackbar.Snackbar
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors

/**
 * 每个页面持有自己的 MediaController，但连接、释放和错误展示只在这里实现。
 * Activity 在 onStart 中 connect、在 onStop 中 disconnect，回调不会在页面停止后更新界面。
 */
class PlaybackConnection(
    private val activity: Activity,
    private val onConnecting: () -> Unit = {},
    private val onConnected: (MediaController) -> Unit,
    private val onStateChanged: () -> Unit = {},
    private val onConnectionFailed: () -> Unit = {}
) {
    private var controllerFuture: ListenableFuture<MediaController>? = null

    var controller: MediaController? = null
        private set

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            onStateChanged()
        }

        override fun onPlayerError(error: PlaybackException) {
            onStateChanged()
            showPlaybackError(error)
        }
    }

    fun connect() {
        if (controllerFuture != null) return

        onConnecting()
        val sessionToken = SessionToken(activity, ComponentName(activity, PlaybackService::class.java))
        val future = MediaController.Builder(activity, sessionToken).buildAsync()
        controllerFuture = future
        future.addListener({
            if (controllerFuture !== future) return@addListener
            try {
                val connected = future.get()
                if (controllerFuture !== future) {
                    MediaController.releaseFuture(future)
                    return@addListener
                }
                controller = connected
                connected.addListener(playerListener)
                onConnected(connected)
                onStateChanged()
            } catch (e: Exception) {
                if (controllerFuture !== future) return@addListener
                controllerFuture = null
                controller = null
                Log.w(TAG, "无法连接播放服务", e)
                MediaController.releaseFuture(future)
                onConnectionFailed()
                showConnectionFailure()
            }
        }, MoreExecutors.directExecutor())
    }

    fun disconnect() {
        val future = controllerFuture
        controllerFuture = null
        controller?.removeListener(playerListener)
        controller = null
        if (future != null) {
            MediaController.releaseFuture(future)
        }
    }

    private fun retryPlayback() {
        val connected = controller
        if (connected == null) {
            connect()
            return
        }
        connected.prepare()
        connected.play()
    }

    private fun showPlaybackError(error: PlaybackException) {
        Snackbar.make(
            activity.findViewById<View>(android.R.id.content),
            playbackErrorMessage(error),
            Snackbar.LENGTH_LONG
        ).setAction("重试") { retryPlayback() }.show()
    }

    private fun showConnectionFailure() {
        Snackbar.make(
            activity.findViewById<View>(android.R.id.content),
            "播放器连接失败，请稍后重试",
            Snackbar.LENGTH_LONG
        ).setAction("重试") { connect() }.show()
    }

    private companion object {
        const val TAG = "PlaybackConnection"
    }
}

fun playbackErrorMessage(error: PlaybackException): String = when (error.errorCode) {
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
        "网络连接失败，在线试听暂时无法加载"

    PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ->
        "在线音频暂时不可用，请稍后重试"

    PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ->
        "找不到音频文件，可能已被删除或移动"

    PlaybackException.ERROR_CODE_IO_NO_PERMISSION ->
        "没有读取该音频的权限，请检查音频权限"

    PlaybackException.ERROR_CODE_DECODING_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ->
        "无法解码该音频，文件可能损坏或格式不受支持"

    else -> "播放失败，请检查文件或网络后重试"
}
