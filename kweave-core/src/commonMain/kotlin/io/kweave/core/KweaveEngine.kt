package io.kweave.core

import io.kweave.core.cache.TemplateCache
import io.kweave.core.cache.TemplateCacheKey
import io.kweave.core.compiler.CompileResult
import io.kweave.core.compiler.CompiledTemplate
import io.kweave.core.compiler.KweaveCompiler
import io.kweave.core.contract.KweaveQuotas
import io.kweave.core.contract.KweaveTemplate
import io.kweave.core.evaluator.DataContext
import io.kweave.core.evaluator.EvaluatedAction
import io.kweave.core.evaluator.EvaluatedNode
import io.kweave.core.evaluator.KweaveEnv
import io.kweave.core.evaluator.KweaveEvaluator
import io.kweave.core.evaluator.KweaveLocale
import io.kweave.core.registry.ComponentRegistry
import io.kweave.core.registry.FixedOffsetDateFormatter
import io.kweave.core.registry.KweaveActionHandler
import io.kweave.core.registry.KweaveClock
import io.kweave.core.registry.KweaveComponentRenderer
import io.kweave.core.registry.KweaveDateFormatter
import io.kweave.core.registry.KweaveSecurityPolicy
import io.kweave.core.telemetry.KweaveTelemetry
import io.kweave.core.telemetry.NoOpKweaveTelemetry
import io.kweave.core.theme.KweaveTheme
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Outcome of evaluating a template + data pair.
 */
public sealed interface EvaluateResult {
    public data class Rendered(
        val templateId: String,
        val root: EvaluatedNode,
    ) : EvaluateResult

    /**
     * Root node evaluated to `visible == false` (normal business condition, not an error).
     */
    public data class Hidden(
        val templateId: String,
    ) : EvaluateResult

    /**
     * Card-level silent degradation (invalid JSON, quota violation, unsupported schema, etc.).
     * The host should collapse the card gracefully without crashing or showing an error box.
     */
    public data class Degraded(
        val templateId: String?,
        val reason: String,
    ) : EvaluateResult
}

/**
 * Main entry point of the Kweave Server-Driven UI engine.
 *
 * Implements a two-stage pipeline:
 * 1. **Cold path**: `JSON -> CompiledTemplate` cached in an LRU [TemplateCache] by `(templateId, templateHash)`.
 * 2. **Hot path**: `CompiledTemplate + DataContext -> EvaluatedNode` for O(N) reactive rendering.
 *
 * **Thread confinement**: a [KweaveEngine] instance (and everything built on it — controllers,
 * feed pre-evaluators, template stores) is single-threaded. Evaluate on the same thread that
 * consumes the result, typically the Kuikly UI/logic thread. Evaluate results are immutable and
 * safe to hand across threads, but calling the engine itself from multiple threads corrupts
 * internal caches.
 */
