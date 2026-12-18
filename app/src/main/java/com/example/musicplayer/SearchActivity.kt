package com.example.musicplayer

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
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

class SearchActivity : AppCompatActivity() {

    private lateinit var playback: PlaybackConnection
    private val mediaController: MediaController?
        get() = if (::playback.isInitialized) playback.controller else null

    private lateinit var recyclerView: RecyclerView
    private lateinit var progressBar: ProgressBar
    private lateinit var tvEmpty: TextView
    private lateinit var etSearch: EditText
    private lateinit var btnSearch: Button
    private lateinit var scrollHistory: HorizontalScrollView
    private lateinit var llHistory: LinearLayout

    private lateinit var tvBottomTitle: TextView
    private lateinit var btnBottomPlayPause: ImageView
    private lateinit var pbBottomProgress: SeekBar

    private val viewModel: SongListViewModel by viewModels()
    private var songList = mutableListOf<Song>()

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
        setContentView(R.layout.activity_search)

        recyclerView = findViewById(R.id.recyclerView)
        progressBar = findViewById(R.id.progressBar)
        tvEmpty = findViewById(R.id.tvEmpty)
        etSearch = findViewById(R.id.etSearch)
        btnSearch = findViewById(R.id.btnSearch)
        scrollHistory = findViewById(R.id.scrollHistory)
        llHistory = findViewById(R.id.llHistory)
        tvBottomTitle = findViewById(R.id.tvBottomTitle)
        btnBottomPlayPause = findViewById(R.id.btnBottomPlayPause)
        pbBottomProgress = findViewById(R.id.pbBottomProgress)

        recyclerView.layoutManager = LinearLayoutManager(this)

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

        btnSearch.setOnClickListener {
            doSearch()
        }

        etSearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                doSearch()
                true
            } else false
        }

        tvEmpty.setOnClickListener {
            if (etSearch.text.isNotBlank() && viewModel.uiState.value is SongListViewModel.UiState.Error) {
                doSearch()
            }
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

        observeViewModel()
        loadSearchHistory()
    }

    private fun doSearch() {
        val keyword = etSearch.text.toString().trim()
        if (keyword.isEmpty()) {
            Toast.makeText(this, "请输入搜索内容", Toast.LENGTH_SHORT).show()
            return
        }

        viewModel.searchOnlineMusic(keyword)
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    PrefsManager(applicationContext).saveSearchKeyword(keyword)
                }
                loadSearchHistory()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 历史记录写入失败不应影响本次搜索。
            }
        }
    }

    private fun loadSearchHistory() {
        lifecycleScope.launch {
            val history = try {
                withContext(Dispatchers.IO) {
                    PrefsManager(applicationContext).getSearchHistory()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }

            llHistory.removeAllViews()
            if (history.isEmpty()) {
                scrollHistory.visibility = View.GONE
                return@launch
            }
            scrollHistory.visibility = View.VISIBLE

            history.forEach { keyword ->
                val chip = TextView(this@SearchActivity).apply {
                    text = keyword
                    textSize = 13f
                    setTextColor(android.graphics.Color.parseColor("#673AB7"))
                    setBackgroundResource(R.drawable.bg_mode_pill)
                    setPadding(28, 14, 28, 14)
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = 16 }
                    setOnClickListener {
                        etSearch.setText(keyword)
                        etSearch.setSelection(keyword.length)
                        doSearch()
                    }
                }
                llHistory.addView(chip)
            }
        }
    }

    private fun observeViewModel() {
        viewModel.uiState.observe(this) { state ->
            when (state) {
                is SongListViewModel.UiState.Loading -> {
                    progressBar.visibility = View.VISIBLE
                    tvEmpty.visibility = View.GONE
                    tvEmpty.isClickable = false
                    recyclerView.visibility = View.GONE
                    recyclerView.adapter = null
                    songList.clear()
                    updateBottomBarUI()
                }

                is SongListViewModel.UiState.Success -> {
                    progressBar.visibility = View.GONE
                    tvEmpty.visibility = View.GONE
                    tvEmpty.isClickable = false
                    recyclerView.visibility = View.VISIBLE

                    songList.clear()
                    songList.addAll(state.songs)

                    recyclerView.adapter = SongAdapter(
                        songs = songList.toList(),
                        onItemClick = { clickedSong ->
                            val currentIndex = songList.indexOf(clickedSong)
                            if (currentIndex >= 0) {
                                startActivity(
                                    PlayerDetailActivity.createIntent(
                                        context = this,
                                        songs = songList.toList(),
                                        index = currentIndex,
                                        playSelection = true
                                    )
                                )
                            }
                        },
                        onPlayIconClick = { clickedSong ->
                            handlePlayIconClick(clickedSong)
                        },
                        onAddClick = { song, _ ->
                            addOnlineSongToLibrary(song)
                        }
                    )
                    updateBottomBarUI()
                }

                is SongListViewModel.UiState.Error -> {
                    progressBar.visibility = View.GONE
                    recyclerView.visibility = View.GONE
                    recyclerView.adapter = null
                    songList.clear()
                    tvEmpty.text = "${state.message}\n点击重试"
                    tvEmpty.isClickable = true
                    tvEmpty.visibility = View.VISIBLE
                    updateBottomBarUI()
                }
            }
        }
    }

    // 保存的是在线试听地址，不是下载到手机的音频文件。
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
                Toast.makeText(this@SearchActivity, message, Toast.LENGTH_SHORT).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(this@SearchActivity, "添加失败，请稍后重试", Toast.LENGTH_SHORT).show()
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
            val index = songList.indexOf(clickedSong)
            if (index < 0) return
            controller.setMediaItems(songList.toMediaItems(), index, 0L)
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
            btnBottomPlayPause.setImageResource(android.R.drawable.ic_media_play)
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
            if (controller.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        )
        updateBottomProgress()
        refreshAdapterPlaybackState(
            currentItem?.localConfiguration?.uri?.toString(),
            controller.isPlaying
        )
    }

    private fun refreshAdapterPlaybackState(currentPath: String?, isPlaying: Boolean) {
        (recyclerView.adapter as? SongAdapter)?.updatePlaybackState(currentPath, isPlaying)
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
