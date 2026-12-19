package com.example.musicplayer

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class RecommendationActivity : AppCompatActivity() {

    private lateinit var playback: PlaybackConnection
    private val mediaController: MediaController?
        get() = if (::playback.isInitialized) playback.controller else null

    private lateinit var rvRecommendations: RecyclerView
    private lateinit var stateContainer: View
    private lateinit var pbLoading: ProgressBar
    private lateinit var tvState: TextView
    private lateinit var btnStateAction: Button
    private lateinit var tvSummary: TextView
    private lateinit var tvNotice: TextView
    private lateinit var btnRefresh: Button

    private lateinit var tvBottomTitle: TextView
    private lateinit var btnBottomPlayPause: ImageView
    private lateinit var pbBottomProgress: SeekBar

    private val viewModel: RecommendationViewModel by viewModels()
    private var displayedSongs: List<Song> = emptyList()

    private var isBottomSeeking = false
    private val progressHandler = Handler(Looper.getMainLooper())

    private val updateBottomProgressRunnable = object : Runnable {
        override fun run() {
            updateBottomProgress()
            progressHandler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_recommendation)

        rvRecommendations = findViewById(R.id.rvRecommendations)
        stateContainer = findViewById(R.id.recommendationStateContainer)
        pbLoading = findViewById(R.id.pbRecommendationLoading)
        tvState = findViewById(R.id.tvRecommendationState)
        btnStateAction = findViewById(R.id.btnStateAction)
        tvSummary = findViewById(R.id.tvRecommendationSummary)
        tvNotice = findViewById(R.id.tvRecommendationNotice)
        btnRefresh = findViewById(R.id.btnRefresh)
        tvBottomTitle = findViewById(R.id.tvBottomTitle)
        btnBottomPlayPause = findViewById(R.id.btnBottomPlayPause)
        pbBottomProgress = findViewById(R.id.pbBottomProgress)

        rvRecommendations.layoutManager = LinearLayoutManager(this)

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

        findViewById<ImageButton>(R.id.btnBack).setOnClickListener {
            finish()
        }

        findViewById<ImageButton>(R.id.btnOpenTimer).setOnClickListener {
            startActivity(Intent(this, SleepTimerActivity::class.java))
        }

        btnRefresh.setOnClickListener { performRefreshOrRetry() }
        btnStateAction.setOnClickListener { performRefreshOrRetry() }

        btnBottomPlayPause.setOnClickListener {
            val controller = mediaController ?: return@setOnClickListener
            if (controller.isPlaying) controller.pause() else controller.play()
        }

        findViewById<ImageView>(R.id.btnBottomNext).setOnClickListener {
            mediaController?.skipToNextOrRestart()
        }

        findViewById<ImageView>(R.id.btnBottomPrev).setOnClickListener {
            mediaController?.skipToPreviousOrRestart()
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

        viewModel.uiState.observe(this) { state -> render(state) }
        viewModel.loadInitial()
    }

    private fun performRefreshOrRetry() {
        when (val state = viewModel.uiState.value) {
            is RecommendationViewModel.UiState.Error -> viewModel.retry()
            is RecommendationViewModel.UiState.Content -> {
                if (!state.isRefreshing) viewModel.refresh()
            }

            else -> Unit
        }
    }

    private fun render(state: RecommendationViewModel.UiState) {
        when (state) {
            is RecommendationViewModel.UiState.Loading -> {
                displayedSongs = emptyList()
                rvRecommendations.adapter = null
                rvRecommendations.visibility = View.GONE
                stateContainer.visibility = View.VISIBLE
                pbLoading.visibility = View.VISIBLE
                tvState.text = "正在联网发现新歌…"
                btnStateAction.visibility = View.GONE
                tvNotice.visibility = View.GONE
                btnRefresh.isEnabled = false
                btnRefresh.alpha = 0.55f
                btnRefresh.text = "换一批"
                tvSummary.text = "正在发现新歌…"
                updateBottomBarUI()
            }

            is RecommendationViewModel.UiState.Error -> {
                displayedSongs = emptyList()
                rvRecommendations.adapter = null
                rvRecommendations.visibility = View.GONE
                stateContainer.visibility = View.VISIBLE
                pbLoading.visibility = View.GONE
                tvState.text = state.message
                btnStateAction.text = "重新加载"
                btnStateAction.visibility = View.VISIBLE
                btnStateAction.isEnabled = true
                tvNotice.visibility = View.GONE
                btnRefresh.isEnabled = true
                btnRefresh.alpha = 1f
                btnRefresh.text = "重试"
                tvSummary.text = "暂时无法获取推荐"
                updateBottomBarUI()
            }

            is RecommendationViewModel.UiState.Content -> {
                val songsChanged = displayedSongs != state.songs
                displayedSongs = state.songs.toList()
                btnRefresh.isEnabled = !state.isRefreshing
                btnRefresh.alpha = if (state.isRefreshing) 0.55f else 1f
                btnRefresh.text = "换一批"

                if (displayedSongs.isEmpty()) {
                    rvRecommendations.adapter = null
                    rvRecommendations.visibility = View.GONE
                    stateContainer.visibility = View.VISIBLE
                    tvNotice.visibility = View.GONE
                    btnStateAction.isEnabled = !state.isRefreshing
                    if (state.isRefreshing) {
                        pbLoading.visibility = View.VISIBLE
                        tvState.text = "正在联网换新一批…"
                        btnStateAction.visibility = View.GONE
                        tvSummary.text = "正在换一批…"
                    } else {
                        pbLoading.visibility = View.GONE
                        tvState.text = state.notice
                            ?: "暂时没有找到符合条件的新歌\n可以再换一批试试"
                        btnStateAction.text = "再换一批"
                        btnStateAction.visibility = View.VISIBLE
                        tvSummary.text = "暂未发现新歌"
                    }
                } else {
                    stateContainer.visibility = View.GONE
                    rvRecommendations.visibility = View.VISIBLE
                    tvSummary.text = if (state.isRefreshing) "正在换一批…" else "发现 ${displayedSongs.size} 首新歌"

                    val notice = when {
                        state.isRefreshing -> "正在联网换一批…"
                        else -> state.notice
                    }
                    if (notice.isNullOrBlank()) {
                        tvNotice.visibility = View.GONE
                    } else {
                        tvNotice.text = notice
                        tvNotice.setTextColor(
                            getColor(
                                if (state.noticeIsError && !state.isRefreshing) R.color.danger
                                else R.color.text_secondary
                            )
                        )
                        tvNotice.visibility = View.VISIBLE
                    }

                    if (songsChanged || rvRecommendations.adapter == null) {
                        rvRecommendations.adapter = SongAdapter(
                            songs = displayedSongs,
                            onItemClick = { clickedSong ->
                                val index = displayedSongs.indexOf(clickedSong)
                                if (index >= 0) {
                                    startActivity(
                                        PlayerDetailActivity.createIntent(
                                            context = this,
                                            songs = displayedSongs.toList(),
                                            index = index,
                                            playSelection = true
                                        )
                                    )
                                }
                            },
                            onPlayIconClick = { clickedSong -> handlePlayIconClick(clickedSong) },
                            onAddClick = { song, _ -> addOnlineSongToLibrary(song) }
                        )
                    }
                }
                updateBottomBarUI()
            }
        }
    }

    // 与在线搜索一致：收藏的是约 30 秒试听地址，不下载完整音频。
    private fun addOnlineSongToLibrary(song: Song) {
        lifecycleScope.launch {
            try {
                val added = withContext(Dispatchers.IO) {
                    val prefs = PrefsManager(applicationContext)
                    val existing = prefs.getImportedSongs() ?: emptyList()
                    if (existing.any { it.path == song.path }) {
                        false
                    } else {
                        prefs.addImportedSongs(listOf(song))
                        true
                    }
                }
                val message = if (added) {
                    "已添加到我的音乐库（在线试听）：${song.title}"
                } else {
                    "已在音乐库中"
                }
                Toast.makeText(this@RecommendationActivity, message, Toast.LENGTH_SHORT).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(this@RecommendationActivity, "添加失败，请稍后重试", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun handlePlayIconClick(clickedSong: Song) {
        val controller = mediaController
        if (controller == null) {
            Toast.makeText(this, "播放器正在连接，请稍后再试", Toast.LENGTH_SHORT).show()
            return
        }

        val currentUri = controller.currentMediaItem?.localConfiguration?.uri?.toString()
        val isSameSong = !currentUri.isNullOrEmpty() && currentUri == clickedSong.path

        if (isSameSong) {
            if (controller.isPlaying) controller.pause() else controller.play()
        } else {
            val index = displayedSongs.indexOf(clickedSong)
            if (index < 0) return
            controller.setMediaItems(displayedSongs.toMediaItems(), index, 0L)
            controller.prepare()
            controller.play()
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
            refreshAdapterPlaybackState(null, false)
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
        refreshAdapterPlaybackState(
            currentItem?.localConfiguration?.uri?.toString(),
            controller.isPlaying
        )
    }

    private fun refreshAdapterPlaybackState(currentPath: String?, isPlaying: Boolean) {
        (rvRecommendations.adapter as? SongAdapter)?.updatePlaybackState(currentPath, isPlaying)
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
