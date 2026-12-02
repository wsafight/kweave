package io.kweave.core

import io.kweave.core.contract.KweaveNodeSerializer
import io.kweave.core.contract.SemanticNode
import io.kweave.core.evaluator.EvaluatedNode
import io.kweave.core.registry.KweaveComponentRenderer
import io.kweave.core.state.KweaveCardController
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Regression tests for compile-time static folding, action/track memoization, repeat key handling,
 * slot/props separation, and content-fingerprint diffing.
 */
class KweaveStaticOptimizationTest {

    private fun engine(configure: KweaveEngine.Builder.() -> Unit = {}): KweaveEngine =
        KweaveEngine.Builder().apply(configure).build()

    private fun stub(type: String): KweaveComponentRenderer = object : KweaveComponentRenderer {
        override val type: String = type
    }

    @Test
    fun staticSemanticPropsShareOneImmutableJsonObjectAcrossEvaluations() {
        val tpl = """
            {"templateId":"t","root":{"type":"coupon","amount":"15","meta":{"channel":"feed","tags":["a","b"]}}}
        """.trimIndent()
        val eng = engine { registerComponent(stub("coupon")) }
        val r1 = assertIs<EvaluateResult.Rendered>(eng.evaluate(tpl, "{}"))
        val r2 = assertIs<EvaluateResult.Rendered>(eng.evaluate(tpl, "{}"))
        val p1 = assertIs<EvaluatedNode.Semantic>(r1.root).props
        val p2 = assertIs<EvaluatedNode.Semantic>(r2.root).props
        // Fully static props are pre-built at compile time: the exact same instance is reused.
        assertSame(p1, p2)
        assertEquals("15", p1["amount"]?.jsonPrimitive?.content)
    }

    @Test
    fun dynamicSemanticPropsAreRebuiltPerEvaluation() {
        val tpl = """
            {"templateId":"t","root":{"type":"coupon","amount":"{{data.amount}}"}}
        """.trimIndent()
        val eng = engine { registerComponent(stub("coupon")) }
        val r1 = assertIs<EvaluateResult.Rendered>(eng.evaluate(tpl, """{"amount":"15"}"""))
        val r2 = assertIs<EvaluateResult.Rendered>(eng.evaluate(tpl, """{"amount":"20"}"""))
        val p1 = assertIs<EvaluatedNode.Semantic>(r1.root).props
        val p2 = assertIs<EvaluatedNode.Semantic>(r2.root).props
        assertNotSame(p1, p2)
        assertEquals("15", p1["amount"]?.jsonPrimitive?.content)
        assertEquals("20", p2["amount"]?.jsonPrimitive?.content)
    }

    @Test
    fun staticNavigateActionIsMemoizedAndStillCorrect() {
        val tpl = """
            {"templateId":"t","root":{"type":"button","text":"go","action":{"type":"navigate","url":"https://m.example.com/x"}}}
        """.trimIndent()
        val eng = engine { allowedHosts(setOf("m.example.com")) }
        val r1 = assertIs<EvaluateResult.Rendered>(eng.evaluate(tpl, "{}"))
        val r2 = assertIs<EvaluateResult.Rendered>(eng.evaluate(tpl, "{}"))
        val a1 = assertIs<EvaluatedNode.Button>(r1.root).action
        val a2 = assertIs<EvaluatedNode.Button>(r2.root).action
        assertNotNull(a1)
        assertSame(a1, a2)
    }

    @Test
    fun staticActionMemoDoesNotLeakAcrossSecurityPolicies() {
        val tpl = """
            {"templateId":"t","root":{"type":"button","text":"go","action":{"type":"navigate","url":"https://m.example.com/x"}}}
        """.trimIndent()
        val permissive = engine { allowedHosts(setOf("m.example.com")) }
        val strict = engine { failClosed(true) }

        // Compile under the permissive engine, then reuse the same compiled artifact in the strict engine.
        val compiled = (permissive.compile(tpl) as io.kweave.core.compiler.CompileResult.Success).template
        val ctx = io.kweave.core.evaluator.DataContext()

        val allowed = assertIs<EvaluateResult.Rendered>(permissive.evaluate(compiled, ctx))
        assertNotNull(assertIs<EvaluatedNode.Button>(allowed.root).action)

        // The strict engine must not inherit the memoized allow-verdict from the permissive policy.
        val blocked = assertIs<EvaluateResult.Rendered>(strict.evaluate(compiled, ctx))
        assertNull(assertIs<EvaluatedNode.Button>(blocked.root).action)
    }

    @Test
    fun staticTrackIsMemoizedWithCorrectParams() {
        val tpl = """
            {"templateId":"t","root":{"type":"text","text":"hi","track":{"spm":"home.card","params":{"slot":"a1","idx":3}}}}
        """.trimIndent()
        val eng = engine()
        val r1 = assertIs<EvaluateResult.Rendered>(eng.evaluate(tpl, "{}"))
        val r2 = assertIs<EvaluateResult.Rendered>(eng.evaluate(tpl, "{}"))
        val t1 = assertIs<EvaluatedNode.Text>(r1.root).track
        val t2 = assertIs<EvaluatedNode.Text>(r2.root).track
        assertNotNull(t1)
        assertSame(t1, t2)
        assertEquals("home.card", t1.spm)
        assertEquals("a1", t1.params["slot"]?.jsonPrimitive?.content)
    }

