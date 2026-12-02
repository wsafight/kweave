package io.kweave.kuikly.compose.internal

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import com.tencent.kuikly.compose.coil3.rememberAsyncImagePainter
import com.tencent.kuikly.compose.foundation.Image
import com.tencent.kuikly.compose.foundation.background
import com.tencent.kuikly.compose.foundation.border
import com.tencent.kuikly.compose.foundation.clickable
import com.tencent.kuikly.compose.foundation.layout.Arrangement
import com.tencent.kuikly.compose.foundation.layout.Box
import com.tencent.kuikly.compose.foundation.layout.Column
import com.tencent.kuikly.compose.foundation.layout.Row
import com.tencent.kuikly.compose.foundation.layout.Spacer
import com.tencent.kuikly.compose.foundation.layout.aspectRatio
import com.tencent.kuikly.compose.foundation.layout.fillMaxWidth
import com.tencent.kuikly.compose.foundation.layout.height
import com.tencent.kuikly.compose.foundation.layout.padding
import com.tencent.kuikly.compose.foundation.layout.size
import com.tencent.kuikly.compose.foundation.layout.widthIn
import com.tencent.kuikly.compose.foundation.lazy.LazyRow
import com.tencent.kuikly.compose.foundation.lazy.items
import com.tencent.kuikly.compose.foundation.pager.HorizontalPager
import com.tencent.kuikly.compose.foundation.pager.rememberPagerState
import com.tencent.kuikly.compose.foundation.shape.RoundedCornerShape
import com.tencent.kuikly.compose.material3.Text
import kotlinx.coroutines.delay
import com.tencent.kuikly.compose.ui.Alignment
import com.tencent.kuikly.compose.ui.Modifier
import com.tencent.kuikly.compose.ui.draw.alpha
import com.tencent.kuikly.compose.ui.draw.clip
import com.tencent.kuikly.compose.ui.graphics.Color
import com.tencent.kuikly.compose.ui.layout.ContentScale
import com.tencent.kuikly.compose.ui.text.SpanStyle
import com.tencent.kuikly.compose.ui.text.buildAnnotatedString
import com.tencent.kuikly.compose.ui.text.font.FontWeight
import com.tencent.kuikly.compose.ui.text.style.TextAlign
import com.tencent.kuikly.compose.ui.text.style.TextDecoration
import com.tencent.kuikly.compose.ui.text.style.TextOverflow
import com.tencent.kuikly.compose.ui.text.withStyle
import com.tencent.kuikly.compose.ui.unit.dp
import com.tencent.kuikly.compose.ui.unit.sp
import io.kweave.core.evaluator.EvaluatedNode
import io.kweave.core.render.KweaveRenderContext
import io.kweave.core.state.KweaveViewport
import io.kweave.core.state.KweaveWindowSizeClass
import io.kweave.core.theme.KweaveTheme
import io.kweave.kuikly.compose.KuiklyComposeNodeOverrideRenderer
import io.kweave.kuikly.compose.KuiklyComposeSemanticRenderer

