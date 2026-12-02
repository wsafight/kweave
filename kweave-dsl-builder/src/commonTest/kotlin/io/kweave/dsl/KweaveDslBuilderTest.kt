package io.kweave.dsl

import io.kweave.core.EvaluateResult
import io.kweave.core.KweaveEngine
import io.kweave.core.debug.KweaveTemplateValidator
import io.kweave.core.evaluator.EvaluatedNode
import io.kweave.core.registry.KweaveComponentRenderer
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class KweaveDslBuilderTest {

    @Test
    fun buildsValidMarketingTemplateAndPassesDryRunValidation() {
        val template = kweaveTemplate(
            templateId = "server_promo_card",
            templateHash = "v1",
            minEngineVersion = "0.1.0",
        ) {
            column(
                padding = KweaveTokens.Space.MD,
                gap = KweaveTokens.Space.SM,
                bg = KweaveTokens.Color.SURFACE_CARD,
                radius = KweaveTokens.Radius.CARD,
            ) {
                row(justify = "spaceBetween", align = "center") {
                    text(
                        text = "{{data.title ?? '限时特惠'}}",
                        textStyle = KweaveTokens.TextStyle.TITLE,
                    )
                    badge(text = "热销", tone = KweaveTokens.Color.BRAND_PRIMARY)
                }
                scrollRow(gap = KweaveTokens.Space.SM) {
                    repeat(`for` = "{{data.coupons}}", key = "{{item.id}}", maxCount = 5) {
                        root {
                            semantic(
                                type = "coupon",
                                action = dispatchAction("claim_coupon") { put("id", "{{item.id}}") },
                            ) {
                                put("amount", "{{item.amountFen | fenToYuan}}")
                                put("title", "{{item.title}}")
                            }
                        }
                    }
                }
                button(
                    text = "去会场",
                    action = navigateAction("https://m.example.com/promo"),
                )
            }
        }

        val json = template.toJsonString(prettyPrint = true)
        val mockData = """
            {
              "title": "周年大促",
              "coupons": [
                { "id": "c1", "amountFen": 1500, "title": "满99减15" }
              ]
            }
        """.trimIndent()

        val validator = KweaveTemplateValidator(
            registeredComponentTypes = setOf("coupon"),
            allowedSchemes = setOf("https"),
            allowedHosts = setOf("m.example.com"),
            allowedDispatchNames = setOf("claim_coupon"),
            failClosed = true,
        )
        val report = template.validateWith(validator, mockData)
        assertTrue(report.valid, "Expected valid report but got issues: ${report.issues}")

        val engine = KweaveEngine.Builder()
            .registerComponent(object : KweaveComponentRenderer {
                override val type: String = "coupon"
            })
            .allowedSchemes(setOf("https"))
            .allowedHosts(setOf("m.example.com"))
            .allowedDispatchNames(setOf("claim_coupon"))
            .failClosed(true)
            .build()

        val rendered = assertIs<EvaluateResult.Rendered>(engine.evaluate(json, mockData))
        val col = assertIs<EvaluatedNode.Column>(rendered.root)
        assertEquals(3, col.children.size)
    }
}
