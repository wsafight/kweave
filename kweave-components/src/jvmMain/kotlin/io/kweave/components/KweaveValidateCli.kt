package io.kweave.components

import io.kweave.core.debug.KweaveTemplateValidator
import io.kweave.core.debug.ValidationSeverity
import java.io.File
import kotlin.system.exitProcess

/**
 * Dry-run template validator CLI for CI pipelines and ops configuration platforms.
 *
 * Usage:
 * `validateKweaveTemplate --template <path/to/template.json> [--data <path/to/mock_data.json>] [--user <path/to/mock_user.json>]`
 */
public object KweaveValidateCli {
    @JvmStatic
    public fun main(args: Array<String>) {
        var templatePath: String? = null
        var dataPath: String? = null
        var userPath: String? = null

        var i = 0
        while (i < args.size) {
            when (args[i]) {
                "--template", "-t" -> if (i + 1 < args.size) templatePath = args[++i]
                "--data", "-d" -> if (i + 1 < args.size) dataPath = args[++i]
                "--user", "-u" -> if (i + 1 < args.size) userPath = args[++i]
                else -> if (templatePath == null) templatePath = args[i]
            }
            i++
        }

        if (templatePath.isNullOrBlank()) {
            System.err.println("Usage: KweaveValidateCli --template <template.json> [--data <data.json>] [--user <user.json>]")
            exitProcess(2)
        }

        val templateFile = File(templatePath)
        if (!templateFile.isFile) {
            System.err.println("Template file not found: ${templateFile.absolutePath}")
            exitProcess(2)
        }

        val templateJson = templateFile.readText()
        val dataJson = dataPath?.let { File(it).readText() } ?: "{}"
        val userJson = userPath?.let { File(it).readText() }

        val validator = KweaveTemplateValidator(
            registeredComponentTypes = KweaveBuiltinComponents.schemas().map { it.type }.toSet(),
            clock = { System.currentTimeMillis() },
        )
        val report = validator.validate(
            templateJson = templateJson,
            mockDataJson = dataJson,
            mockUserJson = userJson,
        )

        println("Template: ${report.templateId ?: "<unknown>"}")
        println("Nodes: ${report.compiledNodeCount} | Compile: ${report.compileDurationMicros}us | Eval: ${report.evalDurationMicros}us")
        for (issue in report.issues) {
            val tag = if (issue.severity == ValidationSeverity.ERROR) "ERROR" else "WARN "
            println("  [$tag] (${issue.category}) ${issue.message}")
        }
        if (report.treeDump != null) {
            println("--- Evaluated Tree ---")
            println(report.treeDump)
        }

        if (!report.valid) {
            System.err.println("Validation FAILED with ${report.issues.count { it.severity == ValidationSeverity.ERROR }} error(s).")
            exitProcess(1)
        }
        println("Validation PASSED.")
    }
}
