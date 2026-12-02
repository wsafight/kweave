package io.kweave.core.compiler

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
import io.kweave.core.contract.RichTextNode
import io.kweave.core.contract.RowNode
import io.kweave.core.contract.ScrollRowNode
import io.kweave.core.contract.SemanticNode
import io.kweave.core.contract.SpacerNode
import io.kweave.core.contract.StackNode
import io.kweave.core.contract.TextNode
import io.kweave.core.contract.TrackSpec
import io.kweave.core.KweaveEngine
import io.kweave.core.telemetry.KweaveTelemetry
import io.kweave.core.telemetry.NoOpKweaveTelemetry
import kotlin.time.TimeSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * Cold-path compiler: JSON string -> [CompiledTemplate].
 * Enforces payload byte size, max tree depth, max node count, and expression length/depth quotas.
 */
public class KweaveCompiler(
    private val quotas: KweaveQuotas = KweaveQuotas(),
    private val telemetry: KweaveTelemetry = NoOpKweaveTelemetry,
    private val engineVersion: String = KweaveEngine.DEFAULT_ENGINE_VERSION,
) {
    private val json: Json = Json {
        ignoreUnknownKeys = true
        isLenient = false
        coerceInputValues = true
    }

    private val exprParser = ExpressionParser(
        maxLength = quotas.maxExpressionLength,
        maxAstDepth = quotas.maxExpressionAstDepth,
    )

    private val templateStringParser = TemplateStringParser(
        maxExpressionLength = quotas.maxExpressionLength,
    )

    public fun compile(templateJson: String): CompileResult {
        val startMark = TimeSource.Monotonic.markNow()
        val payloadBytes = measureUtf8BytesUpTo(templateJson, quotas.maxPayloadBytes)
        if (payloadBytes > quotas.maxPayloadBytes) {
            telemetry.onQuotaExceeded(null, "maxPayloadBytes", payloadBytes, quotas.maxPayloadBytes)
            telemetry.onCardDegraded(null, "Payload exceeds maxPayloadBytes ($payloadBytes > ${quotas.maxPayloadBytes})")
            return CompileResult.Failure(null, "Payload exceeds maxPayloadBytes")
        }

        val parsed = runCatching {
            json.decodeFromString(KweaveTemplate.serializer(), templateJson)
        }.getOrElse { ex ->
            val reason = "Invalid template JSON: ${ex.message}"
            telemetry.onTemplateCompiled("unknown", 0, false, reason)
            telemetry.onTemplateCompiledMetrics("unknown", 0, startMark.elapsedNow().inWholeMicroseconds, false)
            telemetry.onCardDegraded(null, reason)
            return CompileResult.Failure(null, reason)
        }

        if (parsed.schemaVersion > KweaveTemplate.CURRENT_SCHEMA_VERSION) {
            val reason = "Unsupported schemaVersion=${parsed.schemaVersion}"
            telemetry.onTemplateCompiled(parsed.templateId, 0, false, reason)
            telemetry.onTemplateCompiledMetrics(parsed.templateId, 0, startMark.elapsedNow().inWholeMicroseconds, false)
            telemetry.onCardDegraded(parsed.templateId, reason)
            return CompileResult.Failure(parsed.templateId, reason)
        }

        val minVer = parsed.minEngineVersion
        if (!minVer.isNullOrBlank() && !isVersionAtLeast(engineVersion, minVer)) {
            val reason = "Engine version $engineVersion is below minEngineVersion=$minVer"
            telemetry.onTemplateCompiled(parsed.templateId, 0, false, reason)
            telemetry.onTemplateCompiledMetrics(parsed.templateId, 0, startMark.elapsedNow().inWholeMicroseconds, false)
            telemetry.onCardDegraded(parsed.templateId, reason)
            return CompileResult.Failure(parsed.templateId, reason)
        }

        var nodeCounter = 0
        val activeRefs = LinkedHashSet<String>()

        fun compileNode(node: KweaveNode, depth: Int): CompiledNode {
            if (depth > quotas.maxTreeDepth) {
                telemetry.onQuotaExceeded(parsed.templateId, "maxTreeDepth", depth, quotas.maxTreeDepth)
                throw QuotaExceededException("Tree depth exceeds limit (${quotas.maxTreeDepth})")
            }

            // Purely declarative static fragment expansion (`type = "ref"`, `name = "<defKey>"`)
            if (node is SemanticNode && node.type == "ref") {
                val refName = (node.props["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                val target = if (!refName.isNullOrBlank()) parsed.defs[refName] else null
                if (target != null && refName != null) {
                    if (!activeRefs.add(refName)) {
                        telemetry.onExpressionError(parsed.templateId, "ref:$refName", "Cyclic static fragment reference detected")
                        throw QuotaExceededException("Cyclic static fragment reference: $refName")
                    }
                    return try {
                        compileNode(target, depth)
                    } finally {
                        activeRefs.remove(refName)
                    }
                }
            }

            nodeCounter++
            if (nodeCounter > quotas.maxNodeCount) {
                telemetry.onQuotaExceeded(parsed.templateId, "maxNodeCount", nodeCounter, quotas.maxNodeCount)
                throw QuotaExceededException("Node count exceeds limit (${quotas.maxNodeCount})")
            }

            val compiledVisible = compileVisible(parsed.templateId, node.visible)
            val compiledAction = node.action?.let { compileAction(parsed.templateId, it) }
            val compiledTrack = node.track?.let { compileTrack(parsed.templateId, it) }
            val compiledFallback = node.fallback?.let { compileNode(it, depth + 1) }

            val strings = LinkedHashMap<String, CompiledTemplateString>()
            var richSpans: List<CompiledRichTextSpan> = emptyList()
            var semanticProps: Map<String, CompiledJsonValue> = emptyMap()
            var compiledSlots: Map<String, CompiledNode> = emptyMap()
            var compiledRepeat: CompiledRepeat? = null
            var compiledItemTemplate: CompiledNode? = null
            var compiledChildren: List<CompiledNode> = emptyList()
            var compiledEnabled: CompiledVisible = CompiledVisible.AlwaysTrue
            var staticSemanticProps: JsonObject? = null

            fun compileStr(key: String, raw: String?) {
                if (raw != null) {
                    strings[key] = safeCompileTemplateString(parsed.templateId, raw)
                }
            }

            fun compileContainer(repeat: RepeatSpec?, itemTpl: KweaveNode?, children: List<KweaveNode>) {
                compiledRepeat = repeat?.let { compileRepeat(parsed.templateId, it) }
                compiledItemTemplate = itemTpl?.let { compileNode(it, depth + 1) }
                compiledChildren = children.map { compileNode(it, depth + 1) }
            }

            when (node) {
                is ColumnNode -> compileContainer(node.repeat, node.itemTemplate, node.children)
                is RowNode -> compileContainer(node.repeat, node.itemTemplate, node.children)
                is StackNode -> compiledChildren = node.children.map { compileNode(it, depth + 1) }
                is ScrollRowNode -> compileContainer(node.repeat, node.itemTemplate, node.children)
                is CarouselNode -> compileContainer(node.repeat, node.itemTemplate, node.children)
                is GridNode -> compileContainer(node.repeat, node.itemTemplate, node.children)
                is ImageNode -> {
                    compileStr("src", node.src)
                    compileStr("accessibilityLabel", node.accessibilityLabel)
                }
                is TextNode -> {
                    compileStr("text", node.text)
                    compileStr("accessibilityLabel", node.accessibilityLabel)
                }
                is RichTextNode -> {
                    compileStr("accessibilityLabel", node.accessibilityLabel)
                    richSpans = node.spans.map { span ->
                        CompiledRichTextSpan(
                            text = safeCompileTemplateString(parsed.templateId, span.text),
                            textStyle = span.textStyle,
                            color = span.color,
                            strikethrough = span.strikethrough,
                        )
                    }
                }
                is ButtonNode -> {
                    compileStr("text", node.text)
                    compileStr("accessibilityLabel", node.accessibilityLabel)
                    compiledEnabled = if (node.enabled.isString) {
                        compileVisible(parsed.templateId, node.enabled.content)
                    } else if (node.enabled.booleanOrNull == false) {
                        CompiledVisible.AlwaysFalse
                    } else {
                        CompiledVisible.AlwaysTrue
                    }
                }
                is BadgeNode -> compileStr("text", node.text)
                is ProgressNode -> compileStr("value", node.value)
                is DividerNode -> Unit
                is SpacerNode -> Unit
                is SemanticNode -> {
                    semanticProps = node.props.mapValues { (_, v) ->
                        compileJsonValue(parsed.templateId, v, depth + 1)
                    }
                    staticSemanticProps = prebuildStaticJsonObject(semanticProps)
                    if (node.slots.isNotEmpty()) {
                        compiledSlots = node.slots.mapValues { (_, slotNode) ->
                            compileNode(slotNode, depth + 1)
                        }
                    }
                }
            }

            return CompiledNode(
                raw = node,
                visible = compiledVisible,
                action = compiledAction,
                track = compiledTrack,
                repeat = compiledRepeat,
                itemTemplate = compiledItemTemplate,
                children = compiledChildren,
                fallback = compiledFallback,
                compiledStrings = strings,
                compiledRichSpans = richSpans,
                compiledSemanticProps = semanticProps,
                compiledSlots = compiledSlots,
                compiledEnabled = compiledEnabled,
                staticSemanticPropsJson = staticSemanticProps,
            )
        }

        return try {
            val compiledRoot = compileNode(parsed.root, depth = 1)
            val result = CompiledTemplate(
                schemaVersion = parsed.schemaVersion,
                templateId = parsed.templateId,
                templateHash = parsed.templateHash,
                minEngineVersion = parsed.minEngineVersion,
                root = compiledRoot,
                compiledNodeCount = nodeCounter,
            )
            telemetry.onTemplateCompiled(parsed.templateId, nodeCounter, true)
            telemetry.onTemplateCompiledMetrics(parsed.templateId, nodeCounter, startMark.elapsedNow().inWholeMicroseconds, true)
            CompileResult.Success(result)
        } catch (ex: QuotaExceededException) {
            telemetry.onTemplateCompiled(parsed.templateId, nodeCounter, false, ex.message)
            telemetry.onTemplateCompiledMetrics(parsed.templateId, nodeCounter, startMark.elapsedNow().inWholeMicroseconds, false)
            telemetry.onCardDegraded(parsed.templateId, ex.message ?: "Quota exceeded")
            CompileResult.Failure(parsed.templateId, ex.message ?: "Quota exceeded")
        }
    }

    private fun compileVisible(templateId: String, raw: String?): CompiledVisible {
        if (raw == null) return CompiledVisible.AlwaysTrue
        return try {
            CompiledVisible.Expression(raw, exprParser.parse(raw))
        } catch (ex: ExpressionCompileException) {
            val reason = ex.message ?: "Invalid expression"
            telemetry.onExpressionError(templateId, raw, reason)
            CompiledVisible.Invalid(raw, reason)
        }
    }

    private fun compileRepeat(templateId: String, spec: RepeatSpec): CompiledRepeat? {
        val rawFor = spec.`for`.trim()
        val unwrapped = if (rawFor.startsWith("{{") && rawFor.endsWith("}}") && rawFor.length >= 4) {
            rawFor.substring(2, rawFor.length - 2).trim()
        } else {
            rawFor
        }
        val path = DataPath.parse(unwrapped)
        if (path == null) {
            telemetry.onExpressionError(templateId, spec.`for`, "Invalid repeat.for path")
            return null
        }
        val clampedMax = spec.maxCount.coerceIn(0, quotas.maxRepeatCount)
        return CompiledRepeat(
            sourcePath = path,
            itemAlias = spec.`as`,
            keyTemplate = safeCompileTemplateString(templateId, spec.key),
            maxCount = clampedMax,
        )
    }

    private fun compileAction(templateId: String, spec: ActionSpec): CompiledAction = CompiledAction(
        type = spec.type,
        url = spec.url?.let { safeCompileTemplateString(templateId, it) },
        fallbackUrl = spec.fallbackUrl?.let { safeCompileTemplateString(templateId, it) },
        name = spec.name,
        params = spec.params.mapValues { (_, v) -> compileJsonValue(templateId, v, 1) },
    )

    private fun compileTrack(templateId: String, spec: TrackSpec): CompiledTrack = CompiledTrack(
        spm = safeCompileTemplateString(templateId, spec.spm),
        eventId = spec.eventId?.let { safeCompileTemplateString(templateId, it) },
        params = spec.params.mapValues { (_, v) -> compileJsonValue(templateId, v, 1) },
    )

    /**
     * Compiles a JSON subtree, collapsing fully static branches into a single [CompiledJsonValue.Literal]
     * so the hot path can reuse one immutable [JsonElement] instance instead of rebuilding it per evaluation.
     */
    private fun compileJsonValue(templateId: String, element: JsonElement, depth: Int): CompiledJsonValue {
        if (depth > quotas.maxTreeDepth) {
            telemetry.onQuotaExceeded(templateId, "maxTreeDepth", depth, quotas.maxTreeDepth)
            throw QuotaExceededException("JSON value nesting depth exceeds limit (${quotas.maxTreeDepth})")
        }
        return when (element) {
            is JsonPrimitive -> if (element.isString) {
                val compiled = safeCompileTemplateString(templateId, element.content)
                if (compiled.isStatic) {
                    CompiledJsonValue.Literal(JsonPrimitive(compiled.raw))
                } else {
                    CompiledJsonValue.Text(compiled)
                }
            } else {
                CompiledJsonValue.Literal(element)
            }
            is JsonObject -> {
                val entries = element.mapValues { (_, v) -> compileJsonValue(templateId, v, depth + 1) }
                collapseStatic(entries)?.let { return it }
                CompiledJsonValue.Obj(entries)
            }
            is JsonArray -> {
                val items = element.map { compileJsonValue(templateId, it, depth + 1) }
                if (items.all { it is CompiledJsonValue.Literal }) {
                    return CompiledJsonValue.Literal(JsonArray(items.map { (it as CompiledJsonValue.Literal).element }))
                }
                CompiledJsonValue.Arr(items)
            }
        }
    }

    private fun collapseStatic(entries: Map<String, CompiledJsonValue>): CompiledJsonValue.Literal? {
        if (entries.values.any { it !is CompiledJsonValue.Literal }) return null
        val map = LinkedHashMap<String, JsonElement>(entries.size)
        for ((k, v) in entries) {
            map[k] = (v as CompiledJsonValue.Literal).element
        }
        return CompiledJsonValue.Literal(JsonObject(map))
    }

    /**
     * Rebuilds a [JsonObject] from a fully literal compiled entry map; null when any entry is dynamic.
     */
    private fun prebuildStaticJsonObject(entries: Map<String, CompiledJsonValue>): JsonObject? {
        if (entries.isEmpty()) return null
        if (entries.values.any { it !is CompiledJsonValue.Literal }) return null
        val map = LinkedHashMap<String, JsonElement>(entries.size)
        for ((k, v) in entries) {
            map[k] = (v as CompiledJsonValue.Literal).element
        }
        return JsonObject(map)
    }

    private fun safeCompileTemplateString(templateId: String, raw: String): CompiledTemplateString =
        try {
            templateStringParser.compile(raw)
        } catch (ex: ExpressionCompileException) {
            telemetry.onExpressionError(templateId, raw, ex.message ?: "Invalid template string")
            CompiledTemplateString(raw, listOf(TemplateSegment.Literal("")))
        }

    private fun measureUtf8BytesUpTo(s: String, limit: Int): Int {
        var bytes = 0
        var i = 0
        val n = s.length
        while (i < n) {
            val c = s[i].code
            bytes += when {
                c < 0x80 -> 1
                c < 0x800 -> 2
                c in 0xD800..0xDBFF && i + 1 < n && s[i + 1].code in 0xDC00..0xDFFF -> {
                    i++
                    4
                }
                else -> 3
            }
            if (bytes > limit) return bytes
            i++
        }
        return bytes
    }

    private class QuotaExceededException(message: String) : RuntimeException(message)

    public companion object {
        /**
         * Pure-Kotlin SemVer comparison (`major.minor.patch`, ignoring pre-release suffixes like `-SNAPSHOT`).
         */
        public fun isVersionAtLeast(current: String, required: String): Boolean {
            val req = parseSemVer(required) ?: return false
            val cur = parseSemVer(current) ?: return false
            for (i in 0..2) {
                if (cur[i] != req[i]) return cur[i] > req[i]
            }
            return true
        }

        private fun parseSemVer(raw: String): IntArray? {
            val core = raw.trim().substringBefore('-').substringBefore('+')
            if (core.isEmpty()) return null
            val parts = core.split('.')
            if (parts.isEmpty() || parts.size > 3) return null
            val nums = IntArray(3)
            for (i in parts.indices) {
                val n = parts[i].toIntOrNull() ?: return null
                if (n < 0) return null
                nums[i] = n
            }
            return nums
        }
    }
}
