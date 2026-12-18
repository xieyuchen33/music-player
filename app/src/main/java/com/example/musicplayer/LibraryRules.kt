package com.example.musicplayer

/** 导入列表和搜索历史的纯规则，供持久化层与单元测试共用。 */
object LibraryRules {
    fun mergeSongs(existing: List<Song>, incoming: List<Song>): List<Song> {
        return (existing + incoming)
            .filter { it.path.isNotBlank() }
            .distinctBy { it.path }
    }

    fun removeSong(existing: List<Song>, path: String): List<Song> {
        return existing.filterNot { it.path == path }
    }
}

object SearchHistoryRules {
    fun record(existing: List<String>, keyword: String, limit: Int = 8): List<String> {
        val normalized = keyword.trim()
        if (normalized.isEmpty()) return existing
        return (listOf(normalized) + existing.filterNot { it == normalized }).take(limit.coerceAtLeast(1))
    }
}
