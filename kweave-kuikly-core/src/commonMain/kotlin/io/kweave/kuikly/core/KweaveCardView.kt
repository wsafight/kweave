package io.kweave.kuikly.core

import com.tencent.kuikly.core.base.ComposeAttr
import com.tencent.kuikly.core.base.ComposeEvent
import com.tencent.kuikly.core.base.ComposeView
import com.tencent.kuikly.core.base.ViewBuilder
import com.tencent.kuikly.core.base.ViewContainer
import com.tencent.kuikly.core.directives.vbind
import com.tencent.kuikly.core.reactive.handler.observable
import io.kweave.core.EvaluateResult
import io.kweave.core.KweaveEngine
import io.kweave.core.registry.KweaveActionHandler
import io.kweave.core.registry.KweaveTrackHandler
import io.kweave.core.render.ExposureTracker
import io.kweave.core.render.KweaveClickDebouncer
import io.kweave.core.render.KweaveRenderContext
import io.kweave.core.state.KweaveCardController
import io.kweave.core.state.KweaveCardState
import io.kweave.core.state.KweaveViewport
import io.kweave.core.theme.KweaveTheme
import io.kweave.kuikly.core.KuiklyNodeRenderer.renderNode

/**
 * Attributes for embedding [KweaveCardView] in any Kuikly page/component.
 */
public class KweaveCardAttr : ComposeAttr() {
    public lateinit var engine: KweaveEngine
    public var templateJson: String = ""
    public var fallbackTemplateJson: String? = null
    public var dataJson: String = "{}"
    public var userJson: String? = null
    public var templateId: String? = null
    public var templateHash: String? = null
    public var theme: KweaveTheme? = null
    public var darkMode: Boolean = false
    public var viewportWidthDp: Float = 390f
    public lateinit var actionHandler: KweaveActionHandler
    public var trackHandler: KweaveTrackHandler? = null
    public var exposureTracker: ExposureTracker? = null
    public var clickDebounceMs: Long = 0L
    public var controller: KweaveCardController? = null

    /**
     * Optional native fallback slot rendered ONLY when evaluation produces [EvaluateResult.Degraded]
     * (never invoked on normal [EvaluateResult.Hidden]).
     */
    public var degradedFallback: (ViewContainer<*, *>.(reason: String) -> Unit)? = null

    /**
     * Optional callback invoked whenever the card's [KweaveCardState] changes.
     */
    public var onStateChanged: ((KweaveCardState) -> Unit)? = null
}

public class KweaveCardEvent : ComposeEvent()

/**
 * Drop-in Kuikly [ComposeView] that weaves a Kweave template + data into native Kuikly views.
 *
 * Uses [KweaveCardController] + Kuikly `observable` / `vbind` so host data/theme/viewport updates
 * execute hot-path evaluation only without re-parsing the template JSON.
 */
public class KweaveCardView : ComposeView<KweaveCardAttr, KweaveCardEvent>() {

    private var cardState: KweaveCardState? by observable(null)
    private var ownedController: KweaveCardController? = null
    private val clickDebouncer: KweaveClickDebouncer = KweaveClickDebouncer()
    private val stateListener: (KweaveCardState) -> Unit = { next ->
        cardState = next
        attr.onStateChanged?.invoke(next)
    }

    override fun createAttr(): KweaveCardAttr = KweaveCardAttr()

    override fun createEvent(): KweaveCardEvent = KweaveCardEvent()

    override fun created() {
        super.created()
        val ctrl = attr.controller ?: KweaveCardController(
            engine = attr.engine,
            initialTheme = attr.theme ?: attr.engine.currentTheme(),
            initialViewport = KweaveViewport(widthDp = attr.viewportWidthDp),
            initialDarkMode = attr.darkMode,
        ).also { ownedController = it }

        ctrl.addListener(stateListener)
        if (attr.templateJson.isNotEmpty() || !attr.fallbackTemplateJson.isNullOrBlank()) {
            ctrl.bind(
                templateJson = attr.templateJson,
                dataJsonString = attr.dataJson,
                userJsonString = attr.userJson,
                templateId = attr.templateId,
                templateHash = attr.templateHash,
                fallbackTemplateJson = attr.fallbackTemplateJson,
            )
        } else {
            cardState = ctrl.state
        }
    }

