package io.kweave.core.registry

import kotlinx.serialization.json.JsonObject

/**
 * Pure-KMP clock SPI providing `env.now` snapshot epoch milliseconds without `expect/actual`.
 */
public fun interface KweaveClock {
    public fun nowEpochMillis(): Long
}

/**
 * Pure-KMP date formatter SPI for the `date(pattern)` formatting pipe.
 */
public fun interface KweaveDateFormatter {
    public fun format(epochMillis: Long, pattern: String): String
}

/**
 * Pure-Kotlin UTC/fixed-offset date formatter supporting `yyyy`, `MM`, `dd`, `HH`, `mm`, `ss`.
 * Zero platform dependencies or `expect/actual`.
 */
public class FixedOffsetDateFormatter(
    private val offsetMinutes: Int = 8 * 60, // Default UTC+8
) : KweaveDateFormatter {
    override fun format(epochMillis: Long, pattern: String): String {
        val totalSeconds = floorDiv(epochMillis, 1000L) + offsetMinutes * 60L
        val daysSinceEpoch = floorDiv(totalSeconds, 86_400L)
        val secondsOfDay = floorMod(totalSeconds, 86_400L).toInt()

        val (year, month, day) = civilFromDays(daysSinceEpoch)
        val hour = secondsOfDay / 3600
        val minute = (secondsOfDay % 3600) / 60
        val second = secondsOfDay % 60

        val sb = StringBuilder(pattern.length + 4)
        var i = 0
        val n = pattern.length
        while (i < n) {
            when {
                pattern.startsWith("yyyy", i) -> { appendPadded(sb, year, 4); i += 4 }
                pattern.startsWith("MM", i) -> { appendPadded(sb, month, 2); i += 2 }
                pattern.startsWith("dd", i) -> { appendPadded(sb, day, 2); i += 2 }
                pattern.startsWith("HH", i) -> { appendPadded(sb, hour, 2); i += 2 }
                pattern.startsWith("mm", i) -> { appendPadded(sb, minute, 2); i += 2 }
                pattern.startsWith("ss", i) -> { appendPadded(sb, second, 2); i += 2 }
                else -> { sb.append(pattern[i]); i++ }
            }
        }
        return sb.toString()
    }

    private fun appendPadded(sb: StringBuilder, value: Int, width: Int) {
        val str = value.toString()
        repeat((width - str.length).coerceAtLeast(0)) { sb.append('0') }
        sb.append(str)
    }

    // Howard Hinnant's civil-from-days algorithm (exact Gregorian calendar conversion in O(1))
    private fun civilFromDays(zInput: Long): Triple<Int, Int, Int> {
        val z = zInput + 719_468L
        val era = (if (z >= 0) z else z - 146_096L) / 146_097L
        val doe = z - era * 146_097L
        val yoe = (doe - doe / 1460L + doe / 36_524L - doe / 146_096L) / 365L
        val y = yoe + era * 400L
        val doy = doe - (365L * yoe + yoe / 4L - yoe / 100L)
        val mp = (5L * doy + 2L) / 153L
        val d = doy - (153L * mp + 2L) / 5L + 1L
        val m = mp + (if (mp < 10L) 3L else -9L)
        val year = y + (if (m <= 2L) 1L else 0L)
        return Triple(year.toInt(), m.toInt(), d.toInt())
    }

    private fun floorDiv(a: Long, b: Long): Long {
        var r = a / b
        if ((a xor b) < 0 && r * b != a) r--
        return r
    }

    private fun floorMod(a: Long, b: Long): Long = a - floorDiv(a, b) * b
}

/**
 * SPI representing a host-registered semantic component (e.g. `coupon`, `countdown`, `skuCard`).
 */
public interface KweaveComponentRenderer {
    public val type: String
}

/**
 * Plugin registry separating frozen core primitives from extensible business semantic components.
 */
public class ComponentRegistry {
    private val renderers = LinkedHashMap<String, KweaveComponentRenderer>()

    public fun register(renderer: KweaveComponentRenderer) {
        renderers[renderer.type] = renderer
    }

    public fun register(type: String, renderer: KweaveComponentRenderer) {
        renderers[type] = renderer
    }

    public fun contains(type: String): Boolean = renderers.containsKey(type)

    public fun get(type: String): KweaveComponentRenderer? = renderers[type]

    public fun registeredTypes(): Set<String> = renderers.keys.toSet()
}

/**
 * Host callback for handling validated declarative actions.
 */
public interface KweaveActionHandler {
    public fun onNavigate(url: String, fallbackUrl: String?)
    public fun onDispatch(name: String, params: JsonObject)
}

/**
 * Host callback for built-in click & exposure tracking.
 */
public interface KweaveTrackHandler {
    public fun onClick(spm: String, eventId: String?, params: JsonObject)
    public fun onExpose(spm: String, eventId: String?, params: JsonObject)
}
