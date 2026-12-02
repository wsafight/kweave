package io.kweave.kuikly.core.internal

import com.tencent.kuikly.core.base.Color
import com.tencent.kuikly.core.base.ComposeAttr
import com.tencent.kuikly.core.base.ComposeEvent
import com.tencent.kuikly.core.base.ComposeView
import com.tencent.kuikly.core.base.ViewBuilder
import com.tencent.kuikly.core.base.ViewContainer
import com.tencent.kuikly.core.base.ViewRef
import com.tencent.kuikly.core.reactive.handler.observable
import com.tencent.kuikly.core.timer.clearTimeout
import com.tencent.kuikly.core.timer.setTimeout
import com.tencent.kuikly.core.views.PageList
import com.tencent.kuikly.core.views.PageListView
import com.tencent.kuikly.core.views.Scroller
import com.tencent.kuikly.core.views.View
import io.kweave.core.evaluator.EvaluatedNode
import io.kweave.core.state.KweaveWindowSizeClass
import io.kweave.kuikly.core.KuiklyNodeRenderer.renderNode
import io.kweave.kuikly.core.KuiklyRenderContext

internal fun ViewContainer<*, *>.renderColumn(
    node: EvaluatedNode.Column,
    ctx: KuiklyRenderContext,
    gapV: Float,
    gapH: Float,
) {
    val gap = ctx.theme.resolveSpacing(node.gap, 0f)
    val childCtx = ctx.withReducedWidth(
        computeHorizontalInsetDp(ctx.theme, node.padding, node.paddingHorizontal, node.margin)
    )
    View {
        attr {
            flexDirectionColumn()
            applyContainerStyle(
                theme = ctx.theme,
                padding = node.padding,
                margin = node.margin,
                bg = node.bg,
                radius = node.radius,
                maxWidth = node.maxWidth,
                align = node.align,
                gapV = gapV,
                gapH = gapH,
                paddingHorizontal = node.paddingHorizontal,
                paddingVertical = node.paddingVertical,
                borderColor = node.borderColor,
                borderWidth = node.borderWidth,
                opacity = node.opacity,
                justify = node.justify,
                flexWeight = node.flex,
            )
        }
        event { bindInteractions(node, ctx) }
        node.children.forEachIndexed { idx, child ->
            renderNode(child, childCtx, gapBeforeVertical = if (idx > 0) gap else 0f)
        }
    }
}

internal fun ViewContainer<*, *>.renderRow(
    node: EvaluatedNode.Row,
    ctx: KuiklyRenderContext,
    gapV: Float,
    gapH: Float,
) {
    val gap = ctx.theme.resolveSpacing(node.gap, 0f)
    val childCtx = ctx.withReducedWidth(
        computeHorizontalInsetDp(ctx.theme, node.padding, node.paddingHorizontal, node.margin)
    )
    View {
        attr {
            flexDirectionRow()
            applyContainerStyle(
                theme = ctx.theme,
                padding = node.padding,
                margin = node.margin,
                bg = node.bg,
                radius = node.radius,
                maxWidth = node.maxWidth,
                align = node.align,
                gapV = gapV,
                gapH = gapH,
                paddingHorizontal = node.paddingHorizontal,
                paddingVertical = node.paddingVertical,
                borderColor = node.borderColor,
                borderWidth = node.borderWidth,
                opacity = node.opacity,
                justify = node.justify,
                flexWeight = node.flex,
            )
        }
        event { bindInteractions(node, ctx) }
        node.children.forEachIndexed { idx, child ->
            renderNode(child, childCtx, gapBeforeHorizontal = if (idx > 0) gap else 0f)
        }
    }
}

