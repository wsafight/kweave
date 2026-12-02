package io.kweave.components

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Black-box tests for the JVM CLI entry points.
 *
 * Success paths are invoked in-process; failure paths call `exitProcess` and therefore
 * must run in a forked JVM reusing the test runtime classpath.
 */
class KweaveCliTest {

    private val tempDirs = mutableListOf<File>()

    @AfterTest
    fun cleanup() {
        tempDirs.forEach { it.deleteRecursively() }
        tempDirs.clear()
    }

    private fun newTempDir(): File {
        val dir = Files.createTempDirectory("kweave-cli-test").toFile()
        tempDirs += dir
        return dir
    }

    private fun writeFile(dir: File, name: String, content: String): File {
        val file = File(dir, name)
        file.writeText(content)
        return file
    }

    private val validTemplate = """
        {
          "templateId": "cli_test_card",
          "root": {
            "type": "column",
            "children": [
              { "type": "text", "text": "{{data.title ?? 'hello'}}" }
            ]
          }
        }
    """.trimIndent()

    private val violatingTemplate = """
        {
          "templateId": "cli_bad_card",
          "root": { "type": "no_such_component_type" }
        }
    """.trimIndent()

    private data class CliRun(val exitCode: Int, val stdout: String, val stderr: String)

    /** Runs a CLI object in a forked JVM so `exitProcess` does not kill the test worker. */
    private fun runInForkedJvm(mainObject: String, args: List<String>): CliRun {
        val javaBin = File(System.getProperty("java.home"), "bin/java").absolutePath
        val classpath = System.getProperty("java.class.path")
        val command = listOf(javaBin, "-cp", classpath, mainObject) + args
        val process = ProcessBuilder(command).start()
        val stdout = process.inputStream.readBytes().toString(Charsets.UTF_8)
        val stderr = process.errorStream.readBytes().toString(Charsets.UTF_8)
        assertTrue(process.waitFor(60, TimeUnit.SECONDS), "CLI process timed out: $command")
        return CliRun(process.exitValue(), stdout, stderr)
    }

    /** Captures stdout around an in-process CLI invocation that does not call exitProcess. */
    private fun captureStdout(block: () -> Unit): String {
        val original = System.out
        val buffer = ByteArrayOutputStream()
        System.setOut(PrintStream(buffer))
        try {
            block()
        } finally {
            System.setOut(original)
        }
        return buffer.toString()
    }

    private fun exportSchemaTo(file: File) {
        KweaveSchemaCli.main(arrayOf(file.absolutePath))
    }

    /**
     * Builds a baseline carrying one extra legacy node variant that the current export no longer
     * ships — from the candidate's perspective that is a removed node type, i.e. a breaking change.
     */
    private fun makeBreakingBaseline(schemaFile: File, outFile: File) {
        val schema = Json.parseToJsonElement(schemaFile.readText()) as JsonObject
        val defs = schema.getValue("\$defs") as JsonObject
        val nodeDef = defs.getValue("KweaveNode") as JsonObject
        val oneOf = nodeDef.getValue("oneOf") as JsonArray
        assertTrue(oneOf.isNotEmpty(), "exported schema should have node variants")
        val first = oneOf.first() as JsonObject
        val firstProps = first["properties"] as? JsonObject ?: JsonObject(emptyMap())
        val legacyVariant = JsonObject(
            first + ("properties" to JsonObject(firstProps + ("type" to JsonObject(
                mapOf("const" to JsonPrimitive("legacy_removed_node"))
            ))))
        )
        val grownOneOf = JsonArray(listOf(legacyVariant) + oneOf.toList())
        val newNodeDef = JsonObject(nodeDef + ("oneOf" to grownOneOf))
        val newDefs = JsonObject(defs + ("KweaveNode" to newNodeDef))
        val newSchema = JsonObject(schema + ("\$defs" to newDefs))
        outFile.writeText(newSchema.toString())
    }

    // ---------- KweaveSchemaCli ----------

    @Test
    fun schemaCliWritesValidJsonSchemaToGivenPath() {
        val dir = newTempDir()
        val outFile = File(dir, "schema.json")
        val output = captureStdout { exportSchemaTo(outFile) }

        assertTrue(outFile.isFile)
        assertTrue(output.contains("Exported Kweave JSON Schema"))
        val parsed = Json.parseToJsonElement(outFile.readText()) as JsonObject
        assertNotNull(parsed["\$defs"], "schema must contain a \$defs section")
    }

    @Test
    fun schemaCliCreatesMissingParentDirectories() {
        val dir = newTempDir()
        val nested = File(dir, "a/b/c/schema.json")
        assertTrue(!nested.parentFile.exists())
        exportSchemaTo(nested)
        assertTrue(nested.isFile)
    }

    @Test
    fun schemaCliExportContainsAllPrimitiveAndBuiltinTypes() {
        val dir = newTempDir()
        val outFile = File(dir, "schema.json")
        exportSchemaTo(outFile)
        val content = outFile.readText()
        for (primitive in listOf("text", "image", "button", "column", "row", "richText")) {
            assertTrue(content.contains("\"$primitive\""), "schema should mention primitive '$primitive'")
        }
        for (builtin in listOf("coupon", "countdown", "banner", "collapsible", "skeleton")) {
            assertTrue(content.contains(builtin), "schema should mention builtin '$builtin'")
        }
    }

    // ---------- KweaveSchemaDiffCli ----------

