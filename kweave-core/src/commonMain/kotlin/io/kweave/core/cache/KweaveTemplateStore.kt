package io.kweave.core.cache

import io.kweave.core.KweaveEngine
import io.kweave.core.compiler.CompileResult
import io.kweave.core.compiler.CompiledTemplate

/**
 * Origin tier from which a template was resolved by [KweaveTemplateStore].
 */
public enum class KweaveTemplateSource {
    MEMORY,
    DISK,
    REMOTE,
    BUNDLED,
}

/**
 * Outcome of resolving a `(templateId, templateHash)` pair through [KweaveTemplateStore].
 */
public sealed interface TemplateResolveResult {
    public data class Hit(
        val template: CompiledTemplate,
        val source: KweaveTemplateSource,
        val rawJson: String,
    ) : TemplateResolveResult

    public data class Miss(
        val templateId: String,
        val templateHash: String,
        val reason: String,
    ) : TemplateResolveResult
}

/**
 * Host-provided persistent disk cache SPI for raw template JSON strings (zero platform I/O dependencies in core).
 */
public interface KweaveTemplateDiskCache {
    public fun read(key: TemplateCacheKey): String?
    public fun write(key: TemplateCacheKey, templateJson: String)
    public fun remove(key: TemplateCacheKey)
    public fun clear()
}

/**
 * Synchronous host-provided remote template fetcher SPI (e.g. CDN / config service).
 */
public fun interface KweaveTemplateFetcher {
    public fun fetch(templateId: String, templateHash: String): String?
}

/**
 * Callback-based asynchronous remote template fetcher SPI (zero coroutine dependency in `kweave-core`).
 */
public fun interface KweaveAsyncTemplateFetcher {
    public fun fetchAsync(
        templateId: String,
        templateHash: String,
        onComplete: (templateJson: String?) -> Unit,
    )
}

/**
 * Pure-KMP multi-tier template distribution & caching facade:
 * `Memory LRU -> Disk Cache -> Remote Fetcher -> Bundled Fallback`.
 *
 * Ensures cold-start / weak-network resilience without coupling `kweave-core` to any HTTP or storage library.
 */
