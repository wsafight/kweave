package io.kweave.kuikly.core.internal

import com.tencent.kuikly.core.base.Attr
import com.tencent.kuikly.core.base.Border
import com.tencent.kuikly.core.base.BorderStyle
import com.tencent.kuikly.core.base.Color
import com.tencent.kuikly.core.base.ContainerAttr
import com.tencent.kuikly.core.base.ViewContainer
import com.tencent.kuikly.core.base.event.Event
import com.tencent.kuikly.core.base.event.appearPercentage
import com.tencent.kuikly.core.views.TextAttr
import com.tencent.kuikly.core.views.View
import io.kweave.core.evaluator.EvaluatedNode
import io.kweave.core.theme.KweaveTextStyle
import io.kweave.core.theme.KweaveTheme
import io.kweave.kuikly.core.KuiklyRenderContext
import io.kweave.kuikly.core.KuiklyThemeMapper

internal fun ContainerAttr.applyContainerStyle(
    theme: KweaveTheme,
    padding: String?,
    margin: String?,
    bg: String?,
    radius: String?,
    maxWidth: Float?,
    align: String?,
    gapV: Float,
    gapH: Float,
    paddingHorizontal: String? = null,
    paddingVertical: String? = null,
    borderColor: String? = null,
    borderWidth: Float? = null,
    opacity: Float? = null,
    justify: String? = null,
    flexWeight: Float? = null,
) {
    val basePad = padding?.let { theme.resolveSpacing(it) } ?: 0f
    val padH = paddingHorizontal?.let { theme.resolveSpacing(it) } ?: basePad
    val padV = paddingVertical?.let { theme.resolveSpacing(it) } ?: basePad
    if (padH > 0f || padV > 0f) {
        padding(top = padV, left = padH, bottom = padV, right = padH)
    }
    applyMargin(theme, margin, gapV, gapH)
    bg?.let { backgroundColor(KuiklyThemeMapper.color(theme, it)) }
    radius?.let { borderRadius(theme.resolveRadius(it)) }
    if (borderColor != null && (borderWidth ?: 1f) > 0f) {
        border(Border(lineWidth = borderWidth ?: 1f, lineStyle = BorderStyle.SOLID, color = KuiklyThemeMapper.color(theme, borderColor)))
    }
    opacity?.let { opacity(it.coerceIn(0f, 1f)) }
    maxWidth?.let { maxWidth(it) }
    flexWeight?.takeIf { it > 0f }?.let { flex(it) }
    when (align?.lowercase()) {
        "center" -> alignItemsCenter()
        "start" -> alignItemsFlexStart()
        "end" -> alignItemsFlexEnd()
        "stretch" -> alignItemsStretch()
    }
    when (justify?.lowercase()) {
        "start" -> justifyContentFlexStart()
        "center" -> justifyContentCenter()
        "end" -> justifyContentFlexEnd()
        "spacebetween" -> justifyContentSpaceBetween()
        "spacearound" -> justifyContentSpaceAround()
        "spaceevenly" -> justifyContentSpaceEvenly()
    }
}

internal fun computeHorizontalInsetDp(
    theme: KweaveTheme,
    padding: String?,
    paddingHorizontal: String?,
    margin: String?,
): Float {
    val padH = paddingHorizontal?.let { theme.resolveSpacing(it) }
        ?: padding?.let { theme.resolveSpacing(it) }
        ?: 0f
    val marH = margin?.let { theme.resolveSpacing(it) } ?: 0f
    return (padH + marH) * 2f
}

internal fun Attr.applyMargin(theme: KweaveTheme, marginToken: String?, gapV: Float, gapH: Float) {
    val m = marginToken?.let { theme.resolveSpacing(it) } ?: 0f
    if (m > 0f || gapV > 0f) marginTop(m + gapV)
    if (m > 0f || gapH > 0f) marginLeft(m + gapH)
    if (m > 0f) {
        marginRight(m)
        marginBottom(m)
    }
}

internal fun TextAttr.applyTextStyle(
    style: KweaveTextStyle,
    theme: KweaveTheme,
    colorToken: String?,
    fontScale: Float = 1.0f,
) {
    fontSize(style.fontSizeSp * fontScale)
    lineHeight(style.lineHeightSp * fontScale)
    val hex = colorToken?.let { theme.resolveColor(it, style.colorHex) } ?: style.colorHex
    color(Color(hex))
    when {
        style.fontWeight >= 700 -> fontWeightBold()
        style.fontWeight >= 600 -> fontWeightSemiBold()
        style.fontWeight >= 500 -> fontWeightMedium()
        else -> fontWeightNormal()
    }
}

internal fun Event.bindInteractions(
    node: EvaluatedNode,
    ctx: KuiklyRenderContext,
    allowClick: Boolean = true,
) {
    if (allowClick && node.action != null) {
        click { ctx.handleClick(node) }
    }
    if (node.track != null && ctx.core.exposureTracker != null) {
        appearPercentage { ratio -> ctx.handleVisibility(node, ratio) }
    }
}

internal inline fun ViewContainer<*, *>.withOptionalGap(
    gapV: Float,
    gapH: Float,
    crossinline block: ViewContainer<*, *>.() -> Unit,
) {
    if (gapV > 0f || gapH > 0f) {
        View {
            attr {
                if (gapV > 0f) marginTop(gapV)
                if (gapH > 0f) marginLeft(gapH)
            }
            block()
        }
    } else {
        block()
    }
}
