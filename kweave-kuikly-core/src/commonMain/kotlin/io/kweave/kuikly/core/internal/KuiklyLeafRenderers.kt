package io.kweave.kuikly.core.internal

import com.tencent.kuikly.core.base.Border
import com.tencent.kuikly.core.base.BorderStyle
import com.tencent.kuikly.core.base.Color
import com.tencent.kuikly.core.base.ViewContainer
import com.tencent.kuikly.core.views.Image
import com.tencent.kuikly.core.views.RichText
import com.tencent.kuikly.core.views.Span
import com.tencent.kuikly.core.views.Text
import com.tencent.kuikly.core.views.View
import io.kweave.core.evaluator.EvaluatedNode
import io.kweave.kuikly.core.KuiklyRenderContext
import io.kweave.kuikly.core.KuiklyThemeMapper

internal fun ViewContainer<*, *>.renderImage(
    node: EvaluatedNode.Image,
    ctx: KuiklyRenderContext,
    gapV: Float,
    gapH: Float,
) {
    Image {
        attr {
            src(node.src)
            when (node.contentScale.lowercase()) {
                "contain" -> resizeContain()
                "stretch" -> resizeStretch()
                else -> resizeCover()
            }
            if (node.width != null && node.height != null) {
                size(node.width!!, node.height!!)
            } else {
                val ratio = (node.aspectRatio ?: (16f / 9f)).coerceAtLeast(0.1f)
                val marginInset = (node.margin?.let { ctx.theme.resolveSpacing(it) } ?: 0f) * 2f
                val targetWidth = node.width ?: (ctx.availableWidthDp - marginInset).coerceAtLeast(1f)
                height(targetWidth / ratio)
                if (node.width != null) width(node.width!!)
            }
            node.placeholder?.let { backgroundColor(Color(ctx.theme.resolveColor(it, 0xFFF2F3F5))) }
            node.flex?.takeIf { it > 0f }?.let { flex(it) }
            node.radius?.let { borderRadius(ctx.theme.resolveRadius(it)) }
            applyMargin(ctx.theme, node.margin, gapV, gapH)
            node.accessibilityLabel?.let { accessibility(it) }
        }
        event { bindInteractions(node, ctx) }
    }
}

internal fun ViewContainer<*, *>.renderText(
    node: EvaluatedNode.Text,
    ctx: KuiklyRenderContext,
    gapV: Float,
    gapH: Float,
) {
    val style = ctx.theme.resolveTextStyle(node.textStyle)
    Text {
        attr {
            text(node.text)
            applyTextStyle(style, ctx.theme, node.color, ctx.viewport.effectiveFontScale)
            lines(node.maxLines.coerceAtLeast(1))
            if (node.ellipsis) textOverFlowTail() else textOverFlowClip()
            if (node.strikethrough) textDecorationLineThrough()
            when (node.align?.lowercase()) {
                "center" -> textAlignCenter()
                "end", "right" -> textAlignRight()
                else -> textAlignLeft()
            }
            node.flex?.takeIf { it > 0f }?.let { flex(it) }
            applyMargin(ctx.theme, node.margin, gapV, gapH)
            node.accessibilityLabel?.let { accessibility(it) }
        }
        event { bindInteractions(node, ctx) }
    }
}

internal fun ViewContainer<*, *>.renderRichText(
    node: EvaluatedNode.RichText,
    ctx: KuiklyRenderContext,
    gapV: Float,
    gapH: Float,
) {
    RichText {
        attr {
            lines(node.maxLines.coerceAtLeast(1))
            if (node.ellipsis) textOverFlowTail() else textOverFlowClip()
            node.flex?.takeIf { it > 0f }?.let { flex(it) }
            applyMargin(ctx.theme, node.margin, gapV, gapH)
            node.accessibilityLabel?.let { accessibility(it) }
        }
        event { bindInteractions(node, ctx) }
        val scale = ctx.viewport.effectiveFontScale
        node.spans.forEach { span ->
            val style = ctx.theme.resolveTextStyle(span.textStyle)
            Span {
                text(span.text)
                fontSize(style.fontSizeSp * scale)
                lineHeight(style.lineHeightSp * scale)
                val colorHex = span.color?.let { ctx.theme.resolveColor(it, style.colorHex) } ?: style.colorHex
                color(Color(colorHex))
                if (span.strikethrough) textDecorationLineThrough()
                when {
                    style.fontWeight >= 700 -> fontWeightBold()
                    style.fontWeight >= 600 -> fontWeightSemiBold()
                    style.fontWeight >= 500 -> fontWeightMedium()
                    else -> fontWeightNormal()
                }
            }
        }
    }
}

