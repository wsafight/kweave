package io.kweave.core.state

import io.kweave.core.EvaluateResult
import io.kweave.core.KweaveEngine
import io.kweave.core.compiler.CompileResult
import io.kweave.core.compiler.CompiledTemplate
import io.kweave.core.evaluator.DataContext
import io.kweave.core.evaluator.KweaveEnv
import io.kweave.core.theme.KweaveTheme
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Viewport size class driving responsive [io.kweave.core.contract.GridNode] columns and `maxWidth` clamping.
 */
public enum class KweaveWindowSizeClass {
    COMPACT,
    EXPANDED,
}

public data class KweaveViewport(
    val widthDp: Float = 390f,
    val expandedBreakpointDp: Float = DEFAULT_EXPANDED_BREAKPOINT_DP,
    val fontScale: Float = 1.0f,
    val maxFontScale: Float = DEFAULT_MAX_FONT_SCALE,
) {
    public val sizeClass: KweaveWindowSizeClass
        get() = if (widthDp >= expandedBreakpointDp) KweaveWindowSizeClass.EXPANDED else KweaveWindowSizeClass.COMPACT

    /**
     * Clamped font scale protecting compact marketing cards from layout overflow under extreme system font sizes.
     */
    public val effectiveFontScale: Float
        get() {
            val safeMax = maxFontScale.takeIf { it.isFinite() && it >= 1.0f } ?: DEFAULT_MAX_FONT_SCALE
            val safeScale = fontScale.takeIf { it.isFinite() && it > 0f } ?: 1.0f
            return safeScale.coerceIn(MIN_FONT_SCALE, safeMax)
        }

    public companion object {
        public const val DEFAULT_EXPANDED_BREAKPOINT_DP: Float = 600f
        public const val DEFAULT_MAX_FONT_SCALE: Float = 1.3f
        public const val MIN_FONT_SCALE: Float = 0.8f
    }
}

/**
 * Immutable snapshot emitted by [KweaveCardController] whenever data, theme, or viewport changes.
 * Reference-stable: if an operation produces an equal snapshot, listeners are not redundantly notified.
 */
public data class KweaveCardState(
    val generation: Long,
    val result: EvaluateResult,
    val theme: KweaveTheme,
    val viewport: KweaveViewport,
    val darkMode: Boolean,
)

/**
 * Foundation state controller for a single Kweave card (UI-framework agnostic).
 *
 * Implements the Foundation / Adapter contract:
 * - **Cold/Hot separation**: template changes compile via LRU cache; data/user changes run hot-path only.
 * - **Re-entrancy protection**: synchronous mutations triggered inside a listener are queued FIFO and applied after the current broadcast finishes.
 * - **Stale-async guard**: every [bind] increments [generation]; async callbacks pass `expectedGeneration` so out-of-date responses after list recycling are safely dropped.
 * - **Idempotent cleanup**: [destroy] clears all subscriptions and causes all subsequent mutations to become no-ops.
 */
