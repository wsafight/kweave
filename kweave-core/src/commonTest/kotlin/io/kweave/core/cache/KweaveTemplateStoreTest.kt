package io.kweave.core.cache

import io.kweave.core.KweaveEngine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class KweaveTemplateStoreTest {

    private fun validTemplate(id: String, text: String = "hello"): String = """
        {
          "schemaVersion": 1,
          "templateId": "$id",
          "root": { "type": "text", "text": "$text" }
        }
    """.trimIndent()

    private class InMemoryDiskCache : KweaveTemplateDiskCache {
        val entries = LinkedHashMap<TemplateCacheKey, String>()
        var readCount = 0
        var writeCount = 0
        override fun read(key: TemplateCacheKey): String? {
            readCount++
            return entries[key]
        }
        override fun write(key: TemplateCacheKey, templateJson: String) {
            writeCount++
            entries[key] = templateJson
        }
        override fun remove(key: TemplateCacheKey) {
            entries.remove(key)
        }
        override fun clear() {
            entries.clear()
        }
    }

    @Test
    fun resolvesAcrossMemoryDiskRemoteAndBundledTiers() {
        val engine = KweaveEngine.Builder().build()
        val disk = InMemoryDiskCache()
        var remoteCalls = 0
        val remoteJson = validTemplate("promo_card", "remote_v2")
        val bundledJson = validTemplate("promo_card", "bundled_v1")

        val store = KweaveTemplateStore(
            engine = engine,
            diskCache = disk,
            fetcher = { id, hash ->
                remoteCalls++
                if (id == "promo_card" && hash == "h2") remoteJson else null
            },
            bundledTemplates = mapOf("promo_card" to bundledJson),
        )

        // 1. Cold miss -> REMOTE hit & populates disk + memory
        val r1 = assertIs<TemplateResolveResult.Hit>(store.resolve("promo_card", "h2"))
        assertEquals(KweaveTemplateSource.REMOTE, r1.source)
        assertEquals(1, remoteCalls)
        assertEquals(1, disk.writeCount)

        // 2. Subsequent resolve -> MEMORY hit (no disk/remote call)
        val r2 = assertIs<TemplateResolveResult.Hit>(store.resolve("promo_card", "h2"))
        assertEquals(KweaveTemplateSource.MEMORY, r2.source)
        assertEquals(1, remoteCalls)

        // 3. Clear memory -> DISK hit & warms memory
        store.clearMemory()
        val r3 = assertIs<TemplateResolveResult.Hit>(store.resolve("promo_card", "h2"))
        assertEquals(KweaveTemplateSource.DISK, r3.source)
        assertEquals(1, remoteCalls)

        // 4. Unknown hash when remote returns null -> BUNDLED fallback
        val r4 = assertIs<TemplateResolveResult.Hit>(store.resolve("promo_card", "h_missing"))
        assertEquals(KweaveTemplateSource.BUNDLED, r4.source)

        // 5. Unknown templateId with no bundled fallback -> Miss
        assertIs<TemplateResolveResult.Miss>(store.resolve("unknown_card", "h0"))
    }

    @Test
    fun corruptDiskEntryEvictsSilentlyAndFallsBackToRemote() {
        val engine = KweaveEngine.Builder().build()
        val disk = InMemoryDiskCache()
        val key = TemplateCacheKey("card_a", "h1")
        disk.entries[key] = "{not-valid-json"

        val store = KweaveTemplateStore(
            engine = engine,
            diskCache = disk,
            fetcher = { _, _ -> validTemplate("card_a", "recovered") },
        )

        val hit = assertIs<TemplateResolveResult.Hit>(store.resolve("card_a", "h1"))
        assertEquals(KweaveTemplateSource.REMOTE, hit.source)
        assertEquals(validTemplate("card_a", "recovered"), disk.entries[key])
    }

    @Test
    fun resolveAsyncWorksWithAsyncFetcherAndPrefetch() {
        val engine = KweaveEngine.Builder().build()
        val disk = InMemoryDiskCache()
        val store = KweaveTemplateStore(
            engine = engine,
            diskCache = disk,
            fetcher = { id, _ -> validTemplate(id, "prefetched") },
            asyncFetcher = { id, _, cb -> cb(validTemplate(id, "async_ok")) },
        )

        var asyncResult: TemplateResolveResult? = null
        store.resolveAsync("async_card", "v1") { asyncResult = it }
        val hit = assertIs<TemplateResolveResult.Hit>(asyncResult)
        assertEquals(KweaveTemplateSource.REMOTE, hit.source)

        val warmed = store.prefetch(listOf(TemplateCacheKey("c1", "v1"), TemplateCacheKey("c2", "v1")))
        assertEquals(2, warmed)
    }
}
