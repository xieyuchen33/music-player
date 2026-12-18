package com.example.musicplayer

import android.content.Context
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
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import kotlinx.coroutines.CancellationException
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

    private lateinit var playback: PlaybackConnection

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
    private var startPlaybackOnConnect = false

    private var currentTitle = ""
    private var currentArtist = ""
    private var currentPath = ""

    private var isUserSeeking = false
    private val handler = Handler(Looper.getMainLooper())
    private var lyricsJob: Job? = null

    private sealed class LyricsResult {
        data class Found(val text: String) : LyricsResult()
        object NotFound : LyricsResult()
        object Failed : LyricsResult()
    }

    private val updateProgressRunnable = object : Runnable {
        override fun run() {
            val controller = playback.controller
            if (controller != null) {
                updatePlaybackStatus(controller)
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
            if (playback.controller?.isPlaying == true) {
                handler.postDelayed(this, 500)
            }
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
            intent.getParcelableArrayListExtra(EXTRA_SONG_LIST, Song::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableArrayListExtra(EXTRA_SONG_LIST)
        }
        initialIndex = intent.getIntExtra(EXTRA_SONG_INDEX, 0)

        if (list != null && list.isNotEmpty() && initialIndex in list.indices) {
            songList = list
            val targetSong = songList[initialIndex]
            currentTitle = targetSong.title
            currentArtist = targetSong.artist
            currentPath = targetSong.path
            tvTitle.text = targetSong.title
            tvArtist.text = targetSong.artist
            // 旋转/重建时不再重复替换队列，避免把播放进度重置到 0。
            startPlaybackOnConnect = savedInstanceState == null &&
                intent.getBooleanExtra(EXTRA_PLAY_SELECTION, false)
            loadLyrics(targetSong.title, targetSong.artist, targetSong.path)
        } else {
            Toast.makeText(this, "获取歌曲信息失败", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        playback = PlaybackConnection(
            activity = this,
            onConnecting = { btnPlayPause.isEnabled = false },
            onConnected = { controller ->
                btnPlayPause.isEnabled = true
                if (startPlaybackOnConnect) {
                    startPlaybackOnConnect = false
                    controller.setMediaItems(songList.toMediaItems(), initialIndex, 0L)
                    controller.prepare()
                    controller.play()
                }
                syncFromController(controller)
                updatePlayModeUI(controller)
                updatePlaybackStatus(controller)
                if (controller.isPlaying) startProgressUpdates() else stopProgressUpdates()
            },
            onStateChanged = {
                playback.controller?.let { controller ->
                    syncFromController(controller)
                    updatePlayModeUI(controller)
                    updatePlaybackStatus(controller)
                    if (controller.isPlaying) startProgressUpdates() else stopProgressUpdates()
                }
            },
            onConnectionFailed = { btnPlayPause.isEnabled = false }
        )

        btnDetailQueue.setOnClickListener {
            startActivity(Intent(this, QueueActivity::class.java))
        }

        findViewById<ImageButton>(R.id.btnDetailBack).setOnClickListener {
            finish()
        }

        tvLyrics.setOnClickListener {
            if (currentTitle.isNotEmpty()) {
                loadLyrics(currentTitle, currentArtist, currentPath)
                Toast.makeText(this, "正在重新加载歌词...", Toast.LENGTH_SHORT).show()
            }
        }

        // 列表循环 -> 单曲循环 -> 随机播放 -> 列表循环
        tvPlayMode.setOnClickListener {
            val controller = playback.controller ?: return@setOnClickListener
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
                val controller = playback.controller ?: return
                seekBar?.let { controller.seekTo(it.progress.toLong()) }
            }
        })

        btnPlayPause.setOnClickListener {
            val controller = playback.controller ?: return@setOnClickListener
            if (controller.isPlaying) controller.pause() else controller.play()
        }

        btnPrevious.setOnClickListener {
            val controller = playback.controller ?: return@setOnClickListener
            if (controller.hasPreviousMediaItem()) {
                controller.seekToPreviousMediaItem()
            }
        }

        btnNext.setOnClickListener {
            val controller = playback.controller ?: return@setOnClickListener
            if (controller.hasNextMediaItem()) {
                controller.seekToNextMediaItem()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        playback.connect()
    }

    override fun onStop() {
        super.onStop()
        stopProgressUpdates()
        // 播放进度由前台服务统一保存，页面不再另起线程覆盖服务写入的快照。
        playback.disconnect()
    }

    private fun startProgressUpdates() {
        handler.removeCallbacks(updateProgressRunnable)
        handler.post(updateProgressRunnable)
    }

    private fun stopProgressUpdates() {
        handler.removeCallbacks(updateProgressRunnable)
    }

    private fun syncFromController(controller: MediaController) {
        val item = controller.currentMediaItem ?: return
        val title = item.mediaMetadata.title?.toString()?.takeIf { it.isNotBlank() } ?: "未知歌曲"
        val artist = item.mediaMetadata.artist?.toString()?.takeIf { it.isNotBlank() } ?: "未知歌手"
        val path = item.localConfiguration?.uri?.toString() ?: ""

        tvTitle.text = title
        tvArtist.text = artist
        btnPlayPause.setImageResource(
            if (controller.isPlaying) R.drawable.ic_pause
            else R.drawable.ic_play_arrow
        )

        if (title != currentTitle || artist != currentArtist || path != currentPath) {
            currentTitle = title
            currentArtist = artist
            currentPath = path
            loadLyrics(title, artist, path)
        }
    }

    private fun updatePlaybackStatus(controller: MediaController) {
        val base = currentArtist.ifBlank { "未知歌手" }
        tvArtist.text = when {
            controller.mediaItemCount > 0 && controller.playbackState == Player.STATE_BUFFERING ->
                "$base · 正在缓冲…"

            controller.playerError != null -> "$base · 播放失败"
            else -> base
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
                text = "列表循环"
                iconRes = R.drawable.ic_mode_order
            }
        }
        tvPlayMode.text = text
        tvPlayMode.setCompoundDrawablesWithIntrinsicBounds(iconRes, 0, 0, 0)
    }

    private fun loadLyrics(title: String, artist: String, path: String) {
        lyricsJob?.cancel()
        tvLyrics.text = "正在加载歌词…"
        scrollLyrics.scrollTo(0, 0)

        lyricsJob = lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                fetchLyricsInternal(title, artist, path)
            }
            tvLyrics.text = when (result) {
                is LyricsResult.Found -> result.text
                LyricsResult.NotFound -> "暂时没有歌词\n点击可重新加载"
                LyricsResult.Failed -> "歌词加载失败，请检查网络后点击重试"
            }
            scrollLyrics.scrollTo(0, 0)
        }
    }

    private fun fetchLyricsInternal(title: String, artist: String, path: String): LyricsResult {
        val localLyrics = readLocalLrc(path)
        if (!localLyrics.isNullOrBlank()) return LyricsResult.Found(localLyrics)

        return try {
            val clean = LyricsProcessor.cleanTitle(title)
            val queries = linkedSetOf(
                "$clean $artist".trim(),
                clean,
                "$title $artist".trim()
            ).filter { it.isNotBlank() }
            var hadHttpFailure = false

            for (q in queries) {
                val encoded = URLEncoder.encode(q, "UTF-8")
                val url = "https://lrclib.net/api/search?q=$encoded"
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", "MusicPlayerHomework/1.0 (https://example.com)")
                    .build()

                lyricsClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        hadHttpFailure = true
                    } else {
                        val body = response.body?.string().orEmpty()
                        val array = JSONArray(body)
                        for (i in 0 until array.length()) {
                            val obj = array.getJSONObject(i)
                            if (obj.optBoolean("instrumental", false)) continue

                            val plain = obj.optString("plainLyrics", "").trim()
                            if (plain.isNotEmpty()) return LyricsResult.Found(plain)

                            val synced = obj.optString("syncedLyrics", "").trim()
                            if (synced.isNotEmpty()) {
                                val cleaned = LyricsProcessor.toPlainLyrics(synced)
                                if (cleaned.isNotBlank()) return LyricsResult.Found(cleaned)
                            }
                        }
                    }
                }
            }
            if (hadHttpFailure) LyricsResult.Failed else LyricsResult.NotFound
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LyricsResult.Failed
        }
    }

    private fun readLocalLrc(path: String): String? {
        if (path.startsWith("http", ignoreCase = true) || path.startsWith("content://")) return null
        return try {
            val mp3File = File(path)
            val lrcFile = File(mp3File.parentFile, mp3File.nameWithoutExtension + ".lrc")
            if (lrcFile.exists()) {
                val cleaned = LyricsProcessor.toPlainLyrics(lrcFile.readText())
                cleaned.ifBlank { null }
            } else null
        } catch (e: Exception) {
            null
        }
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

    companion object {
        const val EXTRA_SONG_LIST = "SONG_LIST"
        const val EXTRA_SONG_INDEX = "SONG_INDEX"
        const val EXTRA_PLAY_SELECTION = "PLAY_SELECTION"

        private val lyricsClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .build()
        }

        fun createIntent(
            context: Context,
            songs: List<Song>,
            index: Int,
            playSelection: Boolean
        ): Intent {
            return Intent(context, PlayerDetailActivity::class.java).apply {
                putParcelableArrayListExtra(EXTRA_SONG_LIST, ArrayList(songs))
                putExtra(EXTRA_SONG_INDEX, index)
                putExtra(EXTRA_PLAY_SELECTION, playSelection)
            }
        }
    }
}