public class KweaveEngine private constructor(
    private val themeProvider: () -> KweaveTheme,
    public val clock: KweaveClock,
    private val dateFormatter: KweaveDateFormatter,
    public val componentRegistry: ComponentRegistry,
    public val securityPolicy: KweaveSecurityPolicy,
    public val quotas: KweaveQuotas,
    private val telemetry: KweaveTelemetry,
    public val engineVersion: String,
    public val locale: KweaveLocale,
    cacheCapacity: Int,
) {
    private val compiler = KweaveCompiler(
        quotas = quotas,
        telemetry = telemetry,
        engineVersion = engineVersion,
    )
    private val evaluator = KweaveEvaluator(
        componentRegistry = componentRegistry,
        securityPolicy = securityPolicy,
        dateFormatter = dateFormatter,
        quotas = quotas,
        telemetry = telemetry,
        locale = locale,
    )
    private val templateCache = TemplateCache<CompiledTemplate>(maxCapacity = cacheCapacity)
    private val dataJsonParser = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    public fun currentTheme(): KweaveTheme = themeProvider()

    /**
     * Capability negotiation headers to attach to backend business API requests.
     * - `X-Kweave-Cap`: deterministic 8-char FNV-1a digest of registered semantic components.
     * - `X-Kweave-Components`: sorted comma-separated list of registered semantic component types for direct server inspection.
     */
    public fun capabilityHeaders(): Map<String, String> {
        val sortedTypes = componentRegistry.registeredTypes().sorted().joinToString(",")
        return mapOf(
            "X-Kweave-Schema" to KweaveTemplate.CURRENT_SCHEMA_VERSION.toString(),
            "X-Kweave-Engine" to engineVersion,
            "X-Kweave-Cap" to fnv1aHex(sortedTypes),
            "X-Kweave-Components" to sortedTypes,
        )
    }

    /**
     * Pre-compiles core templates (e.g. during app idle time) into the LRU cache.
     */
    public fun precompile(templateJsonList: List<String>): Int {
        var successCount = 0
        for (tpl in templateJsonList) {
            if (compile(tpl) is CompileResult.Success) {
                successCount++
            }
        }
        return successCount
    }

    /**
     * Cold path: compiles or retrieves a cached [CompiledTemplate].
     * Provide [templateId] and [templateHash] when known from response headers/envelope to avoid JSON parsing on cache hit.
     */
    public fun compile(
        templateJson: String,
        templateId: String? = null,
        templateHash: String? = null,
    ): CompileResult {
        val lookupKey = if (!templateId.isNullOrEmpty() && !templateHash.isNullOrEmpty()) {
            TemplateCacheKey(templateId, templateHash)
        } else {
            TemplateCacheKey(CONTENT_HASH_KEY_PREFIX, "${fnv1a64Hex(templateJson)}:${templateJson.length}")
        }

        val cached = templateCache.get(lookupKey)
        if (cached != null) {
            telemetry.onCacheLookup(cached.templateId, lookupKey.templateHash, hit = true)
            return CompileResult.Success(cached)
        }
        telemetry.onCacheLookup(templateId ?: lookupKey.templateId, lookupKey.templateHash, hit = false)

        val result = compiler.compile(templateJson)
        if (result is CompileResult.Success) {
            templateCache.put(lookupKey, result.template)
        } else if (result is CompileResult.Failure && result.templateId == null && templateId != null) {
            return CompileResult.Failure(templateId, result.reason)
        }
        return result
    }

    /**
     * Convenience end-to-end evaluation from raw JSON strings.
     */
    public fun evaluate(
        templateJson: String,
        dataJson: String,
        userJson: String? = null,
        templateId: String? = null,
        templateHash: String? = null,
        platform: String = "common",
        darkMode: Boolean = false,
    ): EvaluateResult {
        val parsedData = runCatching { dataJsonParser.parseToJsonElement(dataJson) }
            .getOrElse { ex ->
                val reason = "Invalid data JSON: ${ex.message}"
                telemetry.onCardDegraded(templateId, reason)
                return EvaluateResult.Degraded(templateId, reason)
            }
        val parsedUser = if (userJson.isNullOrBlank()) {
            JsonObject(emptyMap())
        } else {
            runCatching { dataJsonParser.parseToJsonElement(userJson) }
                .getOrElse { JsonObject(emptyMap()) }
        }
        return evaluate(
            templateJson = templateJson,
            data = parsedData,
            user = parsedUser,
            templateId = templateId,
            templateHash = templateHash,
            platform = platform,
            darkMode = darkMode,
        )
    }

    /**
     * End-to-end evaluation from raw template JSON and pre-parsed [JsonElement] data.
     */
    public fun evaluate(
        templateJson: String,
        data: JsonElement,
        user: JsonElement = JsonObject(emptyMap()),
        templateId: String? = null,
        templateHash: String? = null,
        platform: String = "common",
        darkMode: Boolean = false,
    ): EvaluateResult {
        val compiled = when (val res = compile(templateJson, templateId, templateHash)) {
            is CompileResult.Success -> res.template
            is CompileResult.Failure -> return EvaluateResult.Degraded(res.templateId, res.reason)
        }
        val ctx = DataContext(
            data = data,
            user = user,
            env = KweaveEnv(
                now = clock.nowEpochMillis(),
                platform = platform,
                darkMode = darkMode,
            ),
        )
        return evaluate(compiled, ctx)
    }

    /**
     * Hot-path-only evaluation for reactive data updates without re-compiling the template.
     */
    public fun evaluate(compiled: CompiledTemplate, context: DataContext): EvaluateResult {
        val root = evaluator.evaluate(compiled, context)
            ?: return EvaluateResult.Hidden(compiled.templateId)
        return EvaluateResult.Rendered(compiled.templateId, root)
    }

    /**
     * Dispatches an already-validated [EvaluatedAction] to the host [KweaveActionHandler].
     */
    public fun dispatchAction(action: EvaluatedAction, handler: KweaveActionHandler) {
        when (action) {
            is EvaluatedAction.Navigate -> handler.onNavigate(action.url, action.fallbackUrl)
            is EvaluatedAction.Dispatch -> handler.onDispatch(action.name, action.params)
        }
    }

    public fun cacheSize(): Int = templateCache.size

    public fun clearCache() {
        templateCache.clear()
    }

    private fun fnv1aHex(input: String): String {
        var hash = 0x811c9dc5.toInt()
        for (i in input.indices) {
            hash = hash xor input[i].code
            hash *= 0x01000193
        }
        return hash.toUInt().toString(16).padStart(8, '0')
    }

    private fun fnv1a64Hex(input: String): String {
        var hash = -3750763034362895579L // 0xcbf29ce484222325
        for (i in input.indices) {
            hash = hash xor input[i].code.toLong()
            hash *= 1099511628211L // 0x100000001b3
        }
        // Fold payload length into the digest and apply a murmur3-style finalizer: content-hash
        // cache keys without an explicit templateHash must not silently alias distinct templates.
        hash = hash xor input.length.toLong()
        hash = fmix64(hash)
        return hash.toULong().toString(16).padStart(16, '0')
    }

    private fun fmix64(input: Long): Long {
        var k = input
        k = k xor (k ushr 33)
        k *= -49064778989728563L // 0xff51afd7ed558ccd
        k = k xor (k ushr 33)
        k *= -4265267296055464877L // 0xc4ceb9fe1a85ec53
        k = k xor (k ushr 33)
        return k
    }

    public class Builder {
        private var themeProvider: () -> KweaveTheme = { KweaveTheme.Light }
        private var clock: KweaveClock = KweaveClock { 0L }
        private var dateFormatter: KweaveDateFormatter = FixedOffsetDateFormatter()
        private val componentRegistry: ComponentRegistry = ComponentRegistry()
        private var allowedSchemes: Set<String> = setOf("https")
        private var allowedHosts: Set<String> = emptySet()
        private var allowedImageHosts: Set<String> = emptySet()
        private var allowedDispatchNames: Set<String> = emptySet()
        private var failClosed: Boolean = false
        private var quotas: KweaveQuotas = KweaveQuotas()
        private var telemetry: KweaveTelemetry = NoOpKweaveTelemetry
        private var cacheCapacity: Int = 64
        private var engineVersion: String = DEFAULT_ENGINE_VERSION
        private var locale: KweaveLocale = KweaveLocale.ZH

        public fun themeProvider(provider: () -> KweaveTheme): Builder = apply {
            this.themeProvider = provider
        }

        public fun clock(clock: KweaveClock): Builder = apply {
            this.clock = clock
        }

        public fun dateFormatter(formatter: KweaveDateFormatter): Builder = apply {
            this.dateFormatter = formatter
        }

        public fun registerComponent(renderer: KweaveComponentRenderer): Builder = apply {
            componentRegistry.register(renderer)
        }

        public fun registerComponent(type: String, renderer: KweaveComponentRenderer): Builder = apply {
            componentRegistry.register(type, renderer)
        }

        public fun allowedSchemes(schemes: Set<String>): Builder = apply {
            this.allowedSchemes = schemes.map { it.lowercase() }.toSet()
        }

        public fun allowedHosts(hosts: Set<String>): Builder = apply {
            this.allowedHosts = hosts.map { it.lowercase() }.toSet()
        }

        public fun allowedImageHosts(hosts: Set<String>): Builder = apply {
            this.allowedImageHosts = hosts.map { it.lowercase() }.toSet()
        }

        public fun allowedDispatchNames(names: Set<String>): Builder = apply {
            this.allowedDispatchNames = names
        }

        /**
         * Enables fail-closed security enforcement: empty host/image/dispatch whitelists deny by default.
         */
        public fun failClosed(enabled: Boolean = true): Builder = apply {
            this.failClosed = enabled
        }

        public fun quotas(quotas: KweaveQuotas): Builder = apply {
            this.quotas = quotas
        }

        public fun cacheCapacity(capacity: Int): Builder = apply {
            this.cacheCapacity = capacity
        }

        public fun telemetry(telemetry: KweaveTelemetry): Builder = apply {
            this.telemetry = telemetry
        }

        public fun engineVersion(version: String): Builder = apply {
            this.engineVersion = version
        }

        public fun locale(locale: KweaveLocale): Builder = apply {
            this.locale = locale
        }

        public fun build(): KweaveEngine = KweaveEngine(
            themeProvider = themeProvider,
            clock = clock,
            dateFormatter = dateFormatter,
            componentRegistry = componentRegistry,
            securityPolicy = KweaveSecurityPolicy(
                allowedSchemes = allowedSchemes,
                allowedHosts = allowedHosts,
                allowedImageHosts = allowedImageHosts,
                allowedDispatchNames = allowedDispatchNames,
                failClosed = failClosed,
            ),
            quotas = quotas,
            telemetry = telemetry,
            engineVersion = engineVersion,
            locale = locale,
            cacheCapacity = cacheCapacity,
        )
    }

    public companion object {
        public const val DEFAULT_ENGINE_VERSION: String = "0.1.0"
        private const val CONTENT_HASH_KEY_PREFIX: String = "__content__"
    }
}
