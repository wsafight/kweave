package io.kweave.dsl

import io.kweave.core.contract.ActionSpec
import io.kweave.core.contract.BadgeNode
import io.kweave.core.contract.ButtonNode
import io.kweave.core.contract.CarouselNode
import io.kweave.core.contract.ColumnNode
import io.kweave.core.contract.DividerNode
import io.kweave.core.contract.GridNode
import io.kweave.core.contract.ImageNode
import io.kweave.core.contract.KweaveNode
import io.kweave.core.contract.KweaveQuotas
import io.kweave.core.contract.KweaveTemplate
import io.kweave.core.contract.ProgressNode
import io.kweave.core.contract.RepeatSpec
import io.kweave.core.contract.ResponsiveColumns
import io.kweave.core.contract.RichTextNode
import io.kweave.core.contract.RichTextSpan
import io.kweave.core.contract.RowNode
import io.kweave.core.contract.ScrollRowNode
import io.kweave.core.contract.SemanticNode
import io.kweave.core.contract.SpacerNode
import io.kweave.core.contract.StackNode
import io.kweave.core.contract.TextNode
import io.kweave.core.contract.TrackSpec
import io.kweave.core.debug.KweaveTemplateValidator
import io.kweave.core.debug.ValidationReport
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

@DslMarker
public annotation class KweaveDslMarker

/**
 * Type-safe Design Token constants matching [io.kweave.core.theme.KweaveTheme] defaults.
 */
public object KweaveTokens {
    public object Color {
        public const val SURFACE_PAGE: String = "surface.page"
        public const val SURFACE_CARD: String = "surface.card"
        public const val SURFACE_SUBTLE: String = "surface.subtle"
        public const val TEXT_PRIMARY: String = "text.primary"
        public const val TEXT_SECONDARY: String = "text.secondary"
        public const val TEXT_MUTED: String = "text.muted"
        public const val TEXT_ON_BRAND: String = "text.onBrand"
        public const val BRAND_PRIMARY: String = "brand.primary"
        public const val BRAND_SUBTLE: String = "brand.subtle"
        public const val BORDER_SUBTLE: String = "border.subtle"
        public const val BORDER_STRONG: String = "border.strong"
    }

    public object Space {
        public const val NONE: String = "space.none"
        public const val XS: String = "space.xs"
        public const val SM: String = "space.sm"
        public const val MD: String = "space.md"
        public const val LG: String = "space.lg"
        public const val XL: String = "space.xl"
    }

    public object Radius {
        public const val NONE: String = "radius.none"
        public const val SM: String = "radius.sm"
        public const val CARD: String = "radius.card"
        public const val PILL: String = "radius.pill"
    }

    public object TextStyle {
        public const val TITLE: String = "title"
        public const val SUBTITLE: String = "subtitle"
        public const val BODY: String = "body"
        public const val EMPHASIS: String = "emphasis"
        public const val CAPTION: String = "caption"
    }
}

public fun navigateAction(url: String, fallbackUrl: String? = null): ActionSpec =
    ActionSpec(type = ActionSpec.TYPE_NAVIGATE, url = url, fallbackUrl = fallbackUrl)

public fun dispatchAction(
    name: String,
    params: JsonObjectBuilder.() -> Unit = {},
): ActionSpec = ActionSpec(
    type = ActionSpec.TYPE_DISPATCH,
    name = name,
    params = buildJsonObject(params),
)

public fun trackSpec(
    spm: String,
    eventId: String? = null,
    params: JsonObjectBuilder.() -> Unit = {},
): TrackSpec = TrackSpec(
    spm = spm,
    eventId = eventId,
    params = buildJsonObject(params),
)

@KweaveDslMarker
public class KweaveChildrenBuilder {
    internal val children: MutableList<KweaveNode> = ArrayList()
    internal var repeatSpec: RepeatSpec? = null
    internal var itemTemplate: KweaveNode? = null

    public fun add(node: KweaveNode) {
        children.add(node)
    }

    public fun repeat(
        `for`: String,
        key: String,
        `as`: String = "item",
        maxCount: Int = KweaveQuotas.DEFAULT_MAX_REPEAT_COUNT,
        item: KweaveSingleNodeBuilder.() -> Unit,
    ) {
        val holder = KweaveSingleNodeBuilder().apply(item)
        repeatSpec = RepeatSpec(`for` = `for`, `as` = `as`, key = key, maxCount = maxCount)
        itemTemplate = requireNotNull(holder.node) { "repeat { ... } must emit exactly one itemTemplate node" }
    }

