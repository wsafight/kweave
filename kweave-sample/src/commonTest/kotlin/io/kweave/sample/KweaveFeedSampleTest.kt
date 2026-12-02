package io.kweave.sample

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KweaveFeedSampleTest {
    @Test
    fun endToEndSampleRunsCleanly() {
        val summary = KweaveFeedSample.runEndToEnd()
        assertTrue(summary.darkModeEvaluated)
        assertEquals(listOf("feed.promo_card"), summary.exposedEvents)
        assertEquals(listOf("https://m.example.com/promo"), summary.navigatedUrls)
        assertTrue("超级品牌日" in summary.primaryTreeDump)
        assertTrue("精彩活动加载中" in summary.fallbackTreeDump)
    }
}
