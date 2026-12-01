package io.kweave.kuikly.core

import com.tencent.kuikly.core.base.ViewContainer
import io.kweave.core.evaluator.EvaluatedNode
import io.kweave.kuikly.core.internal.renderBadge
import io.kweave.kuikly.core.internal.renderButton
import io.kweave.kuikly.core.internal.renderCarousel
import io.kweave.kuikly.core.internal.renderColumn
import io.kweave.kuikly.core.internal.renderDivider
import io.kweave.kuikly.core.internal.renderGrid
import io.kweave.kuikly.core.internal.renderImage
import io.kweave.kuikly.core.internal.renderProgress
import io.kweave.kuikly.core.internal.renderRichText
import io.kweave.kuikly.core.internal.renderRow
import io.kweave.kuikly.core.internal.renderScrollRow
import io.kweave.kuikly.core.internal.renderSpacer
import io.kweave.kuikly.core.internal.renderStack
import io.kweave.kuikly.core.internal.renderText
import io.kweave.kuikly.core.internal.withOptionalGap

/**
 * Renders any [EvaluatedNode] tree directly into a Kuikly [ViewContainer] using Kuikly's native DSL.
 * Checks host-registered [KuiklyNodeOverrideRenderer] first, then falls back to the 14 frozen Primitives
 * or [KuiklySemanticRenderer] for business semantic components.
 */
public object KuiklyNodeRenderer {

    public fun ViewContainer<*, *>.renderNode(
        node: EvaluatedNode,
        ctx: KuiklyRenderContext,
        gapBeforeVertical: Float = 0f,
        gapBeforeHorizontal: Float = 0f,
    ) {
        val overrideRenderer = ctx.core.engine.componentRegistry.get(node.type) as? KuiklyNodeOverrideRenderer
        if (overrideRenderer != null) {
            withOptionalGap(gapBeforeVertical, gapBeforeHorizontal) {
                with(overrideRenderer) { renderOverride(node, ctx) }
            }
            return
        }

        when (node) {
            is EvaluatedNode.Column -> renderColumn(node, ctx, gapBeforeVertical, gapBeforeHorizontal)
            is EvaluatedNode.Row -> renderRow(node, ctx, gapBeforeVertical, gapBeforeHorizontal)
            is EvaluatedNode.Stack -> renderStack(node, ctx, gapBeforeVertical, gapBeforeHorizontal)
            is EvaluatedNode.ScrollRow -> renderScrollRow(node, ctx, gapBeforeVertical, gapBeforeHorizontal)
            is EvaluatedNode.Carousel -> renderCarousel(node, ctx, gapBeforeVertical, gapBeforeHorizontal)
            is EvaluatedNode.Grid -> renderGrid(node, ctx, gapBeforeVertical, gapBeforeHorizontal)
            is EvaluatedNode.Image -> renderImage(node, ctx, gapBeforeVertical, gapBeforeHorizontal)
            is EvaluatedNode.Text -> renderText(node, ctx, gapBeforeVertical, gapBeforeHorizontal)
            is EvaluatedNode.RichText -> renderRichText(node, ctx, gapBeforeVertical, gapBeforeHorizontal)
            is EvaluatedNode.Button -> renderButton(node, ctx, gapBeforeVertical, gapBeforeHorizontal)
            is EvaluatedNode.Badge -> renderBadge(node, ctx, gapBeforeVertical, gapBeforeHorizontal)
            is EvaluatedNode.Progress -> renderProgress(node, ctx, gapBeforeVertical, gapBeforeHorizontal)
            is EvaluatedNode.Divider -> renderDivider(node, ctx, gapBeforeVertical, gapBeforeHorizontal)
            is EvaluatedNode.Spacer -> renderSpacer(node, ctx)
            is EvaluatedNode.Semantic -> {
                val renderer = ctx.core.engine.componentRegistry.get(node.type) as? KuiklySemanticRenderer ?: return
                withOptionalGap(gapBeforeVertical, gapBeforeHorizontal) {
                    with(renderer) { renderSemantic(node, ctx) }
                }
            }
        }
    }
}
