package io.kweave.core.evaluator

import io.kweave.core.EvaluateResult
import io.kweave.core.KweaveEngine

/**
 * Input descriptor for pre-evaluating an upcoming feed card before it enters the viewport.
 */
public data class FeedCardRequest(
    val cardKey: String,
    val templateJson: String,
    val dataJson: String,
    val userJson: String? = null,
    val templateId: String? = null,
    val templateHash: String? = null,
    val platform: String = "common",
    val darkMode: Boolean = false,
)

/**
 * Lightweight LRU pre-evaluator for high-frequency scrolling feeds.
 *
 * Pre-evaluates immutable [EvaluateResult] trees ahead of viewport entry so the UI thread
 * can mount ready-to-render [EvaluatedNode] trees with minimal main-thread work.
 *
 * **Thread confinement**: shares the engine's single-thread contract — do NOT call [preEvaluate]
 * from a background worker while the UI thread uses the same engine instance; the backing
 * [io.kweave.core.cache.TemplateCache] is unsynchronized. Pre-evaluate on the UI thread during
 * idle slots, or use a dedicated engine instance per thread (results are immutable and freely
 * shareable once produced).
 */
public class KweaveFeedPreEvaluator(
    private val engine: KweaveEngine,
    private val maxCapacity: Int = 32,
) {
    init {
        require(maxCapacity > 0) { "maxCapacity must be > 0" }
    }

    private val results = LinkedHashMap<String, EvaluateResult>()

    public val size: Int
        get() = results.size

    /**
     * Pre-evaluates a batch of upcoming cards, skipping keys already cached.
     * Returns the number of newly evaluated cards.
     */
    public fun preEvaluate(requests: List<FeedCardRequest>): Int {
        var evaluated = 0
        for (req in requests) {
            if (req.cardKey in results) continue
            val res = engine.evaluate(
                templateJson = req.templateJson,
                dataJson = req.dataJson,
                userJson = req.userJson,
                templateId = req.templateId,
                templateHash = req.templateHash,
                platform = req.platform,
                darkMode = req.darkMode,
            )
            put(req.cardKey, res)
            evaluated++
        }
        return evaluated
    }

    public fun peek(cardKey: String): EvaluateResult? {
        val value = results.remove(cardKey) ?: return null
        results[cardKey] = value
        return value
    }

    public fun consume(cardKey: String): EvaluateResult? = results.remove(cardKey)

    public fun invalidate(cardKey: String) {
        results.remove(cardKey)
    }

    public fun clear() {
        results.clear()
    }

    private fun put(key: String, value: EvaluateResult) {
        results.remove(key)
        results[key] = value
        while (results.size > maxCapacity) {
            val eldest = results.keys.firstOrNull() ?: break
            results.remove(eldest)
        }
    }
}
