package dev.aaa1115910.biliapi.entity.video.season

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class UgcEpisodeOrderTest {
    @Test
    fun reverseOnlyWhenPublicationOrderIsDescending() {
        val newestFirst = listOf(30L, 20L, 10L)
        assertEquals(listOf(10L, 20L, 30L), newestFirst.oldestFirstBy { it })
        assertEquals(listOf(30L, 20L, 10L), newestFirst)
    }

    @Test
    fun preserveOriginalOrderWhenAlreadyAscendingMixedOrAmbiguous() {
        val cases = listOf(
            listOf(10L, 20L, 30L), listOf(30L, 10L, 20L), listOf(30L, null, 10L),
            listOf(10L, 10L), listOf(10L), emptyList()
        )
        for (episodes in cases) assertSame(episodes, episodes.oldestFirstBy { it })
    }

    @Test
    fun appDatesCompareNumericallyAndDoNotGuessTheYear() {
        val dates = listOf("2026-10-1", "2026年9月2日", "2025/12/31")
        assertEquals(dates.reversed(), dates.oldestFirstBy(::publicationDateKey))
        assertNull(publicationDateKey("12-31"))
        assertNull(publicationDateKey("昨天"))
    }
}
