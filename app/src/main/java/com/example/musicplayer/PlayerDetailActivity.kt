package com.example.musicplayer

import android.content.ComponentName
import android.os.Build
import android.os.Bundle
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class PlayerDetailActivity : AppCompatActivity() {

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var mediaController: MediaController? = null

    private lateinit var btnPlayPause: ImageButton
    private lateinit var btnPrevious: ImageButton
    private lateinit var btnNext: ImageButton

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player_detail)

        val tvTitle = findViewById<TextView>(R.id.tvDetailTitle)
        val tvArtist = findViewById<TextView>(R.id.tvDetailArtist)

        btnPlayPause = findViewById(R.id.btnPlayPause)
        btnPrevious = findViewById(R.id.btnPrevious)
        btnNext = findViewById(R.id.btnNext)

        // 1. 接收整个歌单和当前歌曲的索引
        val songList = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra("SONG_LIST", Song::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableArrayListExtra("SONG_LIST")
        }
        val currentIndex = intent.getIntExtra("SONG_INDEX", 0)

        if (songList != null && songList.isNotEmpty()) {
            val currentSong = songList[currentIndex]
            tvTitle.text = currentSong.title
            tvArtist.text = currentSong.artist

            // 2. 初始化与后台服务的连接 (MediaController)
            val sessionToken = SessionToken(this, ComponentName(this, PlaybackService::class.java))
            controllerFuture = MediaController.Builder(this, sessionToken).buildAsync()

            controllerFuture?.addListener({
                mediaController = controllerFuture?.get()

                // 🚀 核心改动：把歌名和歌手塞进 MediaItem 的 Metadata 里
                val mediaItems = songList.map { song ->
                    MediaItem.Builder()
                        .setUri(song.path)
                        .setMediaMetadata(
                            MediaMetadata.Builder()
                                .setTitle(song.title)   // 塞入歌名
                                .setArtist(song.artist) // 塞入歌手
                                .build()
                        ).build()
                }

                // 3. 一次性把列表传给后台，并告诉它从哪一首开始播 (currentIndex)
                mediaController?.setMediaItems(mediaItems, currentIndex, 0)
                mediaController?.prepare()
                mediaController?.play()

                // 4. 监听播放状态，更新按钮图标
                mediaController?.addListener(object : androidx.media3.common.Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        if (isPlaying) {
                            btnPlayPause.setImageResource(android.R.drawable.ic_media_pause)
                        } else {
                            btnPlayPause.setImageResource(android.R.drawable.ic_media_play)
                        }
                    }

                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                        val newIndex = mediaController?.currentMediaItemIndex ?: 0
                        if (newIndex in songList.indices) {
                            val newSong = songList[newIndex]
                            tvTitle.text = newSong.title
                            tvArtist.text = newSong.artist
                        }
                    }
                })

                // 5. 按钮点击控制
                btnPlayPause.setOnClickListener {
                    if (mediaController?.isPlaying == true) {
                        mediaController?.pause()
                    } else {
                        mediaController?.play()
                    }
                }

                btnPrevious.setOnClickListener {
                    if (mediaController?.hasPreviousMediaItem() == true) {
                        mediaController?.seekToPreviousMediaItem()
                    } else {
                        Toast.makeText(this, "已经是第一首了", Toast.LENGTH_SHORT).show()
                    }
                }

                btnNext.setOnClickListener {
                    if (mediaController?.hasNextMediaItem() == true) {
                        mediaController?.seekToNextMediaItem()
                    } else {
                        Toast.makeText(this, "已经是最后一首了", Toast.LENGTH_SHORT).show()
                    }
                }
            }, MoreExecutors.directExecutor())
        } else {
            Toast.makeText(this, "获取歌曲信息失败", Toast.LENGTH_SHORT).show()
        }
    }

    // 页面退出时，保存进度并断开连接
    override fun onStop() {
        super.onStop()

        mediaController?.let { controller ->
            val currentSongPath = controller.currentMediaItem?.localConfiguration?.uri?.path
            val currentPosition = controller.currentPosition

            if (currentSongPath != null) {
                CoroutineScope(Dispatchers.IO).launch {
                    val prefsManager = PrefsManager(this@PlayerDetailActivity)
                    prefsManager.saveProgress(currentSongPath, currentPosition)
                }
            }
        }

        controllerFuture?.let { MediaController.releaseFuture(it) }
        mediaController = null
    }
}