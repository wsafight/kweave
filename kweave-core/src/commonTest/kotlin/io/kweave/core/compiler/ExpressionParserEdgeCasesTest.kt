package io.kweave.core.compiler

import io.kweave.core.evaluator.DataContext
import io.kweave.core.evaluator.ExpressionEvaluator
import io.kweave.core.evaluator.KweaveEnv
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExpressionParserEdgeCasesTest {

    private val parser = ExpressionParser(maxLength = 256, maxAstDepth = 16)
    private val evaluator = ExpressionEvaluator(maxSteps = 256)

    private fun eval(expr: String, dataJson: String = "{}"): Boolean {
        val ast = parser.parse(expr)
        val ctx = DataContext(
            data = Json.parseToJsonElement(dataJson),
            env = KweaveEnv(now = 1000L),
        )
        return evaluator.evaluateBoolean("test_tpl", expr, ast, ctx)
    }

    // ---------- Tokenizer edge cases ----------

    @Test
    fun negativeDecimalLiteralsTokenizeCorrectly() {
        assertTrue(eval("{{-3.5 < -3}}"))
        assertTrue(eval("{{-0.5 < 0}}"))
        assertTrue(eval("{{data.x == -2.5}}", """{"x": -2.5}"""))
    }

    @Test
    fun minusFollowedByWhitespaceOrNonDigitIsRejected() {
        assertFailsWith<ExpressionCompileException> { parser.parse("{{- 5 == 1}}") }
        assertFailsWith<ExpressionCompileException> { parser.parse("{{-a == 1}}") }
    }

    @Test
    fun leadingDotNumbersAreRejected() {
        assertFailsWith<ExpressionCompileException> { parser.parse("{{.5 < 1}}") }
    }

    @Test
    fun trailingDotNumberLeavesDotAsUnexpectedCharacter() {
        // `1.` consumes digits only; the bare '.' is an unsupported character
        assertFailsWith<ExpressionCompileException> { parser.parse("{{1. == 1}}") }
    }

    @Test
    fun singlePipeAndAmpersandAreRejected() {
        assertFailsWith<ExpressionCompileException> { parser.parse("{{true | false}}") }
        assertFailsWith<ExpressionCompileException> { parser.parse("{{true & false}}") }
    }

    @Test
    fun singleEqualsIsRejected() {
        assertFailsWith<ExpressionCompileException> { parser.parse("{{data.a = 1}}") }
    }

    @Test
    fun adjacentLiteralsProduceTrailingTokenError() {
        assertFailsWith<ExpressionCompileException> { parser.parse("{{1 true}}") }
        assertFailsWith<ExpressionCompileException> { parser.parse("{{'a' 'b'}}") }
    }

    @Test
    fun backslashEscapeTakesNextCharLiterally() {
        // `\n` becomes literal 'n' (no control-char semantics)
        assertTrue(eval("{{'a\\nb' == 'anb'}}"))
        // Escaped quote does not terminate the string: 'it\'s' == "it's"
        assertTrue(eval("{{'it\\'s' == \"it's\"}}"))
        // A trailing lone backslash consumes the closing quote, leaving the string unterminated
        assertFailsWith<ExpressionCompileException> { parser.parse("{{'abc\\'}}") }
    }

    @Test
    fun doubleQuotedStringsWorkWithEscapes() {
        assertTrue(eval("{{\"say \\\"hi\\\"\" == 'say \"hi\"'}}"))
    }

    // ---------- Path / identifier edge cases ----------

    @Test
    fun underscoreLeadingIdentifiersAreValidPaths() {
        val path = DataPath.parse("_private.field_2")
        assertNotNull(path)
        assertEquals("_private", path.root)
    }

    @Test
    fun digitLeadingIdentifiersAreInvalidPaths() {
        assertNull(DataPath.parse("9lives"))
    }

    @Test
    fun unicodeLettersAreAcceptedInPaths() {
        val path = DataPath.parse("数据.名称")
        assertNotNull(path)
        assertEquals("数据", path.root)
    }

    @Test
    fun invalidPathSyntaxesReturnNull() {
        assertNull(DataPath.parse(""))
        assertNull(DataPath.parse("data."))
        assertNull(DataPath.parse("data[-1]"))
        assertNull(DataPath.parse("data[abc]"))
        assertNull(DataPath.parse("data[1"))
        assertNull(DataPath.parse("data[1]x"))
        assertNull(DataPath.parse("data..a"))
    }

    @Test
    fun deepMixedPathParsesAllSegments() {
        val path = DataPath.parse("data.a[0].b[12].c")
        assertNotNull(path)
        assertEquals(
            listOf(
                PathSegment.Property("a"),
                PathSegment.Index(0),
                PathSegment.Property("b"),
                PathSegment.Index(12),
                PathSegment.Property("c"),
            ),
            path.segments,
        )
    }

    // ---------- Not binding & comparison chains ----------

    @Test
    fun notBindsLooserThanComparison() {
        // Grammar: not_expr := "!" not_expr | cmp_expr — so !a == b parses as !(a == b)
        assertFalse(eval("{{!true == true}}"))
        assertTrue(eval("{{!false == true}}"))
        assertTrue(eval("{{!(true == true)}}") == false)
    }

    @Test
    fun chainedComparisonsAreRejected() {
        assertFailsWith<ExpressionCompileException> { parser.parse("{{1 < 2 < 3}}") }
    }

    @Test
    fun doubleNegationRequiresValidOperand() {
        assertFailsWith<ExpressionCompileException> { parser.parse("{{!}}") }
        assertFailsWith<ExpressionCompileException> { parser.parse("{{!!}}") }
    }

    @Test
    fun emptyBracesAndWhitespaceOnlyAreRejected() {
        assertFailsWith<ExpressionCompileException> { parser.parse("{{}}") }
        assertFailsWith<ExpressionCompileException> { parser.parse("") }
    }

    @Test
    fun bareExpressionWithoutBracesParses() {
        // unwrapBraces only strips when both {{ and }} present; bare input parses directly
        assertTrue(eval("true"))
        assertTrue(eval("1 < 2"))
    }

    @Test
    fun extraWhitespaceInsideBracesIsTolerated() {
        assertTrue(eval("{{   true   }}"))
        assertTrue(eval("{{\t1\t<\t2\n}}"))
    }

    // ---------- Depth quota on parentheses ----------

    @Test
    fun nestedParenthesesCountTowardAstDepth() {
        val strict = ExpressionParser(maxLength = 256, maxAstDepth = 2)
        assertFailsWith<ExpressionCompileException> {
            strict.parse("((true))")
        }
        // Depth-2 nesting within limit parses
        strict.parse("(true)")
    }

    @Test
    fun notChainCountsTowardAstDepth() {
        val strict = ExpressionParser(maxLength = 256, maxAstDepth = 2)
        assertFailsWith<ExpressionCompileException> {
            strict.parse("!!!true")
        }
        // Each `!` consumes one depth level: double-negation already exceeds depth 2
        assertFailsWith<ExpressionCompileException> {
            strict.parse("!!true")
        }
        strict.parse("!true")
    }

    // ---------- Cross-type comparison semantics ----------

    @Test
    fun crossTypeComparisonsAreSafeFalse() {
        assertFalse(eval("{{'1' < 2}}"))
        assertFalse(eval("{{2 < '1'}}"))
        assertFalse(eval("{{true > false}}"))
        assertFalse(eval("{{'abc' < true}}"))
    }

    @Test
    fun equalityAcrossTypesUsesStrictTypeRules() {
        assertFalse(eval("{{'1' == 1}}"))
        assertTrue(eval("{{'1' != 1}}"))
        assertFalse(eval("{{true == 1}}"))
        assertFalse(eval("{{1 == true}}"))
        assertTrue(eval("{{null == null}}"))
        assertFalse(eval("{{null == 0}}"))
        assertFalse(eval("{{null == ''}}"))
    }

    @Test
    fun missingPathComparisonsYieldFalseForOrdering() {
        assertFalse(eval("{{data.missing > 0}}"))
        assertFalse(eval("{{data.missing <= 0}}"))
        assertTrue(eval("{{data.missing == null}}"))
    }

    // ---------- TemplateStringParser edge cases ----------

    private val tplParser = TemplateStringParser(maxExpressionLength = 256)

    @Test
    fun multiplePipeArgumentsSplitOnCommas() {
        val compiled = tplParser.compile("{{data.x | pipe('a', 'b,c', 3)}}")
        val seg = assertIs<TemplateSegment.Interpolation>(compiled.segments.single())
        assertEquals(listOf("a", "b,c", "3"), seg.pipes.single().args)
    }

    @Test
    fun pipeWithEmptyParensHasNoArgs() {
        val compiled = tplParser.compile("{{data.x | date()}}")
        val seg = assertIs<TemplateSegment.Interpolation>(compiled.segments.single())
        assertEquals(emptyList(), seg.pipes.single().args)
    }

    @Test
    fun pipeChainPreservesOrder() {
        val compiled = tplParser.compile("{{data.x | fenToYuan | truncate(4) | date('MM')}}")
        val seg = assertIs<TemplateSegment.Interpolation>(compiled.segments.single())
        assertEquals(listOf("fenToYuan", "truncate", "date"), seg.pipes.map { it.name })
    }

    @Test
    fun emptyPipeSegmentIsRejected() {
        assertFailsWith<ExpressionCompileException> {
            tplParser.compile("{{data.x | }}")
        }
    }

    @Test
    fun pipeChainingAfterFallbackAppliesToFallbackValue() {
        val compiled = tplParser.compile("{{data.x ?? 'ab' | truncate(1)}}")
        val seg = assertIs<TemplateSegment.Interpolation>(compiled.segments.single())
        assertEquals("ab", seg.fallback)
        assertEquals(listOf("truncate"), seg.pipes.map { it.name })
    }

    @Test
    fun doubleQuotedFallbackIsUnquoted() {
        val compiled = tplParser.compile("""{{data.x ?? "fallback text"}}""")
        val seg = assertIs<TemplateSegment.Interpolation>(compiled.segments.single())
        assertEquals("fallback text", seg.fallback)
    }

    @Test
    fun fallbackBearingPipeCharInsideQuotesStaysIntact() {
        val compiled = tplParser.compile("{{data.x ?? 'a|b' | truncate(1)}}")
        val seg = assertIs<TemplateSegment.Interpolation>(compiled.segments.single())
        assertEquals("a|b", seg.fallback)
        assertEquals(1, seg.pipes.size)
    }

    @Test
    fun bracesInsideQuotesDoNotCloseInterpolation() {
        val compiled = tplParser.compile("{{data.x ?? 'has }} inside'}} tail")
        assertEquals(2, compiled.segments.size)
        val lit = assertIs<TemplateSegment.Literal>(compiled.segments[1])
        assertEquals(" tail", lit.text)
    }

    @Test
    fun adjacentInterpolationsProduceNoEmptyLiteralBetween() {
        val compiled = tplParser.compile("{{data.a}}{{data.b}}")
        assertEquals(2, compiled.segments.size)
        assertTrue(compiled.segments.all { it is TemplateSegment.Interpolation })
    }

    @Test
    fun trailingAndLeadingLiteralsAroundInterpolation() {
        val compiled = tplParser.compile("pre {{data.a}} post")
        assertEquals(3, compiled.segments.size)
        assertEquals("pre ", (compiled.segments[0] as TemplateSegment.Literal).text)
        assertEquals(" post", (compiled.segments[2] as TemplateSegment.Literal).text)
    }

    @Test
    fun unclosedBracesAfterValidInterpolationDegradeToLiteral() {
        val compiled = tplParser.compile("{{data.a}} tail {{unclosed")
        assertEquals(3, compiled.segments.size)
        assertIs<TemplateSegment.Interpolation>(compiled.segments[0])
        assertEquals(" tail ", (compiled.segments[1] as TemplateSegment.Literal).text)
        assertEquals("{{unclosed", (compiled.segments[2] as TemplateSegment.Literal).text)
    }
}
