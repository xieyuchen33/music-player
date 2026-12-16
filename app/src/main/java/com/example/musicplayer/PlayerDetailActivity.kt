package com.example.musicplayer

import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.ImageButton
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.io.File
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit

class PlayerDetailActivity : AppCompatActivity() {

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var mediaController: MediaController? = null

    private lateinit var tvTitle: TextView
    private lateinit var tvArtist: TextView
    private lateinit var btnPlayPause: ImageButton
    private lateinit var btnPrevious: ImageButton
    private lateinit var btnNext: ImageButton
    private lateinit var btnDetailQueue: ImageButton
    private lateinit var seekBar: SeekBar
    private lateinit var tvCurrentTime: TextView
    private lateinit var tvTotalTime: TextView
    private lateinit var tvLyrics: TextView
    private lateinit var scrollLyrics: ScrollView
    private lateinit var tvPlayMode: TextView

    private var songList: List<Song> = emptyList()
    private var initialIndex = 0

    private var currentTitle = ""
    private var currentArtist = ""
    private var currentPath = ""

    private var isUserSeeking = false
    private val handler = Handler(Looper.getMainLooper())
    private var lyricsJob: Job? = null

    private val updateProgressRunnable = object : Runnable {
        override fun run() {
            mediaController?.let { controller ->
                val duration = controller.duration
                val position = controller.currentPosition

                if (duration > 0) {
                    seekBar.max = duration.toInt()
                    if (!isUserSeeking) seekBar.progress = position.toInt()
                    tvTotalTime.text = formatTime(duration)
                } else {
                    tvTotalTime.text = "--:--"
                }

                if (!isUserSeeking) tvCurrentTime.text = formatTime(position)
            }
            handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player_detail)

        tvTitle = findViewById(R.id.tvDetailTitle)
        tvArtist = findViewById(R.id.tvDetailArtist)
        btnPlayPause = findViewById(R.id.btnPlayPause)
        btnPrevious = findViewById(R.id.btnPrevious)
        btnNext = findViewById(R.id.btnNext)
        btnDetailQueue = findViewById(R.id.btnDetailQueue)
        seekBar = findViewById(R.id.seekBar)
        tvCurrentTime = findViewById(R.id.tvCurrentTime)
        tvTotalTime = findViewById(R.id.tvTotalTime)
        tvLyrics = findViewById(R.id.tvLyrics)
        scrollLyrics = findViewById(R.id.scrollLyrics)
        tvPlayMode = findViewById(R.id.tvPlayMode)

        val list = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra("SONG_LIST", Song::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableArrayListExtra("SONG_LIST")
        }
        initialIndex = intent.getIntExtra("SONG_INDEX", 0)

        if (list != null && list.isNotEmpty() && initialIndex in list.indices) {
            songList = list
            val targetSong = songList[initialIndex]
            currentTitle = targetSong.title
            currentArtist = targetSong.artist
            currentPath = targetSong.path
            tvTitle.text = targetSong.title
            tvArtist.text = targetSong.artist
            loadLyrics(targetSong.title, targetSong.artist, targetSong.path)
        } else {
            Toast.makeText(this, "获取歌曲信息失败", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        btnDetailQueue.setOnClickListener {
            startActivity(Intent(this, QueueActivity::class.java))
        }

        tvLyrics.setOnClickListener {
            if (currentTitle.isNotEmpty()) {
                loadLyrics(currentTitle, currentArtist, currentPath)
                Toast.makeText(this, "正在重新加载歌词...", Toast.LENGTH_SHORT).show()
            }
        }

        // 顺序播放 -> 单曲循环 -> 随机播放 -> 顺序播放
        tvPlayMode.setOnClickListener {
            val controller = mediaController ?: return@setOnClickListener
            when {
                controller.shuffleModeEnabled -> {
                    controller.shuffleModeEnabled = false
                    controller.repeatMode = Player.REPEAT_MODE_ALL
                }
                controller.repeatMode == Player.REPEAT_MODE_ONE -> {
                    controller.shuffleModeEnabled = true
                    controller.repeatMode = Player.REPEAT_MODE_ALL
                }
                else -> {
                    controller.shuffleModeEnabled = false
                    controller.repeatMode = Player.REPEAT_MODE_ONE
                }
            }
            updatePlayModeUI(controller)
        }

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) tvCurrentTime.text = formatTime(progress.toLong())
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                isUserSeeking = true
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                isUserSeeking = false
                val controller = mediaController ?: return
                seekBar?.let { controller.seekTo(it.progress.toLong()) }
            }
        })

        btnPlayPause.setOnClickListener {
            val controller = mediaController ?: return@setOnClickListener
            if (controller.isPlaying) controller.pause() else controller.play()
        }

        btnPrevious.setOnClickListener {
            val controller = mediaController ?: return@setOnClickListener
            if (controller.hasPreviousMediaItem()) {
                controller.seekToPreviousMediaItem()
            } else {
                Toast.makeText(this, "已经是第一首了", Toast.LENGTH_SHORT).show()
            }
        }

        btnNext.setOnClickListener {
            val controller = mediaController ?: return@setOnClickListener
            if (controller.hasNextMediaItem()) {
                controller.seekToNextMediaItem()
            } else {
                Toast.makeText(this, "已经是最后一首了", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        connectMediaController()
    }

    override fun onStop() {
        super.onStop()
        handler.removeCallbacks(updateProgressRunnable)

        // 🚀 先取位置和路径，再释放 controller，避免保存成 0
        val controller = mediaController
        val currentSongPath = controller?.currentMediaItem?.localConfiguration?.uri?.toString() ?: currentPath
        val currentPosition = controller?.currentPosition ?: 0L

        controllerFuture?.let { MediaController.releaseFuture(it) }
        mediaController = null

        if (currentSongPath.isNotEmpty()) {
            CoroutineScope(Dispatchers.IO).launch {
                PrefsManager(this@PlayerDetailActivity).saveProgress(currentSongPath, currentPosition)
            }
        }
    }

    private fun connectMediaController() {
        val sessionToken = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        controllerFuture = MediaController.Builder(this, sessionToken).buildAsync()

        controllerFuture?.addListener({
            val controller = controllerFuture?.get()
            mediaController = controller
            if (controller == null) return@addListener

            updatePlayModeUI(controller)

            val currentUri = controller.currentMediaItem?.localConfiguration?.uri?.toString()
            val hasPlayback = controller.mediaItemCount > 0 && !currentUri.isNullOrEmpty()

            if (hasPlayback) {
                syncFromController(controller)
            } else {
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
                controller.setMediaItems(mediaItems, initialIndex, 0)
                controller.prepare()
                controller.play()
                syncFromController(controller)
            }

            controller.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    btnPlayPause.setImageResource(
                        if (isPlaying) android.R.drawable.ic_media_pause
                        else android.R.drawable.ic_media_play
                    )
                }

                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    syncFromController(controller)
                    updateProgressRunnable.run()
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_READY) {
                        updateProgressRunnable.run()
                    }
                }

                override fun onRepeatModeChanged(repeatMode: Int) {
                    updatePlayModeUI(controller)
                }

                override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                    updatePlayModeUI(controller)
                }
            })

            handler.removeCallbacks(updateProgressRunnable)
            handler.post(updateProgressRunnable)
        }, MoreExecutors.directExecutor())
    }

    private fun syncFromController(controller: MediaController) {
        val item = controller.currentMediaItem ?: return
        val title = item.mediaMetadata.title?.toString() ?: "未知歌曲"
        val artist = item.mediaMetadata.artist?.toString() ?: "未知歌手"
        val path = item.localConfiguration?.uri?.toString() ?: ""

        tvTitle.text = title
        tvArtist.text = artist
        btnPlayPause.setImageResource(
            if (controller.isPlaying) android.R.drawable.ic_media_pause
            else android.R.drawable.ic_media_play
        )

        if (title != currentTitle || artist != currentArtist || path != currentPath) {
            currentTitle = title
            currentArtist = artist
            currentPath = path
            loadLyrics(title, artist, path)
        }
    }

    private fun updatePlayModeUI(controller: MediaController) {
        val text: String
        val iconRes: Int
        when {
            controller.shuffleModeEnabled -> {
                text = "随机播放"
                iconRes = R.drawable.ic_mode_shuffle
            }
            controller.repeatMode == Player.REPEAT_MODE_ONE -> {
                text = "单曲循环"
                iconRes = R.drawable.ic_mode_one
            }
            else -> {
                text = "顺序播放"
                iconRes = R.drawable.ic_mode_order
            }
        }
        tvPlayMode.text = text
        tvPlayMode.setCompoundDrawablesWithIntrinsicBounds(iconRes, 0, 0, 0)
    }

    private fun loadLyrics(title: String, artist: String, path: String) {
        lyricsJob?.cancel()
        tvLyrics.text = "正在联网搜索歌词..."
        scrollLyrics.scrollTo(0, 0)

        lyricsJob = lifecycleScope.launch {
            val lyrics = withContext(Dispatchers.IO) {
                fetchLyricsInternal(title, artist, path)
            }
            tvLyrics.text = if (lyrics.isNullOrBlank()) "暂时没有歌词" else lyrics
            scrollLyrics.scrollTo(0, 0)
        }
    }

    private suspend fun fetchLyricsInternal(title: String, artist: String, path: String): String? {
        val localLyrics = readLocalLrc(path)
        if (!localLyrics.isNullOrBlank()) return localLyrics

        return try {
            val client = OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .build()

            val clean = cleanSongTitle(title)
            val queries = linkedSetOf(
                "$clean $artist".trim(),
                clean,
                "$title $artist".trim()
            ).filter { it.isNotBlank() }

            for (q in queries) {
                val encoded = URLEncoder.encode(q, "UTF-8")
                val url = "https://lrclib.net/api/search?q=$encoded"

                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", "MusicPlayerHomework/1.0 (https://example.com)")
                    .build()

                val response = client.newCall(request).execute()
                if (!response.isSuccessful) continue

                val body = response.body?.string() ?: continue
                val array = JSONArray(body)
                if (array.length() == 0) continue

                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    if (obj.optBoolean("instrumental", false)) continue

                    val plain = obj.optString("plainLyrics", "").trim()
                    if (plain.isNotEmpty()) return plain

                    val synced = obj.optString("syncedLyrics", "").trim()
                    if (synced.isNotEmpty()) {
                        val cleaned = cleanSyncedLyrics(synced)
                        if (cleaned.isNotBlank()) return cleaned
                    }
                }
            }
            null
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    private fun cleanSongTitle(title: String): String {
        return title
            .replace(Regex("[(（\\[【].*?[)）\\]】]"), "")
            .replace(Regex("(?i)\\s*(feat\\.?|ft\\.?)\\s+.*$"), "")
            .replace(Regex("(?i)\\s*-\\s*(remastered|live|radio edit|version|mix|end).*$"), "")
            .trim()
    }

    private fun readLocalLrc(path: String): String? {
        if (path.startsWith("http")) return null
        return try {
            val mp3File = File(path)
            val lrcFile = File(mp3File.parentFile, mp3File.nameWithoutExtension + ".lrc")
            if (lrcFile.exists()) {
                val cleaned = cleanSyncedLyrics(lrcFile.readText())
                if (cleaned.isNotBlank()) cleaned else null
            } else null
        } catch (e: Exception) {
            null
        }
    }

    private fun cleanSyncedLyrics(raw: String): String {
        val regex = Regex("\\[\\d{2}:\\d{2}(\\.\\d{1,3})?]")
        return raw.lines()
            .map { regex.replace(it, "").trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
    }

    private fun formatTime(ms: Long): String {
        val totalSeconds = ms / 1000
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds)
    }

    override fun onDestroy() {
        super.onDestroy()
        lyricsJob?.cancel()
    }
}