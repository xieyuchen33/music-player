package com.example.musicplayer

import android.app.Application
import android.content.ContentResolver
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.os.Environment
import android.provider.MediaStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

class SongListViewModel(application: Application) : AndroidViewModel(application) {

    sealed class UiState {
        object Loading : UiState()
        data class Success(val songs: List<Song>) : UiState()
        data class Error(val message: String) : UiState()
    }

    private val _uiState = MutableLiveData<UiState>()
    val uiState: LiveData<UiState> = _uiState

    fun loadLocalMusic() {
        _uiState.value = UiState.Loading
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val app = getApplication<Application>()
                val songs = scanLocalMusic(app.contentResolver, app)
                if (songs.isEmpty()) {
                    _uiState.postValue(
                        UiState.Error("暂未找到可播放的本地 MP3 音乐\n请确认手机里有 .mp3 文件并允许音频权限")
                    )
                } else {
                    _uiState.postValue(UiState.Success(songs))
                }
            } catch (e: Exception) {
                _uiState.postValue(UiState.Error("扫描失败: ${e.message}"))
            }
        }
    }

    private fun scanLocalMusic(contentResolver: ContentResolver, app: Application): List<Song> {
        val resultMap = LinkedHashMap<String, Song>()

        // 1. 先主动扫描常见目录，让新放入的 mp3 进入系统媒体库
        val commonDirs = listOf(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
            File(Environment.getExternalStorageDirectory(), "Music"),
            File(Environment.getExternalStorageDirectory(), "Download"),
            File(Environment.getExternalStorageDirectory(), "netease/cloudmusic/Music"),
            File(Environment.getExternalStorageDirectory(), "kgmusic/download"),
            File(Environment.getExternalStorageDirectory(), "MIUI/sound_recorder"),
            File(Environment.getExternalStorageDirectory(), "Recordings")
        )

        val pathsToScan = mutableListOf<String>()
        for (dir in commonDirs) {
            try {
                if (dir.exists() && dir.isDirectory) {
                    dir.walkTopDown().forEach { file ->
                        if (file.isFile && isSupportedAudioFile(file.name, null)) {
                            pathsToScan.add(file.absolutePath)
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }

        if (pathsToScan.isNotEmpty()) {
            try {
                MediaScannerConnection.scanFile(app, pathsToScan.toTypedArray(), null, null)
            } catch (_: Exception) {
            }
        }

        // 2. 查询 MediaStore 所有音频（不再用 IS_MUSIC != 0 限制）
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.DATA,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.MIME_TYPE
        )

        val cursor = contentResolver.query(collection, projection, null, null, null)
        cursor?.use {
            val idCol = it.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleCol = it.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistCol = it.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val pathCol = it.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
            val durationCol = it.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val nameCol = it.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
            val mimeCol = it.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)

            while (it.moveToNext()) {
                val path = it.getString(pathCol) ?: ""
                val displayName = it.getString(nameCol) ?: ""
                val mime = it.getString(mimeCol) ?: ""

                if (!isSupportedAudioFile(displayName.ifEmpty { path }, mime)) continue

                var duration = it.getLong(durationCol)
                var title = it.getString(titleCol)?.takeIf { t -> t.isNotBlank() && t != "<unknown>" }
                    ?: displayName.substringBeforeLast('.')
                var artist = it.getString(artistCol)?.takeIf { a -> a.isNotBlank() && a != "<unknown>" }
                    ?: "未知歌手"

                if (duration <= 0 || artist == "未知歌手") {
                    val meta = readMetadata(path)
                    if (meta != null) {
                        if (duration <= 0) duration = meta.duration
                        if (meta.title.isNotBlank()) title = meta.title
                        if (meta.artist.isNotBlank()) artist = meta.artist
                    }
                }

                val id = it.getLong(idCol)
                val key = path.ifEmpty { "id:$id" }
                resultMap[key] = Song(
                    id = id,
                    title = title,
                    artist = artist,
                    path = path,
                    duration = if (duration > 0) duration else 0L
                )
            }
        }

        // 3. 常见目录里找到但还没进入 MediaStore 的文件，直接补录
        for (p in pathsToScan) {
            if (resultMap.containsKey(p)) continue
            val file = File(p)
            val meta = readMetadata(p)
            resultMap[p] = Song(
                id = 0L,
                title = meta?.title?.takeIf { it.isNotBlank() } ?: file.nameWithoutExtension,
                artist = meta?.artist?.takeIf { it.isNotBlank() } ?: "未知歌手",
                path = p,
                duration = meta?.duration ?: 0L
            )
        }

        return resultMap.values.sortedWith(
            compareBy<Song> { it.title.lowercase(Locale.getDefault()) }
        )
    }

    private fun isSupportedAudioFile(name: String, mime: String?): Boolean {
        val lower = name.lowercase(Locale.getDefault())

        // 排除酷狗/网易云/QQ音乐等加密格式
        if (lower.endsWith(".kgm") || lower.endsWith(".kgma") ||
            lower.endsWith(".ncm") || lower.endsWith(".qmc0") ||
            lower.endsWith(".qmcflac") || lower.endsWith(".qmcogg")
        ) {
            return false
        }

        val isExt = lower.endsWith(".mp3") ||
                lower.endsWith(".m4a") ||
                lower.endsWith(".aac") ||
                lower.endsWith(".wav") ||
                lower.endsWith(".flac") ||
                lower.endsWith(".ogg")

        val isMime = mime?.startsWith("audio/") == true
        return isExt || isMime
    }

    private data class Meta(val title: String, val artist: String, val duration: Long)

    private fun readMetadata(path: String): Meta? {
        if (path.isBlank()) return null
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(path)
            val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE) ?: ""
            val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: ""
            val durationStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            val duration = durationStr?.toLongOrNull() ?: 0L
            Meta(title, artist, duration)
        } catch (e: Exception) {
            null
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }
    }

    private var searchJob: Job? = null

    fun searchOnlineMusic(keyword: String) {
        val normalized = keyword.trim()
        if (normalized.isEmpty()) {
            _uiState.value = UiState.Error("请输入搜索内容")
            return
        }

        // 只让最后一次搜索更新界面，旧请求即使较晚返回也不能覆盖新结果。
        searchJob?.cancel()
        _uiState.value = UiState.Loading
        searchJob = viewModelScope.launch {
            try {
                val onlineSongs = withContext(Dispatchers.IO) { fetchOnlineMusic(normalized) }
                _uiState.value = if (onlineSongs.isEmpty()) {
                    UiState.Error("未搜索到相关歌曲，请换个关键词试试")
                } else {
                    UiState.Success(onlineSongs)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: OnlineSearchException) {
                _uiState.value = UiState.Error(e.message ?: "音乐服务暂时不可用，请稍后重试")
            } catch (e: IOException) {
                _uiState.value = UiState.Error("网络连接异常，请检查网络后重试")
            } catch (e: Exception) {
                _uiState.value = UiState.Error("音乐服务返回异常，请稍后重试")
            }
        }
    }

    private fun fetchOnlineMusic(keyword: String): List<Song> {
        val encodedKeyword = java.net.URLEncoder.encode(keyword, "UTF-8")
        val url = "https://itunes.apple.com/search?term=$encodedKeyword&entity=song&limit=15"
        val request = Request.Builder().url(url).build()

        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw OnlineSearchException("音乐服务暂时不可用（${response.code}），请稍后重试")
            }
            val responseData = response.body?.string()
                ?: throw OnlineSearchException("音乐服务返回异常，请稍后重试")
            val jsonObject = JSONObject(responseData)
            val resultsArray = jsonObject.optJSONArray("results") ?: return emptyList()
            val onlineSongs = mutableListOf<Song>()

            for (i in 0 until resultsArray.length()) {
                val songObj = resultsArray.optJSONObject(i) ?: continue
                val previewUrl = songObj.optString("previewUrl")
                if (previewUrl.isBlank()) continue
                val title = songObj.optString("trackName").ifBlank { "未知歌曲" }
                val artist = songObj.optString("artistName").ifBlank { "未知歌手" }
                onlineSongs.add(
                    Song(
                        id = 0L,
                        title = title,
                        artist = artist,
                        path = previewUrl,
                        // iTunes 返回的是约 30 秒的试听片段，不是完整歌曲。
                        duration = 30_000L
                    )
                )
            }
            return onlineSongs
        }
    }

    private class OnlineSearchException(message: String) : Exception(message)

    companion object {
        private val httpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .build()
        }
    }
}
