package io.kweave.core.evaluator

import io.kweave.core.compiler.PipeCall
import io.kweave.core.registry.KweaveDateFormatter
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Locale controlling language-sensitive formatting pipes such as `numberCompact`.
 */
public enum class KweaveLocale {
    ZH,
    EN,
}

/**
 * Whitelisted, side-effect-free formatting pipes.
 * External registration of arbitrary functions is intentionally disallowed.
 */
public class PurePipes(
    private val dateFormatter: KweaveDateFormatter,
    private val locale: KweaveLocale = KweaveLocale.ZH,
) {
    public fun apply(value: JsonElement?, pipe: PipeCall): JsonElement? {
        if (value == null || value is JsonNull) return value
        return when (pipe.name) {
            "fenToYuan" -> formatFenToYuan(value)
            "numberCompact" -> formatNumberCompact(value)
            "date" -> formatDate(value, pipe.args.firstOrNull() ?: "yyyy-MM-dd")
            "truncate" -> formatTruncate(value, pipe.args.firstOrNull()?.toIntOrNull() ?: 20)
            else -> value // Unknown pipe degrades safely by returning value unchanged
        }
    }

    private fun formatFenToYuan(value: JsonElement): JsonElement {
        val fen = value.asLongOrNull() ?: value.asDoubleOrNull()?.roundToLong() ?: return value
        val negative = fen < 0
        val absFen = abs(fen)
        val yuan = absFen / 100
        val rem = absFen % 100
        val formatted = when {
            rem == 0L -> yuan.toString()
            rem % 10 == 0L -> "$yuan.${rem / 10}"
            else -> "$yuan.${rem.toString().padStart(2, '0')}"
        }
        return JsonPrimitive(if (negative) "-$formatted" else formatted)
    }

    private fun formatNumberCompact(value: JsonElement): JsonElement {
        val num = value.asDoubleOrNull() ?: return value
        val absNum = abs(num)
        val sign = if (num < 0) "-" else ""
        return when (locale) {
            KweaveLocale.ZH -> when {
                absNum >= 100_000_000.0 -> JsonPrimitive("$sign${formatOneDecimal(absNum / 100_000_000.0)}亿")
                absNum >= 10_000.0 -> JsonPrimitive("$sign${formatOneDecimal(absNum / 10_000.0)}万")
                else -> formatPlainNumber(num)
            }
            KweaveLocale.EN -> when {
                absNum >= 1_000_000_000.0 -> JsonPrimitive("$sign${formatOneDecimal(absNum / 1_000_000_000.0)}B")
                absNum >= 1_000_000.0 -> JsonPrimitive("$sign${formatOneDecimal(absNum / 1_000_000.0)}M")
                absNum >= 1_000.0 -> JsonPrimitive("$sign${formatOneDecimal(absNum / 1_000.0)}K")
                else -> formatPlainNumber(num)
            }
        }
    }

    private fun formatPlainNumber(num: Double): JsonPrimitive {
        val asLong = num.toLong()
        return if (asLong.toDouble() == num) JsonPrimitive(asLong.toString()) else JsonPrimitive(num.toString())
    }

    private fun formatOneDecimal(v: Double): String {
        val tenths = (v * 10.0).roundToLong()
        val whole = tenths / 10
        val frac = tenths % 10
        return if (frac == 0L) whole.toString() else "$whole.$frac"
    }

    private fun formatDate(value: JsonElement, pattern: String): JsonElement {
        val ts = value.asLongOrNull() ?: return value
        // Auto-normalize Unix seconds (< 1e11) to milliseconds
        val millis = if (ts in 1L..99_999_999_999L) ts * 1000L else ts
        return JsonPrimitive(dateFormatter.format(millis, pattern))
    }

    private fun formatTruncate(value: JsonElement, maxLen: Int): JsonElement {
        val text = value.asDisplayString()
        if (maxLen <= 0) return JsonPrimitive("")
        if (text.length <= maxLen) return JsonPrimitive(text)
        return JsonPrimitive(text.substring(0, maxLen) + "…")
    }
}
