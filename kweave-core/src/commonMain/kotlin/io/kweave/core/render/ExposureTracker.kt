package io.kweave.core.render

import io.kweave.core.evaluator.EvaluatedTrack
import io.kweave.core.registry.KweaveClock
import io.kweave.core.registry.KweaveTrackHandler

/**
 * Pure-KMP exposure tracker implementing the Kweave visibility contract:
 * triggers [KweaveTrackHandler.onExpose] when a node stays visible with
 * `visibleRatio >= minVisibleRatio` (default 50%) for at least `minDwellMs` (default 300ms),
 * deduplicated per `(nodeKey, spm)` within the current lifecycle.
 */
public class ExposureTracker(
    private val clock: KweaveClock,
    private val trackHandler: KweaveTrackHandler,
    private val minVisibleRatio: Float = DEFAULT_MIN_VISIBLE_RATIO,
    private val minDwellMs: Long = DEFAULT_MIN_DWELL_MS,
) {
    private data class ExposureKey(val nodeKey: String, val spm: String)

    private data class PendingExposure(
        val track: EvaluatedTrack,
        val visibleSinceMs: Long,
    )

    private val reported = HashSet<ExposureKey>()
    private val pending = LinkedHashMap<ExposureKey, PendingExposure>()

    /**
     * Called by the host UI layer (e.g. Kuikly `appear` / scroll visibility callback)
     * whenever a tracked node's visible fraction changes.
     */
    public fun onVisibilityChanged(
        nodeKey: String,
        track: EvaluatedTrack,
        visibleRatio: Float,
    ) {
        val key = ExposureKey(nodeKey, track.spm)
        if (key in reported) return

        val now = clock.nowEpochMillis()
        if (visibleRatio < minVisibleRatio) {
            pending.remove(key)
            return
        }

        val existing = pending[key]
        if (existing == null) {
            if (minDwellMs <= 0L) {
                emit(key, track)
            } else {
                pending[key] = PendingExposure(track = track, visibleSinceMs = now)
            }
        } else if (now - existing.visibleSinceMs >= minDwellMs) {
            pending.remove(key)
            emit(key, existing.track)
        }
    }

    /**
     * Evaluates all currently pending exposures against the current clock timestamp.
     * Can be driven by a single lightweight host frame/timer tick instead of per-node timers.
     */
    public fun flushPending() {
        if (pending.isEmpty()) return
        val now = clock.nowEpochMillis()
        val readyKeys = ArrayList<ExposureKey>()
        for ((key, entry) in pending) {
            if (now - entry.visibleSinceMs >= minDwellMs) {
                readyKeys.add(key)
            }
        }
        for (key in readyKeys) {
            val entry = pending.remove(key) ?: continue
            if (key !in reported) {
                emit(key, entry.track)
            }
        }
    }

    /**
     * Clears pending and deduplicated exposure records (e.g. when a feed refreshes or card rebinds).
     */
    public fun reset() {
        reported.clear()
        pending.clear()
    }

    public fun reportedCount(): Int = reported.size

    private fun emit(key: ExposureKey, track: EvaluatedTrack) {
        reported.add(key)
        trackHandler.onExpose(track.spm, track.eventId, track.params)
    }

    public companion object {
        public const val DEFAULT_MIN_VISIBLE_RATIO: Float = 0.5f
        public const val DEFAULT_MIN_DWELL_MS: Long = 300L
    }
}
