package io.kweave.core.compiler

import io.kweave.core.evaluator.DataContext
import io.kweave.core.evaluator.ExpressionEvaluator
import io.kweave.core.evaluator.KweaveEnv
import io.kweave.core.telemetry.KweaveTelemetry
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ExpressionParserAndEvaluatorTest {

    private val parser = ExpressionParser(maxLength = 256, maxAstDepth = 8)
    private val evaluator = ExpressionEvaluator(maxSteps = 64)

    private fun eval(expr: String, dataJson: String = "{}", userJson: String = "{}", now: Long = 1000L, darkMode: Boolean = false): Boolean {
        val ast = parser.parse(expr)
        val ctx = DataContext(
            data = Json.parseToJsonElement(dataJson),
            user = Json.parseToJsonElement(userJson),
            env = KweaveEnv(now = now, platform = "ios", darkMode = darkMode),
        )
        return evaluator.evaluateBoolean("test_tpl", expr, ast, ctx)
    }

    @Test
    fun literalsAndComparisonsWork() {
        assertTrue(eval("{{true}}"))
        assertFalse(eval("{{false}}"))
        assertFalse(eval("{{null}}"))
        assertTrue(eval("{{10 > 5}}"))
        assertTrue(eval("{{10 >= 10}}"))
        assertFalse(eval("{{10 < 5}}"))
        assertTrue(eval("{{-3 < 0}}"))
        assertTrue(eval("{{1.5 == 1.5}}"))
        assertTrue(eval("{{1 == 1.0}}"))
        assertTrue(eval("{{'abc' == 'abc'}}"))
        assertTrue(eval("{{\"hello\" != 'world'}}"))
        assertTrue(eval("{{'a\\'b' == \"a'b\"}}"))
        assertTrue(eval("{{null == null}}"))
        assertFalse(eval("{{null != null}}"))
        assertTrue(eval("{{'b' > 'a'}}"))
    }

    @Test
    fun logicalPrecedenceAndParenthesesWork() {
        // ! > cmp > && > ||
        assertTrue(eval("{{true || false && false}}"))
        assertFalse(eval("{{(true || false) && false}}"))
        assertTrue(eval("{{!false && true}}"))
        assertTrue(eval("{{!!true}}"))
        assertFalse(eval("{{!(10 > 5)}}"))
        assertTrue(eval("{{(data.a == 1 || data.b == 2) && !data.disabled}}", """{"a":0,"b":2,"disabled":false}"""))
    }

    @Test
    fun pathResolutionArrayIndexAndBuiltInPropertiesWork() {
        val data = """
            {
              "user": { "name": "Alice", "empty": "" },
              "tags": ["vip", "promo"],
              "emptyList": []
            }
        """.trimIndent()
        assertTrue(eval("{{data.user.name == 'Alice'}}", data))
        assertTrue(eval("{{data.user.name.length == 5}}", data))
        assertFalse(eval("{{data.user.name.isEmpty}}", data))
        assertTrue(eval("{{data.user.empty.isEmpty}}", data))
        assertTrue(eval("{{data.tags[0] == 'vip'}}", data))
        assertTrue(eval("{{data.tags[1] == 'promo'}}", data))
        assertTrue(eval("{{data.tags[99] == null}}", data))
        assertTrue(eval("{{data.tags.length == 2}}", data))
        assertTrue(eval("{{data.emptyList.isEmpty == true}}", data))
        assertTrue(eval("{{data.missing.deep.field == null}}", data))
    }

    @Test
    fun userAndEnvScopesWork() {
        assertTrue(eval("{{user.vip == true && env.now >= 1000 && env.platform == 'ios'}}", userJson = """{"vip":true}""", now = 2000L))
        assertTrue(eval("{{env.darkMode == true}}", darkMode = true))
        assertFalse(eval("{{env.darkMode == true}}", darkMode = false))
    }

    @Test
    fun truthinessRulesMatchSpec() {
        val data = """{"zero":0,"nonZero":3,"emptyStr":"","str":"hi","emptyArr":[],"arr":[1],"emptyObj":{},"obj":{"k":1}}"""
        assertFalse(eval("{{data.zero}}", data))
        assertTrue(eval("{{data.nonZero}}", data))
        assertFalse(eval("{{data.emptyStr}}", data))
        assertTrue(eval("{{data.str}}", data))
        assertFalse(eval("{{data.emptyArr}}", data))
        assertTrue(eval("{{data.arr}}", data))
        assertFalse(eval("{{data.emptyObj}}", data))
        assertTrue(eval("{{data.obj}}", data))
    }

    @Test
    fun nonTuringCompleteSyntaxIsRejected() {
        // Arithmetic, function calls, assignment, regex, trailing tokens, unterminated strings
        val forbidden = listOf(
            "{{data.a + data.b > 1}}",
            "{{data.a * 2 == 4}}",
            "{{foo(data.a)}}",
            "{{data.a = 1}}",
            "{{data.a =~ /abc/}}",
            "{{'unterminated}}",
            "{{true false}}",
            "{{()}}",
            "{{}}",
        )
        for (expr in forbidden) {
            assertFailsWith<ExpressionCompileException>("Expected failure for: $expr") {
                parser.parse(expr)
            }
        }
    }

    @Test
    fun lengthDepthAndStepQuotasAreEnforced() {
        val strictParser = ExpressionParser(maxLength = 20, maxAstDepth = 3)
        assertFailsWith<ExpressionCompileException> {
            strictParser.parse("{{data.veryLongPropertyName == 1}}")
        }
        assertFailsWith<ExpressionCompileException> {
            strictParser.parse("{{((((true))))}}")
        }

        val quotaEvents = mutableListOf<String>()
        val tinyStepEvaluator = ExpressionEvaluator(
            maxSteps = 2,
            telemetry = object : KweaveTelemetry {
                override fun onQuotaExceeded(templateId: String?, quotaName: String, actual: Int, limit: Int) {
                    quotaEvents.add(quotaName)
                }
            },
        )
        val ast = parser.parse("{{1 == 1 && 2 == 2 && 3 == 3}}")
        val result = tinyStepEvaluator.evaluateBoolean("t1", "expr", ast, DataContext())
        assertFalse(result)
        assertEquals(listOf("maxExpressionEvalSteps"), quotaEvents)
    }
}
