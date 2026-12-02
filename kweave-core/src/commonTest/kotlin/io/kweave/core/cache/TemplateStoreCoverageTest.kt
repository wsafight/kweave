package io.kweave.core.cache

import io.kweave.core.KweaveEngine
import io.kweave.core.compiler.CompileResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TemplateStoreCoverageTest {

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
        var failWrites = false
        var failReads = false
        override fun read(key: TemplateCacheKey): String? {
            readCount++
            if (failReads) throw RuntimeException("disk read io error")
            return entries[key]
        }
        override fun write(key: TemplateCacheKey, templateJson: String) {
            writeCount++
            if (failWrites) throw RuntimeException("disk write io error")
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
    fun throwingRemoteFetcherIsToleratedAndFallsToBundled() {
        val engine = KweaveEngine.Builder().build()
        val bundledJson = validTemplate("net_card", "bundled_backup")
        val store = KweaveTemplateStore(
            engine = engine,
            fetcher = { _, _ -> throw RuntimeException("network down") },
            bundledTemplates = mapOf("net_card" to bundledJson),
        )

        val hit = assertIs<TemplateResolveResult.Hit>(store.resolve("net_card", "h1"))
        assertEquals(KweaveTemplateSource.BUNDLED, hit.source)
    }

    @Test
    fun blankRemoteResponseIsTreatedAsUnavailable() {
        val engine = KweaveEngine.Builder().build()
        val store = KweaveTemplateStore(
            engine = engine,
            fetcher = { _, _ -> "   " },
        )

        val miss = assertIs<TemplateResolveResult.Miss>(store.resolve("blank_card", "h1"))
        assertEquals("blank_card", miss.templateId)
        assertTrue(miss.reason.contains("unavailable"))
    }

    @Test
    fun uncompilableRemoteJsonFallsThroughToBundled() {
        val engine = KweaveEngine.Builder().build()
        val bundledJson = validTemplate("bad_remote", "bundled_rescue")
        val store = KweaveTemplateStore(
            engine = engine,
            fetcher = { _, _ -> "{corrupt-remote-json" },
            bundledTemplates = mapOf("bad_remote" to bundledJson),
        )

        val hit = assertIs<TemplateResolveResult.Hit>(store.resolve("bad_remote", "h1"))
        assertEquals(KweaveTemplateSource.BUNDLED, hit.source)
    }

    @Test
    fun invalidBundledTemplateProducesMissWithBundledReason() {
        val engine = KweaveEngine.Builder().build()
        val store = KweaveTemplateStore(
            engine = engine,
            bundledTemplates = mapOf("broken_bundled" to "{not-json"),
        )

        val miss = assertIs<TemplateResolveResult.Miss>(store.resolve("broken_bundled", "h1"))
        assertTrue(miss.reason.startsWith("Bundled template invalid"))
    }

    @Test
    fun putCompilesAndSeedsMemoryAndDiskTiers() {
        val engine = KweaveEngine.Builder().build()
        val disk = InMemoryDiskCache()
        var remoteCalls = 0
        val store = KweaveTemplateStore(
            engine = engine,
            diskCache = disk,
            fetcher = { _, _ ->
                remoteCalls++
                null
            },
        )

        val res = store.put("seed_card", "v1", validTemplate("seed_card", "seeded"))
        assertIs<CompileResult.Success>(res)
        assertEquals(1, disk.writeCount)

        val hit = assertIs<TemplateResolveResult.Hit>(store.resolve("seed_card", "v1"))
        assertEquals(KweaveTemplateSource.MEMORY, hit.source)
        assertEquals(0, remoteCalls)
    }

    @Test
    fun putWithInvalidTemplateDoesNotSeedCache() {
        val engine = KweaveEngine.Builder().build()
        val disk = InMemoryDiskCache()
        val store = KweaveTemplateStore(engine = engine, diskCache = disk)

        val res = store.put("bad_seed", "v1", "{invalid")
        assertIs<CompileResult.Failure>(res)
        assertEquals(0, disk.writeCount)
        assertIs<TemplateResolveResult.Miss>(store.resolve("bad_seed", "v1"))
    }

    @Test
    fun evictRemovesFromBothMemoryAndDisk() {
        val engine = KweaveEngine.Builder().build()
        val disk = InMemoryDiskCache()
        val store = KweaveTemplateStore(
            engine = engine,
            diskCache = disk,
            fetcher = { _, _ -> validTemplate("evict_card", "fetched") },
        )

        assertIs<TemplateResolveResult.Hit>(store.resolve("evict_card", "h1"))
        val key = TemplateCacheKey("evict_card", "h1")
        assertTrue(disk.entries.containsKey(key))

        store.evict("evict_card", "h1")
        assertTrue(!disk.entries.containsKey(key))

        // Memory is gone too: next resolve hits disk? No — disk was evicted, so remote again.
        val rereadCount = disk.readCount
        val hit = assertIs<TemplateResolveResult.Hit>(store.resolve("evict_card", "h1"))
        assertEquals(KweaveTemplateSource.REMOTE, hit.source)
        assertEquals(rereadCount + 1, disk.readCount)
    }

    @Test
    fun diskWriteFailureDoesNotBreakRemoteResolution() {
        val engine = KweaveEngine.Builder().build()
        val disk = InMemoryDiskCache().apply { failWrites = true }
        val store = KweaveTemplateStore(
            engine = engine,
            diskCache = disk,
            fetcher = { _, _ -> validTemplate("wfail_card", "ok") },
        )

        val hit = assertIs<TemplateResolveResult.Hit>(store.resolve("wfail_card", "h1"))
        assertEquals(KweaveTemplateSource.REMOTE, hit.source)
        assertEquals(1, disk.writeCount)
    }

    @Test
    fun diskReadFailureIsToleratedAsMiss() {
        val engine = KweaveEngine.Builder().build()
        val disk = InMemoryDiskCache().apply { failReads = true }
        val store = KweaveTemplateStore(
            engine = engine,
            diskCache = disk,
            fetcher = { _, _ -> validTemplate("rfail_card", "ok") },
        )

        val hit = assertIs<TemplateResolveResult.Hit>(store.resolve("rfail_card", "h1"))
        assertEquals(KweaveTemplateSource.REMOTE, hit.source)
    }

    @Test
    fun differentHashesOfSameTemplateIdAreSeparateEntries() {
        val engine = KweaveEngine.Builder().build()
        val store = KweaveTemplateStore(
            engine = engine,
            fetcher = { _, hash -> validTemplate("multi_ver", "version_$hash") },
        )

        val h1 = assertIs<TemplateResolveResult.Hit>(store.resolve("multi_ver", "v1"))
        val h2 = assertIs<TemplateResolveResult.Hit>(store.resolve("multi_ver", "v2"))
        assertEquals(KweaveTemplateSource.REMOTE, h1.source)
        assertEquals(KweaveTemplateSource.REMOTE, h2.source)
        assertTrue(h1.rawJson.contains("version_v1"))
        assertTrue(h2.rawJson.contains("version_v2"))

        // Both now resolve from memory independently
        assertEquals(KweaveTemplateSource.MEMORY, assertIs<TemplateResolveResult.Hit>(store.resolve("multi_ver", "v1")).source)
        assertEquals(KweaveTemplateSource.MEMORY, assertIs<TemplateResolveResult.Hit>(store.resolve("multi_ver", "v2")).source)
    }

    @Test
    fun resolveAsyncWithoutAsyncFetcherDelegatesToSyncPipeline() {
        val engine = KweaveEngine.Builder().build()
        var syncCalls = 0
        val store = KweaveTemplateStore(
            engine = engine,
            fetcher = { _, _ ->
                syncCalls++
                validTemplate("sync_only", "ok")
            },
        )

        var result: TemplateResolveResult? = null
        store.resolveAsync("sync_only", "h1") { result = it }
        val hit = assertIs<TemplateResolveResult.Hit>(result)
        assertEquals(KweaveTemplateSource.REMOTE, hit.source)
        assertEquals(1, syncCalls)
    }

    @Test
    fun resolveAsyncMemoryHitNeverInvokesFetcher() {
        val engine = KweaveEngine.Builder().build()
        var asyncCalls = 0
        val store = KweaveTemplateStore(
            engine = engine,
            asyncFetcher = { _, _, cb ->
                asyncCalls++
                cb(validTemplate("memo_card", "async"))
            },
        )

        // First call warms memory via async fetcher
        var first: TemplateResolveResult? = null
        store.resolveAsync("memo_card", "h1") { first = it }
        assertEquals(KweaveTemplateSource.REMOTE, assertIs<TemplateResolveResult.Hit>(first).source)
        assertEquals(1, asyncCalls)

        // Second call short-circuits on memory before touching the fetcher
        var second: TemplateResolveResult? = null
        store.resolveAsync("memo_card", "h1") { second = it }
        assertEquals(KweaveTemplateSource.MEMORY, assertIs<TemplateResolveResult.Hit>(second).source)
        assertEquals(1, asyncCalls)
    }

    @Test
    fun asyncBlankAndCorruptResponsesFallToBundled() {
        val engine = KweaveEngine.Builder().build()
        val bundledJson = validTemplate("async_fallback", "bundled")
        val store = KweaveTemplateStore(
            engine = engine,
            asyncFetcher = { _, _, cb -> cb("{corrupt") },
            bundledTemplates = mapOf("async_fallback" to bundledJson),
        )

        var result: TemplateResolveResult? = null
        store.resolveAsync("async_fallback", "h1") { result = it }
        assertEquals(KweaveTemplateSource.BUNDLED, assertIs<TemplateResolveResult.Hit>(result).source)

        val blankStore = KweaveTemplateStore(
            engine = engine,
            asyncFetcher = { _, _, cb -> cb(null) },
        )
        var missResult: TemplateResolveResult? = null
        blankStore.resolveAsync("nowhere", "h0") { missResult = it }
        assertIs<TemplateResolveResult.Miss>(missResult)
    }

    @Test
    fun prefetchCountsOnlySuccessfulHits() {
        val engine = KweaveEngine.Builder().build()
        val store = KweaveTemplateStore(
            engine = engine,
            fetcher = { id, _ ->
                if (id == "good_card") validTemplate(id) else null
            },
        )

        val warmed = store.prefetch(
            listOf(
                TemplateCacheKey("good_card", "h1"),
                TemplateCacheKey("missing_card", "h1"),
                TemplateCacheKey("also_missing", "h2"),
            ),
        )
        assertEquals(1, warmed)
    }

    @Test
    fun hitCarriesRawJsonOfTheWinningTier() {
        val engine = KweaveEngine.Builder().build()
        val remoteJson = validTemplate("raw_card", "raw_content")
        val store = KweaveTemplateStore(
            engine = engine,
            fetcher = { _, _ -> remoteJson },
        )

        val hit = assertIs<TemplateResolveResult.Hit>(store.resolve("raw_card", "h1"))
        assertEquals(remoteJson, hit.rawJson)
    }
}
