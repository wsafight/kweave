package io.kweave.core.compiler

/**
 * Pure formatting pipe invocation compiled from `| pipeName` or `| pipeName('arg')`.
 */
public data class PipeCall(
    val name: String,
    val args: List<String> = emptyList(),
)

/**
 * Pre-compiled segment of a template string, e.g. `"{{item.expireAt | date('MM-dd')}} 到期"`.
 */
public sealed interface TemplateSegment {
    public data class Literal(val text: String) : TemplateSegment
    public data class Interpolation(
        val path: DataPath,
        val fallback: String? = null,
        val pipes: List<PipeCall> = emptyList(),
    ) : TemplateSegment
}

public data class CompiledTemplateString(
    val raw: String,
    val segments: List<TemplateSegment>,
) {
    /** Precomputed at construction: hot paths query this for every interpolated string. */
    public val isStatic: Boolean = segments.all { it is TemplateSegment.Literal }
}

/**
 * Cold-path parser for template interpolation strings:
 * - `"{{data.user.name}}"`
 * - `"{{data.bannerTitle ?? '限时活动'}}"`
 * - `"{{item.amountFen | fenToYuan}}"`
 * - `"{{item.expireAt | date('MM-dd HH:mm')}} 截止"`
 */
public class TemplateStringParser(
    private val maxExpressionLength: Int,
) {
    public fun compile(raw: String): CompiledTemplateString {
        if (!raw.contains("{{")) {
            return CompiledTemplateString(raw, listOf(TemplateSegment.Literal(raw)))
        }

        val segments = ArrayList<TemplateSegment>()
        var cursor = 0
        while (cursor < raw.length) {
            val openIdx = raw.indexOf("{{", cursor)
            if (openIdx == -1) {
                segments.add(TemplateSegment.Literal(raw.substring(cursor)))
                break
            }
            if (openIdx > cursor) {
                segments.add(TemplateSegment.Literal(raw.substring(cursor, openIdx)))
            }
            val closeIdx = findClosingBraces(raw, openIdx + 2)
            if (closeIdx == -1) {
                // Unclosed braces: degrade gracefully to literal text
                segments.add(TemplateSegment.Literal(raw.substring(openIdx)))
                break
            }
            val body = raw.substring(openIdx + 2, closeIdx).trim()
            if (body.length > maxExpressionLength) {
                throw ExpressionCompileException("Template interpolation exceeds max length ($maxExpressionLength)")
            }
            segments.add(parseInterpolation(body))
            cursor = closeIdx + 2
        }
        return CompiledTemplateString(raw, segments)
    }

    private fun parseInterpolation(body: String): TemplateSegment.Interpolation {
        val parts = splitOutsideQuotes(body, '|')
        val head = parts.first().trim()

        val coalesceIdx = indexOfOutsideQuotes(head, "??")
        val pathPart: String
        val fallbackLiteral: String?
        if (coalesceIdx != -1) {
            pathPart = head.substring(0, coalesceIdx).trim()
            fallbackLiteral = unquote(head.substring(coalesceIdx + 2).trim())
        } else {
            pathPart = head
            fallbackLiteral = null
        }

        val path = DataPath.parse(pathPart)
            ?: throw ExpressionCompileException("Invalid template path: $pathPart")

        val pipes = parts.drop(1).map { parsePipe(it.trim()) }
        return TemplateSegment.Interpolation(path = path, fallback = fallbackLiteral, pipes = pipes)
    }

    private fun parsePipe(rawPipe: String): PipeCall {
        val parenIdx = rawPipe.indexOf('(')
        if (parenIdx == -1) {
            if (rawPipe.isEmpty()) throw ExpressionCompileException("Empty pipe name")
            return PipeCall(name = rawPipe)
        }
        if (!rawPipe.endsWith(')')) {
            throw ExpressionCompileException("Unclosed pipe argument list: $rawPipe")
        }
        val name = rawPipe.substring(0, parenIdx).trim()
        if (name.isEmpty()) throw ExpressionCompileException("Empty pipe name")
        val argsBody = rawPipe.substring(parenIdx + 1, rawPipe.length - 1).trim()
        val args = if (argsBody.isEmpty()) {
            emptyList()
        } else {
            splitOutsideQuotes(argsBody, ',').map { unquote(it.trim()) }
        }
        return PipeCall(name = name, args = args)
    }

    private fun findClosingBraces(input: String, startIndex: Int): Int {
        var inQuote: Char? = null
        var i = startIndex
        val n = input.length
        while (i < n) {
            val c = input[i]
            if (inQuote != null) {
                if (c == '\\' && i + 1 < n) {
                    i += 2
                    continue
                }
                if (c == inQuote) inQuote = null
            } else {
                if (c == '\'' || c == '"') {
                    inQuote = c
                } else if (c == '}' && i + 1 < n && input[i + 1] == '}') {
                    return i
                }
            }
            i++
        }
        return -1
    }

    private fun unquote(raw: String): String {
        if (raw.length >= 2 && ((raw.startsWith('\'') && raw.endsWith('\'')) || (raw.startsWith('"') && raw.endsWith('"')))) {
            val inner = raw.substring(1, raw.length - 1)
            if ('\\' !in inner) return inner
            val sb = StringBuilder(inner.length)
            var i = 0
            while (i < inner.length) {
                if (inner[i] == '\\' && i + 1 < inner.length) {
                    sb.append(inner[i + 1])
                    i += 2
                } else {
                    sb.append(inner[i])
                    i++
                }
            }
            return sb.toString()
        }
        return raw
    }

    private fun splitOutsideQuotes(input: String, delimiter: Char): List<String> {
        val result = ArrayList<String>()
        var inQuote: Char? = null
        var start = 0
        var i = 0
        while (i < input.length) {
            val c = input[i]
            if (inQuote != null) {
                if (c == '\\' && i + 1 < input.length) {
                    i += 2
                    continue
                }
                if (c == inQuote) inQuote = null
            } else {
                if (c == '\'' || c == '"') {
                    inQuote = c
                } else if (c == delimiter) {
                    result.add(input.substring(start, i))
                    start = i + 1
                }
            }
            i++
        }
        result.add(input.substring(start))
        return result
    }

    private fun indexOfOutsideQuotes(input: String, needle: String): Int {
        var inQuote: Char? = null
        var i = 0
        while (i <= input.length - needle.length) {
            val c = input[i]
            if (inQuote != null) {
                if (c == '\\' && i + 1 < input.length) {
                    i += 2
                    continue
                }
                if (c == inQuote) inQuote = null
            } else {
                if (c == '\'' || c == '"') {
                    inQuote = c
                } else if (input.startsWith(needle, i)) {
                    return i
                }
            }
            i++
        }
        return -1
    }
}
