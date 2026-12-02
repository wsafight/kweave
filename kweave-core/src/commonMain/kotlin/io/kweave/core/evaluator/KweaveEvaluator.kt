package io.kweave.core.evaluator

import io.kweave.core.compiler.CompiledAction
import io.kweave.core.compiler.CompiledJsonValue
import io.kweave.core.compiler.CompiledNode
import io.kweave.core.compiler.CompiledRichTextSpan
import io.kweave.core.compiler.CompiledTemplate
import io.kweave.core.compiler.CompiledTemplateString
import io.kweave.core.compiler.CompiledTrack
import io.kweave.core.compiler.CompiledVisible
import io.kweave.core.compiler.StaticEvalMemo
import io.kweave.core.compiler.TemplateSegment
import io.kweave.core.contract.ActionSpec
import io.kweave.core.contract.BadgeNode
import io.kweave.core.contract.ButtonNode
import io.kweave.core.contract.CarouselNode
import io.kweave.core.contract.ColumnNode
import io.kweave.core.contract.DividerNode
import io.kweave.core.contract.GridNode
import io.kweave.core.contract.ImageNode
import io.kweave.core.contract.KweaveQuotas
import io.kweave.core.contract.ProgressNode
import io.kweave.core.contract.RichTextNode
import io.kweave.core.contract.RowNode
import io.kweave.core.contract.ScrollRowNode
import io.kweave.core.contract.SemanticNode
import io.kweave.core.contract.SpacerNode
import io.kweave.core.contract.StackNode
import io.kweave.core.contract.TextNode
import io.kweave.core.registry.ComponentRegistry
import io.kweave.core.registry.FixedOffsetDateFormatter
import io.kweave.core.registry.KweaveDateFormatter
import io.kweave.core.registry.KweaveSecurityPolicy
import io.kweave.core.telemetry.KweaveTelemetry
import io.kweave.core.telemetry.NoOpKweaveTelemetry
import kotlin.time.TimeSource
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Hot-path evaluator: binds a pre-compiled [CompiledTemplate] with a per-request [DataContext]
 * to produce an immutable [EvaluatedNode] tree ready for Kuikly rendering.
 */
