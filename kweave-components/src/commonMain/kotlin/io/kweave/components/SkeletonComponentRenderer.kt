package io.kweave.components

import com.tencent.kuikly.core.base.Color
import com.tencent.kuikly.core.base.ViewContainer
import com.tencent.kuikly.core.views.View
import io.kweave.core.evaluator.EvaluatedNode
import io.kweave.core.schema.KweaveSemanticSchema
import io.kweave.kuikly.core.KuiklyRenderContext
import io.kweave.kuikly.core.KuiklySemanticRenderer
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Lightweight skeleton placeholder semantic component (`type = "skeleton"`)
 * for zero-layout-shift loading states.
 */
public class SkeletonComponentRenderer : KuiklySemanticRenderer {
    override val type: String = TYPE

    override fun ViewContainer<*, *>.renderSemantic(
        node: EvaluatedNode.Semantic,
        ctx: KuiklyRenderContext,
    ) {
        val lines = (node.props["lines"]?.jsonPrimitive?.intOrNull ?: 3).coerceIn(1, 10)
        val lineHeight = (node.props["lineHeight"]?.jsonPrimitive?.floatOrNull ?: 14f).coerceIn(6f, 64f)
        val radius = ctx.theme.resolveRadius("radius.sm", 6f)
        val bgHex = ctx.theme.resolveColor("surface.subtle", 0xFFF2F3F5)

        View {
            attr {
                flexDirectionColumn()
            }
            for (i in 0 until lines) {
                val widthRatio = if (i == lines - 1 && lines > 1) 0.65f else 1.0f
                View {
                    attr {
                        height(lineHeight)
                        width((ctx.availableWidthDp * widthRatio).coerceAtLeast(16f))
                        backgroundColor(Color(bgHex))
                        borderRadius(radius)
                        if (i > 0) marginTop(8f)
                    }
                }
            }
        }
    }

    public companion object {
        public const val TYPE: String = "skeleton"

        public val SCHEMA: KweaveSemanticSchema = KweaveSemanticSchema(
            type = TYPE,
            description = "Skeleton loading placeholder lines using Design Tokens",
            properties = mapOf(
                "lines" to "integer",
                "lineHeight" to "number",
            ),
        )
    }
}
