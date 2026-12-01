package io.kweave.components

import com.tencent.kuikly.core.base.Color
import com.tencent.kuikly.core.base.ComposeAttr
import com.tencent.kuikly.core.base.ComposeEvent
import com.tencent.kuikly.core.base.ComposeView
import com.tencent.kuikly.core.base.ViewBuilder
import com.tencent.kuikly.core.base.ViewContainer
import com.tencent.kuikly.core.reactive.handler.observable
import com.tencent.kuikly.core.timer.clearTimeout
import com.tencent.kuikly.core.timer.setTimeout
import com.tencent.kuikly.core.views.Text
import com.tencent.kuikly.core.views.View
import io.kweave.core.evaluator.EvaluatedNode
import io.kweave.core.evaluator.KweaveLocale
import io.kweave.core.registry.KweaveClock
import io.kweave.core.schema.KweaveSemanticSchema
import io.kweave.core.theme.KweaveTheme
import io.kweave.kuikly.core.KuiklyRenderContext
import io.kweave.kuikly.core.KuiklySemanticRenderer
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

public class CountdownAttr : ComposeAttr() {
    public var deadlineEpochMillis: Long = 0L
    public var prefix: String = "距结束 "
    public var expiredText: String = "活动已结束"
    public var theme: KweaveTheme = KweaveTheme.Light
    public var clock: KweaveClock = KweaveClock { 0L }
}

public class CountdownEvent : ComposeEvent()

/**
 * Self-contained dynamic countdown component.
 * Encapsulates its 1-second Kuikly timer and `observable` text locally so ticking NEVER triggers
 * re-evaluation or redraw of the enclosing Kweave DSL tree.
 */
public class KweaveCountdownView : ComposeView<CountdownAttr, CountdownEvent>() {

    private var formattedRemaining: String by observable("")
    private var timerRef: String = ""
    private var destroyed: Boolean = false

    override fun createAttr(): CountdownAttr = CountdownAttr()

    override fun createEvent(): CountdownEvent = CountdownEvent()

    override fun created() {
        super.created()
        tick()
    }

    override fun viewDestroyed() {
        super.viewDestroyed()
        destroyed = true
        if (timerRef.isNotEmpty()) {
            clearTimeout(timerRef)
            timerRef = ""
        }
    }

    private fun tick() {
        if (destroyed) return
        val remainingMs = attr.deadlineEpochMillis - attr.clock.nowEpochMillis()
        if (remainingMs <= 0L) {
            formattedRemaining = attr.expiredText
            return
        }
        formattedRemaining = attr.prefix + formatDuration(remainingMs)
        timerRef = setTimeout(1000) {
            tick()
        }
    }

    override fun body(): ViewBuilder {
        val ctx = this
        return {
            View {
                attr {
                    flexDirectionRow()
                    alignItemsCenter()
                }
                Text {
                    attr {
                        val style = ctx.attr.theme.resolveTextStyle("emphasis")
                        text(ctx.formattedRemaining)
                        fontSize(style.fontSizeSp)
                        lineHeight(style.lineHeightSp)
                        fontWeightSemiBold()
                        color(Color(style.colorHex))
                    }
                }
            }
        }
    }

    public companion object {
        public fun formatDuration(remainingMs: Long): String {
            if (remainingMs <= 0L) return "00:00:00"
            val totalSec = remainingMs / 1000L
            val hours = totalSec / 3600L
            val minutes = (totalSec % 3600L) / 60L
            val seconds = totalSec % 60L
            val h = hours.toString().padStart(2, '0')
            val m = minutes.toString().padStart(2, '0')
            val s = seconds.toString().padStart(2, '0')
            return "$h:$m:$s"
        }
    }
}

/**
 * Built-in semantic component (`type = "countdown"`) backed by [KweaveCountdownView].
 */
public class CountdownComponentRenderer(
    private val clock: KweaveClock,
) : KuiklySemanticRenderer {
    override val type: String = TYPE

    override fun ViewContainer<*, *>.renderSemantic(
        node: EvaluatedNode.Semantic,
        ctx: KuiklyRenderContext,
    ) {
        val rawDeadline = node.props["deadline"]?.jsonPrimitive?.longOrNull
            ?: node.props["deadline"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
            ?: 0L
        val deadlineMs = if (rawDeadline in 1L..99_999_999_999L) rawDeadline * 1000L else rawDeadline
        val isEn = ctx.core.engine.locale == KweaveLocale.EN
        val prefix = node.props["prefix"]?.jsonPrimitive?.contentOrNull ?: if (isEn) "Ends in " else "距结束 "
        val expiredText = node.props["expiredText"]?.jsonPrimitive?.contentOrNull ?: if (isEn) "Ended" else "活动已结束"

        addChild(KweaveCountdownView()) {
            attr {
                this.deadlineEpochMillis = deadlineMs
                this.prefix = prefix
                this.expiredText = expiredText
                this.theme = ctx.theme
                this.clock = this@CountdownComponentRenderer.clock
            }
        }
    }

    public companion object {
        public const val TYPE: String = "countdown"

        public val SCHEMA: KweaveSemanticSchema = KweaveSemanticSchema(
            type = TYPE,
            description = "Self-ticking countdown timer without triggering full DSL tree re-evaluation",
            requiredProps = listOf("deadline"),
            properties = mapOf(
                "deadline" to "number",
                "prefix" to "string",
                "expiredText" to "string",
            ),
        )
    }
}
