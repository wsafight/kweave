package io.kweave.core

import io.kweave.core.compiler.CompileResult
import io.kweave.core.evaluator.EvaluatedNode
import io.kweave.core.evaluator.FeedCardRequest
import io.kweave.core.evaluator.KweaveFeedPreEvaluator
import io.kweave.core.state.KweaveViewport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class KweaveP2FeaturesTest {

    @Test
    fun viewportClampsFontScaleWithinSafeBounds() {
        assertEquals(1.0f, KweaveViewport(fontScale = 1.0f).effectiveFontScale)
        assertEquals(1.3f, KweaveViewport(fontScale = 2.0f).effectiveFontScale)
        assertEquals(1.5f, KweaveViewport(fontScale = 2.0f, maxFontScale = 1.5f).effectiveFontScale)
        assertEquals(0.8f, KweaveViewport(fontScale = 0.5f).effectiveFontScale)
        assertEquals(1.0f, KweaveViewport(fontScale = Float.NaN).effectiveFontScale)
    }

    @Test
    fun staticDefsFragmentRefExpandsAtCompileTimeAndBlocksCycles() {
        val engine = KweaveEngine.Builder().build()

        val validRefTemplate = """
            {
              "schemaVersion": 1,
              "templateId": "static_defs_card",
              "defs": {
                "disclaimer": {
                  "type": "text",
                  "text": "{{data.note ?? '活动最终解释权归平台所有'}}",
                  "textStyle": "caption"
                }
              },
              "root": {
                "type": "column",
                "children": [
                  { "type": "ref", "name": "disclaimer" },
                  { "type": "ref", "name": "disclaimer" }
                ]
              }
            }
        """.trimIndent()

        val rendered = assertIs<EvaluateResult.Rendered>(engine.evaluate(validRefTemplate, """{"note":"限时有效"}"""))
        val col = assertIs<EvaluatedNode.Column>(rendered.root)
        assertEquals(2, col.children.size)
        assertEquals("限时有效", (col.children[0] as EvaluatedNode.Text).text)
        assertEquals("限时有效", (col.children[1] as EvaluatedNode.Text).text)

        // Cyclic ref A -> B -> A must fail safely at compile time
        val cyclicTemplate = """
            {
              "schemaVersion": 1,
              "templateId": "cyclic_ref",
              "defs": {
                "a": { "type": "ref", "name": "b" },
                "b": { "type": "ref", "name": "a" }
              },
              "root": { "type": "ref", "name": "a" }
            }
        """.trimIndent()
        assertIs<CompileResult.Failure>(engine.compile(cyclicTemplate))
    }

    @Test
    fun feedPreEvaluatorPreComputesAndEvictsLru() {
        val engine = KweaveEngine.Builder().build()
        val preEvaluator = KweaveFeedPreEvaluator(engine = engine, maxCapacity = 2)
        val tpl = """{"schemaVersion":1,"templateId":"feed_item","root":{"type":"text","text":"{{data.name}}"}}"""

        val count = preEvaluator.preEvaluate(
            listOf(
                FeedCardRequest("k1", tpl, """{"name":"Item 1"}"""),
                FeedCardRequest("k2", tpl, """{"name":"Item 2"}"""),
                FeedCardRequest("k1", tpl, """{"name":"Item 1"}"""), // duplicate skipped
            )
        )
        assertEquals(2, count)
        assertEquals(2, preEvaluator.size)

        // Touch k1 so k2 becomes eldest
        val peeked = assertIs<EvaluateResult.Rendered>(preEvaluator.peek("k1"))
        assertEquals("Item 1", (peeked.root as EvaluatedNode.Text).text)

        // Adding k3 evicts k2
        preEvaluator.preEvaluate(listOf(FeedCardRequest("k3", tpl, """{"name":"Item 3"}""")))
        assertNull(preEvaluator.peek("k2"))
        val consumed = assertIs<EvaluateResult.Rendered>(preEvaluator.consume("k3"))
        assertEquals("Item 3", (consumed.root as EvaluatedNode.Text).text)
        assertNull(preEvaluator.peek("k3"))
    }
}
