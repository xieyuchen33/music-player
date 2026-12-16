package com.example.musicplayer

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

val Context.dataStore by preferencesDataStore(name = "music_prefs")

class PrefsManager(private val context: Context) {

    companion object {
        val LAST_SONG_PATH = stringPreferencesKey("last_song_path")
        val LAST_POSITION = stringPreferencesKey("last_position")
        val LAST_QUEUE_JSON = stringPreferencesKey("last_queue_json")
        val LAST_INDEX = stringPreferencesKey("last_index")
        val SEARCH_HISTORY = stringPreferencesKey("search_history")
        val IMPORTED_SONGS_JSON = stringPreferencesKey("imported_songs_json")
    }

    suspend fun savePlaybackState(queue: List<Song>, currentIndex: Int, positionMs: Long) {
        val array = JSONArray()
        queue.forEach { song ->
            val obj = JSONObject()
            obj.put("id", song.id)
            obj.put("title", song.title)
            obj.put("artist", song.artist)
            obj.put("path", song.path)
            obj.put("duration", song.duration)
            array.put(obj)
        }

        context.dataStore.edit { prefs ->
            prefs[LAST_QUEUE_JSON] = array.toString()
            prefs[LAST_INDEX] = currentIndex.toString()
            prefs[LAST_POSITION] = positionMs.toString()
            if (currentIndex in queue.indices) {
                prefs[LAST_SONG_PATH] = queue[currentIndex].path
            }
        }
    }

    suspend fun saveProgress(songPath: String, position: Long) {
        context.dataStore.edit { prefs ->
            prefs[LAST_SONG_PATH] = songPath
            prefs[LAST_POSITION] = position.toString()
        }
    }

    suspend fun getLastSongPath(): String? {
        return context.dataStore.data.map { it[LAST_SONG_PATH] }.first()
    }

    suspend fun getSavedPosition(): Long {
        return context.dataStore.data.map {
            it[LAST_POSITION]?.toLongOrNull() ?: 0L
        }.first()
    }

    suspend fun getSavedIndex(): Int {
        return context.dataStore.data.map {
            it[LAST_INDEX]?.toIntOrNull() ?: 0
        }.first()
    }

    suspend fun getSavedQueue(): List<Song> {
        val jsonStr = context.dataStore.data.map { it[LAST_QUEUE_JSON] }.first() ?: return emptyList()
        return parseSongs(jsonStr)
    }

    suspend fun saveSearchKeyword(keyword: String) {
        val kw = keyword.trim()
        if (kw.isEmpty()) return

        val history = getSearchHistory().toMutableList()
        history.remove(kw)
        history.add(0, kw)
        val trimmed = history.take(8)

        val array = JSONArray()
        trimmed.forEach { array.put(it) }

        context.dataStore.edit { prefs ->
            prefs[SEARCH_HISTORY] = array.toString()
        }
    }

    suspend fun getSearchHistory(): List<String> {
        val jsonStr = context.dataStore.data.map { it[SEARCH_HISTORY] }.first() ?: return emptyList()
        val result = mutableListOf<String>()
        try {
            val array = JSONArray(jsonStr)
            for (i in 0 until array.length()) {
                result.add(array.optString(i))
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return result
    }

    // 直接保存完整导入列表（覆盖写入）
    suspend fun saveImportedSongs(songs: List<Song>) {
        val array = JSONArray()
        songs.forEach { song ->
            val obj = JSONObject()
            obj.put("id", song.id)
            obj.put("title", song.title)
            obj.put("artist", song.artist)
            obj.put("path", song.path)
            obj.put("duration", song.duration)
            array.put(obj)
        }
        context.dataStore.edit { prefs ->
            prefs[IMPORTED_SONGS_JSON] = array.toString()
        }
    }

    // 🚀 追加导入：已有 + 新选 合并去重，绝不覆盖旧歌
    suspend fun addImportedSongs(newSongs: List<Song>) {
        if (newSongs.isEmpty()) return
        val existing = getImportedSongs() ?: emptyList()
        val merged = (existing + newSongs).distinctBy { it.path }
        saveImportedSongs(merged)
    }

    // null 表示还没有导入过
    suspend fun getImportedSongs(): List<Song>? {
        val jsonStr = context.dataStore.data.map { it[IMPORTED_SONGS_JSON] }.first() ?: return null
        return parseSongs(jsonStr)
    }

    private fun parseSongs(jsonStr: String): List<Song> {
        val songs = mutableListOf<Song>()
        try {
            val array = JSONArray(jsonStr)
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                songs.add(
                    Song(
                        id = obj.optLong("id", 0L),
                        title = obj.optString("title", "未知歌曲"),
                        artist = obj.optString("artist", "未知歌手"),
                        path = obj.optString("path", ""),
                        duration = obj.optLong("duration", 30000L)
                    )
                )
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return songs
    }
}