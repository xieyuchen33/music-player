package com.example.musicplayer

/** 不依赖 Android 的歌词与标题清洗规则，可直接在 JVM 单元测试中验证。 */
object LyricsProcessor {
    private val bracketedTitle = Regex("[(（\\[【].*?[)）\\]】]")
    private val featuring = Regex("(?i)\\s*(feat\\.?|ft\\.?)\\s+.*$")
    private val versionSuffix = Regex("(?i)\\s*-\\s*(remastered|live|radio edit|version|mix|end).*$")
    private val timestamp = Regex("\\[\\d{1,3}:\\d{2}(?:[.:]\\d{1,3})?]")
    private val metadataTag = Regex("^\\[[a-zA-Z]+:.*]$")

    fun cleanTitle(title: String): String {
        return title
            .replace(bracketedTitle, "")
            .replace(featuring, "")
            .replace(versionSuffix, "")
            .trim()
    }

    /**
     * 在线歌词和本地 LRC 都转成可阅读的纯文本。
     * 去掉时间标签和 [ar:歌手] 一类的元数据行，但保留真正的歌词内容。
     */
    fun toPlainLyrics(raw: String): String {
        return raw.lineSequence()
            .map { it.replace("\uFEFF", "").trim() }
            .filter { it.isNotEmpty() && !metadataTag.matches(it) }
            .map { timestamp.replace(it, "").trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
    }
}