public class KweaveCardController(
    private val engine: KweaveEngine,
    private val platform: String = "common",
    initialTheme: KweaveTheme = engine.currentTheme(),
    initialViewport: KweaveViewport = KweaveViewport(),
    initialDarkMode: Boolean = false,
) {
    private val dataJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private var compiledTemplate: CompiledTemplate? = null
    private var lastTemplateJson: String? = null
    private var lastTemplateId: String? = null
    private var currentData: JsonElement = JsonObject(emptyMap())
    private var currentUser: JsonElement = JsonObject(emptyMap())
    private var currentTheme: KweaveTheme = initialTheme
    private var currentViewport: KweaveViewport = initialViewport
    private var currentDarkMode: Boolean = initialDarkMode

    public var generation: Long = 0L
        private set

    public var isDestroyed: Boolean = false
        private set

    private var isDispatching: Boolean = false
    private val pendingQueue = ArrayDeque<() -> Unit>()
    private val listeners = LinkedHashSet<(KweaveCardState) -> Unit>()

    public var state: KweaveCardState = KweaveCardState(
        generation = 0L,
        result = EvaluateResult.Hidden("uninitialized"),
        theme = currentTheme,
        viewport = currentViewport,
        darkMode = currentDarkMode,
    )
        private set

    /**
     * Subscribes to state snapshots and returns an idempotent unsubscribe handle.
     */
    public fun subscribe(listener: (KweaveCardState) -> Unit): () -> Unit {
        if (isDestroyed) return {}
        listeners.add(listener)
        return { listeners.remove(listener) }
    }

    public fun addListener(listener: (KweaveCardState) -> Unit) {
        if (!isDestroyed) listeners.add(listener)
    }

    public fun removeListener(listener: (KweaveCardState) -> Unit) {
        listeners.remove(listener)
    }

    /**
     * Releases all listeners and pending tasks. Idempotent; subsequent mutations are ignored.
     */
    public fun destroy() {
        if (isDestroyed) return
        isDestroyed = true
        pendingQueue.clear()
        listeners.clear()
        compiledTemplate = null
    }

    /**
     * Binds or replaces the template + initial data, incrementing [generation].
     * If [templateJson] is blank or fails compilation, automatically falls back to [fallbackTemplateJson] when provided.
     */
    public fun bind(
        templateJson: String,
        dataJsonString: String,
        userJsonString: String? = null,
        templateId: String? = null,
        templateHash: String? = null,
        nowEpochMillis: Long? = null,
        fallbackTemplateJson: String? = null,
    ): KweaveCardState = runSerialized {
        val parsedData = runCatching { dataJson.parseToJsonElement(dataJsonString) }
            .getOrElse { ex ->
                generation++
                compiledTemplate = null
                lastTemplateJson = null
                lastTemplateId = templateId
                emit(EvaluateResult.Degraded(templateId, "Invalid data JSON: ${ex.message}"))
                return@runSerialized
            }
        val parsedUser = if (userJsonString.isNullOrBlank()) {
            JsonObject(emptyMap())
        } else {
            runCatching { dataJson.parseToJsonElement(userJsonString) }.getOrElse { JsonObject(emptyMap()) }
        }
        applyBind(templateJson, parsedData, parsedUser, templateId, templateHash, nowEpochMillis, fallbackTemplateJson)
    }

    public fun bind(
        templateJson: String,
        data: JsonElement,
        user: JsonElement = JsonObject(emptyMap()),
        templateId: String? = null,
        templateHash: String? = null,
        nowEpochMillis: Long? = null,
        fallbackTemplateJson: String? = null,
    ): KweaveCardState = runSerialized {
        applyBind(templateJson, data, user, templateId, templateHash, nowEpochMillis, fallbackTemplateJson)
    }

    /**
     * Hot-path-only data update (never re-parses or re-compiles the template).
     * Pass [expectedGeneration] from async callbacks to automatically drop stale updates after card reuse.
     */
    public fun updateData(
        data: JsonElement,
        nowEpochMillis: Long? = null,
        expectedGeneration: Long? = null,
    ): KweaveCardState = runSerialized {
        if (expectedGeneration != null && expectedGeneration != generation) return@runSerialized
        if (data == currentData) return@runSerialized
        currentData = data
        reevaluateHotPath(nowEpochMillis)
    }

    public fun updateDataJson(
        dataJsonString: String,
        nowEpochMillis: Long? = null,
        expectedGeneration: Long? = null,
    ): KweaveCardState = runSerialized {
        if (expectedGeneration != null && expectedGeneration != generation) return@runSerialized
        val parsedData = runCatching { dataJson.parseToJsonElement(dataJsonString) }
            .getOrElse { ex ->
                emit(EvaluateResult.Degraded(lastTemplateId, "Invalid data JSON: ${ex.message}"))
                return@runSerialized
            }
        // High-frequency feed refreshes often re-deliver identical payloads: skip re-evaluation
        // when the data is unchanged. An explicit nowEpochMillis signals a deliberate time refresh
        // (e.g. countdown-style cards) and always forces re-evaluation.
        if (parsedData == currentData && nowEpochMillis == null) return@runSerialized
        currentData = parsedData
        reevaluateHotPath(nowEpochMillis)
    }

    public fun updateUser(
        user: JsonElement,
        nowEpochMillis: Long? = null,
        expectedGeneration: Long? = null,
    ): KweaveCardState = runSerialized {
        if (expectedGeneration != null && expectedGeneration != generation) return@runSerialized
        currentUser = user
        reevaluateHotPath(nowEpochMillis)
    }

    public fun updateUserJson(
        userJsonString: String?,
        nowEpochMillis: Long? = null,
        expectedGeneration: Long? = null,
    ): KweaveCardState = runSerialized {
        if (expectedGeneration != null && expectedGeneration != generation) return@runSerialized
        val parsedUser = if (userJsonString.isNullOrBlank()) {
            JsonObject(emptyMap())
        } else {
            runCatching { dataJson.parseToJsonElement(userJsonString) }.getOrElse { JsonObject(emptyMap()) }
        }
        if (parsedUser == currentUser) return@runSerialized
        currentUser = parsedUser
        reevaluateHotPath(nowEpochMillis)
    }

    /**
     * Switches theme / dark mode without re-compiling the template.
     */
    public fun updateTheme(
        theme: KweaveTheme,
        darkMode: Boolean = currentDarkMode,
        nowEpochMillis: Long? = null,
    ): KweaveCardState = runSerialized {
        val darkModeChanged = currentDarkMode != darkMode
        currentTheme = theme
        currentDarkMode = darkMode
        if (darkModeChanged && compiledTemplate != null) {
            reevaluateHotPath(nowEpochMillis)
        } else {
            emit(state.result)
        }
    }

    /**
     * Updates viewport width (e.g. foldable unfold or orientation change) without re-compiling the template.
     */
    public fun updateViewport(viewport: KweaveViewport): KweaveCardState = runSerialized {
        if (viewport == currentViewport) return@runSerialized
        currentViewport = viewport
        emit(state.result)
    }

    private fun applyBind(
        templateJson: String,
        data: JsonElement,
        user: JsonElement,
        templateId: String?,
        templateHash: String?,
        nowEpochMillis: Long?,
        fallbackTemplateJson: String?,
    ) {
        generation++
        currentData = data
        currentUser = user
        lastTemplateId = templateId

        if (compiledTemplate != null && templateJson.isNotBlank() && templateJson == lastTemplateJson) {
            reevaluateHotPath(nowEpochMillis)
            return
        }

        val primaryResult = if (templateJson.isBlank()) {
            CompileResult.Failure(templateId, "Empty template JSON")
        } else {
            engine.compile(templateJson, templateId, templateHash)
        }

        when (primaryResult) {
            is CompileResult.Success -> {
                compiledTemplate = primaryResult.template
                lastTemplateJson = templateJson
                reevaluateHotPath(nowEpochMillis)
            }
            is CompileResult.Failure -> {
                if (!fallbackTemplateJson.isNullOrBlank()) {
                    when (val fallbackResult = engine.compile(fallbackTemplateJson)) {
                        is CompileResult.Success -> {
                            compiledTemplate = fallbackResult.template
                            lastTemplateJson = fallbackTemplateJson
                            reevaluateHotPath(nowEpochMillis)
                            return
                        }
                        is CompileResult.Failure -> Unit
                    }
                }
                compiledTemplate = null
                lastTemplateJson = null
                emit(EvaluateResult.Degraded(primaryResult.templateId, primaryResult.reason))
            }
        }
    }

    private fun reevaluateHotPath(nowEpochMillis: Long?) {
        val tpl = compiledTemplate ?: return
        val resolvedNow = nowEpochMillis ?: engine.clock.nowEpochMillis()
        val ctx = DataContext(
            data = currentData,
            user = currentUser,
            env = KweaveEnv(
                now = resolvedNow,
                platform = platform,
                darkMode = currentDarkMode,
            ),
        )
        emit(engine.evaluate(tpl, ctx))
    }

    private fun runSerialized(action: () -> Unit): KweaveCardState {
        if (isDestroyed) return state
        if (isDispatching) {
            pendingQueue.addLast(action)
            return state
        }
        isDispatching = true
        try {
            action()
            while (pendingQueue.isNotEmpty() && !isDestroyed) {
                val next = pendingQueue.removeFirst()
                next()
            }
        } finally {
            isDispatching = false
        }
        return state
    }

    private fun emit(result: EvaluateResult) {
        if (isDestroyed) return
        val next = KweaveCardState(
            generation = generation,
            result = result,
            theme = currentTheme,
            viewport = currentViewport,
            darkMode = currentDarkMode,
        )
        // Reference-stable snapshot: skip redundant notifications if nothing changed.
        // Fast path: differing content fingerprints prove the rendered trees differ,
        // skipping the O(tree) structural equality comparison entirely.
        val prevResult = state.result
        val nextResult = next.result
        if (prevResult is EvaluateResult.Rendered && nextResult is EvaluateResult.Rendered) {
            val prevFp = prevResult.root.contentFingerprint
            val nextFp = nextResult.root.contentFingerprint
            if (prevFp != 0L && nextFp != 0L && prevFp != nextFp) {
                state = next
                notifyListeners(next)
                return
            }
        }
        if (next == state) return
        state = next
        notifyListeners(next)
    }

    private fun notifyListeners(next: KweaveCardState) {
        for (listener in listeners.toList()) {
            if (isDestroyed) break
            listener(next)
        }
    }
}
