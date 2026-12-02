package io.kweave.core.render

import io.kweave.core.evaluator.EvaluatedTrack
import io.kweave.core.registry.KweaveClock
import io.kweave.core.registry.KweaveTrackHandler
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ExposureTrackerTest {

    private class FakeClock(startMs: Long = 0L) {
        var now: Long = startMs
        val clock: KweaveClock = KweaveClock { now }
    }

    private class RecordingTrackHandler : KweaveTrackHandler {
        val clicks = mutableListOf<String>()
        val exposures = mutableListOf<Pair<String, String?>>()

        override fun onClick(spm: String, eventId: String?, params: JsonObject) {
            clicks.add(spm)
        }

        override fun onExpose(spm: String, eventId: String?, params: JsonObject) {
            exposures.add(spm to eventId)
        }
    }

    private fun track(spm: String, eventId: String? = null): EvaluatedTrack =
        EvaluatedTrack(spm = spm, eventId = eventId, params = JsonObject(emptyMap()))

    private fun newTracker(
        handler: RecordingTrackHandler,
        clock: KweaveClock,
        minVisibleRatio: Float = ExposureTracker.DEFAULT_MIN_VISIBLE_RATIO,
        minDwellMs: Long = ExposureTracker.DEFAULT_MIN_DWELL_MS,
    ): ExposureTracker = ExposureTracker(
        clock = clock,
        trackHandler = handler,
        minVisibleRatio = minVisibleRatio,
        minDwellMs = minDwellMs,
    )

    @Test
    fun exposureFiresAfterMinDwellElapsed() {
        val fake = FakeClock()
        val handler = RecordingTrackHandler()
        val tracker = newTracker(handler, fake.clock)
        val t = track("home.card.1", "evt1")

        tracker.onVisibilityChanged("n1", t, visibleRatio = 0.6f)
        assertTrue(handler.exposures.isEmpty())

        fake.now = 299L
        tracker.onVisibilityChanged("n1", t, visibleRatio = 0.6f)
        assertTrue(handler.exposures.isEmpty())

        fake.now = 300L
        tracker.onVisibilityChanged("n1", t, visibleRatio = 0.6f)
        assertEquals(listOf<Pair<String, String?>>("home.card.1" to "evt1"), handler.exposures)
        assertEquals(1, tracker.reportedCount())
    }

    @Test
    fun visibilityDropBelowRatioResetsDwellTimer() {
        val fake = FakeClock()
        val handler = RecordingTrackHandler()
        val tracker = newTracker(handler, fake.clock)
        val t = track("home.card.reset")

        tracker.onVisibilityChanged("n1", t, visibleRatio = 0.8f)
        fake.now = 250L
        // Drops below threshold before dwell completes — pending entry removed.
        tracker.onVisibilityChanged("n1", t, visibleRatio = 0.2f)

        fake.now = 260L
        tracker.onVisibilityChanged("n1", t, visibleRatio = 0.8f)
        fake.now = 550L // 290ms after re-appear — not enough for the restarted timer
        tracker.onVisibilityChanged("n1", t, visibleRatio = 0.8f)
        assertTrue(handler.exposures.isEmpty())

        fake.now = 561L // 301ms after re-appear at t=260
        tracker.onVisibilityChanged("n1", t, visibleRatio = 0.8f)
        assertEquals(1, handler.exposures.size)
    }

    @Test
    fun belowThresholdRatioNeverStartsPending() {
        val fake = FakeClock()
        val handler = RecordingTrackHandler()
        val tracker = newTracker(handler, fake.clock)
        val t = track("home.card.low")

        tracker.onVisibilityChanged("n1", t, visibleRatio = 0.49f)
        fake.now = 10_000L
        tracker.flushPending()
        assertTrue(handler.exposures.isEmpty())
        assertEquals(0, tracker.reportedCount())
    }

    @Test
    fun exactThresholdRatioQualifies() {
        val fake = FakeClock()
        val handler = RecordingTrackHandler()
        val tracker = newTracker(handler, fake.clock)
        val t = track("home.card.exact")

        tracker.onVisibilityChanged("n1", t, visibleRatio = 0.5f)
        fake.now = 300L
        tracker.flushPending()
        assertEquals(1, handler.exposures.size)
    }

    @Test
    fun sameKeyAndSpmNeverReportsTwice() {
        val fake = FakeClock()
        val handler = RecordingTrackHandler()
        val tracker = newTracker(handler, fake.clock)
        val t = track("home.card.dedup")

        tracker.onVisibilityChanged("n1", t, visibleRatio = 1.0f)
        fake.now = 300L
        tracker.onVisibilityChanged("n1", t, visibleRatio = 1.0f)
        assertEquals(1, handler.exposures.size)

        // Long dwell afterwards must not re-report.
        fake.now = 100_000L
        tracker.onVisibilityChanged("n1", t, visibleRatio = 1.0f)
        tracker.flushPending()
        assertEquals(1, handler.exposures.size)
        assertEquals(1, tracker.reportedCount())
    }

    @Test
    fun differentNodeKeyOrSpmBothReport() {
        val fake = FakeClock()
        val handler = RecordingTrackHandler()
        val tracker = newTracker(handler, fake.clock)

        // Same spm, different nodeKey.
        tracker.onVisibilityChanged("n1", track("spm.shared"), visibleRatio = 1.0f)
        tracker.onVisibilityChanged("n2", track("spm.shared"), visibleRatio = 1.0f)
        // Same nodeKey, different spm.
        tracker.onVisibilityChanged("n1", track("spm.other"), visibleRatio = 1.0f)

        fake.now = 300L
        tracker.flushPending()
        assertEquals(3, handler.exposures.size)
        assertEquals(3, tracker.reportedCount())
    }

    @Test
    fun flushPendingEmitsReadyAndKeepsUnready() {
        val fake = FakeClock()
        val handler = RecordingTrackHandler()
        val tracker = newTracker(handler, fake.clock)

        tracker.onVisibilityChanged("early", track("spm.early"), visibleRatio = 1.0f)
        fake.now = 200L
        tracker.onVisibilityChanged("late", track("spm.late"), visibleRatio = 1.0f)

        fake.now = 350L // early ready (350ms), late not (150ms)
        tracker.flushPending()
        assertEquals(listOf<Pair<String, String?>>("spm.early" to null), handler.exposures)

        fake.now = 500L // late now ready (300ms)
        tracker.flushPending()
        assertEquals(listOf<Pair<String, String?>>("spm.early" to null, "spm.late" to null), handler.exposures)
    }

    @Test
    fun flushPendingWithNothingPendingIsNoOp() {
        val fake = FakeClock()
        val handler = RecordingTrackHandler()
        val tracker = newTracker(handler, fake.clock)

        tracker.flushPending()
        fake.now = 1_000L
        tracker.flushPending()
        assertTrue(handler.exposures.isEmpty())
    }

    @Test
    fun zeroDwellEmitsImmediately() {
        val fake = FakeClock()
        val handler = RecordingTrackHandler()
        val tracker = newTracker(handler, fake.clock, minDwellMs = 0L)

        tracker.onVisibilityChanged("n1", track("spm.instant"), visibleRatio = 0.5f)
        assertEquals(listOf<Pair<String, String?>>("spm.instant" to null), handler.exposures)
    }

    @Test
    fun resetClearsDedupAndPendingState() {
        val fake = FakeClock()
        val handler = RecordingTrackHandler()
        val tracker = newTracker(handler, fake.clock)
        val t = track("spm.rebind")

        tracker.onVisibilityChanged("n1", t, visibleRatio = 1.0f)
        fake.now = 300L
        tracker.flushPending()
        assertEquals(1, handler.exposures.size)
        assertEquals(1, tracker.reportedCount())

        tracker.reset()
        assertEquals(0, tracker.reportedCount())

        // Same key/spm can report again after reset (e.g. card rebind).
        tracker.onVisibilityChanged("n1", t, visibleRatio = 1.0f)
        fake.now = 600L
        tracker.flushPending()
        assertEquals(2, handler.exposures.size)
    }

    @Test
    fun customMinVisibleRatioIsRespected() {
        val fake = FakeClock()
        val handler = RecordingTrackHandler()
        val tracker = newTracker(handler, fake.clock, minVisibleRatio = 0.9f)
        val t = track("spm.strict")

        tracker.onVisibilityChanged("n1", t, visibleRatio = 0.8f)
        fake.now = 10_000L
        tracker.flushPending()
        assertTrue(handler.exposures.isEmpty())

        tracker.onVisibilityChanged("n1", t, visibleRatio = 0.95f)
        fake.now = 10_300L
        tracker.flushPending()
        assertEquals(1, handler.exposures.size)
    }
}
