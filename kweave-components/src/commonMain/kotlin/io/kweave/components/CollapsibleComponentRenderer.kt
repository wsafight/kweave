package io.kweave.components

import com.tencent.kuikly.core.base.Color
import com.tencent.kuikly.core.base.ComposeAttr
import com.tencent.kuikly.core.base.ComposeEvent
import com.tencent.kuikly.core.base.ComposeView
import com.tencent.kuikly.core.base.ViewBuilder
import com.tencent.kuikly.core.base.ViewContainer
import com.tencent.kuikly.core.directives.vif
import com.tencent.kuikly.core.reactive.handler.observable
import com.tencent.kuikly.core.views.Text
import com.tencent.kuikly.core.views.View
import io.kweave.core.EvaluateResult
import io.kweave.core.KweaveEngine
import io.kweave.core.evaluator.EvaluatedNode
import io.kweave.core.schema.KweaveSemanticSchema
import io.kweave.kuikly.core.KuiklyNodeRenderer.renderNode
import io.kweave.kuikly.core.KuiklyRenderContext
import io.kweave.kuikly.core.KuiklySemanticRenderer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

public class CollapsibleAttr : ComposeAttr() {
    public var title: String = ""
    public var collapsedTitle: String = ""
    public var defaultExpanded: Boolean = false
    public var contentNode: EvaluatedNode? = null
    public lateinit var renderContext: KuiklyRenderContext
}

public class CollapsibleEvent : ComposeEvent()

/**
 * Self-contained collapsible / accordion component.
 * Keeps `expanded` UI state locally inside a Kuikly `observable` + `vif` so expanding/collapsing
 * NEVER triggers full DSL tree re-evaluation, and collapsed content allocates zero child views.
 */
public class KweaveCollapsibleView : ComposeView<CollapsibleAttr, CollapsibleEvent>() {

    private var expanded: Boolean by observable(false)

    override fun createAttr(): CollapsibleAttr = CollapsibleAttr()

    override fun createEvent(): CollapsibleEvent = CollapsibleEvent()

    override fun created() {
        super.created()
        expanded = attr.defaultExpanded
    }

    override fun body(): ViewBuilder {
        val ctx = this
        return {
            val theme = ctx.attr.renderContext.theme
            View {
                attr {
                    flexDirectionColumn()
                    backgroundColor(Color(theme.resolveColor("surface.card", 0xFFFFFFFF)))
                    borderRadius(theme.resolveRadius("radius.card", 12f))
                    padding(top = 10f, bottom = 10f, left = 12f, right = 12f)
                }
                View {
                    attr {
                        flexDirectionRow()
                        alignItemsCenter()
                        justifyContentSpaceBetween()
                    }
                    event {
                        click { ctx.expanded = !ctx.expanded }
                    }
                    Text {
                        attr {
                            val label = if (ctx.expanded && ctx.attr.collapsedTitle.isNotEmpty()) {
                                ctx.attr.collapsedTitle
                            } else {
                                ctx.attr.title
                            }
                            text(label)
                            fontSize(14f)
                            fontWeightMedium()
                            color(Color(theme.resolveColor("text.primary", 0xFF1F2329)))
                        }
                    }
                    Text {
                        attr {
                            text(if (ctx.expanded) "▲" else "▼")
                            fontSize(12f)
                            color(Color(theme.resolveColor("text.muted", 0xFF8F959E)))
                        }
                    }
                }
                vif({ ctx.expanded }) {
                    val child = ctx.attr.contentNode
                    if (child != null) {
                        View {
                            attr { marginTop(8f) }
                            renderNode(child, ctx.attr.renderContext)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Built-in semantic component (`type = "collapsible"`) supporting pure-declarative inline expansion
 * (e.g. expanding secondary coupons, FAQ answers, or non-VIP paywall prompts without host scripts).
 */
public class CollapsibleComponentRenderer : KuiklySemanticRenderer {
    override val type: String = TYPE

    override fun ViewContainer<*, *>.renderSemantic(
        node: EvaluatedNode.Semantic,
        ctx: KuiklyRenderContext,
    ) {
        val title = node.props["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val collapsedTitle = node.props["collapsedTitle"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val defaultExpanded = node.props["defaultExpanded"]?.jsonPrimitive?.booleanOrNull ?: false
        // Prefer pre-evaluated slot from KweaveEvaluator (shares parent DataContext, quotas, and TemplateCache)
        val evaluatedContent = node.slots["content"] ?: evaluateContentNode(ctx.core.engine, node.props["content"])

        addChild(KweaveCollapsibleView()) {
            attr {
                this.title = title
                this.collapsedTitle = collapsedTitle
                this.defaultExpanded = defaultExpanded
                this.contentNode = evaluatedContent
                this.renderContext = ctx
            }
        }
    }

    public companion object {
        public const val TYPE: String = "collapsible"

        public val SCHEMA: KweaveSemanticSchema = KweaveSemanticSchema(
            type = TYPE,
            description = "Pure-declarative collapsible container for inline expansion (e.g. secondary coupons or paywall info)",
            requiredProps = listOf("title", "content"),
            properties = mapOf(
                "title" to "string",
                "collapsedTitle" to "string",
                "defaultExpanded" to "boolean",
                "content" to "node",
            ),
        )

        /**
         * Evaluates the nested `content` JSON node using [engine], inheriting all quotas and security policies.
         */
        public fun evaluateContentNode(engine: KweaveEngine, contentProp: JsonElement?): EvaluatedNode? {
            val contentObj = contentProp as? JsonObject ?: return null
            val wrapper = buildJsonObject {
                put("schemaVersion", JsonPrimitive(1))
                put("templateId", JsonPrimitive("collapsible_content"))
                put("root", contentObj)
            }
            val result = engine.evaluate(wrapper.toString(), JsonObject(emptyMap()))
            return (result as? EvaluateResult.Rendered)?.root
        }
    }
}