internal fun ViewContainer<*, *>.renderStack(
    node: EvaluatedNode.Stack,
    ctx: KuiklyRenderContext,
    gapV: Float,
    gapH: Float,
) {
    val childCtx = ctx.withReducedWidth(
        computeHorizontalInsetDp(ctx.theme, node.padding, node.paddingHorizontal, node.margin)
    )
    View {
        attr {
            flexDirectionColumn()
            applyContainerStyle(
                theme = ctx.theme,
                padding = node.padding,
                margin = node.margin,
                bg = node.bg,
                radius = node.radius,
                maxWidth = node.maxWidth,
                align = null,
                gapV = gapV,
                gapH = gapH,
                paddingHorizontal = node.paddingHorizontal,
                paddingVertical = node.paddingVertical,
                borderColor = node.borderColor,
                borderWidth = node.borderWidth,
                opacity = node.opacity,
                flexWeight = node.flex,
            )
        }
        event { bindInteractions(node, ctx) }
        node.children.forEachIndexed { idx, child ->
            if (idx == 0 || child is EvaluatedNode.Badge) {
                renderNode(child, childCtx)
            } else {
                // Overlay subsequent non-badge children on top of the base layer to match Compose Box semantics
                View {
                    attr {
                        positionAbsolute()
                        top(0f)
                        left(0f)
                        right(0f)
                        bottom(0f)
                    }
                    renderNode(child, childCtx)
                }
            }
        }
    }
}

internal fun ViewContainer<*, *>.renderScrollRow(
    node: EvaluatedNode.ScrollRow,
    ctx: KuiklyRenderContext,
    gapV: Float,
    gapH: Float,
) {
    val gap = ctx.theme.resolveSpacing(node.gap, 0f)
    Scroller {
        attr {
            flexDirectionRow()
            showScrollerIndicator(false)
            applyContainerStyle(ctx.theme, node.padding, node.margin, node.bg, node.radius, null, null, gapV, gapH)
        }
        event { bindInteractions(node, ctx) }
        node.children.forEachIndexed { idx, child ->
            renderNode(child, ctx, gapBeforeHorizontal = if (idx > 0) gap else 0f)
        }
    }
}

internal class KweaveCarouselAttr : ComposeAttr() {
    lateinit var node: EvaluatedNode.Carousel
    lateinit var renderContext: KuiklyRenderContext
    var gapV: Float = 0f
    var gapH: Float = 0f
}

internal class KweaveCarouselEvent : ComposeEvent()

internal class KweaveCarouselView : ComposeView<KweaveCarouselAttr, KweaveCarouselEvent>() {
    private var currentIndex: Int by observable(0)
    private var pageListRef: ViewRef<PageListView<*, *>>? = null
    private var timerRef: String = ""
    private var destroyed: Boolean = false

    override fun createAttr(): KweaveCarouselAttr = KweaveCarouselAttr()
    override fun createEvent(): KweaveCarouselEvent = KweaveCarouselEvent()

    override fun created() {
        super.created()
        scheduleAutoPlay()
    }

    override fun viewDestroyed() {
        super.viewDestroyed()
        destroyed = true
        if (timerRef.isNotEmpty()) {
            clearTimeout(timerRef)
            timerRef = ""
        }
    }

    private fun scheduleAutoPlay() {
        val interval = attr.node.autoPlayMs ?: return
        val count = attr.node.children.size
        if (destroyed || interval <= 0L || count <= 1) return
        timerRef = setTimeout(interval.toInt().coerceAtLeast(1000)) {
            if (!destroyed) {
                val next = (currentIndex + 1) % count
                currentIndex = next
                pageListRef?.view?.scrollToPageIndex(next, animated = true)
                scheduleAutoPlay()
            }
        }
    }