    override fun viewDestroyed() {
        super.viewDestroyed()
        clickDebouncer.clear()
        val external = attr.controller
        if (external != null) {
            external.removeListener(stateListener)
        } else {
            ownedController?.destroy()
            ownedController = null
        }
    }

    private fun activeController(): KweaveCardController? = attr.controller ?: ownedController

    /**
     * Hot-path data update helper when [KweaveCardView] manages its own internal controller.
     */
    public fun updateData(dataJson: String, expectedGeneration: Long? = null) {
        attr.dataJson = dataJson
        activeController()?.updateDataJson(dataJson, expectedGeneration = expectedGeneration)
    }

    /**
     * Switches theme / dark mode on the active controller without re-compiling the template.
     */
    public fun updateTheme(theme: KweaveTheme, darkMode: Boolean = theme.isDark) {
        attr.theme = theme
        attr.darkMode = darkMode
        activeController()?.updateTheme(theme, darkMode)
    }

    /**
     * Updates viewport width on the active controller without re-compiling the template.
     */
    public fun updateViewport(viewport: KweaveViewport) {
        attr.viewportWidthDp = viewport.widthDp
        activeController()?.updateViewport(viewport)
    }

    /**
     * Re-binds template and data on the active controller.
     */
    public fun rebind(
        templateJson: String = attr.templateJson,
        dataJson: String = attr.dataJson,
        userJson: String? = attr.userJson,
        templateId: String? = attr.templateId,
        templateHash: String? = attr.templateHash,
        fallbackTemplateJson: String? = attr.fallbackTemplateJson,
    ) {
        attr.templateJson = templateJson
        attr.dataJson = dataJson
        attr.userJson = userJson
        attr.templateId = templateId
        attr.templateHash = templateHash
        attr.fallbackTemplateJson = fallbackTemplateJson
        activeController()?.bind(
            templateJson = templateJson,
            dataJsonString = dataJson,
            userJsonString = userJson,
            templateId = templateId,
            templateHash = templateHash,
            fallbackTemplateJson = fallbackTemplateJson,
        )
    }

    override fun body(): ViewBuilder {
        val ctxView = this
        return {
            vbind({ ctxView.cardState }) {
                val snapshot = ctxView.cardState ?: return@vbind
                when (val result = snapshot.result) {
                    is EvaluateResult.Rendered -> {
                        val coreCtx = KweaveRenderContext(
                            engine = ctxView.attr.engine,
                            theme = snapshot.theme,
                            actionHandler = ctxView.attr.actionHandler,
                            trackHandler = ctxView.attr.trackHandler,
                            exposureTracker = ctxView.attr.exposureTracker,
                            clickDebounceMs = ctxView.attr.clickDebounceMs,
                            clickDebouncer = ctxView.clickDebouncer,
                        )
                        val kuiklyCtx = KuiklyRenderContext(
                            core = coreCtx,
                            viewport = snapshot.viewport,
                        )
                        renderNode(result.root, kuiklyCtx)
                    }
                    is EvaluateResult.Degraded -> {
                        ctxView.attr.degradedFallback?.invoke(this, result.reason)
                    }
                    is EvaluateResult.Hidden -> Unit
                }
            }
        }
    }
}

/**
 * DSL builder extension to embed a Kweave card inside any Kuikly [ViewContainer].
 */
public fun ViewContainer<*, *>.KweaveCard(init: KweaveCardView.() -> Unit) {
    addChild(KweaveCardView(), init)
}
