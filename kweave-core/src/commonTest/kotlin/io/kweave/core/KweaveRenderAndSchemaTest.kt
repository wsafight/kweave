package io.kweave.core

import io.kweave.core.evaluator.EvaluatedNode
import io.kweave.core.evaluator.EvaluatedTrack
import io.kweave.core.registry.KweaveActionHandler
import io.kweave.core.registry.KweaveTrackHandler
import io.kweave.core.render.ExposureTracker
import io.kweave.core.render.KweavePrimitiveAdapter
import io.kweave.core.render.KweaveRenderContext
import io.kweave.core.render.KweaveSemanticViewRenderer
import io.kweave.core.render.KweaveTreeRenderer
import io.kweave.core.schema.KweaveSchemaExporter
import io.kweave.core.schema.KweaveSemanticSchema
import io.kweave.core.theme.KweaveTheme
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class KweaveRenderAndSchemaTest {

    @Test
    fun exposureTrackerEnforcesVisibleRatioDwellTimeAndDeduplication() {
        var nowMs = 1_000L
        val exposed = mutableListOf<String>()
        val tracker = ExposureTracker(
            clock = { nowMs },
            trackHandler = object : KweaveTrackHandler {
                override fun onClick(spm: String, eventId: String?, params: JsonObject) {}
                override fun onExpose(spm: String, eventId: String?, params: JsonObject) {
                    exposed.add(spm)
                }
            },
        )
        val track = EvaluatedTrack(spm = "home.promo.banner", eventId = null, params = JsonObject(emptyMap()))

        // Visible ratio below 50% -> ignored
        tracker.onVisibilityChanged("root/0", track, 0.49f)
        nowMs += 500L
        tracker.flushPending()
        assertTrue(exposed.isEmpty())

        // Visible >= 50%, but drops below 50% before 300ms -> cancelled
        tracker.onVisibilityChanged("root/0", track, 0.8f)
        nowMs += 200L
        tracker.onVisibilityChanged("root/0", track, 0.2f)
        nowMs += 500L
        tracker.flushPending()
        assertTrue(exposed.isEmpty())

        // Visible >= 50% for >= 300ms -> reported once
        tracker.onVisibilityChanged("root/0", track, 0.75f)
        nowMs += 300L
        tracker.flushPending()
        assertEquals(listOf("home.promo.banner"), exposed)

        // Repeated visibility callbacks in same lifecycle are deduplicated
        nowMs += 1_000L
        tracker.onVisibilityChanged("root/0", track, 1.0f)
        tracker.flushPending()
        assertEquals(1, exposed.size)

        // Reset allows re-reporting on next card/feed lifecycle
        tracker.reset()
        tracker.onVisibilityChanged("root/0", track, 0.6f)
        nowMs += 350L
        tracker.flushPending()
        assertEquals(2, exposed.size)
    }

    @Test
    fun treeRendererDelegatesPrimitivesSemanticsClicksAndExposures() {
        val clickedSpms = mutableListOf<String>()
        val dispatched = mutableListOf<String>()

        val couponRenderer = object : KweaveSemanticViewRenderer<String> {
            override val type: String = "coupon"
            override fun render(node: EvaluatedNode.Semantic, context: KweaveRenderContext): String {
                context.handleClick(node)
                return "Coupon(${node.props["amount"]?.jsonPrimitive?.content})"
            }
        }

        val engine = KweaveEngine.Builder()
            .registerComponent(couponRenderer)
            .allowedDispatchNames(setOf("claim_coupon"))
            .build()

        val template = """
            {
              "templateId": "render_test",
              "root": {
                "type": "column",
                "children": [
                  { "type": "text", "text": "Hello {{data.name}}" },
                  {
                    "type": "coupon",
                    "amount": "{{data.fen | fenToYuan}}",
                    "action": { "type": "dispatch", "name": "claim_coupon" },
                    "track": { "spm": "promo.coupon.click" }
                  }
                ]
              }
            }
        """.trimIndent()

        val evaluated = assertIs<EvaluateResult.Rendered>(
            engine.evaluate(template, """{"name":"Kweave","fen":2500}""")
        )

        val adapter = object : KweavePrimitiveAdapter<String> {
            override fun renderColumn(node: EvaluatedNode.Column, children: List<String>, ctx: KweaveRenderContext) =
                "Column[${children.joinToString(",")}]"
            override fun renderRow(node: EvaluatedNode.Row, children: List<String>, ctx: KweaveRenderContext) = ""
            override fun renderStack(node: EvaluatedNode.Stack, children: List<String>, ctx: KweaveRenderContext) = ""
            override fun renderScrollRow(node: EvaluatedNode.ScrollRow, children: List<String>, ctx: KweaveRenderContext) = ""
            override fun renderCarousel(node: EvaluatedNode.Carousel, children: List<String>, ctx: KweaveRenderContext) = ""
            override fun renderGrid(node: EvaluatedNode.Grid, children: List<String>, ctx: KweaveRenderContext) = ""
            override fun renderImage(node: EvaluatedNode.Image, ctx: KweaveRenderContext) = ""
            override fun renderText(node: EvaluatedNode.Text, ctx: KweaveRenderContext) = "Text(${node.text})"
            override fun renderRichText(node: EvaluatedNode.RichText, ctx: KweaveRenderContext) = ""
            override fun renderButton(node: EvaluatedNode.Button, ctx: KweaveRenderContext) = ""
            override fun renderBadge(node: EvaluatedNode.Badge, ctx: KweaveRenderContext) = ""
            override fun renderProgress(node: EvaluatedNode.Progress, ctx: KweaveRenderContext) = ""
            override fun renderDivider(node: EvaluatedNode.Divider, ctx: KweaveRenderContext) = ""
            override fun renderSpacer(node: EvaluatedNode.Spacer, ctx: KweaveRenderContext) = ""
            override fun renderEmpty(key: String, ctx: KweaveRenderContext) = "Empty"
        }

        val trackHandler = object : KweaveTrackHandler {
            override fun onClick(spm: String, eventId: String?, params: JsonObject) {
                clickedSpms.add(spm)
            }
            override fun onExpose(spm: String, eventId: String?, params: JsonObject) {}
        }
        val actionHandler = object : KweaveActionHandler {
            override fun onNavigate(url: String, fallbackUrl: String?) {}
            override fun onDispatch(name: String, params: JsonObject) {
                dispatched.add(name)
            }
        }

        val ctx = KweaveRenderContext(
            engine = engine,
            theme = KweaveTheme.Light,
            actionHandler = actionHandler,
            trackHandler = trackHandler,
            exposureTracker = ExposureTracker(clock = { 0L }, trackHandler = trackHandler),
        )

        val output = KweaveTreeRenderer(adapter).render(evaluated.root, ctx)
        assertEquals("Column[Text(Hello Kweave),Coupon(25)]", output)
        assertEquals(listOf("promo.coupon.click"), clickedSpms)
        assertEquals(listOf("claim_coupon"), dispatched)
    }

    @Test
    fun schemaExporterIncludesAllPrimitivesTokensAndMergedSemantics() {
        val exporter = KweaveSchemaExporter(theme = KweaveTheme.Light)
        val schema = exporter.exportJsonObject(
            semanticSchemas = listOf(
                KweaveSemanticSchema(
                    type = "coupon",
                    description = "Marketing coupon card",
                    requiredProps = listOf("amount"),
                    properties = mapOf("amount" to "string", "claimed" to "boolean"),
                )
            )
        )

        assertEquals("https://json-schema.org/draft/2020-12/schema", schema["\$schema"]?.jsonPrimitive?.content)
        val defs = schema["\$defs"]!!.jsonObject
        val oneOf = defs["KweaveNode"]!!.jsonObject["oneOf"]!!.jsonArray
        // 14 frozen primitives + 1 registered semantic component = 15
        assertEquals(15, oneOf.size)

        val colorTokens = defs["ColorToken"]!!.jsonObject["enum"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertTrue("surface.card" in colorTokens)
        assertTrue("brand.primary" in colorTokens)

        val jsonStr = exporter.exportJsonString()
        assertTrue(jsonStr.contains("\"aspectRatio\""))
        assertTrue(jsonStr.contains("\"KweaveTemplate\""))
    }
}
