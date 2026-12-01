package io.kweave.core.compiler

import io.kweave.core.evaluator.PurePipes
import io.kweave.core.registry.FixedOffsetDateFormatter
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TemplateStringAndPipesTest {

    private val parser = TemplateStringParser(maxExpressionLength = 256)
    private val pipes = PurePipes(FixedOffsetDateFormatter(offsetMinutes = 8 * 60))

    @Test
    fun templateStringParserHandlesStaticMixedCoalesceAndPipes() {
        val staticTpl = parser.compile("纯静态文案")
        assertTrue(staticTpl.isStatic)
        assertEquals(1, staticTpl.segments.size)

        val mixed = parser.compile("满 {{data.threshold | fenToYuan}} 减 {{data.discount ?? '5'}} 元")
        assertFalse(mixed.isStatic)
        assertEquals(5, mixed.segments.size)

        val withPipeInQuotes = parser.compile("{{data.title ?? 'A | B ?? C'}}")
        val interp = withPipeInQuotes.segments[0] as TemplateSegment.Interpolation
        assertEquals("A | B ?? C", interp.fallback)
        assertTrue(interp.pipes.isEmpty())

        // Unclosed braces degrade gracefully to literal text
        val unclosed = parser.compile("Hello {{data.name")
        assertTrue(unclosed.isStatic)
    }

    @Test
    fun templateStringParserRejectsOversizedOrMalformedInterpolations() {
        val strict = TemplateStringParser(maxExpressionLength = 10)
        assertFailsWith<ExpressionCompileException> {
            strict.compile("{{data.tooLongPathHere}}")
        }
        assertFailsWith<ExpressionCompileException> {
            parser.compile("{{123invalid}}")
        }
        assertFailsWith<ExpressionCompileException> {
            parser.compile("{{data.x | date('MM-dd'}}")
        }
    }

    @Test
    fun fenToYuanHandlesAllEdgeCases() {
        fun run(v: Long) = pipes.apply(JsonPrimitive(v), PipeCall("fenToYuan"))?.jsonPrimitive?.content
        assertEquals("0", run(0))
        assertEquals("1", run(100))
        assertEquals("10.5", run(1050))
        assertEquals("10.55", run(1055))
        assertEquals("0.05", run(5))
        assertEquals("-2.5", run(-250))
        // Non-numeric passes through safely
        assertEquals("abc", pipes.apply(JsonPrimitive("abc"), PipeCall("fenToYuan"))?.jsonPrimitive?.content)
        // Null returns null
        assertEquals(JsonNull, pipes.apply(JsonNull, PipeCall("fenToYuan")))
    }

    @Test
    fun numberCompactFormatsThousandsTenThousandsAndHundredMillions() {
        fun run(v: Long) = pipes.apply(JsonPrimitive(v), PipeCall("numberCompact"))?.jsonPrimitive?.content
        assertEquals("0", run(0))
        assertEquals("9999", run(9999))
        assertEquals("1万", run(10_000))
        assertEquals("1.3万", run(12_500))
        assertEquals("1亿", run(100_000_000))
        assertEquals("1.5亿", run(150_000_000))
        assertEquals("-2.5万", run(-25_000))
    }

    @Test
    fun fixedOffsetDateFormatterHandlesSecondsMillisLeapYearAndOffsets() {
        // 2024-02-29 00:00:00 UTC == 1709164800 seconds
        val leapUtcSeconds = 1_709_164_800L
        val utcPipes = PurePipes(FixedOffsetDateFormatter(offsetMinutes = 0))
        val bjPipes = PurePipes(FixedOffsetDateFormatter(offsetMinutes = 8 * 60))

        assertEquals(
            "2024-02-29 00:00:00",
            utcPipes.apply(JsonPrimitive(leapUtcSeconds), PipeCall("date", listOf("yyyy-MM-dd HH:mm:ss")))?.jsonPrimitive?.content,
        )
        assertEquals(
            "2024-02-29 08:00",
            bjPipes.apply(JsonPrimitive(leapUtcSeconds * 1000L), PipeCall("date", listOf("yyyy-MM-dd HH:mm")))?.jsonPrimitive?.content,
        )
    }

    @Test
    fun truncateAndUnknownPipeBehaveSafely() {
        assertEquals("hello", pipes.apply(JsonPrimitive("hello"), PipeCall("truncate", listOf("10")))?.jsonPrimitive?.content)
        assertEquals("hel…", pipes.apply(JsonPrimitive("hello"), PipeCall("truncate", listOf("3")))?.jsonPrimitive?.content)
        assertEquals("", pipes.apply(JsonPrimitive("hello"), PipeCall("truncate", listOf("0")))?.jsonPrimitive?.content)
        assertEquals("raw", pipes.apply(JsonPrimitive("raw"), PipeCall("nonExistentPipe"))?.jsonPrimitive?.content)
    }
}