    public fun column(
        padding: String? = null,
        margin: String? = null,
        gap: String? = null,
        bg: String? = null,
        radius: String? = null,
        maxWidth: Float? = null,
        align: String? = null,
        justify: String? = null,
        flex: Float? = null,
        visible: String? = null,
        action: ActionSpec? = null,
        track: TrackSpec? = null,
        block: KweaveChildrenBuilder.() -> Unit = {},
    ) {
        val b = KweaveChildrenBuilder().apply(block)
        children.add(
            ColumnNode(
                padding = padding,
                margin = margin,
                gap = gap,
                bg = bg,
                radius = radius,
                maxWidth = maxWidth,
                align = align,
                justify = justify,
                flex = flex,
                repeat = b.repeatSpec,
                itemTemplate = b.itemTemplate,
                children = b.children,
                visible = visible,
                action = action,
                track = track,
            )
        )
    }

    public fun row(
        padding: String? = null,
        margin: String? = null,
        gap: String? = null,
        bg: String? = null,
        radius: String? = null,
        align: String? = null,
        justify: String? = null,
        flex: Float? = null,
        visible: String? = null,
        action: ActionSpec? = null,
        track: TrackSpec? = null,
        block: KweaveChildrenBuilder.() -> Unit = {},
    ) {
        val b = KweaveChildrenBuilder().apply(block)
        children.add(
            RowNode(
                padding = padding,
                margin = margin,
                gap = gap,
                bg = bg,
                radius = radius,
                align = align,
                justify = justify,
                flex = flex,
                repeat = b.repeatSpec,
                itemTemplate = b.itemTemplate,
                children = b.children,
                visible = visible,
                action = action,
                track = track,
            )
        )
    }

    public fun stack(
        padding: String? = null,
        bg: String? = null,
        radius: String? = null,
        visible: String? = null,
        action: ActionSpec? = null,
        track: TrackSpec? = null,
        block: KweaveChildrenBuilder.() -> Unit = {},
    ) {
        val b = KweaveChildrenBuilder().apply(block)
        children.add(
            StackNode(
                padding = padding,
                bg = bg,
                radius = radius,
                children = b.children,
                visible = visible,
                action = action,
                track = track,
            )
        )
    }

    public fun scrollRow(
        padding: String? = null,
        gap: String? = null,
        bg: String? = null,
        radius: String? = null,
        visible: String? = null,
        block: KweaveChildrenBuilder.() -> Unit = {},
    ) {
        val b = KweaveChildrenBuilder().apply(block)
        children.add(
            ScrollRowNode(
                padding = padding,
                gap = gap,
                bg = bg,
                radius = radius,
                repeat = b.repeatSpec,
                itemTemplate = b.itemTemplate,
                children = b.children,
                visible = visible,
            )
        )
    }

    public fun carousel(
        autoPlayMs: Long? = null,
        indicator: Boolean = true,
        aspectRatio: Float? = null,
        radius: String? = null,
        visible: String? = null,
        block: KweaveChildrenBuilder.() -> Unit = {},
    ) {
        val b = KweaveChildrenBuilder().apply(block)
        children.add(
            CarouselNode(
                autoPlayMs = autoPlayMs,
                indicator = indicator,
                aspectRatio = aspectRatio,
                radius = radius,
                repeat = b.repeatSpec,
                itemTemplate = b.itemTemplate,
                children = b.children,
                visible = visible,
            )
        )
    }

    public fun grid(
        compactColumns: Int = 2,
        expandedColumns: Int = 4,
        padding: String? = null,
        gap: String? = null,
        visible: String? = null,
        block: KweaveChildrenBuilder.() -> Unit = {},
    ) {
        val b = KweaveChildrenBuilder().apply(block)
        children.add(
            GridNode(
                columns = ResponsiveColumns(compact = compactColumns, expanded = expandedColumns),
                padding = padding,
                gap = gap,
                repeat = b.repeatSpec,
                itemTemplate = b.itemTemplate,
                children = b.children,
                visible = visible,
            )
        )
    }

    public fun image(
        src: String,
        aspectRatio: Float? = null,
        width: Float? = null,
        height: Float? = null,
        radius: String? = null,
        contentScale: String = "cover",
        accessibilityLabel: String? = null,
        visible: String? = null,
        action: ActionSpec? = null,
        track: TrackSpec? = null,
        fallback: KweaveNode? = null,
    ) {
        children.add(
            ImageNode(
                src = src,
                aspectRatio = aspectRatio,
                width = width,
                height = height,
                radius = radius,
                contentScale = contentScale,
                accessibilityLabel = accessibilityLabel,
                visible = visible,
                action = action,
                track = track,
                fallback = fallback,
            )
        )
    }

