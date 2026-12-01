package io.kweave.components

import io.kweave.core.schema.KweaveSchemaExporter
import io.kweave.core.theme.KweaveTheme
import java.io.File

/**
 * CLI entry point invoked by the `:kweave-components:exportKweaveSchema` Gradle task.
 * Exports the Single-Source-of-Truth JSON Schema (all 14 primitives + theme tokens + built-in semantic components).
 */
public object KweaveSchemaCli {
    @JvmStatic
    public fun main(args: Array<String>) {
        val outputPath = args.firstOrNull() ?: "build/kweave/kweave.schema.json"
        val exporter = KweaveSchemaExporter(theme = KweaveTheme.Light)
        val schemaJson = exporter.exportJsonString(
            semanticSchemas = KweaveBuiltinComponents.schemas(),
        )
        val outFile = File(outputPath)
        outFile.parentFile?.mkdirs()
        outFile.writeText(schemaJson)
        println("Exported Kweave JSON Schema -> ${outFile.absolutePath} (${schemaJson.length} chars)")
    }
}
