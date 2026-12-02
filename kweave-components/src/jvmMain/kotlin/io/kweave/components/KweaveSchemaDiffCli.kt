package io.kweave.components

import io.kweave.core.schema.KweaveSchemaCompatibilityChecker
import io.kweave.core.schema.KweaveSchemaExporter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.File
import kotlin.system.exitProcess

/**
 * CLI entrypoint comparing a baseline JSON Schema file against the freshly exported candidate schema.
 * Exits with non-zero status if any backward-incompatible breaking change is detected.
 */
public object KweaveSchemaDiffCli {
    @JvmStatic
    public fun main(args: Array<String>) {
        if (args.isEmpty()) {
            System.err.println("Usage: KweaveSchemaDiffCli <baseline-schema.json>")
            exitProcess(2)
        }
        val baselineFile = File(args[0])
        if (!baselineFile.exists()) {
            System.err.println("Baseline schema file not found: ${baselineFile.absolutePath}")
            exitProcess(2)
        }
        val baseline = Json.parseToJsonElement(baselineFile.readText()) as JsonObject
        val candidate = KweaveSchemaExporter().exportJsonObject(
            semanticSchemas = KweaveBuiltinComponents.schemas(),
        )
        val breaking = KweaveSchemaCompatibilityChecker.check(baseline, candidate)
        if (breaking.isEmpty()) {
            println("Kweave Schema compatibility check PASSED (0 breaking changes against ${baselineFile.name}).")
        } else {
            System.err.println("Kweave Schema compatibility check FAILED (${breaking.size} breaking changes):")
            for (issue in breaking) {
                System.err.println("  - [${issue.path}] ${issue.message}")
            }
            exitProcess(1)
        }
    }
}
