package io.kweave.core.evaluator

import io.kweave.core.contract.ResponsiveColumns
import kotlinx.serialization.json.JsonObject

/**
 * Validated, data-bound declarative action ready for host dispatch.
 */
public sealed interface EvaluatedAction {
    public data class Navigate(
        val url: String,
        val fallbackUrl: String?,
    ) : EvaluatedAction

    public data class Dispatch(
        val name: String,
        val params: JsonObject,
    ) : EvaluatedAction
}

/**
 * Data-bound exposure/click tracking payload attached to a rendered node.
 */
public data class EvaluatedTrack(
    val spm: String,
    val eventId: String?,
    val params: JsonObject,
)

/**
 * Data-bound rich-text span.
 */
public data class EvaluatedRichSpan(
    val text: String,
    val textStyle: String?,
    val color: String?,
    val strikethrough: Boolean = false,
)

/**
 * Immutable, theme-agnostic evaluated render tree produced by the hot path (`CompiledTemplate + DataContext`).
 * Ready to be mapped directly to Kuikly native components with stable [key] diffing.
 */
public sealed interface EvaluatedNode {
    public val key: String
    public val type: String
    public val action: EvaluatedAction?
    public val track: EvaluatedTrack?
    public val flex: Float?
        get() = null

    public data class Column(
        override val key: String,
        val padding: String?,
        val margin: String?,
        val gap: String?,
        val bg: String?,
        val radius: String?,
        val maxWidth: Float?,
        val align: String?,
        val children: List<EvaluatedNode>,
        override val action: EvaluatedAction? = null,
        override val track: EvaluatedTrack? = null,
        val paddingHorizontal: String? = null,
        val paddingVertical: String? = null,
        val borderColor: String? = null,
        val borderWidth: Float? = null,
        val opacity: Float? = null,
        val justify: String? = null,
        override val flex: Float? = null,
    ) : EvaluatedNode {
        override val type: String = "column"
    }

    public data class Row(
        override val key: String,
        val padding: String?,
        val margin: String?,
        val gap: String?,
        val bg: String?,
        val radius: String?,
        val maxWidth: Float?,
        val align: String?,
        val children: List<EvaluatedNode>,
        override val action: EvaluatedAction? = null,
        override val track: EvaluatedTrack? = null,
        val paddingHorizontal: String? = null,
        val paddingVertical: String? = null,
        val borderColor: String? = null,
        val borderWidth: Float? = null,
        val opacity: Float? = null,
        val justify: String? = null,
        override val flex: Float? = null,
    ) : EvaluatedNode {
        override val type: String = "row"
    }

    public data class Stack(
        override val key: String,
        val padding: String?,
        val margin: String?,
        val bg: String?,
        val radius: String?,
        val maxWidth: Float?,
        val children: List<EvaluatedNode>,
        override val action: EvaluatedAction? = null,
        override val track: EvaluatedTrack? = null,
        val paddingHorizontal: String? = null,
        val paddingVertical: String? = null,
        val borderColor: String? = null,
        val borderWidth: Float? = null,
        val opacity: Float? = null,
        override val flex: Float? = null,
    ) : EvaluatedNode {
        override val type: String = "stack"
    }

    public data class ScrollRow(
        override val key: String,
        val padding: String?,
        val margin: String?,
        val gap: String?,
        val bg: String?,
        val radius: String?,
        val children: List<EvaluatedNode>,
        override val action: EvaluatedAction? = null,
        override val track: EvaluatedTrack? = null,
    ) : EvaluatedNode {
        override val type: String = "scrollRow"
    }

    public data class Carousel(
        override val key: String,
        val autoPlayMs: Long?,
        val indicator: Boolean,
        val aspectRatio: Float?,
        val radius: String?,
        val children: List<EvaluatedNode>,
        override val action: EvaluatedAction? = null,
        override val track: EvaluatedTrack? = null,
    ) : EvaluatedNode {
        override val type: String = "carousel"
    }

