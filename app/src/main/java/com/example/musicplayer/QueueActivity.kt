package com.example.musicplayer

import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors

class QueueActivity : AppCompatActivity() {

    private lateinit var rvQueue: RecyclerView
    private lateinit var tvQueueEmpty: TextView

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var mediaController: MediaController? = null

    private val queueSongs = mutableListOf<Song>()
    private lateinit var adapter: SongAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_queue)

        rvQueue = findViewById(R.id.rvQueue)
        tvQueueEmpty = findViewById(R.id.tvQueueEmpty)

        findViewById<ImageButton>(R.id.btnBack).setOnClickListener {
            finish()
        }

        rvQueue.layoutManager = LinearLayoutManager(this)
        adapter = SongAdapter(
            songs = emptyList(),
            onItemClick = { clickedSong ->
                val index = queueSongs.indexOf(clickedSong)
                val intent = Intent(this, PlayerDetailActivity::class.java)
                intent.putParcelableArrayListExtra("SONG_LIST", ArrayList(queueSongs))
                intent.putExtra("SONG_INDEX", if (index >= 0) index else 0)
                startActivity(intent)
            },
            onPlayIconClick = { clickedSong ->
                val controller = mediaController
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
                }
            },
            onDeleteClick = { _, position ->
                val controller = mediaController
                if (controller != null && position in 0 until controller.mediaItemCount) {
                    controller.removeMediaItem(position)
                    refreshQueue(controller)
                    Toast.makeText(this, "已从播放队列移除", Toast.LENGTH_SHORT).show()
                }
            }
        )
        rvQueue.adapter = adapter

        initMediaController()
    }

    private fun initMediaController() {
        val sessionToken = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        controllerFuture = MediaController.Builder(this, sessionToken).buildAsync()
        controllerFuture?.addListener({
            val controller = controllerFuture?.get()
            mediaController = controller
            if (controller == null) return@addListener

            controller.addListener(object : androidx.media3.common.Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    refreshQueue(controller)
                }

                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    refreshQueue(controller)
                }

                override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                    refreshQueue(controller)
                }
            })

            refreshQueue(controller)
        }, MoreExecutors.directExecutor())
    }

    private fun refreshQueue(controller: MediaController) {
        queueSongs.clear()
        for (i in 0 until controller.mediaItemCount) {
            val item = controller.getMediaItemAt(i)
            val extras = item.mediaMetadata.extras
            queueSongs.add(
                Song(
                    id = extras?.getLong("song_id", 0L) ?: 0L,
                    title = item.mediaMetadata.title?.toString() ?: "未知歌曲",
                    artist = item.mediaMetadata.artist?.toString() ?: "未知歌手",
                    path = item.localConfiguration?.uri?.toString() ?: "",
                    duration = extras?.getLong("song_duration", 30000L) ?: 30000L
                )
            )
        }

        if (queueSongs.isEmpty()) {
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

    override fun onStop() {
        super.onStop()
        controllerFuture?.let { MediaController.releaseFuture(it) }
        mediaController = null
    }
}