package io.kweave.core.render

import io.kweave.core.KweaveEngine
import io.kweave.core.evaluator.EvaluatedAction
import io.kweave.core.evaluator.EvaluatedNode
import io.kweave.core.evaluator.EvaluatedTrack
import io.kweave.core.registry.KweaveActionHandler
import io.kweave.core.registry.KweaveComponentRenderer
import io.kweave.core.registry.KweaveTrackHandler
import io.kweave.core.theme.KweaveTheme

/**
 * Stateful anti-double-tap debouncer that can be shared across [KweaveRenderContext] instances
 * so card data/theme refreshes do not reset active debounce windows.
 */
public class KweaveClickDebouncer {
    private val lastClickByKey = HashMap<String, Long>()

    public fun shouldAllow(key: String, nowEpochMillis: Long, debounceMs: Long): Boolean {
        if (debounceMs <= 0L) return true
        val last = lastClickByKey[key]
        if (last != null && nowEpochMillis - last < debounceMs) {
            return false
        }
        lastClickByKey[key] = nowEpochMillis
        return true
    }

    public fun clear() {
        lastClickByKey.clear()
    }
}

/**
 * Runtime render context passed to UI-framework adapters (such as Kuikly) and semantic component renderers.
 * Centralizes theme resolution, click tracking + action dispatch, and exposure reporting.
 */
public class KweaveRenderContext(
    public val engine: KweaveEngine,
    public val theme: KweaveTheme,
    public val actionHandler: KweaveActionHandler,
    public val trackHandler: KweaveTrackHandler? = null,
    public val exposureTracker: ExposureTracker? = null,
    public val clickDebounceMs: Long = 0L,
    private val clickDebouncer: KweaveClickDebouncer = KweaveClickDebouncer(),
) {
    /**
     * Unified click entry point for any interactive node:
     * applies optional per-node anti-double-tap debounce ([clickDebounceMs]),
     * fires click telemetry first (if configured), then dispatches the validated [EvaluatedAction].
     */
    public fun handleClick(node: EvaluatedNode) {
        if (clickDebounceMs > 0L) {
            val now = engine.clock.nowEpochMillis()
            if (!clickDebouncer.shouldAllow(node.key, now, clickDebounceMs)) {
                return
            }
        }
        if (trackHandler != null) {
            node.track?.let { track ->
                trackHandler.onClick(track.spm, track.eventId, track.params)
            }
        }
        node.action?.let { action ->
            engine.dispatchAction(action, actionHandler)
        }
    }

    /**
     * Convenience hook for UI-framework visibility callbacks (no-op if [exposureTracker] is null).
     */
    public fun handleVisibility(node: EvaluatedNode, visibleRatio: Float) {
        val tracker = exposureTracker ?: return
        val track = node.track ?: return
        tracker.onVisibilityChanged(node.key, track, visibleRatio)
    }
}

/**
 * Typed semantic component renderer SPI for a specific UI target [V] (e.g. Kuikly View, headless test node).
 */
public interface KweaveSemanticViewRenderer<V> : KweaveComponentRenderer {
    public fun render(node: EvaluatedNode.Semantic, context: KweaveRenderContext): V
}

/**
 * UI-framework adapter interface mapping each frozen Primitive and registered Semantic node to target [V].
 */
public interface KweavePrimitiveAdapter<V> {
    public fun renderColumn(node: EvaluatedNode.Column, children: List<V>, ctx: KweaveRenderContext): V
    public fun renderRow(node: EvaluatedNode.Row, children: List<V>, ctx: KweaveRenderContext): V
    public fun renderStack(node: EvaluatedNode.Stack, children: List<V>, ctx: KweaveRenderContext): V
    public fun renderScrollRow(node: EvaluatedNode.ScrollRow, children: List<V>, ctx: KweaveRenderContext): V
    public fun renderCarousel(node: EvaluatedNode.Carousel, children: List<V>, ctx: KweaveRenderContext): V
    public fun renderGrid(node: EvaluatedNode.Grid, children: List<V>, ctx: KweaveRenderContext): V
    public fun renderImage(node: EvaluatedNode.Image, ctx: KweaveRenderContext): V
    public fun renderText(node: EvaluatedNode.Text, ctx: KweaveRenderContext): V
    public fun renderRichText(node: EvaluatedNode.RichText, ctx: KweaveRenderContext): V
    public fun renderButton(node: EvaluatedNode.Button, ctx: KweaveRenderContext): V
    public fun renderBadge(node: EvaluatedNode.Badge, ctx: KweaveRenderContext): V
    public fun renderProgress(node: EvaluatedNode.Progress, ctx: KweaveRenderContext): V
    public fun renderDivider(node: EvaluatedNode.Divider, ctx: KweaveRenderContext): V
    public fun renderSpacer(node: EvaluatedNode.Spacer, ctx: KweaveRenderContext): V
    public fun renderEmpty(key: String, ctx: KweaveRenderContext): V
}

/**
 * Generic tree renderer that walks an [EvaluatedNode] tree and delegates Primitives to [primitiveAdapter]
 * and Semantic nodes to typed [KweaveSemanticViewRenderer] instances registered in [KweaveEngine.componentRegistry].
 */
public class KweaveTreeRenderer<V>(
    private val primitiveAdapter: KweavePrimitiveAdapter<V>,
) {
    @Suppress("UNCHECKED_CAST")
    public fun render(root: EvaluatedNode, ctx: KweaveRenderContext): V = when (root) {
        is EvaluatedNode.Column -> primitiveAdapter.renderColumn(root, root.children.map { render(it, ctx) }, ctx)
        is EvaluatedNode.Row -> primitiveAdapter.renderRow(root, root.children.map { render(it, ctx) }, ctx)
        is EvaluatedNode.Stack -> primitiveAdapter.renderStack(root, root.children.map { render(it, ctx) }, ctx)
        is EvaluatedNode.ScrollRow -> primitiveAdapter.renderScrollRow(root, root.children.map { render(it, ctx) }, ctx)
        is EvaluatedNode.Carousel -> primitiveAdapter.renderCarousel(root, root.children.map { render(it, ctx) }, ctx)
        is EvaluatedNode.Grid -> primitiveAdapter.renderGrid(root, root.children.map { render(it, ctx) }, ctx)
        is EvaluatedNode.Image -> primitiveAdapter.renderImage(root, ctx)
        is EvaluatedNode.Text -> primitiveAdapter.renderText(root, ctx)
        is EvaluatedNode.RichText -> primitiveAdapter.renderRichText(root, ctx)
        is EvaluatedNode.Button -> primitiveAdapter.renderButton(root, ctx)
        is EvaluatedNode.Badge -> primitiveAdapter.renderBadge(root, ctx)
        is EvaluatedNode.Progress -> primitiveAdapter.renderProgress(root, ctx)
        is EvaluatedNode.Divider -> primitiveAdapter.renderDivider(root, ctx)
        is EvaluatedNode.Spacer -> primitiveAdapter.renderSpacer(root, ctx)
        is EvaluatedNode.Semantic -> {
            val renderer = ctx.engine.componentRegistry.get(root.type) as? KweaveSemanticViewRenderer<V>
            renderer?.render(root, ctx) ?: primitiveAdapter.renderEmpty(root.key, ctx)
        }
    }
}
