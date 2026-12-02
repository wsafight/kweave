package io.kweave.core.evaluator

import io.kweave.core.EvaluateResult
import io.kweave.core.KweaveEngine
import io.kweave.core.compiler.PipeCall
import io.kweave.core.contract.ImageNode
import io.kweave.core.registry.FixedOffsetDateFormatter
import io.kweave.core.registry.KweaveComponentRenderer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KweaveEvaluatorSemanticsTest {

    private fun engine(configure: KweaveEngine.Builder.() -> Unit = {}): KweaveEngine =
        KweaveEngine.Builder().apply(configure).build()

    private fun stub(type: String): KweaveComponentRenderer = object : KweaveComponentRenderer {
        override val type: String = type
    }

    @Test
    fun coalesceFallbackAppliesOnlyToNullAndMissingNotToFalsyValues() {
        val tpl = """
            {
              "templateId": "t",
              "root": {
                "type": "column",
                "children": [
                  { "type": "text", "text": "{{data.missing ?? 'FB'}}" },
                  { "type": "text", "text": "{{data.nul ?? 'FB'}}" },
                  { "type": "text", "text": "{{data.empty ?? 'FB'}}" },
                  { "type": "text", "text": "{{data.zero ?? 'FB'}}" },
                  { "type": "text", "text": "{{data.no ?? 'FB'}}" }
                ]
              }
            }
        """.trimIndent()
        val data = """{"nul":null,"empty":"","zero":0,"no":false}"""
        val rendered = assertIs<EvaluateResult.Rendered>(engine().evaluate(tpl, data))
        val col = assertIs<EvaluatedNode.Column>(rendered.root)
        assertEquals("FB", assertIs<EvaluatedNode.Text>(col.children[0]).text)
        assertEquals("FB", assertIs<EvaluatedNode.Text>(col.children[1]).text)
        // Empty string, 0 and false are real values and must NOT trigger the fallback
        assertEquals("", assertIs<EvaluatedNode.Text>(col.children[2]).text)
        assertEquals("0", assertIs<EvaluatedNode.Text>(col.children[3]).text)
        assertEquals("false", assertIs<EvaluatedNode.Text>(col.children[4]).text)
    }

    @Test
    fun pipesApplyAfterCoalesceFallbackSubstitution() {
        val tpl = """{"templateId":"t","root":{"type":"column","children":[
            { "type": "text", "text": "{{data.missing ?? '1500' | fenToYuan}}" }
        ]}}"""
        val rendered = assertIs<EvaluateResult.Rendered>(engine().evaluate(tpl, "{}"))
        val col = assertIs<EvaluatedNode.Column>(rendered.root)
        // The string fallback '1500' flows through the pipe chain and formats as 15 yuan
        assertEquals("15", assertIs<EvaluatedNode.Text>(col.children[0]).text)
    }

    @Test
    fun singleInterpolationPropsPreserveJsonTypesWhileMixedStringsBecomeText() {
        val tpl = """
            {
              "templateId": "t",
              "root": {
                "type": "coupon",
                "num": "{{data.n}}",
                "flag": "{{data.b}}",
                "list": "{{data.arr}}",
                "mixed": "v={{data.n}}",
                "missing": "{{data.nope}}"
              }
            }
        """.trimIndent()
        val data = """{"n":42,"b":true,"arr":[1,"x",false]}"""
        val eng = engine { registerComponent(stub("coupon")) }
        val rendered = assertIs<EvaluateResult.Rendered>(eng.evaluate(tpl, data))
        val sem = assertIs<EvaluatedNode.Semantic>(rendered.root)
        assertEquals(42L, sem.props["num"]?.jsonPrimitive?.longOrNull)
        assertEquals(true, sem.props["flag"]?.jsonPrimitive?.booleanOrNull)
        val arr = assertIs<JsonArray>(sem.props["list"])
        assertEquals(3, arr.size)
        assertEquals("v=42", sem.props["mixed"]?.jsonPrimitive?.content)
        // Missing single interpolation degrades to an empty string primitive
        assertEquals("", sem.props["missing"]?.jsonPrimitive?.content)
    }

    @Test
    fun repeatWithEmptyMissingOrNonArraySourceProducesNoChildren() {
        val tpl = """
            {
              "templateId": "t",
              "root": {
                "type": "scrollRow",
                "repeat": { "for": "{{data.items}}", "key": "{{item.id}}" },
                "itemTemplate": { "type": "text", "text": "{{item.id}}" }
              }
            }
        """.trimIndent()
        val eng = engine()
        for (data in listOf("""{"items":[]}""", "{}", """{"items":{"not":"array"}}""", """{"items":null}""")) {
            val rendered = assertIs<EvaluateResult.Rendered>(eng.evaluate(tpl, data))
            val row = assertIs<EvaluatedNode.ScrollRow>(rendered.root)
            assertEquals(0, row.children.size, "expected no children for data: $data")
        }
    }

    @Test
    fun repeatTruncatesAtTemplateMaxCountAndKeepsFirstItems() {
        val tpl = """
            {
              "templateId": "t",
              "root": {
                "type": "scrollRow",
                "repeat": { "for": "{{data.items}}", "key": "{{item.id}}", "maxCount": 2 },
                "itemTemplate": { "type": "text", "text": "{{item.id}}" }
              }
            }
        """.trimIndent()
        val data = """{"items":[{"id":"a"},{"id":"b"},{"id":"c"},{"id":"d"}]}"""
        val rendered = assertIs<EvaluateResult.Rendered>(engine().evaluate(tpl, data))
        val row = assertIs<EvaluatedNode.ScrollRow>(rendered.root)
        assertEquals(2, row.children.size)
        assertEquals("a", assertIs<EvaluatedNode.Text>(row.children[0]).text)
        assertEquals("b", assertIs<EvaluatedNode.Text>(row.children[1]).text)
    }

    @Test
    fun repeatWithBlankKeyFallsBackToPositionalKeys() {
        val tpl = """
            {
              "templateId": "t",
              "root": {
                "type": "scrollRow",
                "repeat": { "for": "{{data.items}}", "key": "  " },
                "itemTemplate": { "type": "text", "text": "{{item.id}}" }
              }
            }
        """.trimIndent()
        val data = """{"items":[{"id":"a"},{"id":"b"}]}"""
        val rendered = assertIs<EvaluateResult.Rendered>(engine().evaluate(tpl, data))
        val row = assertIs<EvaluatedNode.ScrollRow>(rendered.root)
        assertEquals(2, row.children.size)
        assertTrue(row.children[0].key.endsWith("#0"))
        assertTrue(row.children[1].key.endsWith("#1"))
    }

    @Test
    fun nestedRepeatResolvesOuterAndInnerAliasesThroughFrameChain() {
        val tpl = """
            {
              "templateId": "t",
              "root": {
                "type": "column",
                "repeat": { "for": "{{data.rows}}", "as": "row", "key": "{{row.id}}" },
                "itemTemplate": {
                  "type": "column",
                  "repeat": { "for": "{{row.cells}}", "as": "cell", "key": "{{cell.id}}" },
                  "itemTemplate": { "type": "text", "text": "{{row.id}}:{{cell.id}}" }
                }
              }
            }
        """.trimIndent()
        val data = """
            {
              "rows": [
                { "id": "r1", "cells": [ { "id": "c1" }, { "id": "c2" } ] },
                { "id": "r2", "cells": [ { "id": "c3" } ] }
              ]
            }
        """.trimIndent()
        val rendered = assertIs<EvaluateResult.Rendered>(engine().evaluate(tpl, data))
        val rootCol = assertIs<EvaluatedNode.Column>(rendered.root)
        assertEquals(2, rootCol.children.size)
        val row1 = assertIs<EvaluatedNode.Column>(rootCol.children[0])
        assertEquals(2, row1.children.size)
        assertEquals("r1:c1", assertIs<EvaluatedNode.Text>(row1.children[0]).text)
        assertEquals("r1:c2", assertIs<EvaluatedNode.Text>(row1.children[1]).text)
        val row2 = assertIs<EvaluatedNode.Column>(rootCol.children[1])
        assertEquals("r2:c3", assertIs<EvaluatedNode.Text>(row2.children[0]).text)
    }

    @Test
    fun invisibleItemsAreFilteredOutOfRepeatResults() {
        val tpl = """
            {
              "templateId": "t",
              "root": {
                "type": "scrollRow",
                "repeat": { "for": "{{data.items}}", "key": "{{item.id}}" },
                "itemTemplate": { "type": "text", "text": "{{item.id}}", "visible": "{{item.show}}" }
              }
            }
        """.trimIndent()
        val data = """{"items":[{"id":"a","show":true},{"id":"b","show":false},{"id":"c","show":true}]}"""
        val rendered = assertIs<EvaluateResult.Rendered>(engine().evaluate(tpl, data))
        val row = assertIs<EvaluatedNode.ScrollRow>(rendered.root)
        assertEquals(2, row.children.size)
        assertEquals("a", assertIs<EvaluatedNode.Text>(row.children[0]).text)
        assertEquals("c", assertIs<EvaluatedNode.Text>(row.children[1]).text)
    }

    @Test
    fun numberCompactEnglishLocaleBoundariesAndNegativeValues() {
        val pipes = PurePipes(FixedOffsetDateFormatter(), locale = KweaveLocale.EN)
        fun run(v: Long) = pipes.apply(JsonPrimitive(v), PipeCall("numberCompact"))?.jsonPrimitive?.content
        assertEquals("999", run(999))
        assertEquals("1K", run(1_000))
        assertEquals("999.9K", run(999_900))
        assertEquals("1M", run(1_000_000))
        assertEquals("2.5M", run(2_500_000))
        assertEquals("1B", run(1_000_000_000))
        assertEquals("-1.5K", run(-1_500))
    }

    @Test
    fun numberCompactFractionalInputsAndRoundingBoundaries() {
        val zh = PurePipes(FixedOffsetDateFormatter())
        fun run(v: Double) = zh.apply(JsonPrimitive(v), PipeCall("numberCompact"))?.jsonPrimitive?.content
        // Non-integral plain numbers pass through with decimal precision
        assertEquals("3.5", run(3.5))
        assertEquals("1.2万", run(12_345.0))
        // Rounding is half-up at the tenth boundary
        assertEquals("1万", run(10_499.0))
    }

    @Test
    fun datePipeNormalizesUnixSecondsAndHandlesNonNumericInput() {
        val pipes = PurePipes(FixedOffsetDateFormatter(offsetMinutes = 0))
        fun run(v: Any) = pipes.apply(
            when (v) {
                is Long -> JsonPrimitive(v)
                else -> JsonPrimitive(v.toString())
            },
            PipeCall("date", listOf("yyyy-MM-dd")),
        )?.jsonPrimitive?.content

        // Seconds magnitude (< 1e11) is normalized to millis: 2021-09-09 01:46:40 UTC
        assertEquals("2021-09-09", run(1_631_152_000L))
        // Values >= 1e11 are treated as millis: 1e11 ms == 1973-03-03 UTC
        assertEquals("1973-03-03", run(100_000_000_000L))
        // Non-numeric input passes through unchanged
        assertEquals("not-a-date", run("not-a-date"))
        // Default pattern when no args
        val defaulted = pipes.apply(JsonPrimitive(1_631_152_000L), PipeCall("date"))?.jsonPrimitive?.content
        assertEquals("2021-09-09", defaulted)
    }

    @Test
    fun truncateHandlesExactLengthAndNonStringValues() {
        val pipes = PurePipes(FixedOffsetDateFormatter())
        fun run(v: String, n: String) = pipes.apply(JsonPrimitive(v), PipeCall("truncate", listOf(n)))?.jsonPrimitive?.content
        assertEquals("abc", run("abc", "3")) // exact length: no ellipsis
        assertEquals("ab…", run("abc", "2"))
        // Numeric input is stringified then truncated
        assertEquals("123…", pipes.apply(JsonPrimitive(123456), PipeCall("truncate", listOf("3")))?.jsonPrimitive?.content)
    }

    @Test
    fun mixedTemplateStringWithMultipleInterpolationsAndMissingSegments() {
        val tpl = """{"templateId":"t","root":{"type":"column","children":[
            { "type": "text", "text": "Hello {{data.user.name ?? 'anon'}}, you have {{data.count}} items ({{data.missing}})" }
        ]}}"""
        val rendered = assertIs<EvaluateResult.Rendered>(
            engine().evaluate(tpl, """{"user":{},"count":3}""")
        )
        val col = assertIs<EvaluatedNode.Column>(rendered.root)
        assertEquals(
            "Hello anon, you have 3 items ()",
            assertIs<EvaluatedNode.Text>(col.children[0]).text,
        )
    }

    @Test
    fun visibleStaticFalseHidesNodeAndStaticTrueShowsIt() {
        val tpl = """{"templateId":"t","root":{"type":"column","children":[
            { "type": "text", "text": "gone", "visible": "{{false}}" },
            { "type": "text", "text": "here", "visible": "{{true}}" }
        ]}}"""
        val rendered = assertIs<EvaluateResult.Rendered>(engine().evaluate(tpl, "{}"))
        val col = assertIs<EvaluatedNode.Column>(rendered.root)
        assertEquals(1, col.children.size)
        assertEquals("here", assertIs<EvaluatedNode.Text>(col.children[0]).text)
    }

    @Test
    fun richTextSpansInterpolateAndPreserveStyles() {
        val tpl = """
            {
              "templateId": "t",
              "root": {
                "type": "richText",
                "spans": [
                  { "text": "仅剩 ", "textStyle": "body" },
                  { "text": "{{data.left}}", "textStyle": "emphasis", "color": "brand.primary", "strikethrough": true },
                  { "text": " 件" }
                ]
              }
            }
        """.trimIndent()
        val rendered = assertIs<EvaluateResult.Rendered>(engine().evaluate(tpl, """{"left":7}"""))
        val rich = assertIs<EvaluatedNode.RichText>(rendered.root)
        assertEquals(3, rich.spans.size)
        assertEquals("仅剩 ", rich.spans[0].text)
        assertEquals("7", rich.spans[1].text)
        assertEquals("emphasis", rich.spans[1].textStyle)
        assertEquals("brand.primary", rich.spans[1].color)
        assertTrue(rich.spans[1].strikethrough)
        assertEquals(" 件", rich.spans[2].text)
    }

    @Test
    fun progressValueIsCoercedIntoUnitRangeAndToleratesGarbage() {
        val tpl = """{"templateId":"t","root":{"type":"column","children":[
            { "type": "progress", "value": "{{data.p}}" }
        ]}}"""
        val eng = engine()
        fun progressOf(data: String): Float {
            val rendered = assertIs<EvaluateResult.Rendered>(eng.evaluate(tpl, data))
            val col = assertIs<EvaluatedNode.Column>(rendered.root)
            return assertIs<EvaluatedNode.Progress>(col.children[0]).value
        }
        assertEquals(1f, progressOf("""{"p":1.5}"""))
        assertEquals(0f, progressOf("""{"p":-0.5}"""))
        assertEquals(0.5f, progressOf("""{"p":0.5}"""))
        assertEquals(0f, progressOf("""{"p":"abc"}"""))
        assertEquals(0f, progressOf("{}"))
    }

    @Test
    fun imageAspectRatioDerivationAndInvalidDimensionFallbacks() {
        val eng = engine()
        fun imageOf(imageJson: String): EvaluatedNode.Image {
            val tpl = """{"templateId":"t","root":{"type":"column","children":[$imageJson]}}"""
            val rendered = assertIs<EvaluateResult.Rendered>(eng.evaluate(tpl, "{}"))
            return assertIs<EvaluatedNode.Image>(assertIs<EvaluatedNode.Column>(rendered.root).children[0])
        }
        // Explicit ratio wins
        assertEquals(2.0f, imageOf("""{"type":"image","src":"https://a.com/x.png","aspectRatio":2.0}""").aspectRatio)
        // Width+height pair suppresses the fallback ratio (intrinsic layout)
        assertNull(imageOf("""{"type":"image","src":"https://a.com/x.png","width":100,"height":50}""").aspectRatio)
        // Neither ratio nor dimensions: anti-layout-shift fallback kicks in
        assertEquals(
            ImageNode.DEFAULT_FALLBACK_ASPECT_RATIO,
            imageOf("""{"type":"image","src":"https://a.com/x.png"}""").aspectRatio,
        )
        // Invalid explicit ratio falls back the same way; invalid dims are dropped
        val degraded = imageOf("""{"type":"image","src":"https://a.com/x.png","aspectRatio":0,"width":-5,"height":0}""")
        assertEquals(ImageNode.DEFAULT_FALLBACK_ASPECT_RATIO, degraded.aspectRatio)
        assertNull(degraded.width)
        assertNull(degraded.height)
    }

    @Test
    fun navigateFallbackUrlIsInterpolatedAndStrippedWhenDisallowed() {
        val eng = engine()
        fun navigateOf(url: String, fallback: String?): EvaluatedAction.Navigate? {
            val fb = if (fallback != null) ""","fallbackUrl":"$fallback"""" else ""
            val tpl = """{"templateId":"t","root":{"type":"column","children":[
                { "type": "button", "text": "go", "action": { "type": "navigate", "url": "$url" $fb } }
            ]}}"""
            val rendered = assertIs<EvaluateResult.Rendered>(eng.evaluate(tpl, "{}"))
            val btn = assertIs<EvaluatedNode.Button>(assertIs<EvaluatedNode.Column>(rendered.root).children[0])
            return btn.action as? EvaluatedAction.Navigate
        }
        val withGoodFallback = navigateOf("https://a.com/x", "https://a.com/fb")
        assertEquals("https://a.com/fb", withGoodFallback?.fallbackUrl)
        // Disallowed fallback scheme is stripped while the main URL survives
        val withBadFallback = navigateOf("https://a.com/x", "javascript:alert(1)")
        assertEquals("https://a.com/x", withBadFallback?.url)
        assertNull(withBadFallback?.fallbackUrl)
    }

    @Test
    fun trackEventIdAndParamsAreInterpolated() {
        val tpl = """
            {
              "templateId": "t",
              "root": {
                "type": "button",
                "text": "buy",
                "track": {
                  "spm": "shop.card.{{data.pos}}",
                  "eventId": "click_{{data.pos}}",
                  "params": { "sku": "{{data.sku}}", "index": "{{data.pos}}" }
                }
              }
            }
        """.trimIndent()
        val rendered = assertIs<EvaluateResult.Rendered>(
            engine().evaluate(tpl, """{"pos":2,"sku":"sku-9"}""")
        )
        val btn = assertIs<EvaluatedNode.Button>(rendered.root)
        assertEquals("shop.card.2", btn.track?.spm)
        assertEquals("click_2", btn.track?.eventId)
        assertEquals("sku-9", btn.track?.params?.get("sku")?.jsonPrimitive?.content)
        // Single interpolation in params preserves the numeric type
        assertEquals(2L, btn.track?.params?.get("index")?.jsonPrimitive?.longOrNull)
    }

    @Test
    fun dispatchParamsSupportNestedObjectsAndArrays() {
        val tpl = """
            {
              "templateId": "t",
              "root": {
                "type": "button",
                "text": "claim",
                "action": {
                  "type": "dispatch",
                  "name": "claim_coupon",
                  "params": {
                    "meta": { "cid": "{{data.cid}}", "static": "yes" },
                    "ids": ["{{data.cid}}", "fixed", 42]
                  }
                }
              }
            }
        """.trimIndent()
        val rendered = assertIs<EvaluateResult.Rendered>(engine().evaluate(tpl, """{"cid":"c1"}"""))
        val btn = assertIs<EvaluatedNode.Button>(rendered.root)
        val dispatch = assertIs<EvaluatedAction.Dispatch>(btn.action)
        val meta = assertIs<kotlinx.serialization.json.JsonObject>(dispatch.params["meta"])
        assertEquals("c1", meta["cid"]?.jsonPrimitive?.content)
        assertEquals("yes", meta["static"]?.jsonPrimitive?.content)
        val ids = assertIs<JsonArray>(dispatch.params["ids"])
        assertEquals("c1", ids[0].jsonPrimitive.content)
        assertEquals("fixed", ids[1].jsonPrimitive.content)
        assertEquals(42L, ids[2].jsonPrimitive.longOrNull)
    }

    @Test
    fun semanticSlotsEvaluateToChildTreesAndOmitInvisibleSlots() {
        val tpl = """
            {
              "templateId": "t",
              "root": {
                "type": "coupon",
                "header": { "type": "text", "text": "{{data.title}}" },
                "footerNode": { "type": "text", "text": "hidden", "visible": "{{false}}" }
              }
            }
        """.trimIndent()
        val eng = engine { registerComponent(stub("coupon")) }
        val rendered = assertIs<EvaluateResult.Rendered>(eng.evaluate(tpl, """{"title":"券"}"""))
        val sem = assertIs<EvaluatedNode.Semantic>(rendered.root)
        assertEquals(setOf("header"), sem.slots.keys)
        val header = assertIs<EvaluatedNode.Text>(sem.slots["header"])
        assertEquals("券", header.text)
    }

    @Test
    fun staticChildrenAndRepeatedItemsCoexistInStableOrder() {
        val tpl = """
            {
              "templateId": "t",
              "root": {
                "type": "column",
                "repeat": { "for": "{{data.items}}", "key": "{{item}}" },
                "itemTemplate": { "type": "text", "text": "{{item}}" },
                "children": [
                  { "type": "text", "text": "static-tail" }
                ]
              }
            }
        """.trimIndent()
        val rendered = assertIs<EvaluateResult.Rendered>(
            engine().evaluate(tpl, """{"items":["r1","r2"]}""")
        )
        val col = assertIs<EvaluatedNode.Column>(rendered.root)
        // Repeated items first, then static children
        assertEquals(listOf("r1", "r2", "static-tail"), col.children.map { (it as EvaluatedNode.Text).text })
    }
}
