package io.kweave.core.cache

import io.kweave.core.EvaluateResult
import io.kweave.core.KweaveEngine
import io.kweave.core.compiler.CompileResult
import io.kweave.core.telemetry.KweaveTelemetry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TemplateCacheBehaviorTest {

    private class RecordingTelemetry : KweaveTelemetry {
        val cacheEvents = mutableListOf<Triple<String, String, Boolean>>()
        override fun onCacheLookup(templateId: String, templateHash: String, hit: Boolean) {
            cacheEvents.add(Triple(templateId, templateHash, hit))
        }
    }

    @Test
    fun capacityOneCacheKeepsOnlyNewestEntry() {
        val cache = TemplateCache<String>(maxCapacity = 1)
        val k1 = TemplateCacheKey("t1", "h1")
        val k2 = TemplateCacheKey("t2", "h2")

        cache.put(k1, "v1")
        assertEquals(1, cache.size)

        cache.put(k2, "v2")
        assertEquals(1, cache.size)
        assertNull(cache.get(k1))
        assertEquals("v2", cache.get(k2))
    }

    @Test
    fun evictionFollowsExactInsertionOrderWhenNothingIsTouched() {
        val cache = TemplateCache<Int>(maxCapacity = 3)
        val keys = (1..3).map { TemplateCacheKey("t$it", "h$it") }
        keys.forEachIndexed { i, k -> cache.put(k, i) }

        cache.put(TemplateCacheKey("t4", "h4"), 4)
        // t1 was inserted first and never touched -> evicted
        assertNull(cache.get(keys[0]))
        assertEquals(1, cache.get(keys[1]))
        assertEquals(2, cache.get(keys[2]))
        assertEquals(4, cache.get(TemplateCacheKey("t4", "h4")))
    }

    @Test
    fun getOnMissingKeyDoesNotAffectEvictionOrderOrSize() {
        val cache = TemplateCache<Int>(maxCapacity = 2)
        val k1 = TemplateCacheKey("t1", "h1")
        val k2 = TemplateCacheKey("t2", "h2")
        cache.put(k1, 1)
        cache.put(k2, 2)

        // Missing-key lookups must not count as "use"
        assertNull(cache.get(TemplateCacheKey("ghost", "g")))
        assertNull(cache.get(TemplateCacheKey("t1", "wrong-hash")))

        cache.put(TemplateCacheKey("t3", "h3"), 3)
        // k1 is still the eldest because ghost lookups don't refresh anything
        assertNull(cache.get(k1))
        assertEquals(2, cache.get(k2))
    }

    @Test
    fun cacheKeysDifferByHashEvenWithSameTemplateId() {
        val cache = TemplateCache<String>(maxCapacity = 4)
        val v1 = TemplateCacheKey("tpl", "hash-v1")
        val v2 = TemplateCacheKey("tpl", "hash-v2")

        cache.put(v1, "compiled-v1")
        cache.put(v2, "compiled-v2")
        assertEquals(2, cache.size)
        assertEquals("compiled-v1", cache.get(v1))
        assertEquals("compiled-v2", cache.get(v2))

        // Structural equality: a freshly constructed identical key hits the same entry
        assertEquals("compiled-v1", cache.get(TemplateCacheKey("tpl", "hash-v1")))
    }

    @Test
    fun rePuttingExistingKeyRefreshesItsRecency() {
        val cache = TemplateCache<Int>(maxCapacity = 2)
        val k1 = TemplateCacheKey("t1", "h1")
        val k2 = TemplateCacheKey("t2", "h2")
        cache.put(k1, 1)
        cache.put(k2, 2)

        // Re-put k1 -> k2 is now eldest
        cache.put(k1, 10)
        cache.put(TemplateCacheKey("t3", "h3"), 3)

        assertNull(cache.get(k2))
        assertEquals(10, cache.get(k1))
    }

    @Test
    fun engineRecompilesWhenHashChangesDespiteSameTemplateId() {
        val telemetry = RecordingTelemetry()
        val engine = KweaveEngine.Builder().telemetry(telemetry).build()
        val tpl = """{"templateId":"promo","root":{"type":"text","text":"hi"}}"""

        engine.compile(tpl, templateId = "promo", templateHash = "v1")
        engine.compile(tpl, templateId = "promo", templateHash = "v1")
        // Same id, new version hash -> must miss and recompile
        engine.compile(tpl, templateId = "promo", templateHash = "v2")

        val hits = telemetry.cacheEvents.map { it.third }
        assertEquals(listOf(false, true, false), hits)
        // Two versions of the same template coexist in cache
        assertEquals(2, engine.cacheSize())
    }

    @Test
    fun engineFallsBackToContentHashKeyWhenIdOrHashMissing() {
        val telemetry = RecordingTelemetry()
        val engine = KweaveEngine.Builder().telemetry(telemetry).build()
        val tpl = """{"templateId":"promo","root":{"type":"text","text":"hi"}}"""

        // No id/hash provided at all -> content-based key, second compile hits
        engine.compile(tpl)
        engine.compile(tpl)
        assertEquals(listOf(false, true), telemetry.cacheEvents.map { it.third })

        // Only id without hash -> still content-based keying
        telemetry.cacheEvents.clear()
        engine.compile(tpl, templateId = "promo")
        assertEquals(listOf(true), telemetry.cacheEvents.map { it.third })
    }

    @Test
    fun failedCompilationsAreNotCachedAndRetryEveryTime() {
        val telemetry = RecordingTelemetry()
        val engine = KweaveEngine.Builder().telemetry(telemetry).build()
        val broken = """{not valid json"""

        assertIs<CompileResult.Failure>(engine.compile(broken))
        assertIs<CompileResult.Failure>(engine.compile(broken))

        assertEquals(0, engine.cacheSize())
        assertEquals(listOf(false, false), telemetry.cacheEvents.map { it.third })
    }

    @Test
    fun cacheCapacityPressureDuringEvaluationEvictsOldestTemplates() {
        val telemetry = RecordingTelemetry()
        val engine = KweaveEngine.Builder().cacheCapacity(2).telemetry(telemetry).build()

        fun tpl(id: String) = """{"templateId":"$id","root":{"type":"text","text":"$id"}}"""

        assertIs<CompileResult.Success>(engine.compile(tpl("a"), templateId = "a", templateHash = "1"))
        assertIs<CompileResult.Success>(engine.compile(tpl("b"), templateId = "b", templateHash = "1"))
        assertEquals(2, engine.cacheSize())

        // Insert a third -> "a" (eldest, untouched) is evicted
        assertIs<CompileResult.Success>(engine.compile(tpl("c"), templateId = "c", templateHash = "1"))
        assertEquals(2, engine.cacheSize())

        // Recompiling "a" misses the cache again
        telemetry.cacheEvents.clear()
        engine.compile(tpl("a"), templateId = "a", templateHash = "1")
        assertEquals(listOf(false), telemetry.cacheEvents.map { it.third })
    }

    @Test
    fun hotPathEvaluateOfCompiledTemplateBypassesCacheLookupEntirely() {
        val telemetry = RecordingTelemetry()
        val engine = KweaveEngine.Builder().telemetry(telemetry).build()
        val tpl = """{"templateId":"hot","root":{"type":"text","text":"{{data.x}}"}}"""

        val compiled = assertIs<CompileResult.Success>(engine.compile(tpl)).template
        telemetry.cacheEvents.clear()

        val result = engine.evaluate(
            compiled,
            io.kweave.core.evaluator.DataContext(
                data = kotlinx.serialization.json.JsonObject(
                    mapOf("x" to kotlinx.serialization.json.JsonPrimitive("v"))
                )
            ),
        )
        assertIs<EvaluateResult.Rendered>(result)
        // Hot path performs zero cache lookups
        assertTrue(telemetry.cacheEvents.isEmpty())
    }
}
