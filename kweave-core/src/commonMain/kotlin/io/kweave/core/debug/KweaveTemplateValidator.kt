package io.kweave.core.debug

import io.kweave.core.EvaluateResult
import io.kweave.core.KweaveEngine
import io.kweave.core.compiler.CompileResult
import io.kweave.core.contract.KweaveQuotas
import io.kweave.core.evaluator.DataContext
import io.kweave.core.evaluator.KweaveEnv
import io.kweave.core.registry.KweaveClock
import io.kweave.core.registry.KweaveComponentRenderer
import io.kweave.core.telemetry.KweaveTelemetry
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * Severity of a dry-run template validation finding.
 */
public enum class ValidationSeverity {
    ERROR,
    WARNING,
}

/**
 * Individual diagnostic emitted by [KweaveTemplateValidator].
 */
public data class ValidationIssue(
    val severity: ValidationSeverity,
    val category: String,
    val message: String,
)

/**
 * Structured dry-run validation report for CI pipelines and ops configuration platforms.
 */
public data class ValidationReport(
    val valid: Boolean,
    val templateId: String?,
    val compiledNodeCount: Int,
    val compileDurationMicros: Long,
    val evalDurationMicros: Long,
    val issues: List<ValidationIssue>,
    val treeDump: String?,
)

/**
 * Pure-KMP dry-run template linter & validator.
 *
 * Unlike static JSON Schema validation, this runs the real [KweaveEngine] compiler + evaluator
 * against mock data to catch:
 * - malformed JSON, unsupported `schemaVersion` or `minEngineVersion`
 * - payload / depth / node-count / repeat quota violations
 * - invalid `{{...}}` template interpolations or `visible` EBNF syntax errors
 * - unknown semantic components (with or without `fallback`)
 * - security policy rejections (`navigate.url`, `image.src`, `dispatch.name`)
 */
public class KweaveTemplateValidator(
    private val registeredComponentTypes: Set<String> = emptySet(),
    private val allowedSchemes: Set<String> = setOf("https"),
    private val allowedHosts: Set<String> = emptySet(),
    private val allowedImageHosts: Set<String> = emptySet(),
    private val allowedDispatchNames: Set<String> = emptySet(),
    private val failClosed: Boolean = false,
    private val quotas: KweaveQuotas = KweaveQuotas(),
    private val engineVersion: String = KweaveEngine.DEFAULT_ENGINE_VERSION,
    private val clock: KweaveClock = KweaveClock { 0L },
) {
    public fun validate(
        templateJson: String,
        mockDataJson: String = "{}",
        mockUserJson: String? = null,
    ): ValidationReport {
        val issues = mutableListOf<ValidationIssue>()
        var compileMicros = 0L
        var evalMicros = 0L

        val collector = object : KweaveTelemetry {
            override fun onTemplateCompiledMetrics(templateId: String, nodeCount: Int, durationMicros: Long, success: Boolean) {
                compileMicros = durationMicros
            }

            override fun onTemplateEvaluated(templateId: String, nodeCount: Int, durationMicros: Long, hidden: Boolean) {
                evalMicros = durationMicros
            }

            override fun onCardDegraded(templateId: String?, reason: String) {
                issues.add(ValidationIssue(ValidationSeverity.ERROR, "degraded", reason))
            }

            override fun onQuotaExceeded(templateId: String?, quotaName: String, actual: Int, limit: Int) {
                issues.add(ValidationIssue(ValidationSeverity.ERROR, "quota", "$quotaName exceeded: $actual > $limit"))
            }

            override fun onExpressionError(templateId: String, expression: String, reason: String) {
                issues.add(ValidationIssue(ValidationSeverity.ERROR, "expression", "[$expression] $reason"))
            }

            override fun onSecurityBlocked(templateId: String, category: String, target: String) {
                issues.add(ValidationIssue(ValidationSeverity.ERROR, "security", "$category blocked: $target"))
            }

            override fun onUnknownNode(templateId: String, nodeType: String, usedFallback: Boolean) {
                val severity = if (usedFallback) ValidationSeverity.WARNING else ValidationSeverity.ERROR
                issues.add(
                    ValidationIssue(
                        severity = severity,
                        category = "unknown_node",
                        message = "Unregistered component '$nodeType' (fallback=${if (usedFallback) "used" else "missing"})",
                    )
                )
            }
        }

        val builder = KweaveEngine.Builder()
            .clock(clock)
            .allowedSchemes(allowedSchemes)
            .allowedHosts(allowedHosts)
            .allowedImageHosts(allowedImageHosts)
            .allowedDispatchNames(allowedDispatchNames)
            .failClosed(failClosed)
            .quotas(quotas)
            .engineVersion(engineVersion)
            .telemetry(collector)

        for (type in registeredComponentTypes) {
            builder.registerComponent(object : KweaveComponentRenderer {
                override val type: String = type
            })
        }

        val engine = builder.build()
        val compileResult = engine.compile(templateJson)
        val compiled = when (compileResult) {
            is CompileResult.Success -> compileResult.template
            is CompileResult.Failure -> return ValidationReport(
                valid = false,
                templateId = compileResult.templateId,
                compiledNodeCount = 0,
                compileDurationMicros = compileMicros,
                evalDurationMicros = 0L,
                issues = issues.ifEmpty {
                    listOf(ValidationIssue(ValidationSeverity.ERROR, "compile", compileResult.reason))
                },
                treeDump = null,
            )
        }

        val dataJsonParser = Json {
            ignoreUnknownKeys = true
            isLenient = true
        }
        val parsedData = runCatching { dataJsonParser.parseToJsonElement(mockDataJson) }
            .getOrElse { ex ->
                issues.add(ValidationIssue(ValidationSeverity.ERROR, "data", "Invalid mock data JSON: ${ex.message}"))
                return ValidationReport(
                    valid = false,
                    templateId = compiled.templateId,
                    compiledNodeCount = compiled.compiledNodeCount,
                    compileDurationMicros = compileMicros,
                    evalDurationMicros = 0L,
                    issues = issues,
                    treeDump = null,
                )
            }
        val parsedUser = if (mockUserJson.isNullOrBlank()) {
            JsonObject(emptyMap())
        } else {
            runCatching { dataJsonParser.parseToJsonElement(mockUserJson) }.getOrElse { JsonObject(emptyMap()) }
        }
        val evalResult = engine.evaluate(
            compiled = compiled,
            context = DataContext(
                data = parsedData,
                user = parsedUser,
                env = KweaveEnv(now = clock.nowEpochMillis()),
            ),
        )

        val dump = when (evalResult) {
            is EvaluateResult.Rendered -> KweaveInspector.dumpTree(evalResult.root)
            is EvaluateResult.Hidden -> "<hidden: ${evalResult.templateId}>"
            is EvaluateResult.Degraded -> null
        }

        val hasError = issues.any { it.severity == ValidationSeverity.ERROR } || evalResult is EvaluateResult.Degraded
        return ValidationReport(
            valid = !hasError,
            templateId = compiled.templateId,
            compiledNodeCount = compiled.compiledNodeCount,
            compileDurationMicros = compileMicros,
            evalDurationMicros = evalMicros,
            issues = issues,
            treeDump = dump,
        )
    }
}
