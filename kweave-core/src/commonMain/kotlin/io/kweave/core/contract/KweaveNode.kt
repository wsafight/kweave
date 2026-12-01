package io.kweave.core.contract

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Layered node hierarchy:
 * - Frozen built-in Primitives are strongly typed.
 * - Extensible business semantic components & unknown node types deserialize into [SemanticNode]
 *   without throwing [kotlinx.serialization.SerializationException], preserving [fallback] for graceful degradation.
 */
@Serializable(with = KweaveNodeSerializer::class)
public sealed interface KweaveNode {
    public val type: String
    public val visible: String?
    public val action: ActionSpec?
    public val track: TrackSpec?
    public val fallback: KweaveNode?
}

@Serializable
public data class ColumnNode(
    override val type: String = TYPE,
    val padding: String? = null,
    val paddingHorizontal: String? = null,
    val paddingVertical: String? = null,
    val margin: String? = null,
    val gap: String? = null,
    val bg: String? = null,
    val radius: String? = null,
    val borderColor: String? = null,
    val borderWidth: Float? = null,
    val opacity: Float? = null,
    val maxWidth: Float? = null,
    val align: String? = null,
    val justify: String? = null,
    val flex: Float? = null,
    val repeat: RepeatSpec? = null,
    val itemTemplate: KweaveNode? = null,
    val children: List<KweaveNode> = emptyList(),
    override val visible: String? = null,
    override val action: ActionSpec? = null,
    override val track: TrackSpec? = null,
    override val fallback: KweaveNode? = null,
) : KweaveNode {
    public companion object {
        public const val TYPE: String = "column"
    }
}

@Serializable
public data class RowNode(
    override val type: String = TYPE,
    val padding: String? = null,
    val paddingHorizontal: String? = null,
    val paddingVertical: String? = null,
    val margin: String? = null,
    val gap: String? = null,
    val bg: String? = null,
    val radius: String? = null,
    val borderColor: String? = null,
    val borderWidth: Float? = null,
    val opacity: Float? = null,
    val maxWidth: Float? = null,
    val align: String? = null,
    val justify: String? = null,
    val flex: Float? = null,
    val repeat: RepeatSpec? = null,
    val itemTemplate: KweaveNode? = null,
    val children: List<KweaveNode> = emptyList(),
    override val visible: String? = null,
    override val action: ActionSpec? = null,
    override val track: TrackSpec? = null,
    override val fallback: KweaveNode? = null,
) : KweaveNode {
    public companion object {
        public const val TYPE: String = "row"
    }
}

@Serializable
public data class StackNode(
    override val type: String = TYPE,
    val padding: String? = null,
    val paddingHorizontal: String? = null,
    val paddingVertical: String? = null,
    val margin: String? = null,
    val bg: String? = null,
    val radius: String? = null,
    val borderColor: String? = null,
    val borderWidth: Float? = null,
    val opacity: Float? = null,
    val maxWidth: Float? = null,
    val flex: Float? = null,
    val children: List<KweaveNode> = emptyList(),
    override val visible: String? = null,
    override val action: ActionSpec? = null,
    override val track: TrackSpec? = null,
    override val fallback: KweaveNode? = null,
) : KweaveNode {
    public companion object {
        public const val TYPE: String = "stack"
    }
}

@Serializable
public data class ScrollRowNode(
    override val type: String = TYPE,
    val padding: String? = null,
    val margin: String? = null,
    val gap: String? = null,
    val bg: String? = null,
    val radius: String? = null,
    val repeat: RepeatSpec? = null,
    val itemTemplate: KweaveNode? = null,
    val children: List<KweaveNode> = emptyList(),
    override val visible: String? = null,
    override val action: ActionSpec? = null,
    override val track: TrackSpec? = null,
    override val fallback: KweaveNode? = null,
) : KweaveNode {
    public companion object {
        public const val TYPE: String = "scrollRow"
    }
}

@Serializable
public data class CarouselNode(
    override val type: String = TYPE,
    val autoPlayMs: Long? = null,
    val indicator: Boolean = true,
    val aspectRatio: Float? = null,
    val radius: String? = null,
    val repeat: RepeatSpec? = null,
    val itemTemplate: KweaveNode? = null,
    val children: List<KweaveNode> = emptyList(),
    override val visible: String? = null,
    override val action: ActionSpec? = null,
    override val track: TrackSpec? = null,
    override val fallback: KweaveNode? = null,
) : KweaveNode {
    public companion object {
        public const val TYPE: String = "carousel"
    }
}

@Serializable
public data class GridNode(
    override val type: String = TYPE,
    val columns: ResponsiveColumns = ResponsiveColumns(),
    val padding: String? = null,
    val gap: String? = null,
    val maxWidth: Float? = null,
    val repeat: RepeatSpec? = null,
    val itemTemplate: KweaveNode? = null,
    val children: List<KweaveNode> = emptyList(),
    override val visible: String? = null,
    override val action: ActionSpec? = null,
    override val track: TrackSpec? = null,
    override val fallback: KweaveNode? = null,
) : KweaveNode {
    public companion object {
        public const val TYPE: String = "grid"
    }
}

