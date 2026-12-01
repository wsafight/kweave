package io.kweave.core

import io.kweave.core.compiler.CompileResult
import io.kweave.core.compiler.KweaveCompiler
import io.kweave.core.contract.KweaveQuotas
import io.kweave.core.debug.KweaveTemplateValidator
import io.kweave.core.debug.ValidationSeverity
import io.kweave.core.evaluator.EvaluatedAction
import io.kweave.core.evaluator.EvaluatedNode
import io.kweave.core.evaluator.KweaveLocale
import io.kweave.core.registry.KweaveActionHandler
import io.kweave.core.registry.KweaveComponentRenderer
import io.kweave.core.registry.KweaveSecurityPolicy
import io.kweave.core.render.KweaveRenderContext
import io.kweave.core.state.KweaveCardController
import io.kweave.core.telemetry.KweaveTelemetry
import io.kweave.core.theme.KweaveTheme
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class KweaveEnhancementsTest {

    @Test
    fun minEngineVersionRejectsIncompatibleTemplate() {
        assertTrue(KweaveCompiler.isVersionAtLeast("0.2.0", "0.1.9"))
        assertTrue(KweaveCompiler.isVersionAtLeast("0.1.0-SNAPSHOT", "0.1.0"))
        assertFalse(KweaveCompiler.isVersionAtLeast("0.1.0", "0.2.0"))

        val engine = KweaveEngine.Builder().engineVersion("0.1.0").build()
        val tpl = """
            {
              "templateId": "future_card",
              "minEngineVersion": "0.2.0",
              "root": { "type": "text", "text": "hi" }
            }
        """.trimIndent()
        val res = engine.compile(tpl)
        val failure = assertIs<CompileResult.Failure>(res)
        assertTrue(failure.reason.contains("minEngineVersion"))
    }

    @Test
    fun cardControllerUsesEngineClockByDefaultAndSupportsUserUpdates() {
        var now = 2_000L
        val engine = KweaveEngine.Builder()
            .clock { now }
            .build()
        val controller = KweaveCardController(engine)

        val tpl = """
            {
              "templateId": "time_gated",
              "root": {
                "type": "text",
                "text": "VIP={{user.vip}}",
                "visible": "{{data.endTime > env.now}}"
              }
            }
        """.trimIndent()

        // endTime (1500) <= engine.clock (2000) -> Hidden (would have been Rendered when now defaulted to 0L!)
        val s1 = controller.bind(tpl, """{"endTime":1500}""", userJsonString = """{"vip":false}""")
        assertIs<EvaluateResult.Hidden>(s1.result)

        // Advance data endTime past engine clock -> Rendered
        val s2 = controller.updateDataJson("""{"endTime":5000}""")
        val rendered = assertIs<EvaluateResult.Rendered>(s2.result)
        assertEquals("VIP=false", assertIs<EvaluatedNode.Text>(rendered.root).text)

        // Hot-update userJson
        val s3 = controller.updateUserJson("""{"vip":true}""")
        val rendered2 = assertIs<EvaluateResult.Rendered>(s3.result)
        assertEquals("VIP=true", assertIs<EvaluatedNode.Text>(rendered2.root).text)
    }

    @Test
    fun securityPolicyFailClosedAndIpv6HostParsing() {
        val strict = KweaveSecurityPolicy(
            allowedSchemes = setOf("https"),
            failClosed = true,
        )
        assertFalse(strict.isNavigateUrlAllowed("https://any.example.com/a"))
        assertFalse(strict.isImageUrlAllowed("https://any.example.com/a.png"))
        assertFalse(strict.isDispatchAllowed("claim_coupon"))

        val ipv6Policy = KweaveSecurityPolicy(
            allowedSchemes = setOf("https"),
            allowedHosts = setOf("[::1]"),
            failClosed = true,
        )
        assertTrue(ipv6Policy.isNavigateUrlAllowed("https://[::1]:8443/ok"))
        assertFalse(ipv6Policy.isNavigateUrlAllowed("https://[::2]:8443/no"))
    }

    @Test
    fun telemetryRecordsTimingMetricsAndTemplateId() {
        var compileMetricsCalled = false
        var evalMetricsCalled = false
        var capturedErrorTemplateId: String? = null

        val engine = KweaveEngine.Builder()
            .telemetry(object : KweaveTelemetry {
                override fun onTemplateCompiledMetrics(templateId: String, nodeCount: Int, durationMicros: Long, success: Boolean) {
                    compileMetricsCalled = true
                    assertTrue(durationMicros >= 0L)
                }

                override fun onTemplateEvaluated(templateId: String, nodeCount: Int, durationMicros: Long, hidden: Boolean) {
                    evalMetricsCalled = true
                    assertTrue(durationMicros >= 0L)
                }

                override fun onExpressionError(templateId: String, expression: String, reason: String) {
                    capturedErrorTemplateId = templateId
                }
            })
            .build()

        val overlong = "a".repeat(300)
        val tpl = """
            {
              "templateId": "real_tpl_id",
              "root": {
                "type": "text",
                "text": "ok",
                "action": { "type": "navigate", "url": "https://m.example.com/{{$overlong}}" }
              }
            }
        """.trimIndent()
        engine.evaluate(tpl, "{}")
        assertTrue(compileMetricsCalled)
        assertTrue(evalMetricsCalled)
        assertEquals("real_tpl_id", capturedErrorTemplateId)
    }

    @Test
    fun capabilityHeadersIncludeReadableComponentsList() {
        val engine = KweaveEngine.Builder()
            .registerComponent(object : KweaveComponentRenderer { override val type = "coupon" })
            .registerComponent(object : KweaveComponentRenderer { override val type = "banner" })
            .build()
        val headers = engine.capabilityHeaders()
        assertEquals("banner,coupon", headers["X-Kweave-Components"])
        assertEquals(8, headers["X-Kweave-Cap"]?.length)
    }

    @Test
    fun newDslLayoutStylePropertiesDynamicButtonEnabledAndLocale() {
        val engine = KweaveEngine.Builder()
            .locale(KweaveLocale.EN)
            .build()

        val tpl = """
            {
              "templateId": "enhanced_layout",
              "root": {
                "type": "row",
                "paddingHorizontal": "space.md",
                "paddingVertical": "space.sm",
                "justify": "spaceBetween",
                "borderColor": "border.subtle",
                "borderWidth": 1,
                "opacity": 0.95,
                "children": [
                  {
                    "type": "text",
                    "text": "{{data.views | numberCompact}}",
                    "strikethrough": true,
                    "flex": 1
                  },
                  {
                    "type": "button",
                    "text": "Claim",
                    "enabled": "{{!data.claimed}}",
                    "borderColor": "brand.primary",
                    "borderWidth": 1
                  }
                ]
              }
            }
        """.trimIndent()

        val r1 = assertIs<EvaluateResult.Rendered>(engine.evaluate(tpl, """{"views":15000,"claimed":false}"""))
        val row = assertIs<EvaluatedNode.Row>(r1.root)
        assertEquals("spaceBetween", row.justify)
        assertEquals("space.md", row.paddingHorizontal)
        assertEquals("space.sm", row.paddingVertical)
        assertEquals("border.subtle", row.borderColor)
        assertEquals(1f, row.borderWidth)
        assertEquals(0.95f, row.opacity)

        val text = assertIs<EvaluatedNode.Text>(row.children[0])
        assertEquals("15K", text.text)
        assertTrue(text.strikethrough)
        assertEquals(1f, text.flex)

        val btn1 = assertIs<EvaluatedNode.Button>(row.children[1])
        assertTrue(btn1.enabled)
        assertEquals("brand.primary", btn1.borderColor)

        val r2 = assertIs<EvaluateResult.Rendered>(engine.evaluate(tpl, """{"views":15000,"claimed":true}"""))
        val btn2 = assertIs<EvaluatedNode.Button>(assertIs<EvaluatedNode.Row>(r2.root).children[1])
        assertFalse(btn2.enabled)
    }

    @Test
    fun clickDebounceSuppressesRapidDoubleTaps() {
        var now = 1_000L
        var clicks = 0
        val engine = KweaveEngine.Builder()
            .clock { now }
            .allowedDispatchNames(setOf("claim"))
            .build()
        val ctx = KweaveRenderContext(
            engine = engine,
            theme = KweaveTheme.Light,
            actionHandler = object : KweaveActionHandler {
                override fun onNavigate(url: String, fallbackUrl: String?) {}
                override fun onDispatch(name: String, params: JsonObject) { clicks++ }
            },
            clickDebounceMs = 500L,
        )
        val btn = EvaluatedNode.Button(
            key = "root/0",
            text = "Claim",
            tone = "brand",
            radius = "radius.pill",
            enabled = true,
            accessibilityLabel = null,
            action = EvaluatedAction.Dispatch("claim", JsonObject(emptyMap())),
            track = null,
        )
        ctx.handleClick(btn)
        now = 1_200L
        ctx.handleClick(btn) // suppressed (< 500ms)
        now = 1_600L
        ctx.handleClick(btn) // allowed (>= 500ms)
        assertEquals(2, clicks)
    }

    @Test
    fun templateValidatorCatchesErrorsAndProducesTreeDump() {
        val validator = KweaveTemplateValidator(
            registeredComponentTypes = setOf("coupon"),
            allowedSchemes = setOf("https"),
            allowedHosts = setOf("m.example.com"),
            quotas = KweaveQuotas(),
        )

        val validTpl = """
            {
              "templateId": "ok_card",
              "root": {
                "type": "column",
                "children": [
                  { "type": "text", "text": "Hello {{data.name ?? 'World'}}" }
                ]
              }
            }
        """.trimIndent()
        val okReport = validator.validate(validTpl, """{"name":"Kweave"}""")
        assertTrue(okReport.valid)
        assertEquals("ok_card", okReport.templateId)
        assertNotNull(okReport.treeDump)
        assertTrue(okReport.treeDump!!.contains("Hello Kweave"))

        val badTpl = """
            {
              "templateId": "bad_card",
              "root": {
                "type": "column",
                "children": [
                  { "type": "unknown_widget" },
                  { "type": "text", "text": "Click", "action": { "type": "navigate", "url": "https://evil.com/phish" } }
                ]
              }
            }
        """.trimIndent()
        val badReport = validator.validate(badTpl, "{}")
        assertFalse(badReport.valid)
        assertTrue(badReport.issues.any { it.category == "unknown_node" && it.severity == ValidationSeverity.ERROR })
        assertTrue(badReport.issues.any { it.category == "security" && it.severity == ValidationSeverity.ERROR })
    }
}
