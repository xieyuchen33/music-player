package com.example.musicplayer

import android.content.ComponentName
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
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SearchActivity : AppCompatActivity() {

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

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var mediaController: MediaController? = null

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

        btnBottomPlayPause.setOnClickListener {
            if (mediaController?.isPlaying == true) mediaController?.pause() else mediaController?.play()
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
                val intent = Intent(this, PlayerDetailActivity::class.java)
                val currentList = mutableListOf<Song>()

                for (i in 0 until controller.mediaItemCount) {
                    val item = controller.getMediaItemAt(i)
                    val uriStr = item.localConfiguration?.uri?.toString()
                    val extras = item.mediaMetadata.extras
                    currentList.add(
                        Song(
                            id = extras?.getLong("song_id", 0L) ?: 0L,
                            title = item.mediaMetadata.title?.toString() ?: "未知歌曲",
                            artist = item.mediaMetadata.artist?.toString() ?: "未知歌手",
                            path = uriStr ?: "",
                            duration = extras?.getLong("song_duration", 30000L) ?: 30000L
                        )
                    )
                }

                intent.putParcelableArrayListExtra("SONG_LIST", ArrayList(currentList))
                intent.putExtra("SONG_INDEX", controller.currentMediaItemIndex)
                startActivity(intent)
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
        if (keyword.isNotEmpty()) {
            viewModel.searchOnlineMusic(keyword)
            Toast.makeText(this, "正在搜索: $keyword", Toast.LENGTH_SHORT).show()
            lifecycleScope.launch(Dispatchers.IO) {
                PrefsManager(this@SearchActivity).saveSearchKeyword(keyword)
                withContext(Dispatchers.Main) {
                    loadSearchHistory()
                }
            }
        } else {
            Toast.makeText(this, "请输入搜索内容", Toast.LENGTH_SHORT).show()
        }
    }

    private fun loadSearchHistory() {
        lifecycleScope.launch(Dispatchers.IO) {
            val history = PrefsManager(this@SearchActivity).getSearchHistory()
            withContext(Dispatchers.Main) {
                llHistory.removeAllViews()
                if (history.isEmpty()) {
                    scrollHistory.visibility = View.GONE
                    return@withContext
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
    }

    private fun observeViewModel() {
        viewModel.uiState.observe(this) { state ->
            when (state) {
                is SongListViewModel.UiState.Loading -> {
                    progressBar.visibility = View.VISIBLE
                    tvEmpty.visibility = View.GONE
                }
                is SongListViewModel.UiState.Success -> {
                    progressBar.visibility = View.GONE
                    tvEmpty.visibility = View.GONE

                    songList.clear()
                    songList.addAll(state.songs)

                    recyclerView.adapter = SongAdapter(
                        songs = songList.toList(),
                        onItemClick = { clickedSong ->
                            val intent = Intent(this, PlayerDetailActivity::class.java)
                            intent.putParcelableArrayListExtra("SONG_LIST", ArrayList(songList))
                            val currentIndex = songList.indexOf(clickedSong)
                            intent.putExtra("SONG_INDEX", currentIndex)
                            startActivity(intent)
                        },
                        onPlayIconClick = { clickedSong ->
                            handlePlayIconClick(clickedSong)
                        },
                        onAddClick = { song, _ ->
                            addOnlineSongToLocal(song)
                        }
                    )
                    updateBottomBarUI()
                }
                is SongListViewModel.UiState.Error -> {
                    progressBar.visibility = View.GONE
                    tvEmpty.text = state.message
                    tvEmpty.visibility = View.VISIBLE
                }
            }
        }
    }

    // 🚀 把搜索到的在线歌曲追加到本地音乐库
    private fun addOnlineSongToLocal(song: Song) {
        CoroutineScope(Dispatchers.IO).launch {
            val prefs = PrefsManager(this@SearchActivity)
            val existing = prefs.getImportedSongs() ?: emptyList()
            val already = existing.any { it.path == song.path }

            if (already) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@SearchActivity, "已在本地音乐库中", Toast.LENGTH_SHORT).show()
                }
            } else {
                prefs.addImportedSongs(listOf(song))
                withContext(Dispatchers.Main) {
                    Toast.makeText(
                        this@SearchActivity,
                        "已添加到本地音乐库：${song.title}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    private fun handlePlayIconClick(clickedSong: Song) {
        val controller = mediaController
        if (controller == null) {
            Toast.makeText(this, "播放器尚未连接，请稍后再试", Toast.LENGTH_SHORT).show()
            return
        }

        val currentUri = controller.currentMediaItem?.localConfiguration?.uri?.toString()
        val isSameSong = !currentUri.isNullOrEmpty() && currentUri == clickedSong.path

        if (isSameSong) {
            if (controller.isPlaying) controller.pause() else controller.play()
        } else {
            val index = songList.indexOf(clickedSong)
            if (index < 0) return

            val mediaItems = buildMediaItems(songList)
            controller.setMediaItems(mediaItems, index, 0)
            controller.prepare()
            controller.play()
        }
    }

    private fun buildMediaItems(list: List<Song>): List<MediaItem> {
        return list.map { song ->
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
    }

    override fun onStart() {
        super.onStart()
        initMediaController()
    }

    override fun onStop() {
        super.onStop()
        progressHandler.removeCallbacks(updateBottomProgressRunnable)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        mediaController = null
    }

    private fun initMediaController() {
        val sessionToken = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        controllerFuture = MediaController.Builder(this, sessionToken).buildAsync()
        controllerFuture?.addListener({
            mediaController = controllerFuture?.get()
            mediaController?.addListener(object : androidx.media3.common.Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    updateBottomBarUI()
                    if (isPlaying) startProgressUpdates()
                }

                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    updateBottomBarUI()
                    updateBottomProgress()
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    updateBottomBarUI()
                    updateBottomProgress()
                }
            })

            updateBottomBarUI()
            startProgressUpdates()
        }, MoreExecutors.directExecutor())
    }

    private fun startProgressUpdates() {
        progressHandler.removeCallbacks(updateBottomProgressRunnable)
        progressHandler.post(updateBottomProgressRunnable)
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

        tvBottomTitle.text = "$title - $artist"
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