    override fun body(): ViewBuilder {
        val self = this
        return {
            val node = self.attr.node
            val ctx = self.attr.renderContext
            val ratio = (node.aspectRatio ?: (16f / 9f)).coerceAtLeast(0.1f)
            val carouselHeight = (ctx.availableWidthDp / ratio).coerceAtLeast(1f)
            View {
                attr {
                    flexDirectionColumn()
                    if (self.attr.gapV > 0f) marginTop(self.attr.gapV)
                    if (self.attr.gapH > 0f) marginLeft(self.attr.gapH)
                    node.radius?.let { borderRadius(ctx.theme.resolveRadius(it)) }
                }
                event { bindInteractions(node, ctx) }
                PageList {
                    ref { self.pageListRef = it }
                    attr {
                        flexDirectionRow()
                        pageDirection(true)
                        showScrollerIndicator(false)
                        height(carouselHeight)
                    }
                    event {
                        pageIndexDidChanged { params ->
                            val idx = (params as? com.tencent.kuikly.core.nvi.serialization.json.JSONObject)
                                ?.optInt("index", self.currentIndex)
                                ?: self.currentIndex
                            self.currentIndex = idx
                        }
                    }
                    node.children.forEach { child -> renderNode(child, ctx) }
                }
                if (node.indicator && node.children.size > 1) {
                    val activeColor = Color(ctx.theme.resolveColor("brand.primary", 0xFFFF5500))
                    val inactiveColor = Color(ctx.theme.resolveColor("border.subtle", 0xFFE5E6EB))
                    View {
                        attr {
                            positionAbsolute()
                            bottom(8f)
                            left(0f)
                            right(0f)
                            flexDirectionRow()
                            justifyContentCenter()
                            alignItemsCenter()
                        }
                        node.children.indices.forEach { idx ->
                            View {
                                attr {
                                    val active = idx == self.currentIndex
                                    size(if (active) 12f else 6f, 6f)
                                    borderRadius(3f)
                                    backgroundColor(if (active) activeColor else inactiveColor)
                                    if (idx > 0) marginLeft(4f)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun ViewContainer<*, *>.renderCarousel(
    node: EvaluatedNode.Carousel,
    ctx: KuiklyRenderContext,
    gapV: Float,
    gapH: Float,
) {
    addChild(KweaveCarouselView()) {
        attr {
            this.node = node
            this.renderContext = ctx
            this.gapV = gapV
            this.gapH = gapH
        }
    }
}

internal fun ViewContainer<*, *>.renderGrid(
    node: EvaluatedNode.Grid,
    ctx: KuiklyRenderContext,
    gapV: Float,
    gapH: Float,
) {
    val columns = when (ctx.viewport.sizeClass) {
        KweaveWindowSizeClass.COMPACT -> node.columns.compact.coerceAtLeast(1)
        KweaveWindowSizeClass.EXPANDED -> node.columns.expanded.coerceAtLeast(1)
    }
    val gap = ctx.theme.resolveSpacing(node.gap, 0f)
    val padInset = (node.padding?.let { ctx.theme.resolveSpacing(it) } ?: 0f) * 2f
    val cellWidth = ((ctx.availableWidthDp - padInset - gap * (columns - 1)) / columns).coerceAtLeast(1f)
    val cellCtx = ctx.withAvailableWidth(cellWidth)
    val rows = node.children.chunked(columns)

    View {
        attr {
            flexDirectionColumn()
            applyContainerStyle(ctx.theme, node.padding, null, null, null, node.maxWidth, null, gapV, gapH)
        }
        event { bindInteractions(node, ctx) }
        rows.forEachIndexed { rowIdx, rowItems ->
            View {
                attr {
                    flexDirectionRow()
                    if (rowIdx > 0 && gap > 0f) marginTop(gap)
                }
                rowItems.forEachIndexed { colIdx, item ->
                    View {
                        attr {
                            flex(1f)
                            if (colIdx > 0 && gap > 0f) marginLeft(gap)
                        }
                        renderNode(item, cellCtx)
                    }
                }
                repeat(columns - rowItems.size) {
                    View {
                        attr {
                            flex(1f)
                            if (gap > 0f) marginLeft(gap)
                        }
                    }
                }
            }
        }
    }
}
