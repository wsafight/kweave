package io.kweave.sample

import io.kweave.components.registerBuiltinComponents
import io.kweave.core.EvaluateResult
import io.kweave.core.KweaveEngine
import io.kweave.core.evaluator.EvaluatedAction
import io.kweave.core.evaluator.EvaluatedNode
import io.kweave.core.registry.KweaveClock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class KweaveFeedSampleCoverageTest {

    private fun sampleEngine(): KweaveEngine = KweaveEngine.Builder()
        .clock(KweaveClock { 1_700_000_000_000L })
        .registerBuiltinComponents(KweaveClock { 1_700_000_000_000L })
        .allowedSchemes(setOf("https", "myapp"))
        .allowedHosts(setOf("m.example.com"))
        .allowedDispatchNames(setOf("claim_coupon"))
        .build()

    private fun collectSemantics(node: EvaluatedNode, out: MutableList<EvaluatedNode.Semantic> = mutableListOf()): List<EvaluatedNode.Semantic> {
        if (node is EvaluatedNode.Semantic) out.add(node)
        val children = when (node) {
            is EvaluatedNode.Column -> node.children
            is EvaluatedNode.Row -> node.children
            is EvaluatedNode.Stack -> node.children
            is EvaluatedNode.ScrollRow -> node.children
            is EvaluatedNode.Carousel -> node.children
            is EvaluatedNode.Grid -> node.children
            else -> emptyList()
        }
        for (child in children) collectSemantics(child, out)
        return out
    }

    private fun evaluateSample(dataJson: String): EvaluatedNode.Column {
        val rendered = assertIs<EvaluateResult.Rendered>(
            sampleEngine().evaluate(
                templateJson = KweaveFeedSample.buildPromoTemplateJson(),
                dataJson = dataJson,
                templateId = "sample_promo_card",
                templateHash = "v1",
            )
        )
        return assertIs<EvaluatedNode.Column>(rendered.root)
    }

    @Test
    fun promoTemplateJsonContainsAllTemplateContractPieces() {
        val json = KweaveFeedSample.buildPromoTemplateJson()
        val parsed = Json.parseToJsonElement(json).jsonObject
        assertEquals("sample_promo_card", parsed["templateId"]?.jsonPrimitive?.content)
        assertEquals("v1", parsed["templateHash"]?.jsonPrimitive?.content)
        assertNotNull(parsed["root"])
        // Key contract pieces survive DSL serialization
        assertTrue("coupon" in json)
        assertTrue("claim_coupon" in json)
        assertTrue("numberCompact" in json)
        assertTrue("fenToYuan" in json)
        assertTrue("feed.promo_card" in json)
        assertTrue("https://m.example.com/promo" in json)
    }

    @Test
    fun promoTemplateEvaluatesIntoExpectedNodeStructure() {
        val data = """
            {
              "title": "超级品牌日",
              "sold": 25400,
              "coupons": [
                { "id": "cp1", "amountFen": 1500, "title": "满99减15", "claimed": false },
                { "id": "cp2", "amountFen": 3000, "title": "满199减30", "claimed": true }
              ]
            }
        """.trimIndent()
        val root = evaluateSample(data)
        assertEquals(3, root.children.size)

        // Row 1: title + sold badge
        val row = assertIs<EvaluatedNode.Row>(root.children[0])
        val titleText = assertIs<EvaluatedNode.Text>(row.children[0])
        assertEquals("超级品牌日", titleText.text)
        val badge = assertIs<EvaluatedNode.Badge>(row.children[1])
        assertEquals("2.5万 已购", badge.text)

        // Row 2: coupons as semantic components with typed props
        val semantics = collectSemantics(root)
        assertEquals(2, semantics.size)
        assertEquals("coupon", semantics[0].type)
        assertEquals("15", semantics[0].props["amount"]?.jsonPrimitive?.content)
        assertEquals("满99减15", semantics[0].props["title"]?.jsonPrimitive?.content)
        assertEquals(false, semantics[0].props["claimed"]?.jsonPrimitive?.content?.toBooleanStrictOrNull())
        assertEquals("30", semantics[1].props["amount"]?.jsonPrimitive?.content)
        val dispatch = assertIs<EvaluatedAction.Dispatch>(semantics[0].action)
        assertEquals("claim_coupon", dispatch.name)
        assertEquals("cp1", dispatch.params["id"]?.jsonPrimitive?.content)
        // Stable item keys embed the coupon id
        assertTrue(semantics[0].key.contains("[cp1]"))
        assertTrue(semantics[1].key.contains("[cp2]"))

        // Row 3: CTA button with navigate action and track
        val cta = assertIs<EvaluatedNode.Button>(root.children[2])
        assertEquals("立即前往会场", cta.text)
        val nav = assertIs<EvaluatedAction.Navigate>(cta.action)
        assertEquals("https://m.example.com/promo", nav.url)
        assertEquals("feed.promo_card.cta", cta.track?.spm)
        assertEquals("feed.promo_card", root.track?.spm)
    }

    @Test
    fun missingTitleFallsBackToDefaultCopy() {
        val data = """{"sold": 100, "coupons": []}"""
        val root = evaluateSample(data)
        val row = assertIs<EvaluatedNode.Row>(root.children[0])
        assertEquals("限时特惠", assertIs<EvaluatedNode.Text>(row.children[0]).text)
    }

    @Test
    fun emptyAndMissingCouponListYieldsNoCouponNodes() {
        for (data in listOf("""{"title":"t","sold":1,"coupons":[]}""", """{"title":"t","sold":1}""")) {
            val root = evaluateSample(data)
            assertEquals(0, collectSemantics(root).size, "expected no coupons for data: $data")
        }
    }

    @Test
    fun couponsAreTruncatedAtRepeatMaxCountSix() {
        val coupons = (1..8).joinToString(",") { """{ "id": "cp$it", "amountFen": 100, "title": "t$it", "claimed": false }""" }
        val data = """{"title":"t","sold":1,"coupons":[$coupons]}"""
        val root = evaluateSample(data)
        val semantics = collectSemantics(root)
        assertEquals(6, semantics.size)
        // The 6th coupon (cp6, 100 fen -> "1") is kept; cp7/cp8 are truncated away
        assertEquals("1", semantics.last().props["amount"]?.jsonPrimitive?.content)
        assertTrue(semantics.last().key.contains("[cp6]"))
    }

    @Test
    fun couponAmountsAreFormattedFromFenToYuanPerItem() {
        val data = """
            {
              "title": "t", "sold": 0,
              "coupons": [
                { "id": "a", "amountFen": 99, "title": "t", "claimed": false },
                { "id": "b", "amountFen": 10000, "title": "t", "claimed": false }
              ]
            }
        """.trimIndent()
        val semantics = collectSemantics(evaluateSample(data))
        assertEquals("0.99", semantics[0].props["amount"]?.jsonPrimitive?.content)
        assertEquals("100", semantics[1].props["amount"]?.jsonPrimitive?.content)
    }

    @Test
    fun bundledFallbackTemplateIsStaticAndEvaluatesWithoutData() {
        val json = KweaveFeedSample.buildBundledFallbackTemplateJson()
        assertTrue("精彩活动加载中" in json)
        val rendered = assertIs<EvaluateResult.Rendered>(
            sampleEngine().evaluate(json, "{}")
        )
        val root = assertIs<EvaluatedNode.Column>(rendered.root)
        assertEquals(1, root.children.size)
        val text = assertIs<EvaluatedNode.Text>(root.children[0])
        assertEquals("精彩活动加载中，敬请期待", text.text)
    }

    @Test
    fun endToEndTreeDumpsExposeCouponAndFallbackDetails() {
        val summary = KweaveFeedSample.runEndToEnd()
        // Primary dump carries evaluated coupon ids and the CTA
        assertTrue("cp1" in summary.primaryTreeDump)
        assertTrue("cp2" in summary.primaryTreeDump)
        assertTrue("立即前往会场" in summary.primaryTreeDump)
        // Bundled fallback dump renders its static copy
        assertTrue("精彩活动加载中，敬请期待" in summary.fallbackTreeDump)
        // Debounced double-tap yields exactly one navigation
        assertEquals(1, summary.navigatedUrls.size)
        // Exposure dedup: exactly one expose event for the root card
        assertEquals(listOf("feed.promo_card"), summary.exposedEvents)
    }

    @Test
    fun sampleTemplateIsStableAcrossRepeatedBuilds() {
        assertEquals(KweaveFeedSample.buildPromoTemplateJson(), KweaveFeedSample.buildPromoTemplateJson())
        assertEquals(
            KweaveFeedSample.buildBundledFallbackTemplateJson(),
            KweaveFeedSample.buildBundledFallbackTemplateJson(),
        )
    }

    @Test
    fun repeatedEvaluationKeepsHotPathDeterministic() {
        val data = """{"title":"t","sold":1,"coupons":[{"id":"x","amountFen":500,"title":"c","claimed":false}]}"""
        val first = evaluateSample(data)
        val second = evaluateSample(data)
        assertEquals(first.children.size, second.children.size)
        assertEquals(
            collectSemantics(first).first().props["amount"]?.jsonPrimitive?.content,
            collectSemantics(second).first().props["amount"]?.jsonPrimitive?.content,
        )
        assertEquals("5", collectSemantics(second).first().props["amount"]?.jsonPrimitive?.content)
    }
}
