package io.kweave.core

import io.kweave.core.debug.KweaveInspector
import io.kweave.core.registry.KweaveClock
import io.kweave.core.registry.KweaveComponentRenderer
import io.kweave.core.schema.KweaveSchemaCompatibilityChecker
import io.kweave.core.schema.KweaveSchemaExporter
import io.kweave.core.schema.KweaveSemanticSchema
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KweaveGoldenSnapshotTest {

    @Test
    fun goldenMarketingCardTreeDumpRemainsDeterministic() {
        val engine = KweaveEngine.Builder()
            .clock(KweaveClock { 1_700_000_000_000L })
            .allowedSchemes(setOf("https", "myapp"))
            .allowedHosts(setOf("m.example.com"))
            .allowedImageHosts(setOf("cdn.example.com"))
            .allowedDispatchNames(setOf("claim_coupon"))
            .failClosed(true)
            .registerComponent(object : KweaveComponentRenderer {
                override val type: String = "coupon"
            })
            .build()

        val template = """
            {
              "schemaVersion": 1,
              "templateId": "golden_marketing_card",
              "root": {
                "type": "column",
                "padding": "space.md",
                "gap": "space.sm",
                "bg": "surface.card",
                "radius": "radius.card",
                "children": [
                  {
                    "type": "stack",
                    "children": [
                      {
                        "type": "image",
                        "src": "{{data.heroUrl}}",
                        "aspectRatio": 2.5,
                        "action": { "type": "navigate", "url": "https://m.example.com/promo" },
                        "track": { "spm": "home.hero" }
                      },
                      {
                        "type": "badge",
                        "text": "VIP",
                        "align": "topEnd",
                        "visible": "{{user.isVip}}"
                      }
                    ]
                  },
                  {
                    "type": "row",
                    "gap": "space.xs",
                    "children": [
                      { "type": "text", "text": "{{data.title ?? '限时特惠'}}" },
                      { "type": "spacer", "size": "space.sm" },
                      { "type": "richText", "spans": [{ "text": "¥{{data.priceFen | fenToYuan}}" }, { "text": " 起" }] }
                    ]
                  },
                  { "type": "divider" },
                  { "type": "progress", "value": "{{data.progress}}" },
                  {
                    "type": "scrollRow",
                    "repeat": { "for": "{{data.coupons}}", "as": "c", "key": "{{c.id}}" },
                    "itemTemplate": {
                      "type": "coupon",
                      "amount": "{{c.amountFen | fenToYuan}}",
                      "action": { "type": "dispatch", "name": "claim_coupon", "params": { "id": "{{c.id}}" } }
                    }
                  },
                  {
                    "type": "unknownFutureWidget",
                    "fallback": {
                      "type": "button",
                      "text": "立即查看",
                      "action": { "type": "navigate", "url": "myapp://promo/list" }
                    }
                  },
                  {
                    "type": "image",
                    "src": "https://evil.invalid/xss.png",
                    "aspectRatio": 1.0,
                    "fallback": { "type": "text", "text": "blocked_image_fallback" }
                  }
                ]
              }
            }
        """.trimIndent()

        val data = """
            {
              "heroUrl": "https://cdn.example.com/hero.png",
              "title": "超级会员日",
              "priceFen": 1990,
              "progress": "0.75",
              "coupons": [
                { "id": "cp1", "amountFen": 500 },
                { "id": "cp2", "amountFen": 1050 }
              ]
            }
        """.trimIndent()

        val user = """{ "isVip": true }"""

        val snapshot = KweaveInspector.inspect(engine.evaluate(template, data, user))
        assertEquals("RENDERED", snapshot.status)
        assertEquals(15, snapshot.nodeCount)

        val expectedGolden = """
            column [key=root]
              stack [key=root/0]
                image [key=root/0/0] src="https://cdn.example.com/hero.png" action=Navigate(url=https://m.example.com/promo, fallbackUrl=null) spm=home.hero
                badge [key=root/0/1] text="VIP"
              row [key=root/1]
                text [key=root/1/0] text="超级会员日"
                spacer [key=root/1/1]
                richText [key=root/1/2] spans=2
              divider [key=root/2]
              progress [key=root/3] value=0.75
              scrollRow [key=root/4]
                coupon [key=root/4[cp1]] props={"amount":"5"} action=Dispatch(name=claim_coupon, params={"id":"cp1"})
                coupon [key=root/4[cp2]] props={"amount":"10.5"} action=Dispatch(name=claim_coupon, params={"id":"cp2"})
              button [key=root/5:fallback] text="立即查看" action=Navigate(url=myapp://promo/list, fallbackUrl=null)
              text [key=root/6:fallback] text="blocked_image_fallback"
        """.trimIndent()

        assertEquals(expectedGolden, snapshot.treeDump)
    }

    @Test
    fun schemaCompatibilityCheckerDetectsBreakingChangesAndAllowsAdditiveChanges() {
        val exporter = KweaveSchemaExporter()
        val couponSchema = KweaveSemanticSchema(
            type = "coupon",
            requiredProps = listOf("amount"),
            properties = mapOf("amount" to "string", "title" to "string"),
        )
        val baseline = exporter.exportJsonObject(semanticSchemas = listOf(couponSchema))

        // Additive change (new optional property + new semantic component) -> 0 breaking changes
        val additiveCandidate = exporter.exportJsonObject(
            semanticSchemas = listOf(
                couponSchema.copy(properties = couponSchema.properties + ("subtitle" to "string")),
                KweaveSemanticSchema(type = "newWidget", properties = mapOf("label" to "string")),
            )
        )
        assertTrue(KweaveSchemaCompatibilityChecker.check(baseline, additiveCandidate).isEmpty())

        // Breaking change 1: removed semantic component
        val removedNodeCandidate = exporter.exportJsonObject(semanticSchemas = emptyList())
        val removedNodeIssues = KweaveSchemaCompatibilityChecker.check(baseline, removedNodeCandidate)
        assertTrue(removedNodeIssues.any { "coupon" in it.message })

        // Breaking change 2: removed property & added new required field
        val mutatedCoupon = KweaveSemanticSchema(
            type = "coupon",
            requiredProps = listOf("amount", "newRequiredField"),
            properties = mapOf("amount" to "string", "newRequiredField" to "string"),
        )
        val mutatedCandidate = exporter.exportJsonObject(semanticSchemas = listOf(mutatedCoupon))
        val mutatedIssues = KweaveSchemaCompatibilityChecker.check(baseline, mutatedCandidate)
        assertTrue(mutatedIssues.any { "title" in it.message })
        assertTrue(mutatedIssues.any { "newRequiredField" in it.message })

        // Breaking change 3: removed Design Token from ColorToken enum
        val baseDefs = baseline["\$defs"] as JsonObject
        val strippedColors = buildJsonObject {
            put("type", "string")
            put("enum", JsonArray(listOf(JsonPrimitive("surface.card"))))
        }
        val brokenDefs = JsonObject(baseDefs + ("ColorToken" to strippedColors))
        val brokenTokenSchema = JsonObject(baseline + ("\$defs" to brokenDefs))
        val tokenIssues = KweaveSchemaCompatibilityChecker.check(baseline, brokenTokenSchema)
        assertTrue(tokenIssues.any { it.path == "\$defs.ColorToken.enum" })
    }
}
