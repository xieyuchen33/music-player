package com.example.musicplayer

import android.app.Application
import android.content.ContentResolver
import android.provider.MediaStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

// 🚀 继承 AndroidViewModel 是为了能拿到 Application 的 Context 去查本地数据库
class SongListViewModel(application: Application) : AndroidViewModel(application) {

    // 定义 UI 的三种状态封装
    sealed class UiState {
        object Loading : UiState() // 加载中
        data class Success(val songs: List<Song>) : UiState() // 成功拿到数据
        data class Error(val message: String) : UiState() // 失败或为空
    }

    // 用 LiveData 把数据传给 Activity
    private val _uiState = MutableLiveData<UiState>()
    val uiState: LiveData<UiState> = _uiState

    // 1. 扫描本地音乐 (移到了 ViewModel 里，永远不会阻塞 UI)
    fun loadLocalMusic() {
        _uiState.value = UiState.Loading
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val songs = scanLocalMusic(getApplication<Application>().contentResolver)
                if (songs.isEmpty()) {
                    _uiState.postValue(UiState.Error("暂未找到本地音乐"))
                } else {
                    _uiState.postValue(UiState.Success(songs))
                }
            } catch (e: Exception) {
                _uiState.postValue(UiState.Error("扫描失败: ${e.message}"))
            }
        }
    }

    // 2. 联网搜索音乐
    fun searchOnlineMusic(keyword: String) {
        _uiState.value = UiState.Loading
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val client = OkHttpClient()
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
                            onlineSongs.add(
                                Song(
                                    id = 0,
                                    title = songObj.getString("trackName"),
                                    artist = songObj.getString("artistName"),
                                    path = songObj.getString("previewUrl"),
                                    duration = 30000
                                )
                            )
                        }

                        if (onlineSongs.isEmpty()) {
                            _uiState.postValue(UiState.Error("未搜索到相关歌曲"))
                        } else {
                            _uiState.postValue(UiState.Success(onlineSongs))
                        }
                    }
                } else {
                    _uiState.postValue(UiState.Error("网络请求失败: ${response.code}"))
                }
            } catch (e: Exception) {
                _uiState.postValue(UiState.Error("网络连接异常"))
            }
        }
    }

    // 具体的扫描逻辑
    private fun scanLocalMusic(contentResolver: ContentResolver): List<Song> {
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
                songs.add(
                    Song(
                        id = it.getLong(idColumn),
                        title = it.getString(titleColumn) ?: "未知歌曲",
                        artist = it.getString(artistColumn) ?: "未知歌手",
                        path = it.getString(pathColumn) ?: "",
                        duration = it.getLong(durationColumn)
                    )
                )
            }
        }
        return songs
    }
}