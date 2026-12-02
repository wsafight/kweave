package io.kweave.core.compiler

/**
 * Path segment inside a data lookup expression, e.g. `data.coupons[0].title` or `data.coupons.length`.
 */
public sealed interface PathSegment {
    public data class Property(val name: String) : PathSegment
    public data class Index(val index: Int) : PathSegment
}

public data class DataPath(
    val root: String,
    val segments: List<PathSegment>,
) {
    public companion object {
        public fun parse(raw: String): DataPath? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            var pos = 0
            val len = trimmed.length

            fun readIdent(): String? {
                val start = pos
                if (pos >= len || !(trimmed[pos].isLetter() || trimmed[pos] == '_')) return null
                pos++
                while (pos < len && (trimmed[pos].isLetterOrDigit() || trimmed[pos] == '_')) {
                    pos++
                }
                return trimmed.substring(start, pos)
            }

            val root = readIdent() ?: return null
            val segments = ArrayList<PathSegment>()
            while (pos < len) {
                when (trimmed[pos]) {
                    '.' -> {
                        pos++
                        val prop = readIdent() ?: return null
                        segments.add(PathSegment.Property(prop))
                    }
                    '[' -> {
                        pos++
                        val numStart = pos
                        while (pos < len && trimmed[pos].isDigit()) pos++
                        if (pos == numStart || pos >= len || trimmed[pos] != ']') return null
                        val idx = trimmed.substring(numStart, pos).toIntOrNull() ?: return null
                        pos++ // consume ']'
                        segments.add(PathSegment.Index(idx))
                    }
                    else -> return null
                }
            }
            return DataPath(root, segments)
        }
    }
}

public enum class CompareOp {
    EQ, NEQ, GT, GTE, LT, LTE
}

/**
 * Non-Turing-complete AST for `visible` boolean expressions.
 */
public sealed interface ExprNode {
    public data class BoolLiteral(val value: Boolean) : ExprNode
    public data class NumberLiteral(val value: Double) : ExprNode
    public data class StringLiteral(val value: String) : ExprNode
    public data object NullLiteral : ExprNode
    public data class PathRef(val path: DataPath) : ExprNode
    public data class Not(val operand: ExprNode) : ExprNode
    public data class Compare(val left: ExprNode, val op: CompareOp, val right: ExprNode) : ExprNode
    public data class And(val left: ExprNode, val right: ExprNode) : ExprNode
    public data class Or(val left: ExprNode, val right: ExprNode) : ExprNode
}

public class ExpressionCompileException(message: String) : RuntimeException(message)

/**
 * Recursive-descent parser strictly implementing the Formal EBNF grammar:
 * ```
 * expr     := or_expr ;
 * or_expr  := and_expr ( "||" and_expr )* ;
 * and_expr := not_expr ( "&&" not_expr )* ;
 * not_expr := "!" not_expr | cmp_expr ;
 * cmp_expr := primary ( ( "==" | "!=" | ">" | ">=" | "<" | "<=" ) primary )? ;
 * primary  := literal | path | "(" expr ")" ;
 * ```
 */
