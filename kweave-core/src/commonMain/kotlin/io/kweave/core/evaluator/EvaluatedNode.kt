package io.kweave.core.evaluator

import io.kweave.core.contract.ResponsiveColumns
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private const val FP_MUL: Long = -7046029254386353131L // 0x9E3779B97F4A7C15 golden-gamma mix constant

internal fun fpMix(acc: Long, v: Long): Long = (acc xor v) * FP_MUL

internal fun fpStr(s: String?): Long = (s?.hashCode() ?: 0).toLong()

internal fun fpBool(b: Boolean): Long = if (b) 0x1EE7L else 0x0EEFL

internal fun fpFloat(f: Float?): Long = f?.toBits()?.toLong() ?: 0L

internal fun fpAction(a: EvaluatedAction?): Long = when (a) {
    null -> 0L
    is EvaluatedAction.Navigate -> fpMix(fpMix(1L, fpStr(a.url)), fpStr(a.fallbackUrl))
    is EvaluatedAction.Dispatch -> fpMix(fpMix(2L, fpStr(a.name)), fpShallowJson(a.params))
}

internal fun fpTrack(t: EvaluatedTrack?): Long = when (t) {
    null -> 0L
    else -> fpMix(fpMix(fpStr(t.spm), fpStr(t.eventId)), fpShallowJson(t.params))
}

/**
 * Order-sensitive rolling fingerprint over child nodes, computed in O(childCount)
 * because children expose their own pre-computed [EvaluatedNode.contentFingerprint].
 */
internal fun fpChildren(children: List<EvaluatedNode>): Long {
    var acc = children.size.toLong()
    for (i in children.indices) acc = fpMix(acc, children[i].contentFingerprint)
    return acc
}

internal fun fpSlots(slots: Map<String, EvaluatedNode>): Long {
    var acc = slots.size.toLong()
    for ((k, v) in slots) acc = fpMix(fpMix(acc, fpStr(k)), v.contentFingerprint)
    return acc
}

/**
 * Shallow fingerprint of a JSON object: keys, primitive contents, and container sizes/tags only.
 * Deeply nested mutations still fall back to structural equality; hot scalar props (amount, title) get the fast path.
 */
internal fun fpShallowJson(obj: JsonObject): Long {
    var acc = obj.size.toLong()
    for ((k, v) in obj) {
        acc = fpMix(acc, fpStr(k))
        acc = fpMix(
            acc,
            when (v) {
                is JsonPrimitive -> fpMix(3L, fpStr(v.content))
                is JsonObject -> fpMix(4L, v.size.toLong())
                is JsonArray -> fpMix(5L, v.size.toLong())
                is JsonNull -> 6L
            },
        )
    }
    return acc
}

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

    /**
     * Cheap content fingerprint of this subtree, computed incrementally during evaluation.
     * Different fingerprints guarantee structurally different trees; equal fingerprints require
     * a full equality check before concluding the trees are identical (only hot scalar values and
     * shallow JSON props participate in the mix).
     */
    public val contentFingerprint: Long
        get() = 0L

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
        override val contentFingerprint: Long = fpMix(fpMix(fpMix(fpStr(type), fpChildren(children)), fpAction(action)), fpTrack(track))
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
        override val contentFingerprint: Long = fpMix(fpMix(fpMix(fpStr(type), fpChildren(children)), fpAction(action)), fpTrack(track))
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
        override val contentFingerprint: Long = fpMix(fpMix(fpMix(fpStr(type), fpChildren(children)), fpAction(action)), fpTrack(track))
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
        override val contentFingerprint: Long = fpMix(fpMix(fpMix(fpStr(type), fpChildren(children)), fpAction(action)), fpTrack(track))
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
        override val contentFingerprint: Long = fpMix(fpMix(fpMix(fpStr(type), fpChildren(children)), fpAction(action)), fpTrack(track))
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
        override val contentFingerprint: Long = fpMix(fpMix(fpMix(fpStr(type), fpChildren(children)), fpAction(action)), fpTrack(track))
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
        override val contentFingerprint: Long = fpMix(fpMix(fpMix(fpMix(fpMix(fpStr(type), fpStr(src)), fpStr(accessibilityLabel)), fpFloat(width)), fpAction(action)), fpTrack(track))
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
        override val contentFingerprint: Long = fpMix(fpMix(fpMix(fpMix(fpStr(type), fpStr(text)), fpStr(accessibilityLabel)), fpAction(action)), fpTrack(track))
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
        override val contentFingerprint: Long = run {
            var acc = fpStr(type)
            for (i in spans.indices) acc = fpMix(acc, fpStr(spans[i].text))
            fpMix(fpMix(acc, fpAction(action)), fpTrack(track))
        }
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
        override val contentFingerprint: Long = fpMix(fpMix(fpMix(fpMix(fpStr(type), fpStr(text)), fpBool(enabled)), fpAction(action)), fpTrack(track))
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
        override val contentFingerprint: Long = fpMix(fpMix(fpMix(fpStr(type), fpStr(text)), fpAction(action)), fpTrack(track))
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
        override val contentFingerprint: Long = fpMix(fpMix(fpMix(fpStr(type), fpFloat(value)), fpAction(action)), fpTrack(track))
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
        override val contentFingerprint: Long = fpMix(fpMix(fpStr(type), fpAction(action)), fpTrack(track))
    }

    public data class Spacer(
        override val key: String,
        val size: String,
        override val action: EvaluatedAction? = null,
        override val track: EvaluatedTrack? = null,
    ) : EvaluatedNode {
        override val type: String = "spacer"
        override val contentFingerprint: Long = fpMix(fpMix(fpStr(type), fpAction(action)), fpTrack(track))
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
    ) : EvaluatedNode {
        override val contentFingerprint: Long = fpMix(
            fpMix(fpMix(fpMix(fpStr(type), fpShallowJson(props)), fpSlots(slots)), fpAction(action)),
            fpTrack(track),
        )
    }
}
