package com.example.musicplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class RecommendationEngineTest {

    private fun onlineSong(index: Int, path: String = "https://example.test/preview/$index.m4a") = Song(
        id = index.toLong(),
        title = "在线歌曲$index",
        artist = "在线歌手$index",
        path = path,
        duration = 30_000L
    )

    @Test
    fun recommend_returnsAtMostTenDistinctCandidates() {
        val pool = (1..30).map { onlineSong(it) }

        val result = RecommendationEngine.recommend(pool, emptySet(), random = Random(7))

        assertEquals(10, result.size)
        assertEquals(result.size, result.map { it.path }.toSet().size)
        assertTrue(pool.containsAll(result))
    }

    @Test
    fun recommend_neverReturnsSongsAlreadyInLibrary() {
        val pool = (1..12).map { onlineSong(it) }
        val libraryPaths = setOf(
            "https://example.test/preview/1.m4a",
            "https://example.test/preview/2.m4a",
            "https://example.test/preview/3.m4a"
        )

        val result = RecommendationEngine.recommend(pool, libraryPaths, random = Random(3))

        assertEquals(9, result.size)
        assertTrue(result.none { it.path in libraryPaths })
    }

    @Test
    fun recommend_refreshExcludesPreviousBatchWhenEnoughFreshSongsExist() {
        val pool = (1..30).map { onlineSong(it) }
        val first = RecommendationEngine.recommend(pool, emptySet(), random = Random(11))
        val firstPaths = first.map { it.path }.toSet()

        val second = RecommendationEngine.recommend(
            candidates = pool,
            libraryPaths = emptySet(),
            previousPaths = firstPaths,
            random = Random(22)
        )

        assertEquals(10, second.size)
        assertTrue(second.none { it.path in firstPaths })
    }

    @Test
    fun recommend_doesNotFillWithPreviousBatchWhenFreshSongsAreInsufficient() {
        val pool = (1..12).map { onlineSong(it) }
        val first = RecommendationEngine.recommend(pool, emptySet(), random = Random(1))
        assertEquals(10, first.size)

        val second = RecommendationEngine.recommend(
            candidates = pool,
            libraryPaths = emptySet(),
            previousPaths = first.map { it.path }.toSet(),
            random = Random(2)
        )

        assertEquals(2, second.size)
        assertTrue(second.none { it.path in first.map { song -> song.path } })
    }

    @Test
    fun recommend_returnsNothingWhenAllCandidatesAreExcluded() {
        val pool = (1..10).map { onlineSong(it) }

        val result = RecommendationEngine.recommend(
            candidates = pool,
            libraryPaths = pool.map { it.path }.toSet(),
            random = Random(5)
        )

        assertTrue(result.isEmpty())
    }

    @Test
    fun recommend_deduplicatesByPathAndDropsBlankPaths() {
        val first = onlineSong(1)
        val duplicate = first.copy(title = "同地址重复项")
        val blank = onlineSong(2, path = "   ")
        val second = onlineSong(3)

        val result = RecommendationEngine.recommend(
            candidates = listOf(first, duplicate, blank, second),
            libraryPaths = emptySet(),
            random = Random(4)
        )

        assertEquals(2, result.size)
        assertEquals(setOf(first.path, second.path), result.map { it.path }.toSet())
    }

    @Test
    fun recommend_returnsAllAvailableSongsWhenFewerThanTen() {
        val pool = (1..4).map { onlineSong(it) }

        val result = RecommendationEngine.recommend(pool, emptySet(), random = Random(8))

        assertEquals(4, result.size)
        assertEquals(pool.map { it.path }.toSet(), result.map { it.path }.toSet())
    }

    @Test
    fun recommend_handlesEmptyPoolAndNonPositiveLimit() {
        assertTrue(RecommendationEngine.recommend(emptyList(), emptySet()).isEmpty())
        assertTrue(RecommendationEngine.recommend(listOf(onlineSong(1)), emptySet(), limit = 0).isEmpty())
    }

    @Test
    fun recommend_withSameSeedIsRepeatable() {
        val pool = (1..30).map { onlineSong(it) }

        val first = RecommendationEngine.recommend(pool, emptySet(), random = Random(123))
        val second = RecommendationEngine.recommend(pool, emptySet(), random = Random(123))

        assertEquals(first, second)
    }
}

class RecommendationDiscoveryTermsTest {

    @Test
    fun pick_prefersTermsNotUsedByPreviousBatch() {
        val source = ('a'..'z').map { it.toString() }
        val excluded = setOf("a", "b", "c", "d", "e", "f")

        val picked = RecommendationDiscoveryTerms.pick(
            count = 4,
            excluded = excluded,
            random = Random(17),
            source = source
        )

        assertEquals(4, picked.size)
        assertEquals(4, picked.toSet().size)
        assertTrue(picked.none { it in excluded })
        assertTrue(source.containsAll(picked))
    }

    @Test
    fun pick_fallsBackToAllTermsWhenNotEnoughUnusedTermsRemain() {
        val source = listOf("one", "two", "three")

        val picked = RecommendationDiscoveryTerms.pick(
            count = 2,
            excluded = source.toSet(),
            random = Random(3),
            source = source
        )

        assertEquals(2, picked.size)
        assertEquals(2, picked.toSet().size)
        assertTrue(source.containsAll(picked))
    }

    @Test
    fun allTerms_areUniqueAndNonBlank() {
        val terms = RecommendationDiscoveryTerms.allTerms

        assertTrue(terms.size >= 8)
        assertTrue(terms.all { it.isNotBlank() })
        assertEquals(terms.size, terms.toSet().size)
        assertFalse(terms.isEmpty())
    }
}
