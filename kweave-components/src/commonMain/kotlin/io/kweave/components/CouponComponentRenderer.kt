package io.kweave.components

import com.tencent.kuikly.core.base.Color
import com.tencent.kuikly.core.base.ViewContainer
import com.tencent.kuikly.core.base.event.appearPercentage
import com.tencent.kuikly.core.views.Text
import com.tencent.kuikly.core.views.View
import io.kweave.core.evaluator.EvaluatedNode
import io.kweave.core.evaluator.KweaveLocale
import io.kweave.core.schema.KweaveSemanticSchema
import io.kweave.kuikly.core.KuiklyRenderContext
import io.kweave.kuikly.core.KuiklySemanticRenderer
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Reference marketing coupon semantic component (`type = "coupon"`).
 * Renders coupon amount, title, deadline text, and claimed state using [io.kweave.core.theme.KweaveTheme] tokens.
 */
public class CouponComponentRenderer : KuiklySemanticRenderer {
    override val type: String = TYPE

    override fun ViewContainer<*, *>.renderSemantic(
        node: EvaluatedNode.Semantic,
        ctx: KuiklyRenderContext,
    ) {
        val amount = node.props["amount"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val title = node.props["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val deadlineText = node.props["deadlineText"]?.jsonPrimitive?.contentOrNull
            ?: node.props["expireText"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val claimed = node.props["claimed"]?.jsonPrimitive?.booleanOrNull ?: false
        val isEn = ctx.core.engine.locale == KweaveLocale.EN
        val claimedLabel = if (isEn) "Claimed" else "已领取"
        val claimLabel = if (isEn) "Claim" else "领取"

        val bgColor = Color(ctx.theme.resolveColor("brand.subtle", 0xFFFFF2EB))
        val brandColor = Color(ctx.theme.resolveColor("brand.primary", 0xFFFF5500))
        val mutedColor = Color(ctx.theme.resolveColor("text.muted", 0xFF8F959E))
        val primaryText = Color(ctx.theme.resolveColor("text.primary", 0xFF1F2329))
        val onBrand = Color(ctx.theme.resolveColor("text.onBrand", 0xFFFFFFFF))
        val radius = ctx.theme.resolveRadius("radius.card", 12f)

        View {
            attr {
                flexDirectionRow()
                alignItemsCenter()
                padding(top = 10f, bottom = 10f, left = 12f, right = 12f)
                backgroundColor(bgColor)
                borderRadius(radius)
            }
            event {
                if (!claimed && (node.action != null || node.track != null)) {
                    click { ctx.handleClick(node) }
                }
                if (node.track != null && ctx.core.exposureTracker != null) {
                    appearPercentage { ratio -> ctx.handleVisibility(node, ratio) }
                }
            }
            View {
                attr {
                    flexDirectionColumn()
                    marginRight(12f)
                }
                Text {
                    attr {
                        text("¥$amount")
                        fontSize(20f)
                        fontWeightBold()
                        color(if (claimed) mutedColor else brandColor)
                    }
                }
                if (title.isNotEmpty()) {
                    Text {
                        attr {
                            text(title)
                            fontSize(12f)
                            color(primaryText)
                            lines(1)
                            textOverFlowTail()
                        }
                    }
                }
                if (deadlineText.isNotEmpty()) {
                    Text {
                        attr {
                            text(deadlineText)
                            fontSize(11f)
                            color(mutedColor)
                            lines(1)
                        }
                    }
                }
            }
            View {
                attr {
                    allCenter()
                    padding(top = 6f, bottom = 6f, left = 12f, right = 12f)
                    backgroundColor(if (claimed) mutedColor else brandColor)
                    borderRadius(ctx.theme.resolveRadius("radius.pill", 999f))
                }
                Text {
                    attr {
                        text(if (claimed) claimedLabel else claimLabel)
                        fontSize(12f)
                        fontWeightMedium()
                        color(onBrand)
                    }
                }
            }
        }
    }

    public companion object {
        public const val TYPE: String = "coupon"

        public val SCHEMA: KweaveSemanticSchema = KweaveSemanticSchema(
            type = TYPE,
            description = "Marketing coupon card with amount, deadline, and claimed state",
            requiredProps = listOf("amount"),
            properties = mapOf(
                "amount" to "string",
                "title" to "string",
                "deadlineText" to "string",
                "expireText" to "string",
                "claimed" to "boolean",
            ),
        )
    }
}
