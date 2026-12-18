package com.example.musicplayer

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class SongListActivity : AppCompatActivity() {

    private lateinit var playback: PlaybackConnection
    private val mediaController: MediaController?
        get() = if (::playback.isInitialized) playback.controller else null

    private lateinit var recyclerView: RecyclerView
    private lateinit var progressBar: ProgressBar
    private lateinit var tvEmpty: TextView
    private lateinit var tvBottomTitle: TextView
    private lateinit var btnBottomPlayPause: ImageView
    private lateinit var pbBottomProgress: SeekBar
    private lateinit var tvImport: TextView
    private lateinit var importBar: View
    private lateinit var btnImportConfirm: Button
    private lateinit var btnImportCancel: Button

    private val viewModel: SongListViewModel by viewModels()
    private var songList = mutableListOf<Song>()
    private var allScannedSongs = mutableListOf<Song>()

    private var importMode = false
    private val selectedPaths = mutableSetOf<String>()
    private var pendingImportAfterPermission = false
    private var awaitingSettingsPermission = false
    private var isSavingImport = false
    private var libraryLoadJob: Job? = null
    private var importListJob: Job? = null

    private var isBottomSeeking = false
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
            if (pendingImportAfterPermission) {
                pendingImportAfterPermission = false
                enterImportMode()
                viewModel.loadLocalMusic()
                Toast.makeText(this, "正在重新扫描本地音乐...", Toast.LENGTH_SHORT).show()
            } else {
                loadImportedAndShow()
            }
        } else {
            pendingImportAfterPermission = false
            Toast.makeText(this, "未获得音频权限，仍可使用已导入内容和在线搜索", Toast.LENGTH_SHORT).show()
            loadImportedAndShow()
            showAudioPermissionDialog()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_song_list)

        initViews()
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
        setupListeners()
        observeViewModel()
        loadImportedAndShow()
    }

    private fun initViews() {
        recyclerView = findViewById(R.id.recyclerView)
        progressBar = findViewById(R.id.progressBar)
        tvEmpty = findViewById(R.id.tvEmpty)
        tvBottomTitle = findViewById(R.id.tvBottomTitle)
        btnBottomPlayPause = findViewById(R.id.btnBottomPlayPause)
        pbBottomProgress = findViewById(R.id.pbBottomProgress)
        tvImport = findViewById(R.id.tvImport)
        importBar = findViewById(R.id.importBar)
        btnImportConfirm = findViewById(R.id.btnImportConfirm)
        btnImportCancel = findViewById(R.id.btnImportCancel)

        recyclerView.layoutManager = LinearLayoutManager(this)
    }

    private fun setupListeners() {
        findViewById<ImageButton>(R.id.btnBack).setOnClickListener {
            finish()
        }

        findViewById<ImageButton>(R.id.btnOpenTimer).setOnClickListener {
            startActivity(Intent(this, SleepTimerActivity::class.java))
        }

        tvImport.setOnClickListener {
            if (importMode) {
                exitImportMode()
            } else {
                if (hasAudioPermission()) {
                    enterImportMode()
                    viewModel.loadLocalMusic()
                    Toast.makeText(this, "正在重新扫描本地音乐...", Toast.LENGTH_SHORT).show()
                } else {
                    pendingImportAfterPermission = true
                    requestPermissionLauncher.launch(audioPermission())
                }
            }
        }

        tvEmpty.setOnClickListener {
            if (!importMode && tvEmpty.isClickable) {
                loadImportedAndShow()
            }
        }

        btnImportCancel.setOnClickListener {
            exitImportMode()
        }

        btnImportConfirm.setOnClickListener {
            confirmImport()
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
                val currentList = List(controller.mediaItemCount) { index ->
                    val item = controller.getMediaItemAt(index)
                    val uriStr = item.localConfiguration?.uri?.toString()
                    val uriPath = item.localConfiguration?.uri?.path
                    songList.find { it.path == uriStr || it.path == uriPath } ?: item.toSong()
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

    private fun audioPermission(): String {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
    }

    private fun hasAudioPermission(): Boolean {
        return ContextCompat.checkSelfPermission(this, audioPermission()) == PackageManager.PERMISSION_GRANTED
    }

    override fun onResume() {
        super.onResume()
        if (awaitingSettingsPermission) {
            awaitingSettingsPermission = false
            if (hasAudioPermission()) {
                pendingImportAfterPermission = false
                enterImportMode()
                viewModel.loadLocalMusic()
                Toast.makeText(this, "已获得权限，正在扫描本地音乐...", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showAudioPermissionDialog() {
        MaterialAlertDialogBuilder(this)
            .setTitle("需要音频权限")
            .setMessage(
                "没有该权限时，仍可使用已导入的歌曲、播放器和在线搜索；" +
                    "只有扫描并导入手机里的其他音频需要它。\n\n" +
                    "你可以到系统设置重新授权，或先使用在线搜索。"
            )
            .setPositiveButton("去设置") { _, _ ->
                awaitingSettingsPermission = true
                try {
                    startActivity(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:$packageName")
                        )
                    )
                } catch (e: Exception) {
                    awaitingSettingsPermission = false
                    Toast.makeText(this, "无法打开系统设置，请手动授权", Toast.LENGTH_SHORT).show()
                }
            }
            .setNeutralButton("在线搜索") { _, _ ->
                startActivity(Intent(this, SearchActivity::class.java))
            }
            .setNegativeButton("暂不", null)
            .show()
    }

    private fun observeViewModel() {
        viewModel.uiState.observe(this) { state ->
            when (state) {
                is SongListViewModel.UiState.Loading -> {
                    progressBar.visibility = View.VISIBLE
                    tvEmpty.visibility = View.GONE
                    tvEmpty.isClickable = false
                }

                is SongListViewModel.UiState.Success -> {
                    progressBar.visibility = View.GONE
                    allScannedSongs.clear()
                    allScannedSongs.addAll(state.songs)

                    if (importMode) {
                        showImportList()
                    }
                }

                is SongListViewModel.UiState.Error -> {
                    progressBar.visibility = View.GONE
                    if (importMode) {
                        allScannedSongs.clear()
                        recyclerView.adapter = null
                        tvEmpty.text = state.message
                        tvEmpty.isClickable = false
                        tvEmpty.visibility = View.VISIBLE
                    }
                }
            }
        }
    }

    private fun loadImportedAndShow() {
        libraryLoadJob?.cancel()
        libraryLoadJob = lifecycleScope.launch {
            val imported = try {
                withContext(Dispatchers.IO) {
                    PrefsManager(applicationContext).getImportedSongs() ?: emptyList()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showLibraryReadError()
                return@launch
            }
            if (!importMode) {
                applyDisplayedSongs(imported ?: emptyList())
            }
        }
    }

    private fun showLibraryReadError() {
        progressBar.visibility = View.GONE
        songList.clear()
        recyclerView.adapter = null
        tvEmpty.text = "读取音乐库失败\n点击重试"
        tvEmpty.isClickable = true
        tvEmpty.visibility = View.VISIBLE
        updateBottomBarUI()
    }

    private fun applyDisplayedSongs(list: List<Song>) {
        songList.clear()
        songList.addAll(list)
        tvEmpty.isClickable = false

        if (songList.isEmpty()) {
            tvEmpty.text = "我的音乐库为空\n点击右上角“导入”选择本地音乐"
            tvEmpty.visibility = View.VISIBLE
            recyclerView.adapter = null
            updateBottomBarUI()
            return
        }

        tvEmpty.visibility = View.GONE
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
            onDeleteClick = { song, _ ->
                deleteImportedSong(song)
            }
        )
        updateBottomBarUI()
    }

    private fun deleteImportedSong(song: Song) {
        lifecycleScope.launch {
            try {
                val remaining = withContext(Dispatchers.IO) {
                    PrefsManager(applicationContext).removeImportedSong(song.path)
                }
                mediaController?.let { controller ->
                    for (i in 0 until controller.mediaItemCount) {
                        val uriStr = controller.getMediaItemAt(i).localConfiguration?.uri?.toString()
                        if (uriStr == song.path) {
                            controller.removeMediaItem(i)
                            break
                        }
                    }
                }
                if (!importMode) applyDisplayedSongs(remaining)
                Toast.makeText(
                    this@SongListActivity,
                    "已从我的音乐库移除：${song.title}",
                    Toast.LENGTH_SHORT
                ).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(this@SongListActivity, "移除失败，请稍后重试", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun enterImportMode() {
        libraryLoadJob?.cancel()
        importListJob?.cancel()
        importMode = true
        selectedPaths.clear()
        tvImport.text = "取消"
        importBar.visibility = View.VISIBLE
        recyclerView.adapter = null
        progressBar.visibility = View.VISIBLE
        tvEmpty.visibility = View.GONE
        tvEmpty.isClickable = false
    }

    private fun exitImportMode() {
        importListJob?.cancel()
        importMode = false
        tvImport.text = "导入"
        importBar.visibility = View.GONE
        selectedPaths.clear()
        progressBar.visibility = View.GONE
        loadImportedAndShow()
    }

    private fun showImportList() {
        if (allScannedSongs.isEmpty()) {
            recyclerView.adapter = null
            tvEmpty.text = "暂未找到可导入的本地音乐\n请确认手机里有普通 MP3 文件并允许音频权限"
            tvEmpty.isClickable = false
            tvEmpty.visibility = View.VISIBLE
            return
        }

        importListJob?.cancel()
        importListJob = lifecycleScope.launch {
            val existing = try {
                withContext(Dispatchers.IO) {
                    PrefsManager(applicationContext).getImportedSongs() ?: emptyList()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (importMode) {
                    progressBar.visibility = View.GONE
                    recyclerView.adapter = null
                    tvEmpty.text = "读取已导入列表失败\n请取消后重试"
                    tvEmpty.isClickable = false
                    tvEmpty.visibility = View.VISIBLE
                }
                return@launch
            }
            if (!importMode) return@launch
            val importedPaths = existing.map { it.path }.toSet()

            progressBar.visibility = View.GONE
            tvEmpty.visibility = View.GONE
            tvEmpty.isClickable = false
            recyclerView.adapter = ImportAdapter(
                songs = allScannedSongs,
                selectedPaths = selectedPaths,
                alreadyImportedPaths = importedPaths
            )
        }
    }

    private fun confirmImport() {
        if (isSavingImport) return
        val selectedSongs = allScannedSongs.filter { selectedPaths.contains(it.path) }
        if (selectedSongs.isEmpty()) {
            Toast.makeText(this, "请先勾选要导入的新歌曲", Toast.LENGTH_SHORT).show()
            return
        }

        isSavingImport = true
        btnImportConfirm.isEnabled = false
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    PrefsManager(applicationContext).addImportedSongs(selectedSongs)
                }
                Toast.makeText(
                    this@SongListActivity,
                    "已导入 ${selectedSongs.size} 首新歌曲",
                    Toast.LENGTH_SHORT
                ).show()
                exitImportMode()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(this@SongListActivity, "导入失败，请稍后重试", Toast.LENGTH_SHORT).show()
            } finally {
                isSavingImport = false
                btnImportConfirm.isEnabled = true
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

class SongAdapter(
    private var songs: List<Song>,
    private val onItemClick: (Song) -> Unit,
    private val onPlayIconClick: (Song) -> Unit,
    private val onDeleteClick: ((Song, Int) -> Unit)? = null,
    private val onAddClick: ((Song, Int) -> Unit)? = null
) : RecyclerView.Adapter<SongAdapter.SongViewHolder>() {

    private var currentPlayingPath: String? = null
    private var isPlaying: Boolean = false

    fun submitSongs(newSongs: List<Song>) {
        songs = newSongs.toList()
        notifyDataSetChanged()
    }

    fun updatePlaybackState(path: String?, playing: Boolean) {
        currentPlayingPath = path
        isPlaying = playing
        notifyDataSetChanged()
    }

    class SongViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val title: TextView = view.findViewById(R.id.tvSongTitle)
        val artist: TextView = view.findViewById(R.id.tvSongArtist)
        val duration: TextView = view.findViewById(R.id.tvSongDuration)
        val playIcon: ImageView = view.findViewById(R.id.ivSongPlayIcon)
        val deleteIcon: ImageView = view.findViewById(R.id.ivDeleteSong)
        val addIcon: ImageView = view.findViewById(R.id.ivAddSong)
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

        val isCurrent = !currentPlayingPath.isNullOrEmpty() && currentPlayingPath == song.path
        if (isCurrent) {
            holder.itemView.setBackgroundResource(R.drawable.bg_card_active)
            holder.title.setTextColor(android.graphics.Color.parseColor("#673AB7"))
        } else {
            holder.itemView.setBackgroundResource(R.drawable.bg_card)
            holder.title.setTextColor(android.graphics.Color.parseColor("#222222"))
        }

        if (isCurrent && isPlaying) {
            holder.playIcon.setImageResource(android.R.drawable.ic_media_pause)
        } else {
            holder.playIcon.setImageResource(android.R.drawable.ic_media_play)
        }

        holder.playIcon.setOnClickListener { onPlayIconClick(song) }
        holder.itemView.setOnClickListener { onItemClick(song) }

        if (onDeleteClick != null) {
            holder.deleteIcon.visibility = View.VISIBLE
            holder.deleteIcon.setOnClickListener {
                onDeleteClick.invoke(song, position)
            }
        } else {
            holder.deleteIcon.visibility = View.GONE
        }

        if (onAddClick != null) {
            holder.addIcon.visibility = View.VISIBLE
            holder.addIcon.setOnClickListener {
                onAddClick.invoke(song, position)
            }
        } else {
            holder.addIcon.visibility = View.GONE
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

class ImportAdapter(
    private val songs: List<Song>,
    private val selectedPaths: MutableSet<String>,
    private val alreadyImportedPaths: Set<String>
) : RecyclerView.Adapter<ImportAdapter.ImportViewHolder>() {

    class ImportViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val title: TextView = view.findViewById(R.id.tvSongTitle)
        val artist: TextView = view.findViewById(R.id.tvSongArtist)
        val duration: TextView = view.findViewById(R.id.tvSongDuration)
        val cbSelect: CheckBox = view.findViewById(R.id.cbSelect)
        val playIcon: ImageView = view.findViewById(R.id.ivSongPlayIcon)
        val deleteIcon: ImageView = view.findViewById(R.id.ivDeleteSong)
        val addIcon: ImageView = view.findViewById(R.id.ivAddSong)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ImportViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_song, parent, false)
        return ImportViewHolder(view)
    }

    override fun onBindViewHolder(holder: ImportViewHolder, position: Int) {
        val song = songs[position]
        val alreadyImported = alreadyImportedPaths.contains(song.path)

        holder.title.text = song.title
        holder.artist.text = if (alreadyImported) "${song.artist} · 已导入" else song.artist
        holder.duration.text = formatDuration(song.duration)

        holder.playIcon.visibility = View.GONE
        holder.deleteIcon.visibility = View.GONE
        holder.addIcon.visibility = View.GONE
        holder.cbSelect.visibility = View.VISIBLE

        holder.cbSelect.setOnCheckedChangeListener(null)
        if (alreadyImported) {
            holder.cbSelect.isChecked = true
            holder.cbSelect.isEnabled = false
            holder.title.setTextColor(android.graphics.Color.parseColor("#999999"))
        } else {
            holder.cbSelect.isEnabled = true
            holder.cbSelect.isChecked = selectedPaths.contains(song.path)
            holder.title.setTextColor(android.graphics.Color.parseColor("#222222"))
            holder.cbSelect.setOnCheckedChangeListener { _, isChecked ->
                if (isChecked) selectedPaths.add(song.path) else selectedPaths.remove(song.path)
            }
        }

        holder.itemView.setOnClickListener {
            if (alreadyImported) return@setOnClickListener
            val newChecked = !selectedPaths.contains(song.path)
            if (newChecked) selectedPaths.add(song.path) else selectedPaths.remove(song.path)
            holder.cbSelect.isChecked = newChecked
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
