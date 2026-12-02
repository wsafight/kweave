package io.kweave.core.debug

import io.kweave.core.EvaluateResult
import io.kweave.core.evaluator.EvaluatedNode

/**
 * Pure-KMP diagnostic snapshot for Debug Inspector overlays and golden tests.
 */
public data class KweaveInspectionSnapshot(
    val templateId: String?,
    val status: String,
    val nodeCount: Int,
    val treeDump: String,
    val reason: String? = null,
)

/**
 * Formats an [EvaluateResult] or [EvaluatedNode] into a human-readable tree dump
 * for Debug Inspector overlays, CLI previews, and Golden Tests.
 */
public object KweaveInspector {

    public fun inspect(result: EvaluateResult): KweaveInspectionSnapshot = when (result) {
        is EvaluateResult.Rendered -> {
            val count = countNodes(result.root)
            KweaveInspectionSnapshot(
                templateId = result.templateId,
                status = "RENDERED",
                nodeCount = count,
                treeDump = dumpTree(result.root),
            )
        }
        is EvaluateResult.Hidden -> KweaveInspectionSnapshot(
            templateId = result.templateId,
            status = "HIDDEN",
            nodeCount = 0,
            treeDump = "<hidden>",
        )
        is EvaluateResult.Degraded -> KweaveInspectionSnapshot(
            templateId = result.templateId,
            status = "DEGRADED",
            nodeCount = 0,
            treeDump = "<degraded: ${result.reason}>",
            reason = result.reason,
        )
    }

    public fun dumpTree(root: EvaluatedNode): String {
        val sb = StringBuilder()
        fun walk(node: EvaluatedNode, indent: Int) {
            repeat(indent) { sb.append("  ") }
            sb.append(node.type).append(" [key=").append(node.key).append("]")
            when (node) {
                is EvaluatedNode.Text -> sb.append(" text=\"").append(node.text).append("\"")
                is EvaluatedNode.Button -> sb.append(" text=\"").append(node.text).append("\"")
                is EvaluatedNode.Badge -> sb.append(" text=\"").append(node.text).append("\"")
                is EvaluatedNode.Image -> sb.append(" src=\"").append(node.src).append("\"")
                is EvaluatedNode.Progress -> sb.append(" value=").append(node.value)
                is EvaluatedNode.RichText -> sb.append(" spans=").append(node.spans.size)
                is EvaluatedNode.Semantic -> sb.append(" props=").append(node.props)
                else -> Unit
            }
            node.action?.let { sb.append(" action=").append(it) }
            node.track?.let { sb.append(" spm=").append(it.spm) }
            sb.append('\n')

            val children = when (node) {
                is EvaluatedNode.Column -> node.children
                is EvaluatedNode.Row -> node.children
                is EvaluatedNode.Stack -> node.children
                is EvaluatedNode.ScrollRow -> node.children
                is EvaluatedNode.Carousel -> node.children
                is EvaluatedNode.Grid -> node.children
                else -> emptyList()
            }
            for (child in children) {
                walk(child, indent + 1)
            }
            if (node is EvaluatedNode.Semantic) {
                for (slotNode in node.slots.values) {
                    walk(slotNode, indent + 1)
                }
            }
        }
        walk(root, 0)
        return sb.toString().trimEnd()
    }

    public fun countNodes(node: EvaluatedNode): Int {
        val children = when (node) {
            is EvaluatedNode.Column -> node.children
            is EvaluatedNode.Row -> node.children
            is EvaluatedNode.Stack -> node.children
            is EvaluatedNode.ScrollRow -> node.children
            is EvaluatedNode.Carousel -> node.children
            is EvaluatedNode.Grid -> node.children
            else -> emptyList()
        }
        var total = 1
        for (child in children) total += countNodes(child)
        if (node is EvaluatedNode.Semantic) {
            for ((_, slotNode) in node.slots) total += countNodes(slotNode)
        }
        return total
    }
}