@Composable
internal fun RenderComposeNode(
    node: EvaluatedNode,
    ctx: KweaveRenderContext,
    viewport: KweaveViewport,
    modifier: Modifier = Modifier,
) {
    if (node.track != null && ctx.exposureTracker != null) {
        DisposableEffect(node.key, node.track, ctx.exposureTracker) {
            ctx.handleVisibility(node, 1.0f)
            onDispose {
                ctx.handleVisibility(node, 0.0f)
            }
        }
    }

    val overrideRenderer = ctx.engine.componentRegistry.get(node.type) as? KuiklyComposeNodeOverrideRenderer
    if (overrideRenderer != null) {
        overrideRenderer.RenderOverride(node, ctx, viewport)
        return
    }

    val theme = ctx.theme
    val interactive = if (node.action != null) {
        modifier.clickable { ctx.handleClick(node) }
    } else {
        modifier
    }

    when (node) {
        is EvaluatedNode.Column -> Column(
            modifier = applyContainerModifier(
                base = interactive,
                theme = theme,
                padding = node.padding,
                paddingHorizontal = node.paddingHorizontal,
                paddingVertical = node.paddingVertical,
                margin = node.margin,
                bg = node.bg,
                radius = node.radius,
                borderColor = node.borderColor,
                borderWidth = node.borderWidth,
                opacity = node.opacity,
                maxWidth = node.maxWidth,
            ),
            verticalArrangement = mapVerticalArrangement(node.justify, theme.resolveSpacing(node.gap, 0f)),
            horizontalAlignment = mapHorizontalAlignment(node.align),
        ) {
            node.children.forEach { child ->
                key(child.key) {
                    val childMod = child.flex?.takeIf { it > 0f }?.let { Modifier.weight(it) } ?: Modifier
                    RenderComposeNode(child, ctx, viewport, childMod)
                }
            }
        }
        is EvaluatedNode.Row -> Row(
            modifier = applyContainerModifier(
                base = interactive,
                theme = theme,
                padding = node.padding,
                paddingHorizontal = node.paddingHorizontal,
                paddingVertical = node.paddingVertical,
                margin = node.margin,
                bg = node.bg,
                radius = node.radius,
                borderColor = node.borderColor,
                borderWidth = node.borderWidth,
                opacity = node.opacity,
                maxWidth = node.maxWidth,
            ),
            horizontalArrangement = mapHorizontalArrangement(node.justify, theme.resolveSpacing(node.gap, 0f)),
            verticalAlignment = mapVerticalAlignment(node.align),
        ) {
            node.children.forEach { child ->
                key(child.key) {
                    val childMod = child.flex?.takeIf { it > 0f }?.let { Modifier.weight(it) } ?: Modifier
                    RenderComposeNode(child, ctx, viewport, childMod)
                }
            }
        }
        is EvaluatedNode.Stack -> Box(
            modifier = applyContainerModifier(
                base = interactive,
                theme = theme,
                padding = node.padding,
                paddingHorizontal = node.paddingHorizontal,
                paddingVertical = node.paddingVertical,
                margin = node.margin,
                bg = node.bg,
                radius = node.radius,
                borderColor = node.borderColor,
                borderWidth = node.borderWidth,
                opacity = node.opacity,
                maxWidth = node.maxWidth,
            ),
        ) {
            node.children.forEach { child ->
                key(child.key) {
                    val childMod = if (child is EvaluatedNode.Badge) Modifier.align(mapBoxAlignment(child.align)) else Modifier
                    RenderComposeNode(child, ctx, viewport, childMod)
                }
            }
        }
        is EvaluatedNode.ScrollRow -> LazyRow(
            modifier = applyContainerModifier(interactive, theme, node.padding, null, null, node.margin, node.bg, node.radius, null, null, null, null),
            horizontalArrangement = Arrangement.spacedBy(theme.resolveSpacing(node.gap, 0f).dp),
        ) {
            items(node.children, key = { it.key }) { child ->
                RenderComposeNode(child, ctx, viewport)
            }
        }
        is EvaluatedNode.Carousel -> {
            val ratio = (node.aspectRatio ?: (16f / 9f)).coerceAtLeast(0.1f)
            var carouselMod = interactive.fillMaxWidth().aspectRatio(ratio)
            if (node.radius != null) {
                carouselMod = carouselMod.clip(RoundedCornerShape(theme.resolveRadius(node.radius).dp))
            }
            val pageCount = node.children.size
            val pagerState = rememberPagerState(pageCount = { pageCount })
            val autoPlayMs = node.autoPlayMs
            if (autoPlayMs != null && autoPlayMs > 0L && pageCount > 1) {
                LaunchedEffect(pagerState, autoPlayMs, pageCount) {
                    val intervalMs = autoPlayMs.coerceAtLeast(1000L)
                    while (true) {
                        delay(intervalMs)
                        val nextPage = (pagerState.currentPage + 1) % pageCount
                        pagerState.animateScrollToPage(nextPage)
                    }
                }
            }
            Box(modifier = carouselMod) {
                if (pageCount > 0) {
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxWidth(),
                    ) { page ->
                        val child = node.children[page]
                        key(child.key) { RenderComposeNode(child, ctx, viewport) }
                    }
                }
                if (node.indicator && pageCount > 1) {
                    val activeColor = Color(theme.resolveColor("brand.primary", 0xFFFF5500))
                    val inactiveColor = Color(theme.resolveColor("border.subtle", 0xFFE5E6EB))
                    val current = pagerState.currentPage
                    Row(
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        for (idx in 0 until pageCount) {
                            Box(
                                modifier = Modifier
                                    .size(width = if (idx == current) 12.dp else 6.dp, height = 6.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(if (idx == current) activeColor else inactiveColor),
                            )
                        }
                    }
                }
            }
        }
        is EvaluatedNode.Grid -> {
            val columns = when (viewport.sizeClass) {
                KweaveWindowSizeClass.COMPACT -> node.columns.compact.coerceAtLeast(1)
                KweaveWindowSizeClass.EXPANDED -> node.columns.expanded.coerceAtLeast(1)
            }
            val gap = theme.resolveSpacing(node.gap, 0f).dp
            Column(
                modifier = applyContainerModifier(interactive, theme, node.padding, null, null, null, null, null, null, null, null, node.maxWidth),
                verticalArrangement = Arrangement.spacedBy(gap),
            ) {
                node.children.chunked(columns).forEach { rowItems ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                        rowItems.forEach { item ->
                            key(item.key) {
                                Box(modifier = Modifier.weight(1f)) { RenderComposeNode(item, ctx, viewport) }
                            }
                        }
                        repeat(columns - rowItems.size) { Spacer(modifier = Modifier.weight(1f)) }
                    }
                }
            }
        }
        is EvaluatedNode.Image -> {
            var imgMod = interactive
            if (node.margin != null) imgMod = imgMod.padding(theme.resolveSpacing(node.margin).dp)
            if (node.radius != null) imgMod = imgMod.clip(RoundedCornerShape(theme.resolveRadius(node.radius).dp))
            if (node.placeholder != null) {
                imgMod = imgMod.background(Color(theme.resolveColor(node.placeholder, 0xFFF2F3F5)))
            }
            imgMod = when {
                node.width != null && node.height != null -> imgMod.size(node.width!!.dp, node.height!!.dp)
                node.aspectRatio != null -> imgMod.fillMaxWidth().aspectRatio(node.aspectRatio!!)
                else -> imgMod.fillMaxWidth().aspectRatio(16f / 9f)
            }
            val scale = when (node.contentScale.lowercase()) {
                "contain" -> ContentScale.Fit
                "stretch" -> ContentScale.FillBounds
                else -> ContentScale.Crop
            }
            Image(
                painter = rememberAsyncImagePainter(node.src),
                contentDescription = node.accessibilityLabel,
                contentScale = scale,
                modifier = imgMod,
            )
        }
        is EvaluatedNode.Text -> {
            val style = theme.resolveTextStyle(node.textStyle)
            val colorHex = node.color?.let { theme.resolveColor(it, style.colorHex) } ?: style.colorHex
            val scale = viewport.effectiveFontScale
            Text(
                text = node.text,
                color = Color(colorHex),
                fontSize = (style.fontSizeSp * scale).sp,
                lineHeight = (style.lineHeightSp * scale).sp,
                fontWeight = FontWeight(style.fontWeight),
                textDecoration = if (node.strikethrough) TextDecoration.LineThrough else TextDecoration.None,
                maxLines = node.maxLines.coerceAtLeast(1),
                overflow = if (node.ellipsis) TextOverflow.Ellipsis else TextOverflow.Clip,
                textAlign = when (node.align?.lowercase()) {
                    "center" -> TextAlign.Center
                    "end", "right" -> TextAlign.End
                    else -> TextAlign.Start
                },
                modifier = if (node.margin != null) interactive.padding(theme.resolveSpacing(node.margin).dp) else interactive,
            )
        }
        is EvaluatedNode.RichText -> {
            val scale = viewport.effectiveFontScale
            val annotated = buildAnnotatedString {
                node.spans.forEach { span ->
                    val style = theme.resolveTextStyle(span.textStyle)
                    val colorHex = span.color?.let { theme.resolveColor(it, style.colorHex) } ?: style.colorHex
                    withStyle(
                        SpanStyle(
                            color = Color(colorHex),
                            fontSize = (style.fontSizeSp * scale).sp,
                            fontWeight = FontWeight(style.fontWeight),
                            textDecoration = if (span.strikethrough) TextDecoration.LineThrough else TextDecoration.None,
                        )
                    ) {
                        append(span.text)
                    }
                }
            }
            Text(
                text = annotated,
                maxLines = node.maxLines.coerceAtLeast(1),
                overflow = if (node.ellipsis) TextOverflow.Ellipsis else TextOverflow.Clip,
                modifier = if (node.margin != null) interactive.padding(theme.resolveSpacing(node.margin).dp) else interactive,
            )
        }
        is EvaluatedNode.Button -> {
            val bgHex = if (node.enabled) theme.resolveColor(node.tone, theme.resolveColor("brand.primary")) else theme.resolveColor("surface.subtle")
            val txtHex = if (node.enabled) theme.resolveColor("text.onBrand", 0xFFFFFFFF) else theme.resolveColor("text.muted")
            val shape = RoundedCornerShape(theme.resolveRadius(node.radius, 999f).dp)
            var btnMod = (if (node.enabled) interactive else modifier).clip(shape).background(Color(bgHex))
            if (node.borderColor != null && (node.borderWidth ?: 1f) > 0f) {
                btnMod = btnMod.border((node.borderWidth ?: 1f).dp, Color(theme.resolveColor(node.borderColor!!)), shape)
            }
            Box(
                modifier = btnMod.padding(horizontal = 16.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(text = node.text, color = Color(txtHex), fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
        }
        is EvaluatedNode.Badge -> {
            val bgHex = theme.resolveColor(node.tone, theme.resolveColor("brand.primary"))
            Box(
                modifier = interactive
                    .padding(theme.resolveSpacing(node.margin, 0f).dp)
                    .clip(RoundedCornerShape(theme.resolveRadius(node.radius, 4f).dp))
                    .background(Color(bgHex))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text(
                    text = node.text,
                    color = Color(theme.resolveColor("text.onBrand", 0xFFFFFFFF)),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
        is EvaluatedNode.Progress -> {
            val shape = RoundedCornerShape(theme.resolveRadius(node.radius, 999f).dp)
            val safeHeight = (node.height.takeIf { it.isFinite() && it > 0f } ?: 6f).dp
            Box(
                modifier = interactive.fillMaxWidth().height(safeHeight).clip(shape)
                    .background(Color(theme.resolveColor("surface.subtle"))),
            ) {
                Box(
                    modifier = Modifier.fillMaxWidth(node.value.coerceIn(0f, 1f)).height(safeHeight).clip(shape)
                        .background(Color(theme.resolveColor(node.tone, theme.resolveColor("brand.primary")))),
                )
            }
        }
        is EvaluatedNode.Divider -> Box(
            modifier = modifier.fillMaxWidth().padding(vertical = theme.resolveSpacing(node.margin, 0f).dp)
                .height(node.thickness.dp).background(Color(theme.resolveColor(node.color, 0xFFE5E6EB))),
        )
        is EvaluatedNode.Spacer -> Spacer(modifier = Modifier.size(theme.resolveSpacing(node.size, 8f).dp))
        is EvaluatedNode.Semantic -> {
            val renderer = ctx.engine.componentRegistry.get(node.type) as? KuiklyComposeSemanticRenderer
            renderer?.Render(node, ctx, viewport)
        }
    }
}

private fun applyContainerModifier(
    base: Modifier,
    theme: KweaveTheme,
    padding: String?,
    paddingHorizontal: String?,
    paddingVertical: String?,
    margin: String?,
    bg: String?,
    radius: String?,
    borderColor: String?,
    borderWidth: Float?,
    opacity: Float?,
    maxWidth: Float?,
): Modifier {
    var mod = base
    if (margin != null) mod = mod.padding(theme.resolveSpacing(margin).dp)
    if (maxWidth != null) mod = mod.widthIn(max = maxWidth.dp)
    val shape = if (radius != null) RoundedCornerShape(theme.resolveRadius(radius).dp) else RoundedCornerShape(0.dp)
    if (radius != null) mod = mod.clip(shape)
    if (bg != null) mod = mod.background(Color(theme.resolveColor(bg)))
    if (borderColor != null && (borderWidth ?: 1f) > 0f) {
        mod = mod.border((borderWidth ?: 1f).dp, Color(theme.resolveColor(borderColor)), shape)
    }
    if (opacity != null) mod = mod.alpha(opacity.coerceIn(0f, 1f))
    val basePad = padding?.let { theme.resolveSpacing(it) } ?: 0f
    val padH = paddingHorizontal?.let { theme.resolveSpacing(it) } ?: basePad
    val padV = paddingVertical?.let { theme.resolveSpacing(it) } ?: basePad
    if (padH > 0f || padV > 0f) {
        mod = mod.padding(horizontal = padH.dp, vertical = padV.dp)
    }
    return mod
}

private fun mapVerticalArrangement(justify: String?, gapDp: Float): Arrangement.Vertical = when (justify?.lowercase()) {
    "center" -> Arrangement.Center
    "end" -> Arrangement.Bottom
    "spacebetween" -> Arrangement.SpaceBetween
    "spacearound" -> Arrangement.SpaceAround
    "spaceevenly" -> Arrangement.SpaceEvenly
    else -> Arrangement.spacedBy(gapDp.dp)
}

private fun mapHorizontalArrangement(justify: String?, gapDp: Float): Arrangement.Horizontal = when (justify?.lowercase()) {
    "center" -> Arrangement.Center
    "end" -> Arrangement.End
    "spacebetween" -> Arrangement.SpaceBetween
    "spacearound" -> Arrangement.SpaceAround
    "spaceevenly" -> Arrangement.SpaceEvenly
    else -> Arrangement.spacedBy(gapDp.dp)
}

private fun mapHorizontalAlignment(align: String?): Alignment.Horizontal = when (align?.lowercase()) {
    "center" -> Alignment.CenterHorizontally
    "end" -> Alignment.End
    else -> Alignment.Start
}

private fun mapVerticalAlignment(align: String?): Alignment.Vertical = when (align?.lowercase()) {
    "center" -> Alignment.CenterVertically
    "end", "bottom" -> Alignment.Bottom
    else -> Alignment.Top
}

private fun mapBoxAlignment(align: String?): Alignment = when (align?.lowercase()) {
    "topstart" -> Alignment.TopStart
    "topend" -> Alignment.TopEnd
    "bottomstart" -> Alignment.BottomStart
    "bottomend" -> Alignment.BottomEnd
    "center" -> Alignment.Center
    else -> Alignment.TopStart
}
