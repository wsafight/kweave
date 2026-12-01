package io.kweave.components

import io.kweave.core.EvaluateResult
import io.kweave.core.KweaveEngine
import io.kweave.core.evaluator.EvaluatedNode
import io.kweave.core.schema.KweaveSchemaExporter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class KweaveBuiltinComponentsTest {

    @Test
    fun countdownDurationFormatsCorrectly() {
        assertEquals("00:00:00", KweaveCountdownView.formatDuration(0L))
        assertEquals("00:00:00", KweaveCountdownView.formatDuration(-500L))
        assertEquals("01:02:03", KweaveCountdownView.formatDuration((3600L + 120L + 3L) * 1000L))
    }

    @Test
    fun builtinComponentsRegisterAndExportSchemasCleanly() {
        val engine = KweaveEngine.Builder()
            .registerBuiltinComponents(clock = { 1_000L })
            .build()

        assertTrue(engine.componentRegistry.contains("coupon"))
        assertTrue(engine.componentRegistry.contains("countdown"))
        assertTrue(engine.componentRegistry.contains("banner"))

        val tpl = """
            {
              "templateId": "biz_sample",
              "root": {
                "type": "column",
                "children": [
                  { "type": "banner", "imageUrl": "https://cdn.example.com/a.png", "badgeText": "NEW" },
                  { "type": "countdown", "deadline": 1764600000000 }
                ]
              }
            }
        """.trimIndent()
        val rendered = assertIs<EvaluateResult.Rendered>(engine.evaluate(tpl, "{}"))
        val col = assertIs<EvaluatedNode.Column>(rendered.root)
        assertEquals(2, col.children.size)
        assertEquals("banner", assertIs<EvaluatedNode.Semantic>(col.children[0]).type)
        assertEquals("countdown", assertIs<EvaluatedNode.Semantic>(col.children[1]).type)

        val schemaStr = KweaveSchemaExporter().exportJsonString(
            semanticSchemas = KweaveBuiltinComponents.schemas(),
            registry = engine.componentRegistry,
        )
        assertTrue(schemaStr.contains("\"coupon\""))
        assertTrue(schemaStr.contains("\"countdown\""))
        assertTrue(schemaStr.contains("\"banner\""))
        assertTrue(schemaStr.contains("\"collapsible\""))
        assertTrue(schemaStr.contains("\"skeleton\""))
    }

    @Test
    fun collapsibleEvaluatesNestedContentSubtreeViaSlotsWithParentContext() {
        val engine = KweaveEngine.Builder()
            .registerBuiltinComponents()
            .allowedSchemes(setOf("myapp"))
            .build()

        val tpl = """
            {
              "templateId": "vip_collapsible",
              "root": {
                "type": "collapsible",
                "title": "展开查看 {{data.count}} 张隐藏优惠券",
                "collapsedTitle": "收起优惠券",
                "content": {
                  "type": "column",
                  "children": [
                    { "type": "text", "text": "满 100 减 {{data.discount}}", "visible": "{{user.vip == true}}" },
                    { "type": "button", "text": "立即开通 VIP", "action": { "type": "navigate", "url": "myapp://vip/pay" } }
                  ]
                }
              }
            }
        """.trimIndent()

        val rendered = assertIs<EvaluateResult.Rendered>(
            engine.evaluate(tpl, """{"count":3,"discount":20}""", userJson = """{"vip":true}""")
        )
        val semantic = assertIs<EvaluatedNode.Semantic>(rendered.root)
        assertEquals("collapsible", semantic.type)

        // Slot is pre-evaluated in the exact same DataContext (data + user + env) without re-parsing!
        val contentRoot = assertIs<EvaluatedNode.Column>(semantic.slots["content"])
        assertEquals(2, contentRoot.children.size)
        assertEquals("满 100 减 20", assertIs<EvaluatedNode.Text>(contentRoot.children[0]).text)
        assertEquals("立即开通 VIP", assertIs<EvaluatedNode.Button>(contentRoot.children[1]).text)

        // When user.vip == false, the visible expression inside content slot hides the first child!
        val nonVipRendered = assertIs<EvaluateResult.Rendered>(
            engine.evaluate(tpl, """{"count":3,"discount":20}""", userJson = """{"vip":false}""")
        )
        val nonVipContent = assertIs<EvaluatedNode.Column>(assertIs<EvaluatedNode.Semantic>(nonVipRendered.root).slots["content"])
        assertEquals(1, nonVipContent.children.size)
        assertEquals("立即开通 VIP", assertIs<EvaluatedNode.Button>(nonVipContent.children[0]).text)
    }
}
