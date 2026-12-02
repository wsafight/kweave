package io.kweave.kuikly.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.tencent.kuikly.compose.coil3.rememberAsyncImagePainter
import com.tencent.kuikly.compose.foundation.Image
import com.tencent.kuikly.compose.foundation.background
import com.tencent.kuikly.compose.foundation.clickable
import com.tencent.kuikly.compose.foundation.layout.Arrangement
import com.tencent.kuikly.compose.foundation.layout.Box
import com.tencent.kuikly.compose.foundation.layout.Column
import com.tencent.kuikly.compose.foundation.layout.Row
import com.tencent.kuikly.compose.foundation.layout.aspectRatio
import com.tencent.kuikly.compose.foundation.layout.fillMaxWidth
import com.tencent.kuikly.compose.foundation.layout.height
import com.tencent.kuikly.compose.foundation.layout.padding
import com.tencent.kuikly.compose.foundation.shape.RoundedCornerShape
import com.tencent.kuikly.compose.material3.Text
import com.tencent.kuikly.compose.ui.Alignment
import com.tencent.kuikly.compose.ui.Modifier
import com.tencent.kuikly.compose.ui.draw.clip
import com.tencent.kuikly.compose.ui.graphics.Color
import com.tencent.kuikly.compose.ui.layout.ContentScale
import com.tencent.kuikly.compose.ui.text.font.FontWeight
import com.tencent.kuikly.compose.ui.text.style.TextOverflow
import com.tencent.kuikly.compose.ui.unit.dp
import com.tencent.kuikly.compose.ui.unit.sp
import io.kweave.core.KweaveEngine
import io.kweave.core.evaluator.EvaluatedNode
import io.kweave.core.evaluator.KweaveLocale
import io.kweave.core.registry.KweaveClock
import io.kweave.core.render.KweaveRenderContext
import io.kweave.core.state.KweaveViewport
import io.kweave.kuikly.compose.internal.RenderComposeNode
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

private fun JsonObject.stringProp(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull

private fun JsonObject.booleanProp(key: String): Boolean? =
    (this[key] as? JsonPrimitive)?.booleanOrNull

private fun JsonObject.intProp(key: String): Int? =
    (this[key] as? JsonPrimitive)?.intOrNull

private fun JsonObject.longProp(key: String): Long? {
    val prim = this[key] as? JsonPrimitive ?: return null
    return prim.longOrNull ?: prim.contentOrNull?.toLongOrNull()
}

private fun JsonObject.floatProp(key: String): Float? =
    (this[key] as? JsonPrimitive)?.floatOrNull?.takeIf { it.isFinite() }

/**
 * Registers Kuikly Compose implementations of all built-in reference semantic components
 * (`coupon`, `countdown`, `banner`, `collapsible`, `skeleton`) so `KweaveComposeCard` has full parity with `KweaveCardView`.
 */
public fun KweaveEngine.Builder.registerComposeBuiltinComponents(
    clock: KweaveClock = KweaveClock { 0L },
): KweaveEngine.Builder = apply {
    registerComponent(ComposeCouponComponentRenderer())
    registerComponent(ComposeCountdownComponentRenderer(clock))
    registerComponent(ComposeBannerComponentRenderer())
    registerComponent(ComposeCollapsibleComponentRenderer())
    registerComponent(ComposeSkeletonComponentRenderer())
}

public class ComposeCouponComponentRenderer : KuiklyComposeSemanticRenderer {
    override val type: String = "coupon"

    @Composable
    override fun Render(node: EvaluatedNode.Semantic, ctx: KweaveRenderContext, viewport: KweaveViewport) {
        val amount = node.props.stringProp("amount").orEmpty()
        val title = node.props.stringProp("title").orEmpty()
        val deadlineText = node.props.stringProp("deadlineText")
            ?: node.props.stringProp("expireText").orEmpty()
        val claimed = node.props.booleanProp("claimed") ?: false
        val isEn = ctx.engine.locale == KweaveLocale.EN
        val claimedLabel = if (isEn) "Claimed" else "已领取"
        val claimLabel = if (isEn) "Claim" else "领取"

        val theme = ctx.theme
        val bgColor = Color(theme.resolveColor("brand.subtle", 0xFFFFF2EB))
        val brandColor = Color(theme.resolveColor("brand.primary", 0xFFFF5500))
        val mutedColor = Color(theme.resolveColor("text.muted", 0xFF8F959E))
        val primaryText = Color(theme.resolveColor("text.primary", 0xFF1F2329))
        val onBrand = Color(theme.resolveColor("text.onBrand", 0xFFFFFFFF))
        val radius = theme.resolveRadius("radius.card", 12f).dp

        val rowMod = Modifier
            .clip(RoundedCornerShape(radius))
            .background(bgColor)
            .let { if (!claimed && node.action != null) it.clickable { ctx.handleClick(node) } else it }
            .padding(horizontal = 12.dp, vertical = 10.dp)

        Row(
            modifier = rowMod,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column {
                Text(
                    text = "¥$amount",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (claimed) mutedColor else brandColor,
                )
                if (title.isNotEmpty()) {
                    Text(text = title, fontSize = 12.sp, color = primaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (deadlineText.isNotEmpty()) {
                    Text(text = deadlineText, fontSize = 11.sp, color = mutedColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(theme.resolveRadius("radius.pill", 999f).dp))
                    .background(if (claimed) mutedColor else brandColor)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (claimed) claimedLabel else claimLabel,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = onBrand,
                )
            }
        }
    }
}

public class ComposeCountdownComponentRenderer(
    private val clock: KweaveClock,
) : KuiklyComposeSemanticRenderer {
    override val type: String = "countdown"

    @Composable
    override fun Render(node: EvaluatedNode.Semantic, ctx: KweaveRenderContext, viewport: KweaveViewport) {
        val rawDeadline = node.props.longProp("deadline") ?: 0L
        val deadlineMs = if (rawDeadline in 1L..99_999_999_999L) rawDeadline * 1000L else rawDeadline
        val isEn = ctx.engine.locale == KweaveLocale.EN
        val prefix = node.props.stringProp("prefix") ?: if (isEn) "Ends in " else "距结束 "
        val expiredText = node.props.stringProp("expiredText") ?: if (isEn) "Ended" else "活动已结束"

        var remainingMs by remember(deadlineMs) { mutableStateOf(deadlineMs - clock.nowEpochMillis()) }
        LaunchedEffect(deadlineMs) {
            while (remainingMs > 0L) {
                delay(1000L)
                remainingMs = deadlineMs - clock.nowEpochMillis()
            }
        }

        val style = ctx.theme.resolveTextStyle("emphasis")
        val text = if (remainingMs <= 0L) expiredText else prefix + formatDuration(remainingMs)
        Text(
            text = text,
            fontSize = style.fontSizeSp.sp,
            lineHeight = style.lineHeightSp.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color(style.colorHex),
        )
    }

    private fun formatDuration(remainingMs: Long): String {
        if (remainingMs <= 0L) return "00:00:00"
        val totalSec = remainingMs / 1000L
        val h = (totalSec / 3600L).toString().padStart(2, '0')
        val m = ((totalSec % 3600L) / 60L).toString().padStart(2, '0')
        val s = (totalSec % 60L).toString().padStart(2, '0')
        return "$h:$m:$s"
    }
}

public class ComposeBannerComponentRenderer : KuiklyComposeSemanticRenderer {
    override val type: String = "banner"

    @Composable
    override fun Render(node: EvaluatedNode.Semantic, ctx: KweaveRenderContext, viewport: KweaveViewport) {
        val imageUrl = node.props.stringProp("imageUrl").orEmpty()
        if (!ctx.engine.securityPolicy.isImageUrlAllowed(imageUrl)) return
        val title = node.props.stringProp("title").orEmpty()
        val badgeText = node.props.stringProp("badgeText").orEmpty()
        val aspectRatio = (node.props.floatProp("aspectRatio") ?: 2.5f).coerceAtLeast(0.5f)
        val radius = ctx.theme.resolveRadius("radius.card", 12f).dp

        val boxMod = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(radius))
            .let { if (node.action != null) it.clickable { ctx.handleClick(node) } else it }

        Box(modifier = boxMod) {
            Image(
                painter = rememberAsyncImagePainter(imageUrl),
                contentDescription = title.takeIf { it.isNotEmpty() },
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().aspectRatio(aspectRatio),
            )
            if (badgeText.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(ctx.theme.resolveRadius("radius.sm", 4f).dp))
                        .background(Color(ctx.theme.resolveColor("brand.primary", 0xFFFF5500)))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = badgeText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color(ctx.theme.resolveColor("text.onBrand", 0xFFFFFFFF)),
                    )
                }
            }
        }
    }
}

