package com.example.musicplayer

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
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
import java.util.Locale

class SongListActivity : AppCompatActivity() {

    private lateinit var recyclerView: RecyclerView
    private lateinit var progressBar: ProgressBar
    private lateinit var tvEmpty: TextView
    private lateinit var etSearch: EditText
    private lateinit var btnSearch: Button

    private lateinit var tvBottomTitle: TextView
    private lateinit var btnBottomPlayPause: ImageView
    private lateinit var pbBottomProgress: ProgressBar

    private val viewModel: SongListViewModel by viewModels()
    private var songList = mutableListOf<Song>()
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var mediaController: MediaController? = null

    private val progressHandler = Handler(Looper.getMainLooper())

    private val updateBottomProgressRunnable = object : Runnable {
        override fun run() {
            updateBottomProgress()
            progressHandler.postDelayed(this, 500)
        }
    }

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted: Boolean ->
        if (isGranted) {
            viewModel.loadLocalMusic()
        } else {
            tvEmpty.text = "您拒绝了权限，无法读取本地音乐。"
            tvEmpty.visibility = View.VISIBLE
            Toast.makeText(this, "权限被拒绝，功能受限", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_song_list)

        initViews()
        setupListeners()
        observeViewModel()
        checkPermissionAndLoad()
    }

    private fun initViews() {
        recyclerView = findViewById(R.id.recyclerView)
        progressBar = findViewById(R.id.progressBar)
        tvEmpty = findViewById(R.id.tvEmpty)
        etSearch = findViewById(R.id.etSearch)
        btnSearch = findViewById(R.id.btnSearch)
        tvBottomTitle = findViewById(R.id.tvBottomTitle)
        btnBottomPlayPause = findViewById(R.id.btnBottomPlayPause)
        pbBottomProgress = findViewById(R.id.pbBottomProgress)

        recyclerView.layoutManager = LinearLayoutManager(this)
    }

    private fun setupListeners() {
        btnSearch.setOnClickListener {
            val keyword = etSearch.text.toString().trim()
            if (keyword.isNotEmpty()) {
                viewModel.searchOnlineMusic(keyword)
                Toast.makeText(this, "正在搜索: $keyword", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "请输入搜索内容", Toast.LENGTH_SHORT).show()
            }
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
                    val uriPath = item.localConfiguration?.uri?.path
                    val extras = item.mediaMetadata.extras

                    val matchedSong = songList.find { it.path == uriStr || it.path == uriPath }
                        ?: Song(
                            id = extras?.getLong("song_id", 0L) ?: 0L,
                            title = item.mediaMetadata.title?.toString() ?: "未知歌曲",
                            artist = item.mediaMetadata.artist?.toString() ?: "未知歌手",
                            path = uriStr ?: "",
                            duration = extras?.getLong("song_duration", 30000L) ?: 30000L
                        )
                    currentList.add(matchedSong)
                }

                intent.putParcelableArrayListExtra("SONG_LIST", ArrayList(currentList))
                intent.putExtra("SONG_INDEX", controller.currentMediaItemIndex)
                startActivity(intent)
            }
        }

        findViewById<ImageButton>(R.id.btnOpenTimer).setOnClickListener {
            startActivity(Intent(this, SleepTimerActivity::class.java))
        }

        findViewById<ImageButton>(R.id.btnRefresh).setOnClickListener {
            viewModel.loadLocalMusic()
            Toast.makeText(this, "正在重新扫描本地音乐...", Toast.LENGTH_SHORT).show()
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

                    recyclerView.adapter = SongAdapter(songList) { clickedSong ->
                        val intent = Intent(this, PlayerDetailActivity::class.java)
                        intent.putParcelableArrayListExtra("SONG_LIST", ArrayList(songList))
                        val currentIndex = songList.indexOf(clickedSong)
                        intent.putExtra("SONG_INDEX", currentIndex)
                        startActivity(intent)
                    }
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

    private fun checkPermissionAndLoad() {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

        if (ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED) {
            viewModel.loadLocalMusic()
        } else {
            requestPermissionLauncher.launch(permission)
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
            restorePlaybackIfNeeded()
        }, MoreExecutors.directExecutor())
    }

    // 🚀 真正的恢复逻辑：从 DataStore 读完整队列、索引、进度，恢复到播放器
    private fun restorePlaybackIfNeeded() {
        val controller = mediaController ?: return
        if (controller.mediaItemCount > 0) return // 已有播放队列，不覆盖

        CoroutineScope(Dispatchers.IO).launch {
            val prefs = PrefsManager(this@SongListActivity)
            val queue = prefs.getSavedQueue()
            if (queue.isEmpty()) return@launch

            val savedIndex = prefs.getSavedIndex().coerceIn(0, queue.size - 1)
            val savedPosition = prefs.getSavedPosition()

            withContext(Dispatchers.Main) {
                val items = queue.map { song ->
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

                controller.setMediaItems(items, savedIndex, savedPosition)
                controller.prepare()
                // 不自动 play，保留在保存的进度等待用户继续
                updateBottomBarUI()
                updateBottomProgress()
                Toast.makeText(this@SongListActivity, "已恢复上次播放队列与进度", Toast.LENGTH_SHORT).show()
            }
        }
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
            pbBottomProgress.progress = 0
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
    }

    private fun updateBottomProgress() {
        val controller = mediaController ?: return
        if (controller.mediaItemCount == 0) {
            pbBottomProgress.progress = 0
            return
        }
        val duration = controller.duration
        val position = controller.currentPosition
        if (duration > 0) {
            pbBottomProgress.max = duration.toInt()
            pbBottomProgress.progress = position.toInt()
        } else {
            pbBottomProgress.max = 100
            pbBottomProgress.progress = 0
        }
    }
}

class SongAdapter(
    private val songs: List<Song>,
    private val onItemClick: (Song) -> Unit
) : RecyclerView.Adapter<SongAdapter.SongViewHolder>() {

    class SongViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val title: TextView = view.findViewById(R.id.tvSongTitle)
        val artist: TextView = view.findViewById(R.id.tvSongArtist)
        val duration: TextView = view.findViewById(R.id.tvSongDuration)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SongViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_song, parent, false)
        return SongViewHolder(view)
    }

    override fun onBindViewHolder(holder: SongViewHolder, position: Int) {
        val song = songs[position]
        holder.title.text = song.title
        holder.artist.text = song.artist
        holder.duration.text = formatDuration(song.duration)

        holder.itemView.setOnClickListener {
            onItemClick(song)
        }
    }

    override fun getItemCount() = songs.size

    private fun formatDuration(durationMs: Long): String {
        val totalSeconds = durationMs / 1000
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds)
    }
}