public class KweaveTemplateStore(
    private val engine: KweaveEngine,
    private val diskCache: KweaveTemplateDiskCache? = null,
    private val fetcher: KweaveTemplateFetcher? = null,
    private val asyncFetcher: KweaveAsyncTemplateFetcher? = null,
    private val bundledTemplates: Map<String, String> = emptyMap(),
    memoryCapacity: Int = 64,
) {
    private val memoryRawCache = TemplateCache<String>(maxCapacity = memoryCapacity)

    /**
     * Synchronously resolves a template across `MEMORY -> DISK -> REMOTE -> BUNDLED`.
     */
    public fun resolve(templateId: String, templateHash: String): TemplateResolveResult {
        val key = TemplateCacheKey(templateId, templateHash)

        // 1. Memory tier
        resolveFromMemoryOrDisk(key)?.let { return it }

        // 2. Remote synchronous fetcher tier
        val remoteJson = fetcher?.let { f ->
            runCatching { f.fetch(templateId, templateHash) }.getOrNull()
        }
        if (!remoteJson.isNullOrBlank()) {
            when (val res = engine.compile(remoteJson, templateId, templateHash)) {
                is CompileResult.Success -> {
                    memoryRawCache.put(key, remoteJson)
                    diskCache?.let { cache -> runCatching { cache.write(key, remoteJson) } }
                    return TemplateResolveResult.Hit(res.template, KweaveTemplateSource.REMOTE, remoteJson)
                }
                is CompileResult.Failure -> Unit // Fall through to bundled fallback
            }
        }

        // 3. Bundled fallback tier
        return resolveBundled(templateId, templateHash, "Remote fetch unavailable or failed")
    }

    /**
     * Asynchronously resolves a template: returns immediately via [onResult] on Memory/Disk hit,
     * otherwise delegates to [asyncFetcher] (or falls back to [bundledTemplates]).
     */
    public fun resolveAsync(
        templateId: String,
        templateHash: String,
        onResult: (TemplateResolveResult) -> Unit,
    ) {
        val key = TemplateCacheKey(templateId, templateHash)

        resolveFromMemoryOrDisk(key)?.let {
            onResult(it)
            return
        }

        val remote = asyncFetcher
        if (remote == null) {
            onResult(resolve(templateId, templateHash))
            return
        }

        remote.fetchAsync(templateId, templateHash) { remoteJson ->
            if (!remoteJson.isNullOrBlank()) {
                when (val res = engine.compile(remoteJson, templateId, templateHash)) {
                    is CompileResult.Success -> {
                        memoryRawCache.put(key, remoteJson)
                        diskCache?.let { cache -> runCatching { cache.write(key, remoteJson) } }
                        onResult(TemplateResolveResult.Hit(res.template, KweaveTemplateSource.REMOTE, remoteJson))
                        return@fetchAsync
                    }
                    is CompileResult.Failure -> Unit
                }
            }
            onResult(resolveBundled(templateId, templateHash, "Async remote fetch unavailable or failed"))
        }
    }

    /**
     * Pre-warms a batch of template descriptors into memory/disk/engine caches.
     * Returns the count of successfully warmed templates.
     */
    public fun prefetch(keys: List<TemplateCacheKey>): Int {
        var count = 0
        for (key in keys) {
            if (resolve(key.templateId, key.templateHash) is TemplateResolveResult.Hit) {
                count++
            }
        }
        return count
    }

    /**
     * Seeds a known template JSON directly into memory (and optionally disk) cache.
     */
    public fun put(templateId: String, templateHash: String, templateJson: String): CompileResult {
        val res = engine.compile(templateJson, templateId, templateHash)
        if (res is CompileResult.Success) {
            val key = TemplateCacheKey(templateId, templateHash)
            memoryRawCache.put(key, templateJson)
            diskCache?.let { cache -> runCatching { cache.write(key, templateJson) } }
        }
        return res
    }

    public fun evict(templateId: String, templateHash: String) {
        val key = TemplateCacheKey(templateId, templateHash)
        memoryRawCache.remove(key)
        diskCache?.let { cache -> runCatching { cache.remove(key) } }
    }

    public fun clearMemory() {
        memoryRawCache.clear()
    }

    private fun resolveFromMemoryOrDisk(key: TemplateCacheKey): TemplateResolveResult.Hit? {
        val memJson = memoryRawCache.get(key)
        if (memJson != null) {
            val res = engine.compile(memJson, key.templateId, key.templateHash)
            if (res is CompileResult.Success) {
                return TemplateResolveResult.Hit(res.template, KweaveTemplateSource.MEMORY, memJson)
            }
            memoryRawCache.remove(key)
        }

        val diskJson = diskCache?.let { cache -> runCatching { cache.read(key) }.getOrNull() }
        if (!diskJson.isNullOrBlank()) {
            val res = engine.compile(diskJson, key.templateId, key.templateHash)
            if (res is CompileResult.Success) {
                memoryRawCache.put(key, diskJson)
                return TemplateResolveResult.Hit(res.template, KweaveTemplateSource.DISK, diskJson)
            }
            // Corrupt disk entry: evict silently
            diskCache?.let { cache -> runCatching { cache.remove(key) } }
        }
        return null
    }

    private fun resolveBundled(
        templateId: String,
        templateHash: String,
        missReason: String,
    ): TemplateResolveResult {
        val bundledJson = bundledTemplates[templateId]
        if (!bundledJson.isNullOrBlank()) {
            when (val res = engine.compile(bundledJson, templateId, "bundled:$templateId")) {
                is CompileResult.Success -> {
                    return TemplateResolveResult.Hit(res.template, KweaveTemplateSource.BUNDLED, bundledJson)
                }
                is CompileResult.Failure -> {
                    return TemplateResolveResult.Miss(templateId, templateHash, "Bundled template invalid: ${res.reason}")
                }
            }
        }
        return TemplateResolveResult.Miss(templateId, templateHash, missReason)
    }
}
