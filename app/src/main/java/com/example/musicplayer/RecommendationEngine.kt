package com.example.musicplayer

import kotlin.random.Random

/**
 * 在线随机推荐的纯规则：候选只能来自网络，音乐库和上一批只用于排除。
 * 候选不足时返回实际数量，不拿已排除的歌曲凑数。
 */
object RecommendationEngine {
    const val DEFAULT_BATCH_SIZE = 10

    fun recommend(
        candidates: List<Song>,
        libraryPaths: Set<String>,
        previousPaths: Set<String> = emptySet(),
        limit: Int = DEFAULT_BATCH_SIZE,
        random: Random = Random.Default
    ): List<Song> {
        if (limit <= 0) return emptyList()

        val eligible = candidates
            .filter { song ->
                song.path.isNotBlank() &&
                    song.path !in libraryPaths &&
                    song.path !in previousPaths
            }
            .distinctBy { it.path }

        return eligible.shuffled(random).take(limit)
    }
}

/** 随机主题发现词：每次随机取几个关键词，再联网搜索候选歌曲。 */
object RecommendationDiscoveryTerms {
    val allTerms: List<String> = listOf(
        "周杰伦", "林俊杰", "陈奕迅", "邓紫棋", "孙燕姿", "五月天", "毛不易", "薛之谦", "王菲", "陶喆",
        "Taylor Swift", "Ed Sheeran", "Coldplay", "Adele", "Bruno Mars", "Billie Eilish",
        "The Weeknd", "Dua Lipa", "Maroon 5", "Imagine Dragons",
        "YOASOBI", "米津玄師", "IU", "BTS",
        "piano music", "acoustic", "jazz", "lo-fi", "classical music",
        "movie soundtrack", "anime songs", "folk music"
    )

    fun pick(
        count: Int,
        excluded: Set<String> = emptySet(),
        random: Random = Random.Default,
        source: List<String> = allTerms
    ): List<String> {
        if (count <= 0 || source.isEmpty()) return emptyList()

        val unseen = source.filterNot { it in excluded }
        val pool = if (unseen.size >= count) unseen else source
        return pool.shuffled(random).take(count.coerceAtMost(pool.size))
    }
}