internal fun ViewContainer<*, *>.renderButton(
    node: EvaluatedNode.Button,
    ctx: KuiklyRenderContext,
    gapV: Float,
    gapH: Float,
) {
    val bgHex = if (node.enabled) {
        ctx.theme.resolveColor(node.tone, ctx.theme.resolveColor("brand.primary"))
    } else {
        ctx.theme.resolveColor("surface.subtle")
    }
    val textHex = if (node.enabled) {
        ctx.theme.resolveColor("text.onBrand", 0xFFFFFFFF)
    } else {
        ctx.theme.resolveColor("text.muted")
    }
    View {
        attr {
            allCenter()
            padding(top = 8f, bottom = 8f, left = 16f, right = 16f)
            backgroundColor(Color(bgHex))
            borderRadius(ctx.theme.resolveRadius(node.radius, 999f))
            if (node.borderColor != null && (node.borderWidth ?: 1f) > 0f) {
                border(Border(node.borderWidth ?: 1f, BorderStyle.SOLID, Color(ctx.theme.resolveColor(node.borderColor!!))))
            }
            node.flex?.takeIf { it > 0f }?.let { flex(it) }
            if (gapV > 0f) marginTop(gapV)
            if (gapH > 0f) marginLeft(gapH)
            node.accessibilityLabel?.let { accessibility(it) }
        }
        event { bindInteractions(node, ctx, allowClick = node.enabled) }
        Text {
            attr {
                text(node.text)
                fontSize(14f)
                fontWeightMedium()
                color(Color(textHex))
            }
        }
    }
}

internal fun ViewContainer<*, *>.renderBadge(
    node: EvaluatedNode.Badge,
    ctx: KuiklyRenderContext,
    gapV: Float,
    gapH: Float,
) {
    val bgHex = ctx.theme.resolveColor(node.tone, ctx.theme.resolveColor("brand.primary"))
    val marginDp = ctx.theme.resolveSpacing(node.margin, 0f)
    View {
        attr {
            padding(top = 2f, bottom = 2f, left = 6f, right = 6f)
            backgroundColor(Color(bgHex))
            borderRadius(ctx.theme.resolveRadius(node.radius, 4f))
            when (node.align?.lowercase()) {
                "topstart" -> { positionAbsolute(); top(marginDp); left(marginDp) }
                "topend" -> { positionAbsolute(); top(marginDp); right(marginDp) }
                "bottomstart" -> { positionAbsolute(); bottom(marginDp); left(marginDp) }
                "bottomend" -> { positionAbsolute(); bottom(marginDp); right(marginDp) }
                else -> applyMargin(ctx.theme, node.margin, gapV, gapH)
            }
        }
        event { bindInteractions(node, ctx) }
        Text {
            attr {
                text(node.text)
                fontSize(11f)
                fontWeightMedium()
                color(Color(ctx.theme.resolveColor("text.onBrand", 0xFFFFFFFF)))
            }
        }
    }
}

internal fun ViewContainer<*, *>.renderProgress(
    node: EvaluatedNode.Progress,
    ctx: KuiklyRenderContext,
    gapV: Float,
    gapH: Float,
) {
    val radius = ctx.theme.resolveRadius(node.radius, 999f)
    val trackHex = ctx.theme.resolveColor("surface.subtle")
    val fillHex = ctx.theme.resolveColor(node.tone, ctx.theme.resolveColor("brand.primary"))
    val fraction = node.value.coerceIn(0f, 1f)
    val safeHeight = node.height.takeIf { it.isFinite() && it > 0f } ?: 6f

    View {
        attr {
            flexDirectionRow()
            height(safeHeight)
            backgroundColor(Color(trackHex))
            borderRadius(radius)
            if (gapV > 0f) marginTop(gapV)
            if (gapH > 0f) marginLeft(gapH)
        }
        if (fraction > 0f) {
            View {
                attr {
                    flex(fraction)
                    height(safeHeight)
                    backgroundColor(Color(fillHex))
                    borderRadius(radius)
                }
            }
        }
        if (fraction < 1f) {
            View {
                attr {
                    flex(1f - fraction)
                }
            }
        }
    }
}

internal fun ViewContainer<*, *>.renderDivider(
    node: EvaluatedNode.Divider,
    ctx: KuiklyRenderContext,
    gapV: Float,
    gapH: Float,
) {
    View {
        attr {
            height(node.thickness)
            backgroundColor(KuiklyThemeMapper.color(ctx.theme, node.color, 0xFFE5E6EB))
            applyMargin(ctx.theme, node.margin, gapV, gapH)
        }
    }
}

internal fun ViewContainer<*, *>.renderSpacer(
    node: EvaluatedNode.Spacer,
    ctx: KuiklyRenderContext,
) {
    val dp = ctx.theme.resolveSpacing(node.size, 8f)
    View { attr { size(dp, dp) } }
}
