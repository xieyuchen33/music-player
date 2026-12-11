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
import android.widget.Button
import android.widget.EditText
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
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

class SongListActivity : AppCompatActivity() {

    private lateinit var recyclerView: RecyclerView
    private lateinit var progressBar: ProgressBar
    private lateinit var tvEmpty: TextView
    private lateinit var etSearch: EditText
    private lateinit var btnSearch: Button

    private lateinit var tvBottomTitle: TextView
    private lateinit var btnBottomPlayPause: ImageView

    private val songList = mutableListOf<Song>()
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
            tvEmpty.text = "您拒绝了权限，无法读取本地音乐。"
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
        etSearch = findViewById(R.id.etSearch)
        btnSearch = findViewById(R.id.btnSearch)

        tvBottomTitle = findViewById(R.id.tvBottomTitle)
        btnBottomPlayPause = findViewById(R.id.btnBottomPlayPause)

        recyclerView.layoutManager = LinearLayoutManager(this)

        // 🚀 绑定搜索按钮事件
        btnSearch.setOnClickListener {
            val keyword = etSearch.text.toString().trim()
            if (keyword.isNotEmpty()) {
                searchOnlineMusic(keyword)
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
            Toast.makeText(this, "正在重新扫描本地音乐...", Toast.LENGTH_SHORT).show()
        }
    }

    // 🚀 核心新增：网络搜索音乐方法 (接入 iTunes API)
    private fun searchOnlineMusic(keyword: String) {
        progressBar.visibility = View.VISIBLE
        tvEmpty.visibility = View.GONE
        Toast.makeText(this, "正在全网搜索: $keyword", Toast.LENGTH_SHORT).show()

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val client = OkHttpClient()
                // iTunes 搜索 API，entity=song 表示搜索歌曲，limit=15 限制数量
                val encodedKeyword = java.net.URLEncoder.encode(keyword, "UTF-8")
                val url = "https://itunes.apple.com/search?term=$encodedKeyword&entity=song&limit=15"

                val request = Request.Builder().url(url).build()
                val response = client.newCall(request).execute()

                if (response.isSuccessful) {
                    val responseData = response.body?.string()
                    if (responseData != null) {
                        val jsonObject = JSONObject(responseData)
                        val resultsArray = jsonObject.getJSONArray("results")

                        val onlineSongs = mutableListOf<Song>()

                        for (i in 0 until resultsArray.length()) {
                            val songObj = resultsArray.getJSONObject(i)
                            val title = songObj.getString("trackName")
                            val artist = songObj.getString("artistName")
                            val previewUrl = songObj.getString("previewUrl") // 30秒试听链接

                            // 复用你的 Song 数据类，把网络链接当作 path 传进去
                            onlineSongs.add(Song(0, title, artist, previewUrl, 30000))
                        }

                        withContext(Dispatchers.Main) {
                            progressBar.visibility = View.GONE
                            songList.clear()
                            songList.addAll(onlineSongs)

                            if (songList.isEmpty()) {
                                tvEmpty.text = "未搜索到相关歌曲"
                                tvEmpty.visibility = View.VISIBLE
                            } else {
                                recyclerView.adapter = SongAdapter(songList) { clickedSong ->
                                    // 点击网络歌曲，跳转到详情页播放
                                    val intent = Intent(this@SongListActivity, PlayerDetailActivity::class.java)
                                    intent.putParcelableArrayListExtra("SONG_LIST", ArrayList(songList))
                                    val currentIndex = songList.indexOf(clickedSong)
                                    intent.putExtra("SONG_INDEX", currentIndex)
                                    startActivity(intent)
                                }
                            }
                        }
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        progressBar.visibility = View.GONE
                        tvEmpty.text = "网络请求失败"
                        tvEmpty.visibility = View.VISIBLE
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
                withContext(Dispatchers.Main) {
                    progressBar.visibility = View.GONE
                    tvEmpty.text = "网络连接异常"
                    tvEmpty.visibility = View.VISIBLE
                }
            }
        }
    }

    // 下面是原有的本地扫描逻辑，完全不用动
    override fun onStart() { super.onStart(); initMediaController() }
    override fun onStop() { super.onStop(); controllerFuture?.let { MediaController.releaseFuture(it) }; mediaController = null }

    private fun initMediaController() {
        val sessionToken = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        controllerFuture = MediaController.Builder(this, sessionToken).buildAsync()
        controllerFuture?.addListener({
            mediaController = controllerFuture?.get()
            mediaController?.addListener(object : androidx.media3.common.Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) { updateBottomBarUI() }
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) { updateBottomBarUI() }
                override fun onPlaybackStateChanged(playbackState: Int) { updateBottomBarUI() }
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
        tvBottomTitle.text = if (currentSong != null) "${currentSong.title} - ${currentSong.artist}" else "未知歌曲"
        btnBottomPlayPause.setImageResource(if (controller.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play)
    }

    private fun checkPermissionAndLoad() {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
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
                        intent.putExtra("SONG_INDEX", songList.indexOf(clickedSong))
                        startActivity(intent)
                    }
                    updateBottomBarUI()
                }
            }
        }
    }

    private fun scanLocalMusic(): List<Song> {
        val songs = mutableListOf<Song>()
        val projection = arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.DATA, MediaStore.Audio.Media.DURATION)
        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0"
        val cursor = contentResolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, projection, selection, null, null)
        cursor?.use {
            val idColumn = it.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleColumn = it.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistColumn = it.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val pathColumn = it.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
            val durationColumn = it.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            while (it.moveToNext()) {
                songs.add(Song(it.getLong(idColumn), it.getString(titleColumn) ?: "未知", it.getString(artistColumn) ?: "未知", it.getString(pathColumn) ?: "", it.getLong(durationColumn)))
            }
        }
        return songs
    }
}

class SongAdapter(private val songs: List<Song>, private val onItemClick: (Song) -> Unit) : RecyclerView.Adapter<SongAdapter.SongViewHolder>() {
    class SongViewHolder(view: View) : RecyclerView.ViewHolder(view) { val title: TextView = view.findViewById(android.R.id.text1) }
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SongViewHolder {
        return SongViewHolder(LayoutInflater.from(parent.context).inflate(android.R.layout.simple_list_item_1, parent, false))
    }
    override fun onBindViewHolder(holder: SongViewHolder, position: Int) {
        val song = songs[position]
        holder.title.text = "${song.title} - ${song.artist}"
        holder.title.setTextColor(android.graphics.Color.BLACK)
        holder.title.textSize = 16f
        holder.title.setPadding(30, 30, 30, 30)
        holder.itemView.setOnClickListener { onItemClick(song) }
    }
    override fun getItemCount() = songs.size
}