public class KweaveEvaluator(
    private val componentRegistry: ComponentRegistry = ComponentRegistry(),
    private val securityPolicy: KweaveSecurityPolicy = KweaveSecurityPolicy(),
    private val dateFormatter: KweaveDateFormatter = FixedOffsetDateFormatter(),
    private val quotas: KweaveQuotas = KweaveQuotas(),
    private val telemetry: KweaveTelemetry = NoOpKweaveTelemetry,
    private val locale: KweaveLocale = KweaveLocale.ZH,
) {
    private val exprEvaluator = ExpressionEvaluator(
        maxSteps = quotas.maxExpressionEvalSteps,
        telemetry = telemetry,
    )
    private val pipes = PurePipes(dateFormatter, locale)

    public fun evaluate(template: CompiledTemplate, context: DataContext): EvaluatedNode? {
        val startMark = TimeSource.Monotonic.markNow()
        val emitted = IntArray(1)
        val root = evalNode(template.templateId, template.root, context, "root", emitted)
        telemetry.onTemplateEvaluated(
            templateId = template.templateId,
            nodeCount = emitted[0],
            durationMicros = startMark.elapsedNow().inWholeMicroseconds,
            hidden = root == null,
        )
        return root
    }

    private fun evalNode(
        templateId: String,
        node: CompiledNode,
        ctx: DataContext,
        keyPath: String,
        emitted: IntArray,
    ): EvaluatedNode? {
        if (!isVisible(templateId, node.visible, ctx)) return null
        val count = ++emitted[0]
        if (count > quotas.maxNodeCount) {
            telemetry.onQuotaExceeded(templateId, "maxNodeCount", count, quotas.maxNodeCount)
            return null
        }

        val raw = node.raw
        if (raw is SemanticNode && !componentRegistry.contains(raw.type)) {
            val hasFallback = node.fallback != null
            telemetry.onUnknownNode(templateId, raw.type, hasFallback)
            return node.fallback?.let { evalNode(templateId, it, ctx, "$keyPath:fallback", emitted) }
        }

        val evaluatedAction = node.action?.let { evalAction(templateId, it, ctx) }
        val evaluatedTrack = node.track?.let { evalTrack(it, ctx) }

        return when (raw) {
            is ColumnNode -> EvaluatedNode.Column(
                key = keyPath,
                padding = raw.padding,
                margin = raw.margin,
                gap = raw.gap,
                bg = raw.bg,
                radius = raw.radius,
                maxWidth = raw.maxWidth,
                align = raw.align,
                children = evalContainerChildren(templateId, node, ctx, keyPath, emitted),
                action = evaluatedAction,
                track = evaluatedTrack,
                paddingHorizontal = raw.paddingHorizontal,
                paddingVertical = raw.paddingVertical,
                borderColor = raw.borderColor,
                borderWidth = raw.borderWidth,
                opacity = raw.opacity?.coerceIn(0f, 1f),
                justify = raw.justify,
                flex = raw.flex?.takeIf { it.isFinite() && it > 0f },
            )
            is RowNode -> EvaluatedNode.Row(
                key = keyPath,
                padding = raw.padding,
                margin = raw.margin,
                gap = raw.gap,
                bg = raw.bg,
                radius = raw.radius,
                maxWidth = raw.maxWidth,
                align = raw.align,
                children = evalContainerChildren(templateId, node, ctx, keyPath, emitted),
                action = evaluatedAction,
                track = evaluatedTrack,
                paddingHorizontal = raw.paddingHorizontal,
                paddingVertical = raw.paddingVertical,
                borderColor = raw.borderColor,
                borderWidth = raw.borderWidth,
                opacity = raw.opacity?.coerceIn(0f, 1f),
                justify = raw.justify,
                flex = raw.flex?.takeIf { it.isFinite() && it > 0f },
            )
            is StackNode -> EvaluatedNode.Stack(
                key = keyPath,
                padding = raw.padding,
                margin = raw.margin,
                bg = raw.bg,
                radius = raw.radius,
                maxWidth = raw.maxWidth,
                children = evalContainerChildren(templateId, node, ctx, keyPath, emitted),
                action = evaluatedAction,
                track = evaluatedTrack,
                paddingHorizontal = raw.paddingHorizontal,
                paddingVertical = raw.paddingVertical,
                borderColor = raw.borderColor,
                borderWidth = raw.borderWidth,
                opacity = raw.opacity?.coerceIn(0f, 1f),
                flex = raw.flex?.takeIf { it.isFinite() && it > 0f },
            )
            is ScrollRowNode -> EvaluatedNode.ScrollRow(
                key = keyPath,
                padding = raw.padding,
                margin = raw.margin,
                gap = raw.gap,
                bg = raw.bg,
                radius = raw.radius,
                children = evalContainerChildren(templateId, node, ctx, keyPath, emitted),
                action = evaluatedAction,
                track = evaluatedTrack,
            )
            is CarouselNode -> EvaluatedNode.Carousel(
                key = keyPath,
                autoPlayMs = raw.autoPlayMs,
                indicator = raw.indicator,
                aspectRatio = raw.aspectRatio,
                radius = raw.radius,
                children = evalContainerChildren(templateId, node, ctx, keyPath, emitted),
                action = evaluatedAction,
                track = evaluatedTrack,
            )
            is GridNode -> EvaluatedNode.Grid(
                key = keyPath,
                columns = raw.columns,
                padding = raw.padding,
                gap = raw.gap,
                maxWidth = raw.maxWidth,
                children = evalContainerChildren(templateId, node, ctx, keyPath, emitted),
                action = evaluatedAction,
                track = evaluatedTrack,
            )
            is ImageNode -> {
                val resolvedSrc = resolveString(node, "src", ctx)
                if (!securityPolicy.isImageUrlAllowed(resolvedSrc)) {
                    telemetry.onSecurityBlocked(templateId, "image.src", resolvedSrc)
                    return node.fallback?.let { evalNode(templateId, it, ctx, "$keyPath:fallback", emitted) }
                }
                val safeWidth = raw.width?.takeIf { it.isFinite() && it > 0f }
                val safeHeight = raw.height?.takeIf { it.isFinite() && it > 0f }
                val safeRatio = raw.aspectRatio?.takeIf { it.isFinite() && it > 0f }
                val effectiveAspectRatio = when {
                    safeRatio != null -> safeRatio
                    safeWidth != null && safeHeight != null -> null
                    else -> ImageNode.DEFAULT_FALLBACK_ASPECT_RATIO
                }
                EvaluatedNode.Image(
                    key = keyPath,
                    src = resolvedSrc,
                    aspectRatio = effectiveAspectRatio,
                    width = safeWidth,
                    height = safeHeight,
                    radius = raw.radius,
                    margin = raw.margin,
                    contentScale = raw.contentScale,
                    accessibilityLabel = resolveOptionalString(node, "accessibilityLabel", ctx),
                    action = evaluatedAction,
                    track = evaluatedTrack,
                    placeholder = raw.placeholder,
                    flex = raw.flex?.takeIf { it.isFinite() && it > 0f },
                )
            }
            is TextNode -> EvaluatedNode.Text(
                key = keyPath,
                text = resolveString(node, "text", ctx),
                textStyle = raw.textStyle,
                color = raw.color,
                maxLines = raw.maxLines,
                ellipsis = raw.ellipsis,
                align = raw.align,
                margin = raw.margin,
                accessibilityLabel = resolveOptionalString(node, "accessibilityLabel", ctx),
                action = evaluatedAction,
                track = evaluatedTrack,
                strikethrough = raw.strikethrough,
                flex = raw.flex?.takeIf { it.isFinite() && it > 0f },
            )
            is RichTextNode -> EvaluatedNode.RichText(
                key = keyPath,
                spans = node.compiledRichSpans.map { evalRichSpan(it, ctx) },
                maxLines = raw.maxLines,
                ellipsis = raw.ellipsis,
                margin = raw.margin,
                accessibilityLabel = resolveOptionalString(node, "accessibilityLabel", ctx),
                action = evaluatedAction,
                track = evaluatedTrack,
                flex = raw.flex?.takeIf { it.isFinite() && it > 0f },
            )
            is ButtonNode -> EvaluatedNode.Button(
                key = keyPath,
                text = resolveString(node, "text", ctx),
                tone = raw.tone,
                radius = raw.radius,
                enabled = isVisible(templateId, node.compiledEnabled, ctx),
                accessibilityLabel = resolveOptionalString(node, "accessibilityLabel", ctx),
                action = evaluatedAction,
                track = evaluatedTrack,
                borderColor = raw.borderColor,
                borderWidth = raw.borderWidth,
                flex = raw.flex?.takeIf { it.isFinite() && it > 0f },
            )
            is BadgeNode -> EvaluatedNode.Badge(
                key = keyPath,
                text = resolveString(node, "text", ctx),
                tone = raw.tone,
                align = raw.align,
                margin = raw.margin,
                radius = raw.radius,
                action = evaluatedAction,
                track = evaluatedTrack,
            )
            is ProgressNode -> {
                val parsed = resolveString(node, "value", ctx).toFloatOrNull()
                val progressFloat = if (parsed != null && parsed.isFinite()) parsed.coerceIn(0f, 1f) else 0f
                EvaluatedNode.Progress(
                    key = keyPath,
                    value = progressFloat,
                    tone = raw.tone,
                    height = raw.height,
                    radius = raw.radius,
                    action = evaluatedAction,
                    track = evaluatedTrack,
                )
            }
            is DividerNode -> EvaluatedNode.Divider(
                key = keyPath,
                color = raw.color,
                thickness = raw.thickness,
                margin = raw.margin,
                action = evaluatedAction,
                track = evaluatedTrack,
            )
            is SpacerNode -> EvaluatedNode.Spacer(
                key = keyPath,
                size = raw.size,
                action = evaluatedAction,
                track = evaluatedTrack,
            )
            is SemanticNode -> {
                val evaluatedSlots = if (node.compiledSlots.isEmpty()) {
                    emptyMap()
                } else {
                    val map = LinkedHashMap<String, EvaluatedNode>(node.compiledSlots.size)
                    for ((slotName, slotNode) in node.compiledSlots) {
                        evalNode(templateId, slotNode, ctx, "$keyPath:slot:$slotName", emitted)?.let {
                            map[slotName] = it
                        }
                    }
                    map
                }
                EvaluatedNode.Semantic(
                    key = keyPath,
                    type = raw.type,
                    // Pre-built immutable instance for fully static props: zero allocation per evaluation.
                    props = node.staticSemanticPropsJson ?: evalJsonMap(node.compiledSemanticProps, ctx),
                    slots = evaluatedSlots,
                    action = evaluatedAction,
                    track = evaluatedTrack,
                )
            }
        }
    }

    private fun resolveString(node: CompiledNode, name: String, ctx: DataContext): String =
        node.compiledStrings[name]?.let { evalTemplateString(it, ctx) } ?: ""

    private fun resolveOptionalString(node: CompiledNode, name: String, ctx: DataContext): String? =
        node.compiledStrings[name]?.let { evalTemplateString(it, ctx) }

    private fun evalContainerChildren(
        templateId: String,
        node: CompiledNode,
        ctx: DataContext,
        keyPath: String,
        emitted: IntArray,
    ): List<EvaluatedNode> {
        val repeat = node.repeat
        val itemTpl = node.itemTemplate
        val staticCount = node.children.size
        if (repeat == null && staticCount == 0) return emptyList()

        val out = ArrayList<EvaluatedNode>(staticCount + (repeat?.maxCount?.coerceAtMost(8) ?: 0))
        if (repeat != null && itemTpl != null) {
            val source = ctx.resolve(repeat.sourcePath)
            if (source is JsonArray) {
                val limit = minOf(source.size, repeat.maxCount, quotas.maxRepeatCount)
                val keyTpl = repeat.keyTemplate
                // Static key templates cannot disambiguate items at all: positional keys are
                // inherently unique, so the dedup HashSet is pure allocation waste.
                val staticKey = if (keyTpl.isStatic) evalTemplateString(keyTpl, ctx) else null
                val seenKeys = if (staticKey == null) HashSet<String>(limit) else null
                for (i in 0 until limit) {
                    val itemCtx = ctx.withLocal(repeat.itemAlias, source[i], i)
                    val stableKey: String
                    if (staticKey != null) {
                        val base = if (staticKey.isNotBlank()) "$keyPath[$staticKey]" else keyPath
                        stableKey = "$base#$i"
                    } else {
                        val rawKey = evalTemplateString(keyTpl, itemCtx)
                        val baseKey = if (rawKey.isNotBlank()) "$keyPath[$rawKey]" else "$keyPath#$i"
                        stableKey = if (seenKeys!!.add(baseKey)) baseKey else "$baseKey#$i"
                    }
                    evalNode(templateId, itemTpl, itemCtx, stableKey, emitted)?.let { out.add(it) }
                }
            }
        }
        for (i in 0 until staticCount) {
            evalNode(templateId, node.children[i], ctx, "$keyPath/$i", emitted)?.let { out.add(it) }
        }
        return out
    }

    private fun isVisible(templateId: String, visible: CompiledVisible, ctx: DataContext): Boolean = when (visible) {
        CompiledVisible.AlwaysTrue -> true
        CompiledVisible.AlwaysFalse -> false
        is CompiledVisible.Invalid -> false
        is CompiledVisible.Expression -> exprEvaluator.evaluateBoolean(templateId, visible.raw, visible.ast, ctx)
    }

    private fun evalRichSpan(span: CompiledRichTextSpan, ctx: DataContext): EvaluatedRichSpan = EvaluatedRichSpan(
        text = evalTemplateString(span.text, ctx),
        textStyle = span.textStyle,
        color = span.color,
        strikethrough = span.strikethrough,
    )

    private fun evalAction(templateId: String, action: CompiledAction, ctx: DataContext): EvaluatedAction? {
        // Fully static actions are a pure function of the compiled artifact and this evaluator's
        // security policy: memoize the successful result on the compiled action itself.
        val static = isStaticAction(action)
        if (static) {
            val memo = action.staticEvalMemo
            if (memo != null && memo.policy === securityPolicy) {
                @Suppress("UNCHECKED_CAST")
                return memo.result as EvaluatedAction?
            }
        }
        val evaluated = evalActionUncached(templateId, action, ctx)
        if (static && evaluated != null) {
            action.staticEvalMemo = StaticEvalMemo(securityPolicy, evaluated)
        }
        return evaluated
    }

    private fun isStaticAction(action: CompiledAction): Boolean {
        val urlStatic = action.url?.isStatic != false
        val fallbackStatic = action.fallbackUrl?.isStatic != false
        val paramsStatic = action.params.values.all { it is CompiledJsonValue.Literal }
        return urlStatic && fallbackStatic && paramsStatic
    }

    private fun evalActionUncached(templateId: String, action: CompiledAction, ctx: DataContext): EvaluatedAction? {
        return when (action.type) {
            ActionSpec.TYPE_NAVIGATE -> {
                val url = action.url?.let { evalTemplateString(it, ctx) } ?: return null
                if (!securityPolicy.isNavigateUrlAllowed(url)) {
                    telemetry.onSecurityBlocked(templateId, "navigate.url", url)
                    return null
                }
                val fallback = action.fallbackUrl?.let { evalTemplateString(it, ctx) }?.takeIf {
                    if (securityPolicy.isNavigateUrlAllowed(it)) {
                        true
                    } else {
                        telemetry.onSecurityBlocked(templateId, "navigate.fallbackUrl", it)
                        false
                    }
                }
                EvaluatedAction.Navigate(url = url, fallbackUrl = fallback)
            }
            ActionSpec.TYPE_DISPATCH -> {
                val name = action.name ?: return null
                if (!securityPolicy.isDispatchAllowed(name)) {
                    telemetry.onSecurityBlocked(templateId, "dispatch.name", name)
                    return null
                }
                EvaluatedAction.Dispatch(name = name, params = evalJsonMap(action.params, ctx))
            }
            else -> null
        }
    }

    private fun evalTrack(track: CompiledTrack, ctx: DataContext): EvaluatedTrack {
        // Policy-independent: memoized with a null policy key.
        val static = track.spm.isStatic &&
            (track.eventId?.isStatic != false) &&
            track.params.values.all { it is CompiledJsonValue.Literal }
        if (static) {
            val memo = track.staticEvalMemo
            if (memo != null) {
                @Suppress("UNCHECKED_CAST")
                return memo.result as EvaluatedTrack
            }
        }
        val evaluated = EvaluatedTrack(
            spm = evalTemplateString(track.spm, ctx),
            eventId = track.eventId?.let { evalTemplateString(it, ctx) },
            params = evalJsonMap(track.params, ctx),
        )
        if (static) {
            track.staticEvalMemo = StaticEvalMemo(null, evaluated)
        }
        return evaluated
    }

    private fun evalJsonMap(entries: Map<String, CompiledJsonValue>, ctx: DataContext): JsonObject {
        if (entries.isEmpty()) return EMPTY_JSON_OBJECT
        return JsonObject(entries.mapValues { (_, v) -> evalJsonValue(v, ctx) })
    }

    private fun evalJsonValue(value: CompiledJsonValue, ctx: DataContext): JsonElement = when (value) {
        is CompiledJsonValue.Literal -> value.element
        is CompiledJsonValue.Text -> {
            val segs = value.template.segments
            if (segs.size == 1 && segs[0] is TemplateSegment.Interpolation) {
                evalInterpolationElement(segs[0] as TemplateSegment.Interpolation, ctx)
            } else {
                JsonPrimitive(evalTemplateString(value.template, ctx))
            }
        }
        is CompiledJsonValue.Obj -> evalJsonMap(value.entries, ctx)
        is CompiledJsonValue.Arr -> JsonArray(value.items.map { evalJsonValue(it, ctx) })
    }

    private fun evalTemplateString(compiled: CompiledTemplateString, ctx: DataContext): String {
        if (compiled.isStatic) return compiled.raw
        val segs = compiled.segments
        if (segs.size == 1) {
            return when (val only = segs[0]) {
                is TemplateSegment.Literal -> only.text
                is TemplateSegment.Interpolation -> evalInterpolationElement(only, ctx).asDisplayString()
            }
        }
        val sb = StringBuilder(compiled.raw.length)
        for (i in segs.indices) {
            when (val segment = segs[i]) {
                is TemplateSegment.Literal -> sb.append(segment.text)
                is TemplateSegment.Interpolation -> sb.append(evalInterpolationElement(segment, ctx).asDisplayString())
            }
        }
        return sb.toString()
    }

    private companion object {
        val EMPTY_JSON_OBJECT: JsonObject = JsonObject(emptyMap())
    }

    private fun evalInterpolationElement(
        interp: TemplateSegment.Interpolation,
        ctx: DataContext,
    ): JsonElement {
        var current: JsonElement? = ctx.resolve(interp.path)
        if (current == null || current is JsonNull) {
            if (interp.fallback != null) {
                current = JsonPrimitive(interp.fallback)
            } else {
                return JsonPrimitive("")
            }
        }
        for (pipe in interp.pipes) {
            current = pipes.apply(current, pipe)
        }
        return current ?: JsonPrimitive("")
    }
}
