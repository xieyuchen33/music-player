package com.example.musicplayer

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.session.MediaController
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

class QueueActivity : AppCompatActivity() {

    private lateinit var playback: PlaybackConnection

    private lateinit var rvQueue: RecyclerView
    private lateinit var tvQueueEmpty: TextView
    private lateinit var pbQueueLoading: ProgressBar

    private val queueSongs = mutableListOf<Song>()
    private lateinit var adapter: SongAdapter
    private var connectionFailed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_queue)

        rvQueue = findViewById(R.id.rvQueue)
        tvQueueEmpty = findViewById(R.id.tvQueueEmpty)
        pbQueueLoading = findViewById(R.id.pbQueueLoading)

        findViewById<ImageButton>(R.id.btnBack).setOnClickListener {
            finish()
        }

        rvQueue.layoutManager = LinearLayoutManager(this)
        adapter = SongAdapter(
            songs = emptyList(),
            onItemClick = { clickedSong ->
                val index = queueSongs.indexOf(clickedSong)
                if (index >= 0) {
                    startActivity(
                        PlayerDetailActivity.createIntent(
                            context = this,
                            songs = queueSongs.toList(),
                            index = index,
                            playSelection = true
                        )
                    )
                }
            },
            onPlayIconClick = { clickedSong ->
                val controller = playback.controller
                if (controller != null) {
                    val index = queueSongs.indexOf(clickedSong)
                    if (index >= 0) {
                        if (index == controller.currentMediaItemIndex) {
                            if (controller.isPlaying) controller.pause() else controller.play()
                        } else {
                            controller.seekToDefaultPosition(index)
                            controller.play()
                        }
                        refreshQueue(controller)
                    }
                } else {
                    Toast.makeText(this, "播放器正在连接，请稍后再试", Toast.LENGTH_SHORT).show()
                }
            },
            onDeleteClick = { _, position ->
                val controller = playback.controller
                if (controller != null && position in 0 until controller.mediaItemCount) {
                    controller.removeMediaItem(position)
                    refreshQueue(controller)
                    Toast.makeText(this, "已从播放队列移除", Toast.LENGTH_SHORT).show()
                }
            }
        )
        rvQueue.adapter = adapter

        playback = PlaybackConnection(
            activity = this,
            onConnecting = { showLoading() },
            onConnected = { controller ->
                connectionFailed = false
                pbQueueLoading.visibility = View.GONE
                refreshQueue(controller)
            },
            onStateChanged = {
                playback.controller?.let { controller -> refreshQueue(controller) }
            },
            onConnectionFailed = {
                connectionFailed = true
                pbQueueLoading.visibility = View.GONE
                rvQueue.visibility = View.GONE
                tvQueueEmpty.text = "无法连接播放器\n点击重试"
                tvQueueEmpty.isClickable = true
                tvQueueEmpty.visibility = View.VISIBLE
            }
        )

        tvQueueEmpty.setOnClickListener {
            if (connectionFailed) playback.connect()
        }
    }

    override fun onStart() {
        super.onStart()
        playback.connect()
    }

    override fun onStop() {
        super.onStop()
        // 之前队列页只在 onCreate 连接，打开详情再返回后不会再连接；现在与其它页面一致按可见生命周期重连。
        playback.disconnect()
    }

    private fun showLoading() {
        connectionFailed = false
        pbQueueLoading.visibility = View.VISIBLE
        rvQueue.visibility = View.GONE
        tvQueueEmpty.visibility = View.GONE
        tvQueueEmpty.isClickable = false
    }

    private fun refreshQueue(controller: MediaController) {
        connectionFailed = false
        pbQueueLoading.visibility = View.GONE
        tvQueueEmpty.isClickable = false

        queueSongs.clear()
        for (i in 0 until controller.mediaItemCount) {
            queueSongs.add(controller.getMediaItemAt(i).toSong())
        }

        if (queueSongs.isEmpty()) {
            tvQueueEmpty.text = "播放队列为空\n可先到音乐库选择歌曲播放"
            tvQueueEmpty.visibility = View.VISIBLE
            rvQueue.visibility = View.GONE
        } else {
            tvQueueEmpty.visibility = View.GONE
            rvQueue.visibility = View.VISIBLE
        }

        adapter.submitSongs(queueSongs.toList())
        adapter.updatePlaybackState(
            controller.currentMediaItem?.localConfiguration?.uri?.toString(),
            controller.isPlaying
        )
    }
}