    @Test
    fun staticRepeatKeyProducesUniquePositionalKeysForAllItems() {
        val tpl = """
            {"templateId":"t","root":{"type":"column","repeat":{"for":"data.items","as":"item","key":"fixed","maxCount":10},
              "itemTemplate":{"type":"text","text":"{{item.name}}"}}}
        """.trimIndent()
        val data = """{"items":[{"name":"a"},{"name":"b"},{"name":"c"}]}"""
        val rendered = assertIs<EvaluateResult.Rendered>(engine().evaluate(tpl, data))
        val col = assertIs<EvaluatedNode.Column>(rendered.root)
        // A constant key must never collapse items: all three render, with distinct positional keys.
        assertEquals(3, col.children.size)
        assertEquals(listOf("a", "b", "c"), col.children.map { assertIs<EvaluatedNode.Text>(it).text })
        assertEquals(3, col.children.map { it.key }.distinct().size)
    }

    @Test
    fun dynamicRepeatKeysStillDeduplicateCollisions() {
        val tpl = """
            {"templateId":"t","root":{"type":"column","repeat":{"for":"data.items","as":"item","key":"{{item.id}}","maxCount":10},
              "itemTemplate":{"type":"text","text":"{{item.name}}"}}}
        """.trimIndent()
        val data = """{"items":[{"id":"x","name":"a"},{"id":"x","name":"b"},{"id":"y","name":"c"}]}"""
        val rendered = assertIs<EvaluateResult.Rendered>(engine().evaluate(tpl, data))
        val col = assertIs<EvaluatedNode.Column>(rendered.root)
        assertEquals(3, col.children.size)
        assertEquals(3, col.children.map { it.key }.distinct().size)
    }

    @Test
    fun identicalDataUpdateIsShortCircuitedUnlessTimeRefreshIsExplicit() {
        var clockNow = 1_000L
        val eng = engine { clock { clockNow } }
        val controller = KweaveCardController(engine = eng)
        val tpl = """{"templateId":"now_tpl","root":{"type":"text","text":"{{env.now}}"}}"""
        controller.bind(tpl, """{"v":1}""")

        fun text(): String = assertIs<EvaluatedNode.Text>(
            assertIs<EvaluateResult.Rendered>(controller.state.result).root,
        ).text

        assertEquals("1000", text())

        // Same payload + no explicit now: no re-evaluation even though the clock advanced.
        clockNow = 9_999L
        controller.updateDataJson("""{"v":1}""")
        assertEquals("1000", text())

        // Explicit time refresh forces re-evaluation with identical payload.
        controller.updateDataJson("""{"v":1}""", nowEpochMillis = 5_000L)
        assertEquals("5000", text())

        // Changed payload always re-evaluates.
        controller.updateDataJson("""{"v":2}""", nowEpochMillis = 7_000L)
        assertEquals("7000", text())
    }

    @Test
    fun contentFingerprintDiffersWhenLeafContentChangesAndMatchesWhenIdentical() {
        val tpl = """
            {"templateId":"t","root":{"type":"column","children":[{"type":"text","text":"{{data.label}}"}]}}
        """.trimIndent()
        val eng = engine()
        val a = assertIs<EvaluateResult.Rendered>(eng.evaluate(tpl, """{"label":"x"}"""))
        val b = assertIs<EvaluateResult.Rendered>(eng.evaluate(tpl, """{"label":"y"}"""))
        val a2 = assertIs<EvaluateResult.Rendered>(eng.evaluate(tpl, """{"label":"x"}"""))
        assertTrue(a.root.contentFingerprint != 0L)
        assertTrue(a.root.contentFingerprint != b.root.contentFingerprint)
        assertEquals(a.root.contentFingerprint, a2.root.contentFingerprint)
    }

    @Test
    fun slotKeysAreExtractedFromPropsAfterDecoding() {
        val raw = """
            {
              "type": "collapsible",
              "title": "T",
              "content": { "type": "text", "text": "slot body" },
              "meta": { "note": "plain object" }
            }
        """.trimIndent()
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val node = assertIs<SemanticNode>(json.decodeFromString(KweaveNodeSerializer, raw))
        assertNotNull(node.slots["content"])
        // The extracted slot must not also live in props (no double compilation, no raw JSON leakage).
        assertNull(node.props["content"])
        assertTrue("meta" in node.props)
        assertEquals("T", node.props["title"]?.jsonPrimitive?.content)
    }

    @Test
    fun semanticRoundTripSerializesSlotExactlyOnce() {
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val raw = """
            {
              "type": "collapsible",
              "title": "T",
              "content": { "type": "text", "text": "slot body" }
            }
        """.trimIndent()
        val node = assertIs<SemanticNode>(json.decodeFromString(KweaveNodeSerializer, raw))
        // Round-trip encoding requires encodeDefaults: primitive `type` fields are default values.
        val encodingJson = kotlinx.serialization.json.Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
        val encoded = encodingJson.encodeToString(KweaveNodeSerializer, node)
        val firstIdx = encoded.indexOf("slot body")
        assertTrue(firstIdx >= 0)
        assertEquals(-1, encoded.indexOf("slot body", firstIdx + 1))

        // And the round-tripped node still exposes the slot.
        val decoded = assertIs<SemanticNode>(json.decodeFromString(KweaveNodeSerializer, encoded))
        assertNotNull(decoded.slots["content"])
    }

    @Test
    fun evaluatedSemanticPropsDoNotContainRawSlotJson() {
        val tpl = """
            {"templateId":"t","root":{"type":"collapsible","title":"T","content":{"type":"text","text":"inner"}}}
        """.trimIndent()
        val eng = engine { registerComponent(stub("collapsible")) }
        val rendered = assertIs<EvaluateResult.Rendered>(eng.evaluate(tpl, "{}"))
        val sem = assertIs<EvaluatedNode.Semantic>(rendered.root)
        assertNotNull(sem.slots["content"])
        // Business renderers must never receive the unevaluated raw slot JSON inside props.
        assertNull(sem.props["content"])
        assertEquals(JsonPrimitive("T"), sem.props["title"])
    }
}
