package com.example.musicplayer

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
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

class SongListActivity : AppCompatActivity() {

    private lateinit var recyclerView: RecyclerView
    private lateinit var progressBar: ProgressBar
    private lateinit var tvEmpty: TextView

    // 底部控制条的变量
    private lateinit var tvBottomTitle: TextView
    private lateinit var btnBottomPlayPause: ImageView

    private val songList = mutableListOf<Song>()

    // 用于连接后台服务的变量
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var mediaController: MediaController? = null

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted: Boolean ->
        if (isGranted) {
            loadMusicData()
            loadLastProgress()
        } else {
            progressBar.visibility = View.GONE
            tvEmpty.text = "您拒绝了权限，无法读取本地音乐。\n请去设置中开启权限。"
            tvEmpty.visibility = View.VISIBLE
            Toast.makeText(this, "权限被拒绝，功能受限", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_song_list)

        recyclerView = findViewById(R.id.recyclerView)
        progressBar = findViewById(R.id.progressBar)
        tvEmpty = findViewById(R.id.tvEmpty)

        // 绑定底部控制条控件
        tvBottomTitle = findViewById(R.id.tvBottomTitle)
        btnBottomPlayPause = findViewById(R.id.btnBottomPlayPause)

        recyclerView.layoutManager = LinearLayoutManager(this)

        // 🚀 MiniPlayer: 点击播放/暂停
        btnBottomPlayPause.setOnClickListener {
            if (mediaController?.isPlaying == true) {
                mediaController?.pause()
            } else {
                mediaController?.play()
            }
        }

        // 🚀 MiniPlayer: 点击下一首
        findViewById<ImageView>(R.id.btnBottomNext).setOnClickListener {
            if (mediaController?.hasNextMediaItem() == true) {
                mediaController?.seekToNextMediaItem()
            }
        }

        // 🚀 MiniPlayer: 点击上一首
        findViewById<ImageView>(R.id.btnBottomPrev).setOnClickListener {
            if (mediaController?.hasPreviousMediaItem() == true) {
                mediaController?.seekToPreviousMediaItem()
            }
        }

        // 🚀 MiniPlayer: 点击文字区域，跳转详情页
        tvBottomTitle.setOnClickListener {
            val controller = mediaController ?: return@setOnClickListener
            if (controller.mediaItemCount > 0) {
                val intent = Intent(this, PlayerDetailActivity::class.java)
                val currentList = mutableListOf<Song>()
                for (i in 0 until controller.mediaItemCount) {
                    val item = controller.getMediaItemAt(i)
                    val matchedSong = songList.find { it.path == item.localConfiguration?.uri?.path }
                    if (matchedSong != null) currentList.add(matchedSong)
                }
                intent.putParcelableArrayListExtra("SONG_LIST", ArrayList(currentList))
                intent.putExtra("SONG_INDEX", controller.currentMediaItemIndex)
                startActivity(intent)
            }
        }

        checkPermissionAndLoad()

        findViewById<ImageButton>(R.id.btnOpenTimer).setOnClickListener {
            startActivity(Intent(this, SleepTimerActivity::class.java))
        }

        findViewById<ImageButton>(R.id.btnRefresh).setOnClickListener {
            loadMusicData()
            Toast.makeText(this, "正在重新扫描音乐...", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onStart() {
        super.onStart()
        initMediaController()
    }

    override fun onStop() {
        super.onStop()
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
                }
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    updateBottomBarUI()
                }
                override fun onPlaybackStateChanged(playbackState: Int) {
                    updateBottomBarUI()
                }
            })
            updateBottomBarUI()
        }, MoreExecutors.directExecutor())
    }

    private fun updateBottomBarUI() {
        val controller = mediaController
        if (controller == null || controller.mediaItemCount == 0) {
            tvBottomTitle.text = "未在播放"
            btnBottomPlayPause.setImageResource(android.R.drawable.ic_media_play)
            return
        }

        val currentItem = controller.currentMediaItem
        val currentPath = currentItem?.localConfiguration?.uri?.path
        val currentSong = songList.find { it.path == currentPath }

        if (currentSong != null) {
            tvBottomTitle.text = "${currentSong.title} - ${currentSong.artist}"
        } else {
            tvBottomTitle.text = "未知歌曲"
        }

        if (controller.isPlaying) {
            btnBottomPlayPause.setImageResource(android.R.drawable.ic_media_pause)
        } else {
            btnBottomPlayPause.setImageResource(android.R.drawable.ic_media_play)
        }
    }

    private fun checkPermissionAndLoad() {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

        if (ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED) {
            loadMusicData()
            loadLastProgress()
        } else {
            requestPermissionLauncher.launch(permission)
        }
    }

    private fun loadLastProgress() {
        CoroutineScope(Dispatchers.IO).launch {
            val prefsManager = PrefsManager(this@SongListActivity)
            val lastPath = prefsManager.getLastSongPath()
            if (lastPath != null) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@SongListActivity, "上次播放记录已加载", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun loadMusicData() {
        progressBar.visibility = View.VISIBLE
        tvEmpty.visibility = View.GONE

        CoroutineScope(Dispatchers.IO).launch {
            val songs = scanLocalMusic()

            withContext(Dispatchers.Main) {
                progressBar.visibility = View.GONE
                if (songs.isEmpty()) {
                    tvEmpty.text = "暂未找到本地音乐"
                    tvEmpty.visibility = View.VISIBLE
                } else {
                    songList.clear()
                    songList.addAll(songs)
                    recyclerView.adapter = SongAdapter(songList) { clickedSong ->
                        val intent = Intent(this@SongListActivity, PlayerDetailActivity::class.java)
                        intent.putParcelableArrayListExtra("SONG_LIST", ArrayList(songList))
                        val currentIndex = songList.indexOf(clickedSong)
                        intent.putExtra("SONG_INDEX", currentIndex)
                        startActivity(intent)
                    }
                    updateBottomBarUI()
                }
            }
        }
    }

    private fun scanLocalMusic(): List<Song> {
        val songs = mutableListOf<Song>()
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.DATA,
            MediaStore.Audio.Media.DURATION
        )
        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0"
        val cursor = contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            projection, selection, null, null
        )

        cursor?.use {
            val idColumn = it.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleColumn = it.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistColumn = it.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val pathColumn = it.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
            val durationColumn = it.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)

            while (it.moveToNext()) {
                val id = it.getLong(idColumn)
                val title = it.getString(titleColumn) ?: "未知歌曲"
                val artist = it.getString(artistColumn) ?: "未知歌手"
                val path = it.getString(pathColumn) ?: ""
                val duration = it.getLong(durationColumn)
                songs.add(Song(id, title, artist, path, duration))
            }
        }
        return songs
    }
}

// 基础 Adapter
class SongAdapter(
    private val songs: List<Song>,
    private val onItemClick: (Song) -> Unit
) : RecyclerView.Adapter<SongAdapter.SongViewHolder>() {

    class SongViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val title: TextView = view.findViewById(android.R.id.text1)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SongViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(android.R.layout.simple_list_item_1, parent, false)
        return SongViewHolder(view)
    }

    override fun onBindViewHolder(holder: SongViewHolder, position: Int) {
        val song = songs[position]
        holder.title.text = "${song.title} - ${song.artist}"
        holder.title.setTextColor(android.graphics.Color.BLACK)
        holder.title.textSize = 16f
        holder.title.setPadding(30, 30, 30, 30)

        holder.itemView.setOnClickListener {
            onItemClick(song)
        }
    }

    override fun getItemCount() = songs.size
}