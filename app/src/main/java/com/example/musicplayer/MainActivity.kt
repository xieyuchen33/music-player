package com.example.musicplayer

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import androidx.media3.session.MediaController

class MainActivity : AppCompatActivity() {

    private lateinit var playback: PlaybackConnection
    private val mediaController: MediaController?
        get() = if (::playback.isInitialized) playback.controller else null

    private lateinit var tvBottomTitle: TextView
    private lateinit var btnBottomPlayPause: ImageView
    private lateinit var pbBottomProgress: SeekBar

    private var isBottomSeeking = false
    private val progressHandler = Handler(Looper.getMainLooper())

    private val updateBottomProgressRunnable = object : Runnable {
        override fun run() {
            updateBottomProgress()
            progressHandler.postDelayed(this, 500)
        }
    }

    private val requestNotificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (!isGranted) {
            Toast.makeText(
                this,
                "未开启通知权限，仍可正常播放，但通知栏不会显示播放控制",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        requestNotificationPermissionIfNeeded()

        tvBottomTitle = findViewById(R.id.tvBottomTitle)
        btnBottomPlayPause = findViewById(R.id.btnBottomPlayPause)
        pbBottomProgress = findViewById(R.id.pbBottomProgress)

        playback = PlaybackConnection(
            activity = this,
            onConnecting = { tvBottomTitle.text = "正在连接播放器…" },
            onConnected = { controller ->
                updateBottomBarUI()
                if (controller.isPlaying) startProgressUpdates()
            },
            onStateChanged = {
                updateBottomBarUI()
                updateBottomProgress()
                if (mediaController?.isPlaying == true) startProgressUpdates() else stopProgressUpdates()
            },
            onConnectionFailed = { tvBottomTitle.text = "播放器连接失败" }
        )

        findViewById<View>(R.id.btnLocalMusic).setOnClickListener {
            startActivity(Intent(this, SongListActivity::class.java))
        }

        findViewById<View>(R.id.btnOnlineSearch).setOnClickListener {
            startActivity(Intent(this, SearchActivity::class.java))
        }

        findViewById<View>(R.id.btnRandomRecommendation).setOnClickListener {
            startActivity(Intent(this, RecommendationActivity::class.java))
        }

        findViewById<ImageButton>(R.id.btnOpenTimer).setOnClickListener {
            startActivity(Intent(this, SleepTimerActivity::class.java))
        }

        btnBottomPlayPause.setOnClickListener {
            val controller = mediaController ?: return@setOnClickListener
            if (controller.isPlaying) controller.pause() else controller.play()
        }

        findViewById<ImageView>(R.id.btnBottomNext).setOnClickListener {
            if (mediaController?.hasNextMediaItem() == true) mediaController?.seekToNextMediaItem()
        }

        findViewById<ImageView>(R.id.btnBottomPrev).setOnClickListener {
            if (mediaController?.hasPreviousMediaItem() == true) mediaController?.seekToPreviousMediaItem()
        }

        findViewById<ImageView>(R.id.btnOpenQueue).setOnClickListener {
            startActivity(Intent(this, QueueActivity::class.java))
        }

        tvBottomTitle.setOnClickListener {
            val controller = mediaController ?: return@setOnClickListener
            if (controller.mediaItemCount > 0) {
                val currentList = List(controller.mediaItemCount) { index ->
                    controller.getMediaItemAt(index).toSong()
                }
                startActivity(
                    PlayerDetailActivity.createIntent(
                        context = this,
                        songs = currentList,
                        index = controller.currentMediaItemIndex,
                        playSelection = false
                    )
                )
            }
        }

        pbBottomProgress.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {}

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                isBottomSeeking = true
                progressHandler.removeCallbacks(updateBottomProgressRunnable)
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                isBottomSeeking = false
                val controller = mediaController
                if (controller != null && controller.mediaItemCount > 0 && controller.duration > 0) {
                    seekBar?.let {
                        val target = it.progress.toLong().coerceIn(0L, controller.duration)
                        controller.seekTo(target)
                    }
                }
                startProgressUpdates()
            }
        })
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                requestNotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        playback.connect()
    }

    override fun onStop() {
        super.onStop()
        progressHandler.removeCallbacks(updateBottomProgressRunnable)
        playback.disconnect()
    }

    private fun startProgressUpdates() {
        progressHandler.removeCallbacks(updateBottomProgressRunnable)
        progressHandler.post(updateBottomProgressRunnable)
    }

    private fun stopProgressUpdates() {
        progressHandler.removeCallbacks(updateBottomProgressRunnable)
    }

    private fun updateBottomBarUI() {
        val controller = mediaController
        if (controller == null || controller.mediaItemCount == 0) {
            tvBottomTitle.text = "未在播放"
            btnBottomPlayPause.setImageResource(R.drawable.ic_play_arrow)
            pbBottomProgress.max = 100
            pbBottomProgress.progress = 0
            return
        }

        val currentItem = controller.currentMediaItem
        val title = currentItem?.mediaMetadata?.title?.toString() ?: "未知歌曲"
        val artist = currentItem?.mediaMetadata?.artist?.toString() ?: "未知歌手"

        tvBottomTitle.text = if (controller.playbackState == Player.STATE_BUFFERING) {
            "$title - 缓冲中…"
        } else {
            "$title - $artist"
        }
        btnBottomPlayPause.setImageResource(
            if (controller.isPlaying) R.drawable.ic_pause else R.drawable.ic_play_arrow
        )
        updateBottomProgress()
    }

    private fun updateBottomProgress() {
        if (isBottomSeeking) return
        val controller = mediaController ?: return
        if (controller.mediaItemCount == 0) {
            pbBottomProgress.max = 100
            pbBottomProgress.progress = 0
            return
        }
        val duration = controller.duration
        val position = controller.currentPosition
        if (duration > 0) {
            pbBottomProgress.max = duration.toInt().coerceAtLeast(1)
            pbBottomProgress.progress = position.toInt().coerceIn(0, pbBottomProgress.max)
        } else {
            pbBottomProgress.max = 100
            pbBottomProgress.progress = 0
        }
    }
}
