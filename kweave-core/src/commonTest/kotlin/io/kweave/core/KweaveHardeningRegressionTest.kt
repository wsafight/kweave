package io.kweave.core

import io.kweave.core.compiler.CompileResult
import io.kweave.core.compiler.ExpressionCompileException
import io.kweave.core.compiler.ExpressionParser
import io.kweave.core.compiler.KweaveCompiler
import io.kweave.core.compiler.PipeCall
import io.kweave.core.compiler.TemplateStringParser
import io.kweave.core.contract.KweaveQuotas
import io.kweave.core.debug.KweaveTemplateValidator
import io.kweave.core.evaluator.EvaluatedAction
import io.kweave.core.evaluator.EvaluatedNode
import io.kweave.core.evaluator.PurePipes
import io.kweave.core.registry.FixedOffsetDateFormatter
import io.kweave.core.registry.KweaveActionHandler
import io.kweave.core.registry.KweaveClock
import io.kweave.core.registry.KweaveComponentRenderer
import io.kweave.core.registry.KweaveSecurityPolicy
import io.kweave.core.render.KweaveClickDebouncer
import io.kweave.core.render.KweaveRenderContext
import io.kweave.core.telemetry.KweaveTelemetry
import io.kweave.core.theme.KweaveTheme
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class KweaveHardeningRegressionTest {

    @Test
    fun securityPolicyNormalizesCaseAndBlocksUserinfoAndInvalidPorts() {
        val policy = KweaveSecurityPolicy(
            allowedSchemes = setOf("HTTPS"),
            allowedHosts = setOf("Shop.Example.COM"),
            allowedImageHosts = setOf("CDN.Example.COM"),
            failClosed = true,
        )

        assertTrue(policy.isNavigateUrlAllowed("https://shop.example.com/item/1"))
        assertTrue(policy.isNavigateUrlAllowed("https://shop.example.com:8443/item/1"))
        assertTrue(policy.isImageUrlAllowed("https://cdn.example.com/banner.png"))

        // Userinfo phishing / parser differential bypass must be rejected
        assertFalse(policy.isNavigateUrlAllowed("https://evil.com@shop.example.com/item/1"))
        assertFalse(policy.isImageUrlAllowed("https://evil.com@cdn.example.com/a.png"))

        // Malformed / non-numeric / out-of-range ports must be rejected
        assertFalse(policy.isNavigateUrlAllowed("https://shop.example.com:evil/item/1"))
        assertFalse(policy.isNavigateUrlAllowed("https://shop.example.com:99999/item/1"))
        assertFalse(policy.isNavigateUrlAllowed("https://shop.example.com:/item/1"))
    }

    @Test
    fun purePipesHandleExtremeNumbersAndEmojiTruncationSafely() {
        val pipes = PurePipes(FixedOffsetDateFormatter())

        // Long.MIN_VALUE must not overflow abs()
        val minVal = pipes.apply(JsonPrimitive(Long.MIN_VALUE), PipeCall("fenToYuan")) as JsonPrimitive
        assertEquals("-92233720368547758.08", minVal.content)

        // NaN / Infinity must degrade safely without throwing IllegalArgumentException
        assertEquals(JsonPrimitive("NaN"), pipes.apply(JsonPrimitive("NaN"), PipeCall("fenToYuan")))
        assertEquals(JsonPrimitive("Infinity"), pipes.apply(JsonPrimitive("Infinity"), PipeCall("numberCompact")))

        // Truncation must not split UTF-16 surrogate pairs (Emoji)
        val emoji = "\uD83D\uDE00" // 2 UTF-16 code units
        val truncated = pipes.apply(JsonPrimitive("a$emoji" + "bc"), PipeCall("truncate", listOf("2"))) as JsonPrimitive
        assertEquals("a…", truncated.content)
        assertFalse(truncated.content.any { it.isHighSurrogate() || it.isLowSurrogate() })
    }

    @Test
    fun expressionParserEnforcesMaxAstDepthOnChainedOrAnd() {
        val parser = ExpressionParser(maxLength = 256, maxAstDepth = 3)
        // 4 chained ORs exceed depth 3
        assertFailsWith<ExpressionCompileException> {
            parser.parse("a || b || c || d")
        }
        assertFailsWith<ExpressionCompileException> {
            parser.parse("a && b && c && d")
        }
        // Within limit succeeds
        parser.parse("a || b")
    }

    @Test
    fun templateStringParserHandlesQuotedBracesEscapesAndEmptyPipe() {
        val parser = TemplateStringParser(maxExpressionLength = 128)

        val compiled = parser.compile("{{data.title ?? 'a}}b'}}")
        assertEquals(1, compiled.segments.size)

        val escaped = parser.compile("{{data.title ?? 'it\\'s ok'}}")
        val seg = escaped.segments.single()
        assertIs<io.kweave.core.compiler.TemplateSegment.Interpolation>(seg)
        assertEquals("it's ok", seg.fallback)

        assertFailsWith<ExpressionCompileException> {
            parser.compile("{{data.title | ()}}")
        }
    }

    @Test
    fun compilerEnforcesDepthOnNestedJsonPropsAndFailsClosedOnBadSemVer() {
        val quotas = KweaveQuotas(maxTreeDepth = 4)
        val compiler = KweaveCompiler(quotas = quotas, engineVersion = "1.0.0")

        // Deeply nested JSON inside semantic props exceeds maxTreeDepth
        val deepProps = """
            {
              "schemaVersion": 1,
              "templateId": "deep_props",
              "root": {
                "type": "customCard",
                "meta": { "a": { "b": { "c": { "d": { "e": 1 } } } } }
              }
            }
        """.trimIndent()
        assertIs<CompileResult.Failure>(compiler.compile(deepProps))

        // Invalid minEngineVersion must fail closed
        assertFalse(KweaveCompiler.isVersionAtLeast("1.0.0", "not-a-semver"))
        assertTrue(KweaveCompiler.isVersionAtLeast("1.2.0", "1.1.0"))
    }

    @Test
    fun evaluatorDeduplicatesRepeatedSiblingKeys() {
        val engine = KweaveEngine.Builder().build()
        val template = """
            {
              "schemaVersion": 1,
              "templateId": "dup_keys",
              "root": {
                "type": "column",
                "repeat": { "for": "{{data.items}}", "as": "item", "key": "{{item.id}}" },
                "itemTemplate": { "type": "text", "text": "{{item.name}}" }
              }
            }
        """.trimIndent()
        val data = """
            { "items": [ { "id": "same", "name": "A" }, { "id": "same", "name": "B" } ] }
        """.trimIndent()

        val result = engine.evaluate(template, data)
        val rendered = assertIs<EvaluateResult.Rendered>(result)
        val col = assertIs<EvaluatedNode.Column>(rendered.root)
        assertEquals(2, col.children.size)
        assertEquals(2, col.children.map { it.key }.toSet().size)
    }

    @Test
    fun templateValidatorCompilesOnlyOnceWithoutDuplicateIssues() {
        val validator = KweaveTemplateValidator()
        val template = """
            {
              "schemaVersion": 1,
              "templateId": "single_compile_check",
              "root": {
                "type": "text",
                "visible": "{{data.a === 1}}",
                "text": "hello"
              }
            }
        """.trimIndent()

        val report = validator.validate(template, "{}")
        assertFalse(report.valid)
        val exprIssues = report.issues.filter { it.category == "expression" }
        assertEquals(1, exprIssues.size, "Expression compile error should be reported once, not duplicated")
    }

    @Test
    fun semanticPlainObjectPropWithTypeFieldDoesNotTriggerUnknownNode() {
        val unknownNodes = mutableListOf<String>()
        val engine = KweaveEngine.Builder()
            .registerComponent(object : KweaveComponentRenderer {
                override val type: String = "vipCard"
            })
            .telemetry(object : KweaveTelemetry {
                override fun onUnknownNode(templateId: String, nodeType: String, usedFallback: Boolean) {
                    unknownNodes.add(nodeType)
                }
            })
            .build()

        val template = """
            {
              "schemaVersion": 1,
              "templateId": "semantic_meta_prop",
              "root": {
                "type": "vipCard",
                "badgeInfo": { "type": "vip", "level": 3 },
                "content": { "type": "text", "text": "Hello" }
              }
            }
        """.trimIndent()

        val result = engine.evaluate(template, "{}")
        val rendered = assertIs<EvaluateResult.Rendered>(result)
        val semantic = assertIs<EvaluatedNode.Semantic>(rendered.root)
        assertTrue(unknownNodes.isEmpty(), "Plain business object prop should not trigger onUnknownNode: $unknownNodes")
        assertTrue("content" in semantic.slots)
        assertFalse("badgeInfo" in semantic.slots)
    }

    @Test
    fun sharedClickDebouncerPersistsAcrossRenderContextRecreations() {
        var nowMs = 1000L
        val engine = KweaveEngine.Builder()
            .clock(KweaveClock { nowMs })
            .allowedSchemes(setOf("https"))
            .build()

        var navCount = 0
        val actionHandler = object : KweaveActionHandler {
            override fun onNavigate(url: String, fallbackUrl: String?) { navCount++ }
            override fun onDispatch(name: String, params: JsonObject) = Unit
        }
        val debouncer = KweaveClickDebouncer()
        val node = EvaluatedNode.Button(
            key = "root/0",
            text = "Buy",
            tone = "brand.primary",
            radius = "radius.pill",
            enabled = true,
            accessibilityLabel = null,
            action = EvaluatedAction.Navigate("https://example.com/buy", null),
        )

        val ctx1 = KweaveRenderContext(engine, KweaveTheme.Light, actionHandler, clickDebounceMs = 500L, clickDebouncer = debouncer)
        ctx1.handleClick(node)
        assertEquals(1, navCount)

        // Simulate card state refresh creating a new KweaveRenderContext 200ms later
        nowMs = 1200L
        val ctx2 = KweaveRenderContext(engine, KweaveTheme.Dark, actionHandler, clickDebounceMs = 500L, clickDebouncer = debouncer)
        ctx2.handleClick(node)
        assertEquals(1, navCount, "Click within debounce window must still be suppressed after context recreation")

        // After debounce window expires
        nowMs = 1600L
        ctx2.handleClick(node)
        assertEquals(2, navCount)
    }
}
