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
            Toast.makeText(this, "权限被拒绝，无法扫描本地音乐", Toast.LENGTH_SHORT).show()
            loadImportedAndShow()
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

    private fun checkPermissionAndLoad() {
        loadImportedAndShow()
        if (!hasAudioPermission()) {
            requestPermissionLauncher.launch(audioPermission())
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
                        tvEmpty.visibility = View.VISIBLE
                    }
                }
            }
        }
    }

    private fun loadImportedAndShow() {
        CoroutineScope(Dispatchers.IO).launch {
            val imported = PrefsManager(this@SongListActivity).getImportedSongs()
            withContext(Dispatchers.Main) {
                applyDisplayedSongs(imported ?: emptyList())
            }
        }
    }

    private fun applyDisplayedSongs(list: List<Song>) {
        songList.clear()
        songList.addAll(list)

        if (songList.isEmpty()) {
            tvEmpty.text = "本地音乐库为空\n点击右上角“导入”选择本地音乐"
            tvEmpty.visibility = View.VISIBLE
            recyclerView.adapter = null
            updateBottomBarUI()
            return
        }

        tvEmpty.visibility = View.GONE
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
            onDeleteClick = { song, _ ->
                deleteImportedSong(song)
            }
        )
        updateBottomBarUI()
    }

    private fun deleteImportedSong(song: Song) {
        mediaController?.let { controller ->
            for (i in 0 until controller.mediaItemCount) {
                val uriStr = controller.getMediaItemAt(i).localConfiguration?.uri?.toString()
                if (uriStr == song.path) {
                    controller.removeMediaItem(i)
                    break
                }
            }
        }

        CoroutineScope(Dispatchers.IO).launch {
            val prefs = PrefsManager(this@SongListActivity)
            val existing = prefs.getImportedSongs() ?: emptyList()
            val remaining = existing.filter { it.path != song.path }
            prefs.saveImportedSongs(remaining)

            withContext(Dispatchers.Main) {
                Toast.makeText(
                    this@SongListActivity,
                    "已从本地音乐库移除：${song.title}",
                    Toast.LENGTH_SHORT
                ).show()
                loadImportedAndShow()
            }
        }
    }

    private fun enterImportMode() {
        importMode = true
        selectedPaths.clear()
        tvImport.text = "取消"
        importBar.visibility = View.VISIBLE
        recyclerView.adapter = null
        progressBar.visibility = View.VISIBLE
        tvEmpty.visibility = View.GONE
    }

    private fun exitImportMode() {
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
            tvEmpty.visibility = View.VISIBLE
            return
        }

        CoroutineScope(Dispatchers.IO).launch {
            val existing = PrefsManager(this@SongListActivity).getImportedSongs() ?: emptyList()
            val importedPaths = existing.map { it.path }.toSet()

            withContext(Dispatchers.Main) {
                tvEmpty.visibility = View.GONE
                recyclerView.adapter = ImportAdapter(
                    songs = allScannedSongs,
                    selectedPaths = selectedPaths,
                    alreadyImportedPaths = importedPaths
                )
            }
        }
    }

    private fun confirmImport() {
        val selectedSongs = allScannedSongs.filter { selectedPaths.contains(it.path) }
        if (selectedSongs.isEmpty()) {
            Toast.makeText(this, "请先勾选要导入的新歌曲", Toast.LENGTH_SHORT).show()
            return
        }

        CoroutineScope(Dispatchers.IO).launch {
            val prefs = PrefsManager(this@SongListActivity)
            prefs.addImportedSongs(selectedSongs)

            withContext(Dispatchers.Main) {
                Toast.makeText(
                    this@SongListActivity,
                    "已导入 ${selectedSongs.size} 首新歌曲",
                    Toast.LENGTH_SHORT
                ).show()
                exitImportMode()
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