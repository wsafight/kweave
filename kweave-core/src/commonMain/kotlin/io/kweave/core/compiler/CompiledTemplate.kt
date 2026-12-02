package io.kweave.core.compiler

import io.kweave.core.contract.KweaveNode
import kotlinx.serialization.json.JsonElement

public data class CompiledAction(
    val type: String,
    val url: CompiledTemplateString?,
    val fallbackUrl: CompiledTemplateString?,
    val name: String?,
    val params: Map<String, CompiledJsonValue>,
) {
    /**
     * Per-evaluator memo of the fully static evaluation outcome, keyed by security-policy identity.
     * Only populated when every field is free of interpolation; single-threaded access assumed.
     */
    internal var staticEvalMemo: StaticEvalMemo? = null
}

public data class CompiledTrack(
    val spm: CompiledTemplateString,
    val eventId: CompiledTemplateString?,
    val params: Map<String, CompiledJsonValue>,
) {
    internal var staticEvalMemo: StaticEvalMemo? = null
}

/** Memoized evaluation result for a fully static [CompiledAction]/[CompiledTrack]; null [policy] means policy-independent (tracks). */
internal class StaticEvalMemo(val policy: Any?, val result: Any?)

public data class CompiledRepeat(
    val sourcePath: DataPath,
    val itemAlias: String,
    val keyTemplate: CompiledTemplateString,
    val maxCount: Int,
)

public sealed interface CompiledJsonValue {
    public data class Text(val template: CompiledTemplateString) : CompiledJsonValue
    public data class Literal(val element: JsonElement) : CompiledJsonValue
    public data class Obj(val entries: Map<String, CompiledJsonValue>) : CompiledJsonValue
    public data class Arr(val items: List<CompiledJsonValue>) : CompiledJsonValue
}

public data class CompiledRichTextSpan(
    val text: CompiledTemplateString,
    val textStyle: String?,
    val color: String?,
    val strikethrough: Boolean = false,
)

public sealed interface CompiledVisible {
    public data object AlwaysTrue : CompiledVisible
    public data object AlwaysFalse : CompiledVisible
    public data class Expression(val raw: String, val ast: ExprNode) : CompiledVisible
    public data class Invalid(val raw: String, val reason: String) : CompiledVisible
}

/**
 * Cold-path compiled node with pre-parsed expressions, template strings, repeat specs, and fallbacks.
 */
public data class CompiledNode(
    val raw: KweaveNode,
    val visible: CompiledVisible,
    val action: CompiledAction?,
    val track: CompiledTrack?,
    val repeat: CompiledRepeat?,
    val itemTemplate: CompiledNode?,
    val children: List<CompiledNode>,
    val fallback: CompiledNode?,
    val compiledStrings: Map<String, CompiledTemplateString>,
    val compiledRichSpans: List<CompiledRichTextSpan>,
    val compiledSemanticProps: Map<String, CompiledJsonValue>,
    val compiledSlots: Map<String, CompiledNode> = emptyMap(),
    val compiledEnabled: CompiledVisible = CompiledVisible.AlwaysTrue,
    /**
     * Pre-built [kotlinx.serialization.json.JsonObject] for semantic props when every entry is fully static,
     * eliminating per-evaluation map rebuilding. `null` when any prop requires data-bound interpolation.
     */
    val staticSemanticPropsJson: kotlinx.serialization.json.JsonObject? = null,
)

public data class CompiledTemplate(
    val schemaVersion: Int,
    val templateId: String,
    val templateHash: String,
    val minEngineVersion: String?,
    val root: CompiledNode,
    val compiledNodeCount: Int,
)

public sealed interface CompileResult {
    public data class Success(val template: CompiledTemplate) : CompileResult
    public data class Failure(val templateId: String?, val reason: String) : CompileResult
}
