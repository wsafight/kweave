package io.kweave.core

import io.kweave.core.compiler.CompileResult
import io.kweave.core.contract.ImageNode
import io.kweave.core.contract.KweaveQuotas
import io.kweave.core.evaluator.EvaluatedAction
import io.kweave.core.evaluator.EvaluatedNode
import io.kweave.core.registry.KweaveComponentRenderer
import io.kweave.core.telemetry.KweaveTelemetry
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KweaveEngineTest {

    private class RecordingTelemetry : KweaveTelemetry {
        val cacheEvents = mutableListOf<Boolean>()
        val unknownNodes = mutableListOf<Pair<String, Boolean>>()
        val securityBlocks = mutableListOf<Pair<String, String>>()
        val quotaExceeded = mutableListOf<String>()
        val exprErrors = mutableListOf<String>()
        val degradedReasons = mutableListOf<String>()

        override fun onCacheLookup(templateId: String, templateHash: String, hit: Boolean) {
            cacheEvents.add(hit)
        }

        override fun onUnknownNode(templateId: String, nodeType: String, usedFallback: Boolean) {
            unknownNodes.add(nodeType to usedFallback)
        }

        override fun onSecurityBlocked(templateId: String, category: String, target: String) {
            securityBlocks.add(category to target)
        }

        override fun onQuotaExceeded(templateId: String?, quotaName: String, actual: Int, limit: Int) {
            quotaExceeded.add(quotaName)
        }

        override fun onExpressionError(templateId: String, expression: String, reason: String) {
            exprErrors.add(reason)
        }

        override fun onCardDegraded(templateId: String?, reason: String) {
            degradedReasons.add(reason)
        }
    }

    private fun stubRenderer(type: String): KweaveComponentRenderer = object : KweaveComponentRenderer {
        override val type: String = type
    }

    @Test
    fun endToEndPromoCardFromDocsSpec() {
        val telemetry = RecordingTelemetry()
        val engine = KweaveEngine.Builder()
            .clock { 1_764_500_000_000L } // 2025-11-30 19:06:40 UTC+8
            .registerComponent(stubRenderer("coupon"))
            .allowedSchemes(setOf("myapp", "https"))
            .allowedHosts(setOf("m.example.com"))
            .allowedDispatchNames(setOf("claim_coupon"))
            .telemetry(telemetry)
            .build()

        val templateJson = """
            {
              "schemaVersion": 1,
              "templateId": "promo_banner_card",
              "templateHash": "sha256:9f3a1c",
              "minEngineVersion": "0.1.0",
              "root": {
                "type": "column",
                "padding": "space.md",
                "gap": "space.sm",
                "bg": "surface.card",
                "radius": "radius.card",
                "maxWidth": 480,
                "children": [
                  {
                    "type": "image",
                    "src": "{{data.bannerUrl}}",
                    "aspectRatio": 2.4,
                    "radius": "radius.sm",
                    "accessibilityLabel": "{{data.bannerTitle}}"
                  },
                  {
                    "type": "text",
                    "text": "{{data.bannerTitle ?? '限时活动'}}",
                    "textStyle": "title",
                    "maxLines": 2,
                    "ellipsis": true
                  },
                  {
                    "type": "scrollRow",
                    "gap": "space.xs",
                    "visible": "{{data.coupons.length > 0}}",
                    "repeat": {
                      "for": "{{data.coupons}}",
                      "as": "item",
                      "key": "{{item.id}}",
                      "maxCount": 10
                    },
                    "itemTemplate": {
                      "type": "coupon",
                      "amount": "{{item.amountFen | fenToYuan}}",
                      "expireText": "{{item.expireAt | date('MM-dd')}} 到期",
                      "action": {
                        "type": "dispatch",
                        "name": "claim_coupon",
                        "params": { "couponId": "{{item.id}}" }
                      },
                      "track": {
                        "spm": "home.promo.coupon",
                        "params": { "couponId": "{{item.id}}" }
                      }
                    }
                  },
                  {
                    "type": "countdown_v2",
                    "deadline": "{{data.activityEndTime}}",
                    "visible": "{{data.activityEndTime > env.now}}",
                    "fallback": {
                      "type": "richText",
                      "spans": [
                        { "text": "活动倒计时：", "textStyle": "body" },
                        { "text": "{{data.activityEndTime | date('MM-dd HH:mm')}} 截止", "textStyle": "emphasis" }
                      ]
                    }
                  }
                ]
              }
            }
        """.trimIndent()

        val dataJson = """
            {
              "bannerUrl": "https://cdn.example.com/banner.png",
              "bannerTitle": null,
              "activityEndTime": 1764600000000,
              "coupons": [
                { "id": "c1", "amountFen": 1500, "expireAt": 1764600000000 },
                { "id": "c2", "amountFen": 550, "expireAt": 1764600000000 }
              ]
            }
        """.trimIndent()

        val result = engine.evaluate(
            templateJson = templateJson,
            dataJson = dataJson,
            templateId = "promo_banner_card",
            templateHash = "sha256:9f3a1c",
        )

        val rendered = assertIs<EvaluateResult.Rendered>(result)
        val root = assertIs<EvaluatedNode.Column>(rendered.root)
        assertEquals(4, root.children.size)

        // 1. Image with aspectRatio
        val img = assertIs<EvaluatedNode.Image>(root.children[0])
        assertEquals("https://cdn.example.com/banner.png", img.src)
        assertEquals(2.4f, img.aspectRatio)

        // 2. Text with ?? fallback
        val title = assertIs<EvaluatedNode.Text>(root.children[1])
        assertEquals("限时活动", title.text)

        // 3. ScrollRow with repeat & semantic coupon component
        val scrollRow = assertIs<EvaluatedNode.ScrollRow>(root.children[2])
        assertEquals(2, scrollRow.children.size)
        val c1 = assertIs<EvaluatedNode.Semantic>(scrollRow.children[0])
        assertEquals("coupon", c1.type)
        assertTrue(c1.key.contains("[c1]"))
        assertEquals("15", c1.props["amount"]?.jsonPrimitive?.content)
        val action1 = assertIs<EvaluatedAction.Dispatch>(c1.action)
        assertEquals("claim_coupon", action1.name)
        assertEquals("c1", action1.params["couponId"]?.jsonPrimitive?.content)
        assertEquals("home.promo.coupon", c1.track?.spm)

        val c2 = assertIs<EvaluatedNode.Semantic>(scrollRow.children[1])
        assertEquals("5.5", c2.props["amount"]?.jsonPrimitive?.content)

        // 4. Unknown countdown_v2 degrades to richText fallback
        val fallbackRich = assertIs<EvaluatedNode.RichText>(root.children[3])
        assertEquals(2, fallbackRich.spans.size)
        assertEquals("活动倒计时：", fallbackRich.spans[0].text)
        assertTrue(fallbackRich.spans[1].text.endsWith("截止"))
        assertEquals(listOf("countdown_v2" to true), telemetry.unknownNodes)

        // 5. Second evaluation hits LRU template cache
        val second = engine.evaluate(
            templateJson = templateJson,
            dataJson = dataJson,
            templateId = "promo_banner_card",
            templateHash = "sha256:9f3a1c",
        )
        assertIs<EvaluateResult.Rendered>(second)
        assertEquals(listOf(false, true), telemetry.cacheEvents)
    }

    @Test
    fun pureFormattingPipesWorkDeterministically() {
        val engine = KweaveEngine.Builder().build()
        val templateJson = """
            {
              "templateId": "pipes_test",
              "root": {
                "type": "column",
                "children": [
                  { "type": "text", "text": "{{data.price1 | fenToYuan}}" },
                  { "type": "text", "text": "{{data.price2 | fenToYuan}}" },
                  { "type": "text", "text": "{{data.views | numberCompact}}" },
                  { "type": "text", "text": "{{data.longTitle | truncate(5)}}" }
                ]
              }
            }
        """.trimIndent()
        val dataJson = """
            {
              "price1": 1990,
              "price2": 1995,
              "views": 12500,
              "longTitle": "这是一个非常长的运营标题"
            }
        """.trimIndent()

        val rendered = assertIs<EvaluateResult.Rendered>(engine.evaluate(templateJson, dataJson))
        val col = assertIs<EvaluatedNode.Column>(rendered.root)
        assertEquals("19.9", assertIs<EvaluatedNode.Text>(col.children[0]).text)
        assertEquals("19.95", assertIs<EvaluatedNode.Text>(col.children[1]).text)
        assertEquals("1.3万", assertIs<EvaluatedNode.Text>(col.children[2]).text)
        assertEquals("这是一个非…", assertIs<EvaluatedNode.Text>(col.children[3]).text)
    }

    @Test
    fun securityPolicyBlocksMaliciousUrlsAndDispatches() {
        val telemetry = RecordingTelemetry()
        val engine = KweaveEngine.Builder()
            .allowedSchemes(setOf("myapp", "https"))
            .allowedHosts(setOf("m.example.com"))
            .allowedImageHosts(setOf("cdn.example.com"))
            .allowedDispatchNames(setOf("safe_action"))
            .telemetry(telemetry)
            .build()

        val templateJson = """
            {
              "templateId": "security_test",
              "root": {
                "type": "column",
                "children": [
                  {
                    "type": "image",
                    "src": "http://evil.com/x.png"
                  },
                  {
                    "type": "image",
                    "src": "https://cdn.example.com/ok.png"
                  },
                  {
                    "type": "button",
                    "text": "Bad Nav",
                    "action": { "type": "navigate", "url": "javascript:alert(1)" }
                  },
                  {
                    "type": "button",
                    "text": "Good Nav",
                    "action": { "type": "navigate", "url": "myapp://promo/123" }
                  },
                  {
                    "type": "button",
                    "text": "Bad Dispatch",
                    "action": { "type": "dispatch", "name": "steal_token" }
                  }
                ]
              }
            }
        """.trimIndent()

        val rendered = assertIs<EvaluateResult.Rendered>(engine.evaluate(templateJson, "{}"))
        val col = assertIs<EvaluatedNode.Column>(rendered.root)
        // First image (http://evil.com) is blocked and removed
        assertEquals(4, col.children.size)

        // Second image allowed, and gets default anti-layout-shift aspectRatio
        val okImg = assertIs<EvaluatedNode.Image>(col.children[0])
        assertEquals(ImageNode.DEFAULT_FALLBACK_ASPECT_RATIO, okImg.aspectRatio)

        // Bad Nav action stripped
        assertNull(assertIs<EvaluatedNode.Button>(col.children[1]).action)
        // Good Nav action kept
        assertIs<EvaluatedAction.Navigate>(assertIs<EvaluatedNode.Button>(col.children[2]).action)
        // Bad Dispatch action stripped
        assertNull(assertIs<EvaluatedNode.Button>(col.children[3]).action)

        assertTrue(telemetry.securityBlocks.any { it.first == "image.src" })
        assertTrue(telemetry.securityBlocks.any { it.first == "navigate.url" })
        assertTrue(telemetry.securityBlocks.any { it.first == "dispatch.name" })
    }

    @Test
    fun quotasAndMalformedExpressionsDegradeSafely() {
        val telemetry = RecordingTelemetry()
        val engine = KweaveEngine.Builder()
            .quotas(KweaveQuotas(maxPayloadBytes = 512, maxTreeDepth = 2, maxRepeatCount = 3))
            .telemetry(telemetry)
            .build()

        // 1. Oversized payload degrades cleanly
        val hugePayload = "{" + " ".repeat(600) + "}"
        assertIs<CompileResult.Failure>(engine.compile(hugePayload))
        assertTrue("maxPayloadBytes" in telemetry.quotaExceeded)

        // 2. Tree depth > 2 degrades cleanly
        val deepTree = """
            {
              "templateId": "deep",
              "root": {
                "type": "column",
                "children": [{
                  "type": "column",
                  "children": [{ "type": "text", "text": "too deep" }]
                }]
              }
            }
        """.trimIndent()
        assertIs<CompileResult.Failure>(engine.compile(deepTree))
        assertTrue("maxTreeDepth" in telemetry.quotaExceeded)

        // 3. Invalid visible expression evaluates safely to false (hides node)
        val badExprTpl = """
            {
              "templateId": "bad_expr",
              "root": {
                "type": "column",
                "children": [
                  { "type": "text", "text": "hidden", "visible": "{{data.a + data.b > 1}}" },
                  { "type": "text", "text": "shown", "visible": "{{!data.flag && (data.count >= 2)}}" }
                ]
              }
            }
        """.trimIndent()
        val rendered = assertIs<EvaluateResult.Rendered>(
            engine.evaluate(badExprTpl, """{"flag": false, "count": 2}""")
        )
        val col = assertIs<EvaluatedNode.Column>(rendered.root)
        assertEquals(1, col.children.size)
        assertEquals("shown", assertIs<EvaluatedNode.Text>(col.children[0]).text)
        assertTrue(telemetry.exprErrors.isNotEmpty())
    }

    @Test
    fun capabilityHeadersAreDeterministic() {
        val engine = KweaveEngine.Builder()
            .engineVersion("1.2.0")
            .registerComponent(stubRenderer("coupon"))
            .registerComponent(stubRenderer("countdown"))
            .build()

        val headers = engine.capabilityHeaders()
        assertEquals("1", headers["X-Kweave-Schema"])
        assertEquals("1.2.0", headers["X-Kweave-Engine"])
        assertNotNull(headers["X-Kweave-Cap"])
        assertEquals(8, headers["X-Kweave-Cap"]?.length)
    }
}