    @Test
    fun schemaDiffPassesWhenBaselineMatchesCurrentExport() {
        val dir = newTempDir()
        val baseline = File(dir, "baseline.json")
        exportSchemaTo(baseline)

        val output = captureStdout { KweaveSchemaDiffCli.main(arrayOf(baseline.absolutePath)) }
        assertTrue(output.contains("compatibility check PASSED"), "unexpected output: $output")
    }

    @Test
    fun schemaDiffExitsOneWhenBaselineContainsRemovedNodeType() {
        val dir = newTempDir()
        val current = File(dir, "current.json")
        exportSchemaTo(current)
        val breakingBaseline = File(dir, "breaking-baseline.json")
        // Baseline carries MORE node types than the candidate → candidate removed one → breaking.
        makeBreakingBaseline(current, breakingBaseline)

        val run = runInForkedJvm(
            "io.kweave.components.KweaveSchemaDiffCli",
            listOf(breakingBaseline.absolutePath),
        )
        assertEquals(1, run.exitCode, "stdout: ${run.stdout} stderr: ${run.stderr}")
        assertTrue(run.stderr.contains("breaking changes"))
        assertTrue(run.stderr.contains("Removed existing node type"))
    }

    @Test
    fun schemaDiffExitsTwoWhenBaselineFileMissing() {
        val run = runInForkedJvm(
            "io.kweave.components.KweaveSchemaDiffCli",
            listOf(File(newTempDir(), "does-not-exist.json").absolutePath),
        )
        assertEquals(2, run.exitCode)
        assertTrue(run.stderr.contains("Baseline schema file not found"))
    }

    @Test
    fun schemaDiffExitsTwoWhenNoArgsGiven() {
        val run = runInForkedJvm("io.kweave.components.KweaveSchemaDiffCli", emptyList())
        assertEquals(2, run.exitCode)
        assertTrue(run.stderr.contains("Usage:"))
    }

    // ---------- KweaveValidateCli ----------

    @Test
    fun validateCliPassesValidTemplateInProcess() {
        val dir = newTempDir()
        val template = writeFile(dir, "template.json", validTemplate)
        val output = captureStdout { KweaveValidateCli.main(arrayOf("--template", template.absolutePath)) }
        assertTrue(output.contains("Validation PASSED."), "unexpected output: $output")
        assertTrue(output.contains("cli_test_card"))
    }

    @Test
    fun validateCliPassesValidTemplateWithDataAndUser() {
        val dir = newTempDir()
        val template = writeFile(dir, "template.json", validTemplate)
        val data = writeFile(dir, "data.json", """{"title": "hello data"}""")
        val user = writeFile(dir, "user.json", """{"vip": true}""")
        val output = captureStdout {
            KweaveValidateCli.main(
                arrayOf(
                    "--template", template.absolutePath,
                    "--data", data.absolutePath,
                    "--user", user.absolutePath,
                )
            )
        }
        assertTrue(output.contains("Validation PASSED."), "unexpected output: $output")
        assertTrue(output.contains("hello data"), "evaluated tree dump should contain interpolated data: $output")
    }

    @Test
    fun validateCliAcceptsPositionalTemplateArg() {
        val dir = newTempDir()
        val template = writeFile(dir, "template.json", validTemplate)
        val output = captureStdout { KweaveValidateCli.main(arrayOf(template.absolutePath)) }
        assertTrue(output.contains("Validation PASSED."), "unexpected output: $output")
    }

    @Test
    fun validateCliExitsTwoWhenNoArgsGiven() {
        val run = runInForkedJvm("io.kweave.components.KweaveValidateCli", emptyList())
        assertEquals(2, run.exitCode)
        assertTrue(run.stderr.contains("Usage:"))
    }

    @Test
    fun validateCliExitsTwoWhenTemplateFileMissing() {
        val run = runInForkedJvm(
            "io.kweave.components.KweaveValidateCli",
            listOf("--template", File(newTempDir(), "missing.json").absolutePath),
        )
        assertEquals(2, run.exitCode)
        assertTrue(run.stderr.contains("Template file not found"))
    }

    @Test
    fun validateCliExitsOneForMalformedTemplateJson() {
        val dir = newTempDir()
        val template = writeFile(dir, "bad.json", "{ this is not json")
        val run = runInForkedJvm("io.kweave.components.KweaveValidateCli", listOf("--template", template.absolutePath))
        assertEquals(1, run.exitCode, "stdout: ${run.stdout} stderr: ${run.stderr}")
        assertTrue(run.stderr.contains("Validation FAILED"))
    }

    @Test
    fun validateCliExitsOneForUnknownComponentWithoutFallback() {
        val dir = newTempDir()
        val template = writeFile(dir, "violating.json", violatingTemplate)
        val run = runInForkedJvm("io.kweave.components.KweaveValidateCli", listOf("--template", template.absolutePath))
        assertEquals(1, run.exitCode, "stdout: ${run.stdout} stderr: ${run.stderr}")
        assertTrue(run.stdout.contains("no_such_component_type"), "violation should be reported: ${run.stdout}")
    }

    @Test
    fun validateCliExitsOneForInvalidMockDataJson() {
        val dir = newTempDir()
        val template = writeFile(dir, "template.json", validTemplate)
        val data = writeFile(dir, "data.json", "{broken json")
        val run = runInForkedJvm(
            "io.kweave.components.KweaveValidateCli",
            listOf("--template", template.absolutePath, "--data", data.absolutePath),
        )
        assertEquals(1, run.exitCode, "stdout: ${run.stdout} stderr: ${run.stderr}")
        assertTrue(run.stdout.contains("Invalid mock data JSON"), "unexpected stdout: ${run.stdout}")
    }
}