    public data class Grid(
        override val key: String,
        val columns: ResponsiveColumns,
        val padding: String?,
        val gap: String?,
        val maxWidth: Float?,
        val children: List<EvaluatedNode>,
        override val action: EvaluatedAction? = null,
        override val track: EvaluatedTrack? = null,
    ) : EvaluatedNode {
        override val type: String = "grid"
    }

    public data class Image(
        override val key: String,
        val src: String,
        val aspectRatio: Float?,
        val width: Float?,
        val height: Float?,
        val radius: String?,
        val margin: String?,
        val contentScale: String,
        val accessibilityLabel: String?,
        override val action: EvaluatedAction? = null,
        override val track: EvaluatedTrack? = null,
        val placeholder: String? = null,
        override val flex: Float? = null,
    ) : EvaluatedNode {
        override val type: String = "image"
    }

    public data class Text(
        override val key: String,
        val text: String,
        val textStyle: String,
        val color: String?,
        val maxLines: Int,
        val ellipsis: Boolean,
        val align: String?,
        val margin: String?,
        val accessibilityLabel: String?,
        override val action: EvaluatedAction? = null,
        override val track: EvaluatedTrack? = null,
        val strikethrough: Boolean = false,
        override val flex: Float? = null,
    ) : EvaluatedNode {
        override val type: String = "text"
    }

    public data class RichText(
        override val key: String,
        val spans: List<EvaluatedRichSpan>,
        val maxLines: Int,
        val ellipsis: Boolean,
        val margin: String?,
        val accessibilityLabel: String?,
        override val action: EvaluatedAction? = null,
        override val track: EvaluatedTrack? = null,
        override val flex: Float? = null,
    ) : EvaluatedNode {
        override val type: String = "richText"
    }

    public data class Button(
        override val key: String,
        val text: String,
        val tone: String,
        val radius: String,
        val enabled: Boolean,
        val accessibilityLabel: String?,
        override val action: EvaluatedAction? = null,
        override val track: EvaluatedTrack? = null,
        val borderColor: String? = null,
        val borderWidth: Float? = null,
        override val flex: Float? = null,
    ) : EvaluatedNode {
        override val type: String = "button"
    }

    public data class Badge(
        override val key: String,
        val text: String,
        val tone: String,
        val align: String?,
        val margin: String?,
        val radius: String,
        override val action: EvaluatedAction? = null,
        override val track: EvaluatedTrack? = null,
    ) : EvaluatedNode {
        override val type: String = "badge"
    }

    public data class Progress(
        override val key: String,
        val value: Float,
        val tone: String,
        val height: Float,
        val radius: String,
        override val action: EvaluatedAction? = null,
        override val track: EvaluatedTrack? = null,
    ) : EvaluatedNode {
        override val type: String = "progress"
    }

    public data class Divider(
        override val key: String,
        val color: String,
        val thickness: Float,
        val margin: String?,
        override val action: EvaluatedAction? = null,
        override val track: EvaluatedTrack? = null,
    ) : EvaluatedNode {
        override val type: String = "divider"
    }

    public data class Spacer(
        override val key: String,
        val size: String,
        override val action: EvaluatedAction? = null,
        override val track: EvaluatedTrack? = null,
    ) : EvaluatedNode {
        override val type: String = "spacer"
    }

    /**
     * Host-registered business semantic component (e.g. `coupon`, `countdown`, `skuCard`).
     * Unregistered semantic nodes are degraded to their `fallback` (or omitted) before reaching this tree.
     */
    public data class Semantic(
        override val key: String,
        override val type: String,
        val props: JsonObject,
        val slots: Map<String, EvaluatedNode> = emptyMap(),
        override val action: EvaluatedAction? = null,
        override val track: EvaluatedTrack? = null,
    ) : EvaluatedNode
}
