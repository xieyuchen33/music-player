package com.example.musicplayer

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

val Context.dataStore by preferencesDataStore(name = "music_prefs")

class PrefsManager(private val context: Context) {

    companion object {
        val LAST_SONG_PATH = stringPreferencesKey("last_song_path")
        val LAST_POSITION = stringPreferencesKey("last_position")
        val LAST_QUEUE_JSON = stringPreferencesKey("last_queue_json")
        val LAST_INDEX = stringPreferencesKey("last_index")
        val LAST_IS_PLAYING = booleanPreferencesKey("last_is_playing")
        val SEARCH_HISTORY = stringPreferencesKey("search_history")
        val IMPORTED_SONGS_JSON = stringPreferencesKey("imported_songs_json")

        // DataStore 的单次 edit 是原子的，但“先读再改再写”的导入/历史操作仍需串行化。
        private val mutationMutex = Mutex()
    }

    suspend fun savePlaybackState(snapshot: PlaybackSnapshot) {
        val queue = snapshot.queue
        val safeIndex = if (queue.isEmpty()) 0 else snapshot.currentIndex.coerceIn(queue.indices)
        val safePosition = snapshot.positionMs.coerceAtLeast(0L)
        val encodedQueue = encodeSongs(queue)

        context.dataStore.edit { prefs ->
            prefs[LAST_QUEUE_JSON] = encodedQueue
            prefs[LAST_INDEX] = safeIndex.toString()
            prefs[LAST_POSITION] = safePosition.toString()
            prefs[LAST_IS_PLAYING] = snapshot.isPlaying
            val current = queue.getOrNull(safeIndex)
            if (current != null) {
                prefs[LAST_SONG_PATH] = current.path
            } else {
                prefs.remove(LAST_SONG_PATH)
            }
        }
    }

    /** 队列、索引、进度和播放状态来自同一次读取，避免拼接出不一致的恢复位置。 */
    suspend fun getPlaybackState(): PlaybackSnapshot? {
        val prefs = context.dataStore.data.first()
        val json = prefs[LAST_QUEUE_JSON] ?: return null
        val queue = parseSongs(json)
        if (queue.isEmpty()) return null

        val index = (prefs[LAST_INDEX]?.toIntOrNull() ?: 0).coerceIn(queue.indices)
        val position = (prefs[LAST_POSITION]?.toLongOrNull() ?: 0L).coerceAtLeast(0L)
        return PlaybackSnapshot(
            queue = queue,
            currentIndex = index,
            positionMs = position,
            isPlaying = prefs[LAST_IS_PLAYING] ?: false
        )
    }

    suspend fun saveSearchKeyword(keyword: String) {
        val normalized = keyword.trim()
        if (normalized.isEmpty()) return

        mutationMutex.withLock {
            val trimmed = SearchHistoryRules.record(getSearchHistory(), normalized, limit = 8)
            val array = JSONArray()
            trimmed.forEach { array.put(it) }
            context.dataStore.edit { prefs ->
                prefs[SEARCH_HISTORY] = array.toString()
            }
        }
    }

    suspend fun getSearchHistory(): List<String> {
        val jsonStr = context.dataStore.data.map { it[SEARCH_HISTORY] }.first() ?: return emptyList()
        val result = mutableListOf<String>()
        try {
            val array = JSONArray(jsonStr)
            for (i in 0 until array.length()) {
                val keyword = array.optString(i).trim()
                if (keyword.isNotEmpty()) result.add(keyword)
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return result
    }

    // 追加导入：已有 + 新选合并去重，保留先前已导入歌曲的顺序。
    suspend fun addImportedSongs(newSongs: List<Song>) {
        if (newSongs.isEmpty()) return
        mutationMutex.withLock {
            val existing = getImportedSongs() ?: emptyList()
            val merged = LibraryRules.mergeSongs(existing, newSongs)
            if (merged.isNotEmpty() || existing.isNotEmpty()) {
                writeImportedSongs(merged)
            }
        }
    }

    /** 原子地移除指定路径，返回移除后的完整列表。 */
    suspend fun removeImportedSong(path: String): List<Song> {
        return mutationMutex.withLock {
            val existing = getImportedSongs() ?: emptyList()
            val remaining = LibraryRules.removeSong(existing, path)
            writeImportedSongs(remaining)
            remaining
        }
    }

    // null 表示还没有导入过
    suspend fun getImportedSongs(): List<Song>? {
        val jsonStr = context.dataStore.data.map { it[IMPORTED_SONGS_JSON] }.first() ?: return null
        return parseSongs(jsonStr)
    }

    private suspend fun writeImportedSongs(songs: List<Song>) {
        val encoded = encodeSongs(songs)
        context.dataStore.edit { prefs ->
            prefs[IMPORTED_SONGS_JSON] = encoded
        }
    }

    private fun encodeSongs(songs: List<Song>): String {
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
        return array.toString()
    }

    private fun parseSongs(jsonStr: String): List<Song> {
        val songs = mutableListOf<Song>()
        try {
            val array = JSONArray(jsonStr)
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val path = obj.optString("path", "").trim()
                if (path.isEmpty()) continue
                songs.add(
                    Song(
                        id = obj.optLong("id", 0L),
                        title = obj.optString("title", "").ifBlank { "未知歌曲" },
                        artist = obj.optString("artist", "").ifBlank { "未知歌手" },
                        path = path,
                        duration = obj.optLong("duration", 30_000L).coerceAtLeast(0L)
                    )
                )
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return songs
    }
}
