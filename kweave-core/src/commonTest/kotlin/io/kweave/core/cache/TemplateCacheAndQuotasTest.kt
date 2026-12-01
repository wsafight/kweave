package io.kweave.core.cache

import io.kweave.core.EvaluateResult
import io.kweave.core.KweaveEngine
import io.kweave.core.compiler.CompileResult
import io.kweave.core.contract.KweaveQuotas
import io.kweave.core.evaluator.EvaluatedNode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull

class TemplateCacheAndQuotasTest {

    @Test
    fun lruCacheEvictsLeastRecentlyUsedAndRefreshesOnGet() {
        assertFailsWith<IllegalArgumentException> { TemplateCache<String>(0) }

        val cache = TemplateCache<String>(maxCapacity = 2)
        val k1 = TemplateCacheKey("t1", "h1")
        val k2 = TemplateCacheKey("t2", "h2")
        val k3 = TemplateCacheKey("t3", "h3")

        cache.put(k1, "v1")
        cache.put(k2, "v2")
        assertEquals(2, cache.size)

        // Touch k1 so k2 becomes the least recently used
        assertEquals("v1", cache.get(k1))

        // Insert k3 -> k2 should be evicted, k1 retained
        cache.put(k3, "v3")
        assertEquals(2, cache.size)
        assertNull(cache.get(k2))
        assertEquals("v1", cache.get(k1))
        assertEquals("v3", cache.get(k3))

        // Overwriting existing key keeps size constant
        cache.put(k1, "v1_updated")
        assertEquals(2, cache.size)
        assertEquals("v1_updated", cache.get(k1))

        cache.remove(k1)
        assertEquals(1, cache.size)
        cache.clear()
        assertEquals(0, cache.size)
    }

    @Test
    fun enginePrecompileCachesValidTemplatesAndIgnoresBrokenOnes() {
        val engine = KweaveEngine.Builder().cacheCapacity(4).build()
        val valid1 = """{"templateId":"a","templateHash":"1","root":{"type":"text","text":"A"}}"""
        val valid2 = """{"templateId":"b","templateHash":"2","root":{"type":"text","text":"B"}}"""
        val broken = """{not valid json"""

        val okCount = engine.precompile(listOf(valid1, broken, valid2))
        assertEquals(2, okCount)
        assertEquals(2, engine.cacheSize())

        engine.clearCache()
        assertEquals(0, engine.cacheSize())
    }

    @Test
    fun unsupportedSchemaVersionCorruptedDataAndHiddenRootAreHandledGracefully() {
        val engine = KweaveEngine.Builder().build()

        // Future schemaVersion > 1 degrades cleanly
        val futureSchema = """{"schemaVersion":99,"templateId":"future","root":{"type":"text","text":"hi"}}"""
        assertIs<CompileResult.Failure>(engine.compile(futureSchema))
        assertIs<EvaluateResult.Degraded>(engine.evaluate(futureSchema, "{}"))

        // Corrupted data JSON degrades cleanly
        val validTpl = """{"templateId":"ok","root":{"type":"text","text":"{{data.x}}"}}"""
        assertIs<EvaluateResult.Degraded>(engine.evaluate(validTpl, "{broken_data"))

        // Root visible == false returns EvaluateResult.Hidden (not Degraded)
        val hiddenRoot = """{"templateId":"hid","root":{"type":"text","text":"secret","visible":"{{false}}"}}"""
        val hidden = assertIs<EvaluateResult.Hidden>(engine.evaluate(hiddenRoot, "{}"))
        assertEquals("hid", hidden.templateId)
    }

    @Test
    fun repeatClampsToEngineHardQuotaAndRuntimeMaxNodeCountProtectsTree() {
        val engine = KweaveEngine.Builder()
            .quotas(KweaveQuotas(maxRepeatCount = 3, maxNodeCount = 10))
            .build()

        val repeatTpl = """
            {
              "templateId": "rep_clamp",
              "root": {
                "type": "column",
                "repeat": { "for": "{{data.items}}", "as": "item", "key": "{{item.id}}", "maxCount": 50 },
                "itemTemplate": { "type": "text", "text": "{{item.id}}" }
              }
            }
        """.trimIndent()
        val data = """{"items":[{"id":"1"},{"id":"2"},{"id":"3"},{"id":"4"},{"id":"5"}]}"""
        val rendered = assertIs<EvaluateResult.Rendered>(engine.evaluate(repeatTpl, data))
        val col = assertIs<EvaluatedNode.Column>(rendered.root)
        // Clamped from 5 items (and template maxCount=50) down to engine hard quota 3
        assertEquals(3, col.children.size)
        assertEquals("1", assertIs<EvaluatedNode.Text>(col.children[0]).text)
        assertEquals("3", assertIs<EvaluatedNode.Text>(col.children[2]).text)
    }

    @Test
    fun unknownNodeWithoutFallbackIsOmittedAndWithFallbackDegrades() {
        val engine = KweaveEngine.Builder().build()
        val tpl = """
            {
              "templateId": "fallback_test",
              "root": {
                "type": "column",
                "children": [
                  { "type": "future_widget_no_fb", "foo": "bar" },
                  {
                    "type": "future_widget_with_fb",
                    "fallback": { "type": "text", "text": "Fallback OK" }
                  }
                ]
              }
            }
        """.trimIndent()
        val rendered = assertIs<EvaluateResult.Rendered>(engine.evaluate(tpl, "{}"))
        val col = assertIs<EvaluatedNode.Column>(rendered.root)
        assertEquals(1, col.children.size)
        assertEquals("Fallback OK", assertIs<EvaluatedNode.Text>(col.children[0]).text)
    }
}
