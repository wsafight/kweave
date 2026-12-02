package io.kweave.core.evaluator

import io.kweave.core.compiler.CompareOp
import io.kweave.core.compiler.ExprNode
import io.kweave.core.telemetry.KweaveTelemetry
import io.kweave.core.telemetry.NoOpKweaveTelemetry
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/**
 * Step-bounded, non-Turing-complete boolean expression evaluator.
 * Any type error or step-quota violation safely evaluates to `false` (hides the node)
 * and reports asynchronously via [KweaveTelemetry].
 */
public class ExpressionEvaluator(
    private val maxSteps: Int = 64,
    private val telemetry: KweaveTelemetry = NoOpKweaveTelemetry,
) {
    private class StepLimitExceeded : RuntimeException()

    // Step budget kept as a mutable field instead of a closure-captured `var` so each
    // evaluateBoolean call avoids the Ref-wrapper allocation. The engine is single-thread-confined,
    // so plain field mutation is safe here.
    private var steps: Int = 0

    public fun evaluateBoolean(
        templateId: String,
        rawExpression: String,
        ast: ExprNode,
        context: DataContext,
    ): Boolean {
        steps = 0
        return try {
            isTruthy(evalValue(ast, context))
        } catch (_: StepLimitExceeded) {
            telemetry.onQuotaExceeded(templateId, "maxExpressionEvalSteps", steps, maxSteps)
            telemetry.onExpressionError(templateId, rawExpression, "Evaluation exceeded maxSteps ($maxSteps)")
            false
        } catch (ex: Exception) {
            telemetry.onExpressionError(templateId, rawExpression, ex.message ?: "Expression evaluation error")
            false
        }
    }

    private fun tick() {
        steps++
        if (steps > maxSteps) throw StepLimitExceeded()
    }

    private fun evalValue(node: ExprNode, context: DataContext): Any? {
        tick()
        return when (node) {
            is ExprNode.BoolLiteral -> node.value
            is ExprNode.NumberLiteral -> node.value
            is ExprNode.StringLiteral -> node.value
            ExprNode.NullLiteral -> null
            is ExprNode.PathRef -> unwrapJson(context.resolve(node.path))
            is ExprNode.Not -> !isTruthy(evalValue(node.operand, context))
            is ExprNode.And -> isTruthy(evalValue(node.left, context)) && isTruthy(evalValue(node.right, context))
            is ExprNode.Or -> isTruthy(evalValue(node.left, context)) || isTruthy(evalValue(node.right, context))
            is ExprNode.Compare -> compare(evalValue(node.left, context), node.op, evalValue(node.right, context))
        }
    }

    private fun unwrapJson(element: JsonElement?): Any? = when (element) {
        null, is JsonNull -> null
        is JsonPrimitive -> when {
            element.isString -> element.content
            element.booleanOrNull != null -> element.booleanOrNull
            element.doubleOrNull != null -> element.doubleOrNull
            else -> element.content
        }
        is JsonArray -> element
        is JsonObject -> element
    }

    private fun isTruthy(value: Any?): Boolean = when (value) {
        null -> false
        is Boolean -> value
        is Number -> value.toDouble() != 0.0 && !value.toDouble().isNaN()
        is String -> value.isNotEmpty()
        is JsonArray -> value.isNotEmpty()
        is JsonObject -> value.isNotEmpty()
        else -> true
    }

    private fun compare(left: Any?, op: CompareOp, right: Any?): Boolean = when (op) {
        CompareOp.EQ -> equalsValue(left, right)
        CompareOp.NEQ -> !equalsValue(left, right)
        CompareOp.GT -> compareOrder(left, right)?.let { it > 0 } ?: false
        CompareOp.GTE -> compareOrder(left, right)?.let { it >= 0 } ?: false
        CompareOp.LT -> compareOrder(left, right)?.let { it < 0 } ?: false
        CompareOp.LTE -> compareOrder(left, right)?.let { it <= 0 } ?: false
    }

    private fun equalsValue(left: Any?, right: Any?): Boolean {
        if (left == null && right == null) return true
        if (left == null || right == null) return false
        if (left is Number && right is Number) {
            return left.toDouble() == right.toDouble()
        }
        return left == right
    }

    private fun compareOrder(left: Any?, right: Any?): Int? {
        if (left is Number && right is Number) {
            return left.toDouble().compareTo(right.toDouble())
        }
        if (left is String && right is String) {
            return left.compareTo(right)
        }
        return null
    }
}
