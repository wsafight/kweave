package io.kweave.core.registry

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SpiAndFormatterTest {

    private val utc = FixedOffsetDateFormatter(offsetMinutes = 0)
    private val utcPlus8 = FixedOffsetDateFormatter(offsetMinutes = 8 * 60)

    // ---------- FixedOffsetDateFormatter ----------

    @Test
    fun formatsAllPatternTokensWithPadding() {
        // 2025-11-30 10:53:20 UTC
        val epochMs = 1_764_500_000_000L
        assertEquals("2025-11-30 10:53:20", utc.format(epochMs, "yyyy-MM-dd HH:mm:ss"))
        // UTC+8 is exactly 8 hours ahead
        assertEquals("2025-11-30 18:53:20", utcPlus8.format(epochMs, "yyyy-MM-dd HH:mm:ss"))
    }

    @Test
    fun zeroPadsSingleDigitComponents() {
        // 2025-03-05 04:02:09 UTC
        val epochMs = 1_741_147_329_000L
        assertEquals("2025-03-05 04:02:09", utc.format(epochMs, "yyyy-MM-dd HH:mm:ss"))
    }

    @Test
    fun distinguishesMonthTokenFromMinuteToken() {
        // 2025-03-05 04:02:09 UTC -> month=03, minute=02
        val epochMs = 1_741_147_329_000L
        assertEquals("03", utc.format(epochMs, "MM"))
        assertEquals("02", utc.format(epochMs, "mm"))
        assertEquals("03/02", utc.format(epochMs, "MM/mm"))
    }

    @Test
    fun literalCharactersPassThroughUnchanged() {
        val epochMs = 0L
        assertEquals("1970/01/01 00:00:00", utc.format(epochMs, "yyyy/MM/dd HH:mm:ss"))
        assertEquals("year:1970 day:01", utc.format(epochMs, "year:yyyy day:dd"))
        // No quote-escaping mechanism exists: quotes pass through as literal characters
        assertEquals("1970/01/01'T'00:00:00'Z'", utc.format(epochMs, "yyyy/MM/dd'T'HH:mm:ss'Z'"))
        assertEquals("", utc.format(epochMs, ""))
    }

    @Test
    fun epochZeroBoundaryFormatsCorrectly() {
        assertEquals("1970-01-01 00:00:00", utc.format(0L, "yyyy-MM-dd HH:mm:ss"))
        // UTC+8 at epoch 0 is already 08:00 on Jan 1st
        assertEquals("1970-01-01 08:00:00", utcPlus8.format(0L, "yyyy-MM-dd HH:mm:ss"))
        // 999ms after epoch is still the same second
        assertEquals("1970-01-01 00:00:00", utc.format(999L, "yyyy-MM-dd HH:mm:ss"))
    }

    @Test
    fun negativeMillisBeforeEpochFloorCorrectly() {
        // -1ms is one millisecond before the epoch -> 1969-12-31 23:59:59 in UTC
        assertEquals("1969-12-31 23:59:59", utc.format(-1L, "yyyy-MM-dd HH:mm:ss"))
        // Exactly -1000ms is exactly one second before the epoch
        assertEquals("1969-12-31 23:59:59", utc.format(-1000L, "yyyy-MM-dd HH:mm:ss"))
        // -1500ms floors down into 23:59:58 (not truncated toward zero)
        assertEquals("1969-12-31 23:59:58", utc.format(-1500L, "yyyy-MM-dd HH:mm:ss"))
    }

    @Test
    fun farFutureAndLeapYearDatesConvertExactly() {
        // 2100-01-01 00:00:00 UTC (year 2100 is NOT a leap year)
        assertEquals("2100-01-01 00:00:00", utc.format(4_102_444_800_000L, "yyyy-MM-dd HH:mm:ss"))
        // 2000-02-29 existed (year 2000 IS a leap year): 2000-02-29 12:00:00 UTC = 951825600000
        assertEquals("2000-02-29 12:00:00", utc.format(951_825_600_000L, "yyyy-MM-dd HH:mm:ss"))
    }

    @Test
    fun timezoneOffsetCanShiftAcrossDayAndMonthBoundaries() {
        // 2025-03-01 00:30:00 UTC is 2025-02-28 19:30:00 in UTC-5
        val utcMinus5 = FixedOffsetDateFormatter(offsetMinutes = -5 * 60)
        val epochMs = 1_740_789_000_000L // 2025-03-01 00:30:00 UTC
        assertEquals("2025-03-01 00:30:00", utc.format(epochMs, "yyyy-MM-dd HH:mm:ss"))
        assertEquals("2025-02-28 19:30:00", utcMinus5.format(epochMs, "yyyy-MM-dd HH:mm:ss"))
    }

    // ---------- ComponentRegistry ----------

    private fun renderer(type: String): KweaveComponentRenderer = object : KweaveComponentRenderer {
        override val type: String = type
    }

    @Test
    fun registerGetContainsAndTypesWork() {
        val registry = ComponentRegistry()
        assertFalse(registry.contains("coupon"))
        assertNull(registry.get("coupon"))
        assertEquals(emptySet(), registry.registeredTypes())

        val coupon = renderer("coupon")
        val countdown = renderer("countdown")
        registry.register(coupon)
        registry.register(countdown)

        assertTrue(registry.contains("coupon"))
        assertTrue(registry.contains("countdown"))
        assertSame(coupon, registry.get("coupon"))
        assertSame(countdown, registry.get("countdown"))
        assertEquals(setOf("coupon", "countdown"), registry.registeredTypes())
    }

    @Test
    fun reRegisteringSameTypeOverwrites() {
        val registry = ComponentRegistry()
        val first = renderer("coupon")
        val second = renderer("coupon")
        registry.register(first)
        registry.register(second)
        assertSame(second, registry.get("coupon"))
        assertEquals(setOf("coupon"), registry.registeredTypes())
    }

    @Test
    fun registerWithExplicitTypeKeyUsesTheKey() {
        val registry = ComponentRegistry()
        val r = renderer("coupon")
        registry.register("custom_key", r)
        assertTrue(registry.contains("custom_key"))
        assertSame(r, registry.get("custom_key"))
        // The renderer's own type is not automatically registered under its own name
        assertFalse(registry.contains("coupon"))
    }

    // ---------- KweaveClock fun interface ----------

    @Test
    fun clockLambdaProvidesEpochMillis() {
        val clock = KweaveClock { 42L }
        assertEquals(42L, clock.nowEpochMillis())
        var mutableNow = 1L
        val mutableClock = KweaveClock { mutableNow }
        assertEquals(1L, mutableClock.nowEpochMillis())
        mutableNow = 2L
        assertEquals(2L, mutableClock.nowEpochMillis())
    }
}