    public fun text(
        text: String,
        textStyle: String = KweaveTokens.TextStyle.BODY,
        color: String? = null,
        maxLines: Int = 2,
        ellipsis: Boolean = true,
        align: String? = null,
        strikethrough: Boolean = false,
        flex: Float? = null,
        visible: String? = null,
        action: ActionSpec? = null,
        track: TrackSpec? = null,
    ) {
        children.add(
            TextNode(
                text = text,
                textStyle = textStyle,
                color = color,
                maxLines = maxLines,
                ellipsis = ellipsis,
                align = align,
                strikethrough = strikethrough,
                flex = flex,
                visible = visible,
                action = action,
                track = track,
            )
        )
    }

    public fun richText(
        spans: List<RichTextSpan>,
        maxLines: Int = 2,
        ellipsis: Boolean = true,
        visible: String? = null,
        action: ActionSpec? = null,
        track: TrackSpec? = null,
    ) {
        children.add(
            RichTextNode(
                spans = spans,
                maxLines = maxLines,
                ellipsis = ellipsis,
                visible = visible,
                action = action,
                track = track,
            )
        )
    }

    public fun button(
        text: String,
        tone: String = KweaveTokens.Color.BRAND_PRIMARY,
        radius: String = KweaveTokens.Radius.PILL,
        enabled: JsonPrimitive = JsonPrimitive(true),
        visible: String? = null,
        action: ActionSpec? = null,
        track: TrackSpec? = null,
    ) {
        children.add(
            ButtonNode(
                text = text,
                tone = tone,
                radius = radius,
                enabled = enabled,
                visible = visible,
                action = action,
                track = track,
            )
        )
    }

    public fun badge(
        text: String,
        tone: String = KweaveTokens.Color.BRAND_PRIMARY,
        align: String? = null,
        radius: String = KweaveTokens.Radius.SM,
        visible: String? = null,
    ) {
        children.add(
            BadgeNode(
                text = text,
                tone = tone,
                align = align,
                radius = radius,
                visible = visible,
            )
        )
    }

    public fun progress(
        value: String,
        tone: String = KweaveTokens.Color.BRAND_PRIMARY,
        height: Float = 6f,
        radius: String = KweaveTokens.Radius.PILL,
        visible: String? = null,
    ) {
        children.add(
            ProgressNode(
                value = value,
                tone = tone,
                height = height,
                radius = radius,
                visible = visible,
            )
        )
    }

    public fun divider(
        color: String = KweaveTokens.Color.BORDER_SUBTLE,
        thickness: Float = 1f,
        visible: String? = null,
    ) {
        children.add(DividerNode(color = color, thickness = thickness, visible = visible))
    }

    public fun spacer(size: String = KweaveTokens.Space.SM, visible: String? = null) {
        children.add(SpacerNode(size = size, visible = visible))
    }

    public fun semantic(
        type: String,
        visible: String? = null,
        action: ActionSpec? = null,
        track: TrackSpec? = null,
        fallback: KweaveNode? = null,
        slots: Map<String, KweaveNode> = emptyMap(),
        props: JsonObjectBuilder.() -> Unit = {},
    ) {
        children.add(
            SemanticNode(
                type = type,
                props = buildJsonObject(props),
                slots = slots,
                visible = visible,
                action = action,
                track = track,
                fallback = fallback,
            )
        )
    }
}

@KweaveDslMarker
public class KweaveSingleNodeBuilder {
    internal var node: KweaveNode? = null

    public fun root(block: KweaveChildrenBuilder.() -> Unit) {
        val list = KweaveChildrenBuilder().apply(block).children
        require(list.size == 1) { "Expected exactly 1 node, got ${list.size}" }
        node = list.single()
    }
}

/**
 * Type-safe builder producing a [KweaveTemplate] without hand-writing raw JSON strings.
 */
public fun kweaveTemplate(
    templateId: String,
    templateHash: String = "",
    minEngineVersion: String? = null,
    root: KweaveChildrenBuilder.() -> Unit,
): KweaveTemplate {
    val built = KweaveChildrenBuilder().apply(root).children
    require(built.size == 1) { "kweaveTemplate must emit exactly 1 root node, got ${built.size}" }
    return KweaveTemplate(
        schemaVersion = KweaveTemplate.CURRENT_SCHEMA_VERSION,
        templateId = templateId,
        templateHash = templateHash,
        minEngineVersion = minEngineVersion,
        root = built.single(),
    )
}

private val compactJson = Json { encodeDefaults = true }
private val prettyJson = Json { encodeDefaults = true; prettyPrint = true }

public fun KweaveTemplate.toJsonString(prettyPrint: Boolean = false): String =
    (if (prettyPrint) prettyJson else compactJson).encodeToString(KweaveTemplate.serializer(), this)

public fun KweaveTemplate.validateWith(
    validator: KweaveTemplateValidator,
    mockDataJson: String = "{}",
    mockUserJson: String? = null,
): ValidationReport = validator.validate(toJsonString(), mockDataJson, mockUserJson)
