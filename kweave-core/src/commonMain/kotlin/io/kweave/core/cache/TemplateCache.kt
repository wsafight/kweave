package io.kweave.core.cache

/**
 * Composite cache key identifying a compiled template version.
 */
public data class TemplateCacheKey(
    val templateId: String,
    val templateHash: String,
)

/**
 * Pure-Kotlin LRU cache for `commonMain` (no JVM-only LinkedHashMap accessOrder constructor).
 *
 * **Thread confinement**: not thread-safe — all engine entry points (`KweaveEngine`, `KweaveCardController`,
 * `KweaveFeedPreEvaluator`, `KweaveTemplateStore`) must be called from a single thread, matching
 * Kuikly's single UI/logic-thread model. Do not invoke pre-evaluation or data updates from background
 * threads; marshal results back to the UI thread instead.
 */
public class TemplateCache<V : Any>(
    private val maxCapacity: Int = 64,
) {
    init {
        require(maxCapacity > 0) { "maxCapacity must be > 0" }
    }

    private val map = LinkedHashMap<TemplateCacheKey, V>()

    public val size: Int
        get() = map.size

    public fun get(key: TemplateCacheKey): V? {
        val value = map.remove(key) ?: return null
        map[key] = value // Move to most-recently-used tail
        return value
    }

    public fun put(key: TemplateCacheKey, value: V) {
        map.remove(key)
        map[key] = value
        while (map.size > maxCapacity) {
            val eldestKey = map.keys.firstOrNull() ?: break
            map.remove(eldestKey)
        }
    }

    public fun remove(key: TemplateCacheKey): V? = map.remove(key)

    public fun clear() {
        map.clear()
    }
}
