package com.example.musicplayer

import android.content.ComponentName
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.ImageButton
import android.widget.SeekBar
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
import java.util.Locale

class PlayerDetailActivity : AppCompatActivity() {

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var mediaController: MediaController? = null

    private lateinit var btnPlayPause: ImageButton
    private lateinit var btnPrevious: ImageButton
    private lateinit var btnNext: ImageButton
    private lateinit var seekBar: SeekBar
    private lateinit var tvCurrentTime: TextView
    private lateinit var tvTotalTime: TextView

    private var isUserSeeking = false
    private val handler = Handler(Looper.getMainLooper())

    private val updateProgressRunnable = object : Runnable {
        override fun run() {
            mediaController?.let { controller ->
                val duration = controller.duration
                val position = controller.currentPosition

                if (duration > 0) {
                    seekBar.max = duration.toInt()
                    if (!isUserSeeking) {
                        seekBar.progress = position.toInt()
                    }
                    tvTotalTime.text = formatTime(duration)
                } else {
                    tvTotalTime.text = "--:--"
                }

                if (!isUserSeeking) {
                    tvCurrentTime.text = formatTime(position)
                }
            }
            handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player_detail)

        val tvTitle = findViewById<TextView>(R.id.tvDetailTitle)
        val tvArtist = findViewById<TextView>(R.id.tvDetailArtist)
        btnPlayPause = findViewById(R.id.btnPlayPause)
        btnPrevious = findViewById(R.id.btnPrevious)
        btnNext = findViewById(R.id.btnNext)
        seekBar = findViewById(R.id.seekBar)
        tvCurrentTime = findViewById(R.id.tvCurrentTime)
        tvTotalTime = findViewById(R.id.tvTotalTime)

        val songList = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra("SONG_LIST", Song::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableArrayListExtra("SONG_LIST")
        }
        val currentIndex = intent.getIntExtra("SONG_INDEX", 0)

        if (songList != null && songList.isNotEmpty() && currentIndex in songList.indices) {
            val targetSong = songList[currentIndex]
            tvTitle.text = targetSong.title
            tvArtist.text = targetSong.artist

            val sessionToken = SessionToken(this, ComponentName(this, PlaybackService::class.java))
            controllerFuture = MediaController.Builder(this, sessionToken).buildAsync()

            controllerFuture?.addListener({
                val controller = controllerFuture?.get()
                mediaController = controller
                if (controller == null) return@addListener

                // 🚀 判断当前播放器里是不是已经在放这首歌
                val currentUri = controller.currentMediaItem?.localConfiguration?.uri?.toString()
                val isSameSong = !currentUri.isNullOrEmpty() &&
                        currentUri == targetSong.path &&
                        controller.mediaItemCount > 0

                if (isSameSong) {
                    // 已经在放这首歌：只同步 UI，不重置播放器，也不重新 play
                    tvTitle.text = controller.currentMediaItem?.mediaMetadata?.title?.toString() ?: targetSong.title
                    tvArtist.text = controller.currentMediaItem?.mediaMetadata?.artist?.toString() ?: targetSong.artist
                    btnPlayPause.setImageResource(
                        if (controller.isPlaying) android.R.drawable.ic_media_pause
                        else android.R.drawable.ic_media_play
                    )
                    updateProgressRunnable.run()
                } else {
                    // 歌曲不同或播放器为空：正常设置队列并从目标歌曲开始播放
                    val mediaItems = songList.map { song ->
                        val extras = Bundle().apply {
                            putLong("song_id", song.id)
                            putLong("song_duration", song.duration)
                        }
                        MediaItem.Builder()
                            .setUri(song.path)
                            .setMediaMetadata(
                                MediaMetadata.Builder()
                                    .setTitle(song.title)
                                    .setArtist(song.artist)
                                    .setExtras(extras)
                                    .build()
                            ).build()
                    }

                    controller.setMediaItems(mediaItems, currentIndex, 0)
                    controller.prepare()
                    controller.play()
                }

                // 监听播放器状态变化，刷新标题、图标、进度
                controller.addListener(object : androidx.media3.common.Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        btnPlayPause.setImageResource(
                            if (isPlaying) android.R.drawable.ic_media_pause
                            else android.R.drawable.ic_media_play
                        )
                    }

                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                        val newIndex = controller.currentMediaItemIndex
                        if (newIndex in songList.indices) {
                            val newSong = songList[newIndex]
                            tvTitle.text = newSong.title
                            tvArtist.text = newSong.artist
                        }
                        updateProgressRunnable.run()
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == androidx.media3.common.Player.STATE_READY) {
                            updateProgressRunnable.run()
                        }
                    }
                })

                // 按钮控制
                btnPlayPause.setOnClickListener {
                    if (controller.isPlaying) controller.pause() else controller.play()
                }

                btnPrevious.setOnClickListener {
                    if (controller.hasPreviousMediaItem()) {
                        controller.seekToPreviousMediaItem()
                    } else {
                        Toast.makeText(this, "已经是第一首了", Toast.LENGTH_SHORT).show()
                    }
                }

                btnNext.setOnClickListener {
                    if (controller.hasNextMediaItem()) {
                        controller.seekToNextMediaItem()
                    } else {
                        Toast.makeText(this, "已经是最后一首了", Toast.LENGTH_SHORT).show()
                    }
                }

                // 进度条拖动
                seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                        if (fromUser) {
                            tvCurrentTime.text = formatTime(progress.toLong())
                        }
                    }

                    override fun onStartTrackingTouch(seekBar: SeekBar?) {
                        isUserSeeking = true
                    }

                    override fun onStopTrackingTouch(seekBar: SeekBar?) {
                        isUserSeeking = false
                        seekBar?.let {
                            controller.seekTo(it.progress.toLong())
                        }
                    }
                })

                // 启动进度刷新
                handler.removeCallbacks(updateProgressRunnable)
                handler.post(updateProgressRunnable)
            }, MoreExecutors.directExecutor())
        } else {
            Toast.makeText(this, "获取歌曲信息失败", Toast.LENGTH_SHORT).show()
        }
    }

    private fun formatTime(ms: Long): String {
        val totalSeconds = ms / 1000
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds)
    }

    override fun onStop() {
        super.onStop()
        handler.removeCallbacks(updateProgressRunnable)

        mediaController?.let { controller ->
            val currentSongPath = controller.currentMediaItem?.localConfiguration?.uri?.toString()
            val currentPosition = controller.currentPosition

            if (currentSongPath != null) {
                CoroutineScope(Dispatchers.IO).launch {
                    PrefsManager(this@PlayerDetailActivity).saveProgress(currentSongPath, currentPosition)
                }
            }
        }

        controllerFuture?.let { MediaController.releaseFuture(it) }
        mediaController = null
    }
}