package com.example.musicplayer

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class DiscoveryFetchResult(
    val songs: List<Song>,
    val failedRequests: Int
)

class DiscoveryException(message: String) : Exception(message)

/** 复用现有 iTunes Search API，用多个随机主题词并发获取在线试听候选。 */
class MusicDiscoveryRepository(
    private val client: OkHttpClient = defaultClient
) {
    suspend fun fetch(terms: List<String>): DiscoveryFetchResult = coroutineScope {
        val outcomes = terms.map { term ->
            async(Dispatchers.IO) { fetchTerm(term) }
        }.awaitAll()

        val successes = outcomes.filterIsInstance<FetchOutcome.Success>()
        if (successes.isEmpty()) {
            val message = outcomes.filterIsInstance<FetchOutcome.Failure>()
                .firstOrNull()?.message
                ?: "在线推荐暂时不可用，请稍后重试"
            throw DiscoveryException(message)
        }

        DiscoveryFetchResult(
            songs = successes.flatMap { it.songs },
            failedRequests = outcomes.count { it is FetchOutcome.Failure }
        )
    }

    private fun fetchTerm(term: String): FetchOutcome {
        return try {
            val encoded = URLEncoder.encode(term, "UTF-8")
            val url = "https://itunes.apple.com/search?term=$encoded&media=music&entity=song&limit=$RESULTS_PER_TERM"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "MusicPlayerHomework/1.0")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return FetchOutcome.Failure("音乐服务暂时不可用（${response.code}），请稍后重试")
                }
                val body = response.body?.string()
                    ?: return FetchOutcome.Failure("音乐服务返回异常，请稍后重试")
                val results = JSONObject(body).optJSONArray("results") ?: JSONArray()
                val songs = mutableListOf<Song>()

                for (i in 0 until results.length()) {
                    val item = results.optJSONObject(i) ?: continue
                    val previewUrl = item.optString("previewUrl").trim()
                    if (previewUrl.isBlank()) continue
                    songs.add(
                        Song(
                            id = item.optLong("trackId", 0L),
                            title = item.optString("trackName").trim().ifBlank { "未知歌曲" },
                            artist = item.optString("artistName").trim().ifBlank { "未知歌手" },
                            path = previewUrl,
                            // iTunes 返回的是约 30 秒试听，与详情页实际播放时长一致。
                            duration = 30_000L
                        )
                    )
                }
                FetchOutcome.Success(songs)
            }
        } catch (e: IOException) {
            FetchOutcome.Failure("网络连接异常，请检查网络后重试")
        } catch (e: JSONException) {
            FetchOutcome.Failure("音乐服务返回异常，请稍后重试")
        } catch (e: Exception) {
            FetchOutcome.Failure("在线推荐暂时不可用，请稍后重试")
        }
    }

    private sealed class FetchOutcome {
        data class Success(val songs: List<Song>) : FetchOutcome()
        data class Failure(val message: String) : FetchOutcome()
    }

    companion object {
        private const val RESULTS_PER_TERM = 25

        private val defaultClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .build()
        }
    }
}
