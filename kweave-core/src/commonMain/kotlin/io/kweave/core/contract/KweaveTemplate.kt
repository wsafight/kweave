package io.kweave.core.contract

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Top-level declarative template payload delivered by the server.
 * Decoupled from per-user business data so templates can be cached by [templateId] + [templateHash].
 */
@Serializable
public data class KweaveTemplate(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val templateId: String,
    val templateHash: String = "",
    val minEngineVersion: String? = null,
    val defs: Map<String, KweaveNode> = emptyMap(),
    val root: KweaveNode,
) {
    public companion object {
        public const val CURRENT_SCHEMA_VERSION: Int = 1
    }
}

/**
 * Bounded list expansion spec for container nodes.
 * Guarantees deterministic O(N) projection capped by [maxCount] and engine-wide quotas.
 */
@Serializable
public data class RepeatSpec(
    val `for`: String,
    val `as`: String = "item",
    val key: String,
    val maxCount: Int = KweaveQuotas.DEFAULT_MAX_REPEAT_COUNT,
)

/**
 * Declarative interaction spec: strictly limited to route navigation or host-registered named dispatch.
 */
@Serializable
public data class ActionSpec(
    val type: String,
    val url: String? = null,
    val fallbackUrl: String? = null,
    val name: String? = null,
    val params: JsonObject = JsonObject(emptyMap()),
) {
    public companion object {
        public const val TYPE_NAVIGATE: String = "navigate"
        public const val TYPE_DISPATCH: String = "dispatch"
    }
}

/**
 * Built-in exposure and click telemetry specification attached to any node.
 */
@Serializable
public data class TrackSpec(
    val spm: String,
    val eventId: String? = null,
    val params: JsonObject = JsonObject(emptyMap()),
)

/**
 * Static rich-text span inside a [RichTextNode].
 */
@Serializable
public data class RichTextSpan(
    val text: String,
    val textStyle: String? = null,
    val color: String? = null,
    val strikethrough: Boolean = false,
)

/**
 * Responsive column counts for [GridNode] across compact (phone) and expanded (tablet/foldable/web) viewports.
 */
@Serializable
public data class ResponsiveColumns(
    val compact: Int = 2,
    val expanded: Int = 4,
)

/**
 * Defensive runtime quotas protecting the host main thread and memory against malformed or malicious payloads.
 */
public data class KweaveQuotas(
    val maxPayloadBytes: Int = DEFAULT_MAX_PAYLOAD_BYTES,
    val maxTreeDepth: Int = DEFAULT_MAX_TREE_DEPTH,
    val maxNodeCount: Int = DEFAULT_MAX_NODE_COUNT,
    val maxRepeatCount: Int = DEFAULT_MAX_REPEAT_COUNT,
    val maxExpressionLength: Int = DEFAULT_MAX_EXPRESSION_LENGTH,
    val maxExpressionAstDepth: Int = DEFAULT_MAX_EXPRESSION_AST_DEPTH,
    val maxExpressionEvalSteps: Int = DEFAULT_MAX_EXPRESSION_EVAL_STEPS,
) {
    public companion object {
        public const val DEFAULT_MAX_PAYLOAD_BYTES: Int = 64 * 1024
        public const val DEFAULT_MAX_TREE_DEPTH: Int = 12
        public const val DEFAULT_MAX_NODE_COUNT: Int = 200
        public const val DEFAULT_MAX_REPEAT_COUNT: Int = 50
        public const val DEFAULT_MAX_EXPRESSION_LENGTH: Int = 256
        public const val DEFAULT_MAX_EXPRESSION_AST_DEPTH: Int = 8
        public const val DEFAULT_MAX_EXPRESSION_EVAL_STEPS: Int = 64
    }
}