@Serializable
public data class ImageNode(
    override val type: String = TYPE,
    val src: String,
    val aspectRatio: Float? = null,
    val width: Float? = null,
    val height: Float? = null,
    val radius: String? = null,
    val margin: String? = null,
    val contentScale: String = "cover",
    val placeholder: String? = null,
    val flex: Float? = null,
    val accessibilityLabel: String? = null,
    override val visible: String? = null,
    override val action: ActionSpec? = null,
    override val track: TrackSpec? = null,
    override val fallback: KweaveNode? = null,
) : KweaveNode {
    public companion object {
        public const val TYPE: String = "image"
        public const val DEFAULT_FALLBACK_ASPECT_RATIO: Float = 16f / 9f
    }
}

@Serializable
public data class TextNode(
    override val type: String = TYPE,
    val text: String,
    val textStyle: String = "body",
    val color: String? = null,
    val maxLines: Int = 2,
    val ellipsis: Boolean = true,
    val strikethrough: Boolean = false,
    val align: String? = null,
    val margin: String? = null,
    val flex: Float? = null,
    val accessibilityLabel: String? = null,
    override val visible: String? = null,
    override val action: ActionSpec? = null,
    override val track: TrackSpec? = null,
    override val fallback: KweaveNode? = null,
) : KweaveNode {
    public companion object {
        public const val TYPE: String = "text"
    }
}

@Serializable
public data class RichTextNode(
    override val type: String = TYPE,
    val spans: List<RichTextSpan> = emptyList(),
    val maxLines: Int = 2,
    val ellipsis: Boolean = true,
    val margin: String? = null,
    val flex: Float? = null,
    val accessibilityLabel: String? = null,
    override val visible: String? = null,
    override val action: ActionSpec? = null,
    override val track: TrackSpec? = null,
    override val fallback: KweaveNode? = null,
) : KweaveNode {
    public companion object {
        public const val TYPE: String = "richText"
    }
}

@Serializable
public data class ButtonNode(
    override val type: String = TYPE,
    val text: String,
    val tone: String = "brand",
    val radius: String = "radius.pill",
    val enabled: JsonPrimitive = JsonPrimitive(true),
    val borderColor: String? = null,
    val borderWidth: Float? = null,
    val flex: Float? = null,
    val accessibilityLabel: String? = null,
    override val visible: String? = null,
    override val action: ActionSpec? = null,
    override val track: TrackSpec? = null,
    override val fallback: KweaveNode? = null,
) : KweaveNode {
    public companion object {
        public const val TYPE: String = "button"
    }
}

@Serializable
public data class BadgeNode(
    override val type: String = TYPE,
    val text: String,
    val tone: String = "brand",
    val align: String? = null,
    val margin: String? = null,
    val radius: String = "radius.sm",
    override val visible: String? = null,
    override val action: ActionSpec? = null,
    override val track: TrackSpec? = null,
    override val fallback: KweaveNode? = null,
) : KweaveNode {
    public companion object {
        public const val TYPE: String = "badge"
    }
}

@Serializable
public data class ProgressNode(
    override val type: String = TYPE,
    val value: String,
    val tone: String = "brand",
    val height: Float = 6f,
    val radius: String = "radius.pill",
    override val visible: String? = null,
    override val action: ActionSpec? = null,
    override val track: TrackSpec? = null,
    override val fallback: KweaveNode? = null,
) : KweaveNode {
    public companion object {
        public const val TYPE: String = "progress"
    }
}

@Serializable
public data class DividerNode(
    override val type: String = TYPE,
    val color: String = "border.subtle",
    val thickness: Float = 1f,
    val margin: String? = null,
    override val visible: String? = null,
    override val action: ActionSpec? = null,
    override val track: TrackSpec? = null,
    override val fallback: KweaveNode? = null,
) : KweaveNode {
    public companion object {
        public const val TYPE: String = "divider"
    }
}

@Serializable
public data class SpacerNode(
    override val type: String = TYPE,
    val size: String = "space.sm",
    override val visible: String? = null,
    override val action: ActionSpec? = null,
    override val track: TrackSpec? = null,
    override val fallback: KweaveNode? = null,
) : KweaveNode {
    public companion object {
        public const val TYPE: String = "spacer"
    }
}

/**
 * Generic representation for plugin-registered semantic components (e.g. `coupon`, `countdown`)
 * as well as unknown future node types.
 */
public data class SemanticNode(
    override val type: String,
    val props: JsonObject,
    val slots: Map<String, KweaveNode> = emptyMap(),
    override val visible: String? = null,
    override val action: ActionSpec? = null,
    override val track: TrackSpec? = null,
    override val fallback: KweaveNode? = null,
) : KweaveNode