public class ExpressionParser(
    private val maxLength: Int,
    private val maxAstDepth: Int,
) {
    private sealed interface Token {
        data object Or : Token
        data object And : Token
        data object Not : Token
        data class Cmp(val op: CompareOp) : Token
        data object LParen : Token
        data object RParen : Token
        data class BoolTok(val value: Boolean) : Token
        data class NumTok(val value: Double) : Token
        data class StrTok(val value: String) : Token
        data object NullTok : Token
        data class PathTok(val path: DataPath) : Token
        data object Eof : Token
    }

    public fun parse(rawExpression: String): ExprNode {
        val unwrapped = unwrapBraces(rawExpression)
        if (unwrapped.length > maxLength) {
            throw ExpressionCompileException("Expression exceeds max length ($maxLength)")
        }
        val tokens = tokenize(unwrapped)
        val state = ParserState(tokens, maxAstDepth)
        val node = state.parseOr(depth = 1)
        if (state.peek() != Token.Eof) {
            throw ExpressionCompileException("Unexpected trailing token: ${state.peek()}")
        }
        return node
    }

    private fun unwrapBraces(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.startsWith("{{") && trimmed.endsWith("}}") && trimmed.length >= 4) {
            trimmed.substring(2, trimmed.length - 2).trim()
        } else {
            trimmed
        }
    }

    private fun tokenize(input: String): List<Token> {
        val tokens = ArrayList<Token>()
        var i = 0
        val n = input.length

        while (i < n) {
            val c = input[i]
            when {
                c.isWhitespace() -> i++
                c == '(' -> { tokens.add(Token.LParen); i++ }
                c == ')' -> { tokens.add(Token.RParen); i++ }
                c == '|' && i + 1 < n && input[i + 1] == '|' -> { tokens.add(Token.Or); i += 2 }
                c == '&' && i + 1 < n && input[i + 1] == '&' -> { tokens.add(Token.And); i += 2 }
                c == '=' && i + 1 < n && input[i + 1] == '=' -> { tokens.add(Token.Cmp(CompareOp.EQ)); i += 2 }
                c == '!' && i + 1 < n && input[i + 1] == '=' -> { tokens.add(Token.Cmp(CompareOp.NEQ)); i += 2 }
                c == '!' -> { tokens.add(Token.Not); i++ }
                c == '>' && i + 1 < n && input[i + 1] == '=' -> { tokens.add(Token.Cmp(CompareOp.GTE)); i += 2 }
                c == '>' -> { tokens.add(Token.Cmp(CompareOp.GT)); i++ }
                c == '<' && i + 1 < n && input[i + 1] == '=' -> { tokens.add(Token.Cmp(CompareOp.LTE)); i += 2 }
                c == '<' -> { tokens.add(Token.Cmp(CompareOp.LT)); i++ }
                c == '\'' || c == '"' -> {
                    val quote = c
                    i++
                    val sb = StringBuilder()
                    var closed = false
                    while (i < n) {
                        val ch = input[i]
                        if (ch == '\\' && i + 1 < n) {
                            sb.append(input[i + 1])
                            i += 2
                        } else if (ch == quote) {
                            closed = true
                            i++
                            break
                        } else {
                            sb.append(ch)
                            i++
                        }
                    }
                    if (!closed) throw ExpressionCompileException("Unterminated string literal")
                    tokens.add(Token.StrTok(sb.toString()))
                }
                c.isDigit() || (c == '-' && i + 1 < n && input[i + 1].isDigit()) -> {
                    val start = i
                    if (c == '-') i++
                    while (i < n && input[i].isDigit()) i++
                    if (i < n && input[i] == '.' && i + 1 < n && input[i + 1].isDigit()) {
                        i++
                        while (i < n && input[i].isDigit()) i++
                    }
                    val num = input.substring(start, i).toDoubleOrNull()
                        ?: throw ExpressionCompileException("Invalid number literal")
                    tokens.add(Token.NumTok(num))
                }
                c.isLetter() || c == '_' -> {
                    val start = i
                    while (i < n && (input[i].isLetterOrDigit() || input[i] == '_' || input[i] == '.' || input[i] == '[' || input[i] == ']')) {
                        i++
                    }
                    val rawWord = input.substring(start, i)
                    when (rawWord) {
                        "true" -> tokens.add(Token.BoolTok(true))
                        "false" -> tokens.add(Token.BoolTok(false))
                        "null" -> tokens.add(Token.NullTok)
                        else -> {
                            val path = DataPath.parse(rawWord)
                                ?: throw ExpressionCompileException("Invalid path identifier: $rawWord")
                            tokens.add(Token.PathTok(path))
                        }
                    }
                }
                else -> throw ExpressionCompileException("Unsupported character '$c' in expression")
            }
        }
        tokens.add(Token.Eof)
        return tokens
    }

    private class ParserState(
        private val tokens: List<Token>,
        private val maxDepth: Int,
    ) {
        private var idx = 0

        fun peek(): Token = tokens[idx]
        fun consume(): Token = tokens[idx++]

        private fun checkDepth(depth: Int) {
            if (depth > maxDepth) {
                throw ExpressionCompileException("Expression AST exceeds max depth ($maxDepth)")
            }
        }

        fun parseOr(depth: Int): ExprNode {
            checkDepth(depth)
            var left = parseAnd(depth)
            var curDepth = depth
            while (peek() == Token.Or) {
                consume()
                curDepth++
                checkDepth(curDepth)
                val right = parseAnd(curDepth)
                left = ExprNode.Or(left, right)
            }
            return left
        }

        private fun parseAnd(depth: Int): ExprNode {
            checkDepth(depth)
            var left = parseNot(depth)
            var curDepth = depth
            while (peek() == Token.And) {
                consume()
                curDepth++
                checkDepth(curDepth)
                val right = parseNot(curDepth)
                left = ExprNode.And(left, right)
            }
            return left
        }

        private fun parseNot(depth: Int): ExprNode {
            checkDepth(depth)
            return if (peek() == Token.Not) {
                consume()
                ExprNode.Not(parseNot(depth + 1))
            } else {
                parseCompare(depth)
            }
        }

        private fun parseCompare(depth: Int): ExprNode {
            checkDepth(depth)
            val left = parsePrimary(depth)
            val next = peek()
            return if (next is Token.Cmp) {
                consume()
                checkDepth(depth + 1)
                val right = parsePrimary(depth + 1)
                ExprNode.Compare(left, next.op, right)
            } else {
                left
            }
        }

        private fun parsePrimary(depth: Int): ExprNode {
            checkDepth(depth)
            return when (val tok = consume()) {
                is Token.BoolTok -> ExprNode.BoolLiteral(tok.value)
                is Token.NumTok -> ExprNode.NumberLiteral(tok.value)
                is Token.StrTok -> ExprNode.StringLiteral(tok.value)
                is Token.NullTok -> ExprNode.NullLiteral
                is Token.PathTok -> ExprNode.PathRef(tok.path)
                is Token.LParen -> {
                    val inner = parseOr(depth + 1)
                    if (consume() != Token.RParen) {
                        throw ExpressionCompileException("Expected closing ')'")
                    }
                    inner
                }
                else -> throw ExpressionCompileException("Unexpected token: $tok")
            }
        }
    }
}