public class ComposeCollapsibleComponentRenderer : KuiklyComposeSemanticRenderer {
    override val type: String = "collapsible"

    @Composable
    override fun Render(node: EvaluatedNode.Semantic, ctx: KweaveRenderContext, viewport: KweaveViewport) {
        val title = node.props.stringProp("title").orEmpty()
        val collapsedTitle = node.props.stringProp("collapsedTitle").orEmpty()
        val defaultExpanded = node.props.booleanProp("defaultExpanded") ?: false
        val contentNode = node.slots["content"]
        var expanded by remember(node.key, defaultExpanded) { mutableStateOf(defaultExpanded) }
        val theme = ctx.theme

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(theme.resolveRadius("radius.card", 12f).dp))
                .background(Color(theme.resolveColor("surface.card", 0xFFFFFFFF)))
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (expanded && collapsedTitle.isNotEmpty()) collapsedTitle else title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color(theme.resolveColor("text.primary", 0xFF1F2329)),
                )
                Text(
                    text = if (expanded) "▲" else "▼",
                    fontSize = 12.sp,
                    color = Color(theme.resolveColor("text.muted", 0xFF8F959E)),
                )
            }
            if (expanded && contentNode != null) {
                Box(modifier = Modifier.padding(top = 8.dp)) {
                    RenderComposeNode(contentNode, ctx, viewport)
                }
            }
        }
    }
}

public class ComposeSkeletonComponentRenderer : KuiklyComposeSemanticRenderer {
    override val type: String = "skeleton"

    @Composable
    override fun Render(node: EvaluatedNode.Semantic, ctx: KweaveRenderContext, viewport: KweaveViewport) {
        val lines = (node.props.intProp("lines") ?: 3).coerceIn(1, 10)
        val lineHeight = (node.props.floatProp("lineHeight") ?: 14f).coerceIn(6f, 64f).dp
        val radius = ctx.theme.resolveRadius("radius.sm", 6f).dp
        val bgColor = Color(ctx.theme.resolveColor("surface.subtle", 0xFFF2F3F5))

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (i in 0 until lines) {
                val widthFraction = if (i == lines - 1 && lines > 1) 0.65f else 1.0f
                Box(
                    modifier = Modifier
                        .fillMaxWidth(widthFraction)
                        .height(lineHeight)
                        .clip(RoundedCornerShape(radius))
                        .background(bgColor),
                )
            }
        }
    }
}
