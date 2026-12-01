package io.kweave.kuikly.core

import com.tencent.kuikly.core.base.ViewContainer
import io.kweave.core.evaluator.EvaluatedNode
import io.kweave.core.registry.KweaveComponentRenderer
import io.kweave.core.render.KweaveRenderContext
import io.kweave.core.state.KweaveViewport
import io.kweave.core.theme.KweaveTheme

/**
 * Kuikly-specific render context combining the core [KweaveRenderContext] with live viewport metrics.
 */
public data class KuiklyRenderContext(
    val core: KweaveRenderContext,
    val viewport: KweaveViewport,
    val availableWidthDp: Float = viewport.widthDp,
) {
    public val theme: KweaveTheme get() = core.theme

    public fun withAvailableWidth(widthDp: Float): KuiklyRenderContext =
        copy(availableWidthDp = widthDp.coerceAtLeast(1f))

    public fun withReducedWidth(horizontalInsetDp: Float): KuiklyRenderContext =
        if (horizontalInsetDp <= 0f) this else withAvailableWidth(availableWidthDp - horizontalInsetDp)

    public fun handleClick(node: EvaluatedNode) {
        core.handleClick(node)
    }

    public fun handleVisibility(node: EvaluatedNode, visibleRatio: Float) {
        core.handleVisibility(node, visibleRatio)
    }
}

/**
 * Kuikly Native DSL SPI for host-registered business semantic components
 * (e.g. `coupon`, `countdown`, `banner`, `skuCard`).
 */
public interface KuiklySemanticRenderer : KweaveComponentRenderer {
    public fun ViewContainer<*, *>.renderSemantic(
        node: EvaluatedNode.Semantic,
        ctx: KuiklyRenderContext,
    )
}

/**
 * Adapter override SPI allowing hosts to replace ANY built-in Primitive renderer
 * (e.g. register a custom `"button"` or `"image"` renderer in [io.kweave.core.KweaveEngine.Builder])
 * while keeping Kweave's defaults for all other primitives.
 */
public interface KuiklyNodeOverrideRenderer : KweaveComponentRenderer {
    public fun ViewContainer<*, *>.renderOverride(
        node: EvaluatedNode,
        ctx: KuiklyRenderContext,
    )
}
