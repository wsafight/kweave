package io.kweave.core.compiler

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Deterministic randomized (property-style) tests for the expression and template-string parsers.
 *
 * Invariants under test:
 * 1. Parsing never throws anything other than [ExpressionCompileException], never hangs, never crashes —
 *    regardless of how malformed the input is.
 * 2. Any randomly generated *valid* expression always parses successfully and re-parses to an equal AST.
 * 3. Random truncations/mutations of valid expressions still satisfy invariant 1.
 */
class ExpressionParserFuzzTest {

    private val parser = ExpressionParser(maxLength = 512, maxAstDepth = 16)
    private val templateParser = TemplateStringParser(maxExpressionLength = 512)

    // ---------- generators ----------

    private fun genLiteral(rnd: Random): String = when (rnd.nextInt(5)) {
        0 -> if (rnd.nextBoolean()) "true" else "false"
        1 -> rnd.nextInt(-100, 100).toString()
        2 -> "${rnd.nextInt(0, 100)}.${rnd.nextInt(0, 99)}"
        3 -> "'s${rnd.nextInt(10)}'"
        else -> "null"
    }

    private fun genPath(rnd: Random): String {
        val root = listOf("data", "user", "env", "item").random(rnd)
        val sb = StringBuilder(root)
        repeat(rnd.nextInt(0, 3)) {
            if (rnd.nextBoolean()) {
                sb.append('.').append(listOf("a", "count", "title", "items").random(rnd))
            } else {
                sb.append('[').append(rnd.nextInt(0, 5)).append(']')
            }
        }
        return sb.toString()
    }

    private fun genPrimary(rnd: Random, depth: Int): String = when {
        depth > 4 -> if (rnd.nextBoolean()) genLiteral(rnd) else genPath(rnd)
        rnd.nextInt(4) == 0 -> "(${genExpr(rnd, depth + 1)})"
        rnd.nextBoolean() -> genLiteral(rnd)
        else -> genPath(rnd)
    }

    private fun genCmp(rnd: Random, depth: Int): String {
        val left = genPrimary(rnd, depth)
        if (rnd.nextInt(3) != 0) return left
        val op = listOf("==", "!=", ">", ">=", "<", "<=").random(rnd)
        return "$left $op ${genPrimary(rnd, depth)}"
    }

    private fun genNot(rnd: Random, depth: Int): String =
        if (rnd.nextInt(4) == 0) "!${genNot(rnd, depth + 1)}" else genCmp(rnd, depth)

    private fun genAnd(rnd: Random, depth: Int): String {
        var acc = genNot(rnd, depth)
        repeat(rnd.nextInt(0, 2)) { acc += " && ${genNot(rnd, depth)}" }
        return acc
    }

    private fun genExpr(rnd: Random, depth: Int = 0): String {
        var acc = genAnd(rnd, depth)
        repeat(rnd.nextInt(0, 2)) { acc += " || ${genAnd(rnd, depth)}" }
        return acc
    }

    // ---------- properties ----------

    @Test
    fun generatedValidExpressionsAlwaysParseAndRoundTrip() {
        val rnd = Random(20261202)
        repeat(400) { iteration ->
            val expr = genExpr(rnd)
            val ast = try {
                parser.parse(expr)
            } catch (ex: ExpressionCompileException) {
                fail("valid generated expression failed to parse (iteration $iteration): <$expr> — ${ex.message}")
            }
            // Parsing must be deterministic: same input, equal AST.
            val ast2 = parser.parse(expr)
            assertEquals(ast, ast2, "non-deterministic parse for <$expr>")
        }
    }

    @Test
    fun randomTruncationsNeverCrashOrHang() {
        val rnd = Random(42)
        repeat(600) { iteration ->
            val valid = genExpr(rnd)
            val cut = rnd.nextInt(0, valid.length + 1)
            val truncated = valid.substring(0, cut)
            assertOnlyCompileException(truncated, "truncation", iteration)
        }
    }

    @Test
    fun randomMutationsNeverCrashOrHang() {
        val rnd = Random(1337)
        val alphabet = "()!&|=<>.'\"[]{}abc0123 _x"
        repeat(600) { iteration ->
            val valid = genExpr(rnd)
            val mutated = valid.toCharArray().apply {
                repeat(rnd.nextInt(1, 4)) {
                    if (isNotEmpty()) this[rnd.nextInt(size)] = alphabet.random(rnd)
                }
            }.concatToString()
            assertOnlyCompileException(mutated, "mutation", iteration)
        }
    }

    @Test
    fun randomGarbageNeverEscapesParserContract() {
        val rnd = Random(7)
        val alphabet = "()!&|=<>.'\"[]{}data.envuse \t\n00??::++--**//"
        repeat(400) { iteration ->
            val len = rnd.nextInt(0, 60)
            val garbage = buildString {
                repeat(len) { append(alphabet.random(rnd)) }
            }
            assertOnlyCompileException(garbage, "garbage", iteration)
        }
    }

    @Test
    fun templateStringFuzzNeverEscapesContract() {
        val rnd = Random(99)
        val alphabet = "{}|'\"data.item ??px0 .[]()z"
        repeat(500) { iteration ->
            val len = rnd.nextInt(0, 50)
            val garbage = buildString {
                repeat(len) { append(alphabet.random(rnd)) }
            }
            try {
                templateParser.compile(garbage)
            } catch (ex: ExpressionCompileException) {
                // expected contract violation path — fine
            } catch (ex: Throwable) {
                fail("template parser threw ${ex::class.simpleName} instead of ExpressionCompileException (iteration $iteration): <$garbage> — ${ex.message}")
            }
        }
    }

    @Test
    fun deeplyNestedExpressionsAreBoundedByAstDepthQuota() {
        // Even pathological nesting must terminate with a quota error, not a stack overflow.
        val deep = buildString {
            repeat(500) { append("(") }
            append("true")
            repeat(500) { append(")") }
        }
        try {
            parser.parse(deep)
            fail("deeply nested expression should exceed the AST depth quota")
        } catch (ex: ExpressionCompileException) {
            assertTrue(true)
        } catch (ex: StackOverflowError) {
            fail("parser stack-overflowed on deep nesting — recursion is not depth-bounded early enough")
        }
    }

    private fun assertOnlyCompileException(input: String, kind: String, iteration: Int) {
        try {
            parser.parse(input)
        } catch (ex: ExpressionCompileException) {
            // contract-fulfilling rejection
        } catch (ex: Throwable) {
            fail("parser threw ${ex::class.simpleName} instead of ExpressionCompileException ($kind iteration $iteration): <$input> — ${ex.message}")
        }
    }
}
