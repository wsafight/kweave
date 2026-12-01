package io.kweave.components

import com.tencent.kuikly.core.base.Color
import com.tencent.kuikly.core.base.ViewContainer
import com.tencent.kuikly.core.base.event.appearPercentage
import com.tencent.kuikly.core.views.Image
import com.tencent.kuikly.core.views.Text
import com.tencent.kuikly.core.views.View
import io.kweave.core.evaluator.EvaluatedNode
import io.kweave.core.schema.KweaveSemanticSchema
import io.kweave.kuikly.core.KuiklyRenderContext
import io.kweave.kuikly.core.KuiklySemanticRenderer
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Reference marketing banner semantic component (`type = "banner"`).
 */
public class BannerComponentRenderer : KuiklySemanticRenderer {
    override val type: String = TYPE

    override fun ViewContainer<*, *>.renderSemantic(
        node: EvaluatedNode.Semantic,
        ctx: KuiklyRenderContext,
    ) {
        val imageUrl = node.props["imageUrl"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (!ctx.core.engine.securityPolicy.isImageUrlAllowed(imageUrl)) return

        val title = node.props["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val badgeText = node.props["badgeText"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val aspectRatio = (node.props["aspectRatio"]?.jsonPrimitive?.floatOrNull ?: 2.5f).coerceAtLeast(0.5f)
        val radius = ctx.theme.resolveRadius("radius.card", 12f)

        View {
            attr {
                flexDirectionColumn()
                borderRadius(radius)
            }
            event {
                if (node.action != null || node.track != null) {
                    click { ctx.handleClick(node) }
                }
                if (node.track != null && ctx.core.exposureTracker != null) {
                    appearPercentage { ratio -> ctx.handleVisibility(node, ratio) }
                }
            }
            Image {
                attr {
                    src(imageUrl)
                    resizeCover()
                    height(ctx.availableWidthDp / aspectRatio)
                    borderRadius(radius)
                    if (title.isNotEmpty()) accessibility(title)
                }
            }
            if (badgeText.isNotEmpty()) {
                View {
                    attr {
                        positionAbsolute()
                        top(8f)
                        right(8f)
                        padding(top = 2f, bottom = 2f, left = 6f, right = 6f)
                        backgroundColor(Color(ctx.theme.resolveColor("brand.primary", 0xFFFF5500)))
                        borderRadius(ctx.theme.resolveRadius("radius.sm", 4f))
                    }
                    Text {
                        attr {
                            text(badgeText)
                            fontSize(11f)
                            fontWeightMedium()
                            color(Color(ctx.theme.resolveColor("text.onBrand", 0xFFFFFFFF)))
                        }
                    }
                }
            }
        }
    }

    public companion object {
        public const val TYPE: String = "banner"

        public val SCHEMA: KweaveSemanticSchema = KweaveSemanticSchema(
            type = TYPE,
            description = "Marketing hero banner with image, optional corner badge, and aspectRatio",
            requiredProps = listOf("imageUrl"),
            properties = mapOf(
                "imageUrl" to "string",
                "title" to "string",
                "badgeText" to "string",
                "aspectRatio" to "number",
            ),
        )
    }
}
