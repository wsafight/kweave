package io.kweave.core.compiler

import io.kweave.core.EvaluateResult
import io.kweave.core.KweaveEngine
import io.kweave.core.contract.KweaveQuotas
import io.kweave.core.evaluator.EvaluatedNode
import io.kweave.core.telemetry.KweaveTelemetry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CompilerErrorPathsTest {

    private class RecordingTelemetry : KweaveTelemetry {
        val cacheHits = mutableListOf<Boolean>()
        val exprErrors = mutableListOf<String>()
        val quotaEvents = mutableListOf<String>()
        val compiledResults = mutableListOf<Boolean>()

        override fun onCacheLookup(templateId: String, templateHash: String, hit: Boolean) {
            cacheHits.add(hit)
        }

        override fun onTemplateCompiled(templateId: String, nodeCount: Int, success: Boolean, reason: String?) {
            compiledResults.add(success)
        }

        override fun onExpressionError(templateId: String, expression: String, reason: String) {
            exprErrors.add(expression)
        }

        override fun onQuotaExceeded(templateId: String?, quotaName: String, actual: Int, limit: Int) {
            quotaEvents.add(quotaName)
        }
    }

    private fun compiler(
        quotas: KweaveQuotas = KweaveQuotas(),
        telemetry: KweaveTelemetry = io.kweave.core.telemetry.NoOpKweaveTelemetry,
        engineVersion: String = KweaveEngine.DEFAULT_ENGINE_VERSION,
    ) = KweaveCompiler(quotas = quotas, telemetry = telemetry, engineVersion = engineVersion)

    private fun textTemplate(id: String = "t", extraRootFields: String = "", extraTopFields: String = ""): String {
        val topExtra = if (extraTopFields.isEmpty()) "" else "$extraTopFields,"
        val rootExtra = if (extraRootFields.isEmpty()) "" else ",$extraRootFields"
        return """{$topExtra"templateId":"$id","root":{"type":"text","text":"hi"$rootExtra}}"""
    }

    // ---------- compile() failure modes ----------

    @Test
    fun malformedJsonFailsWithReason() {
        val result = compiler().compile("{not json")
        val failure = assertIs<CompileResult.Failure>(result)
        assertTrue(failure.reason.startsWith("Invalid template JSON"))
    }

    @Test
    fun jsonArrayRootFails() {
        val result = compiler().compile("""[1,2,3]""")
        assertIs<CompileResult.Failure>(result)
    }

    @Test
    fun jsonScalarRootFails() {
        assertIs<CompileResult.Failure>(compiler().compile("""42"""))
        assertIs<CompileResult.Failure>(compiler().compile("\"just a string\""))
    }

    @Test
    fun missingRootFieldFails() {
        assertIs<CompileResult.Failure>(compiler().compile("""{"templateId":"t"}"""))
    }

    @Test
    fun missingTemplateIdFails() {
        assertIs<CompileResult.Failure>(compiler().compile("""{"root":{"type":"text","text":"hi"}}"""))
    }

    @Test
    fun rootAsNonObjectDegradesToUnknownSemanticNode() {
        // Fault-tolerant contract: non-object node JSON degrades into SemanticNode("unknown"), compile still succeeds
        val asString = assertIs<CompileResult.Success>(compiler().compile("""{"templateId":"t","root":"text"}"""))
        val raw = assertIs<io.kweave.core.contract.SemanticNode>(asString.template.root.raw)
        assertEquals("unknown", raw.type)
        assertIs<CompileResult.Success>(compiler().compile("""{"templateId":"t","root":[]}"""))
    }

    @Test
    fun trailingCommaRejectedInStrictMode() {
        assertIs<CompileResult.Failure>(
            compiler().compile("""{"templateId":"t","root":{"type":"text","text":"hi",}}""")
        )
    }

    @Test
    fun unknownTopLevelFieldsAreIgnored() {
        val result = compiler().compile(textTemplate(extraTopFields = """"futureField":{"x":1},"another":[1,2]"""))
        assertIs<CompileResult.Success>(result)
    }

    @Test
    fun unknownNodeFieldsAreIgnored() {
        val result = compiler().compile(textTemplate(extraRootFields = """"futureProp":123"""))
        assertIs<CompileResult.Success>(result)
    }

    @Test
    fun futureSchemaVersionFailsButCurrentAndOlderPass() {
        assertIs<CompileResult.Failure>(
            compiler().compile("""{"schemaVersion":2,"templateId":"t","root":{"type":"text","text":"hi"}}""")
        )
        assertIs<CompileResult.Success>(
            compiler().compile("""{"schemaVersion":1,"templateId":"t","root":{"type":"text","text":"hi"}}""")
        )
        assertIs<CompileResult.Success>(
            compiler().compile("""{"schemaVersion":0,"templateId":"t","root":{"type":"text","text":"hi"}}""")
        )
    }

    // ---------- minEngineVersion gate ----------

    @Test
    fun newerMinEngineVersionFailsWithReason() {
        val result = compiler(engineVersion = "0.1.0").compile(
            """{"templateId":"t","minEngineVersion":"0.2.0","root":{"type":"text","text":"hi"}}"""
        )
        val failure = assertIs<CompileResult.Failure>(result)
        assertTrue("minEngineVersion" in failure.reason)
        assertEquals("t", failure.templateId)
    }

    @Test
    fun equalOrOlderMinEngineVersionPasses() {
        assertIs<CompileResult.Success>(
            compiler(engineVersion = "1.0.0").compile(
                """{"templateId":"t","minEngineVersion":"1.0.0","root":{"type":"text","text":"hi"}}"""
            )
        )
        assertIs<CompileResult.Success>(
            compiler(engineVersion = "1.0.0").compile(
                """{"templateId":"t","minEngineVersion":"0.9.9","root":{"type":"text","text":"hi"}}"""
            )
        )
    }

    @Test
    fun invalidMinEngineVersionFailsClosed() {
        assertIs<CompileResult.Failure>(
            compiler(engineVersion = "1.0.0").compile(
                """{"templateId":"t","minEngineVersion":"banana","root":{"type":"text","text":"hi"}}"""
            )
        )
    }

    @Test
    fun semVerComparisonHandlesSuffixesAndPadding() {
        assertTrue(KweaveCompiler.isVersionAtLeast("1.2.3-SNAPSHOT", "1.2.3"))
        assertTrue(KweaveCompiler.isVersionAtLeast("1.2.3+build5", "1.2.3"))
        assertTrue(KweaveCompiler.isVersionAtLeast("2.0", "1.9.9"))
        assertTrue(KweaveCompiler.isVersionAtLeast("1.10.0", "1.9.9"))
        assertFalse(KweaveCompiler.isVersionAtLeast("1.2.3", "1.2.4"))
        assertFalse(KweaveCompiler.isVersionAtLeast("1.2.3", ""))
    }

    // ---------- Quota boundaries ----------

    @Test
    fun payloadByteBoundaryCountsUtf8MultibyteCharacters() {
        // Root text of '中' is 3 UTF-8 bytes per char; exceed limit with few visible chars
        val quotas = KweaveQuotas(maxPayloadBytes = 128)
        val bigText = "中".repeat(100) // 300 bytes alone
        val tpl = """{"templateId":"t","root":{"type":"text","text":"$bigText"}}"""
        assertIs<CompileResult.Failure>(compiler(quotas).compile(tpl))
    }

    @Test
    fun maxTreeDepthBoundaryExactPassesOneOverFails() {
        val quotas = KweaveQuotas(maxTreeDepth = 2)
        val c = compiler(quotas)
        // depth 1 = column, depth 2 = text child — passes
        assertIs<CompileResult.Success>(
            c.compile("""{"templateId":"t","root":{"type":"column","children":[{"type":"text","text":"x"}]}}""")
        )
        // depth 3 — fails
        assertIs<CompileResult.Failure>(
            c.compile("""{"templateId":"t","root":{"type":"column","children":[{"type":"column","children":[{"type":"text","text":"x"}]}]}}""")
        )
    }

    @Test
    fun maxNodeCountBoundaryExactPassesOneOverFails() {
        val quotas = KweaveQuotas(maxNodeCount = 3)
        val c = compiler(quotas)
        val child = """{"type":"text","text":"x"}"""
        // root + 2 children = 3 nodes exactly
        assertIs<CompileResult.Success>(
            c.compile("""{"templateId":"t","root":{"type":"column","children":[$child,$child]}}""")
        )
        // root + 3 children = 4 nodes — fails
        assertIs<CompileResult.Failure>(
            c.compile("""{"templateId":"t","root":{"type":"column","children":[$child,$child,$child]}}""")
        )
    }

    @Test
    fun maxNodeCountIncludesFallbackAndItemTemplateNodes() {
        val quotas = KweaveQuotas(maxNodeCount = 2)
        val c = compiler(quotas)
        // root (1) + fallback (1) = 2 — passes
        assertIs<CompileResult.Success>(
            c.compile("""{"templateId":"t","root":{"type":"customX","fallback":{"type":"text","text":"f"}}}""")
        )
        // root (1) + itemTemplate (1) + fallback (1) = 3 — fails
        assertIs<CompileResult.Failure>(
            c.compile("""{"templateId":"t","root":{"type":"column","repeat":{"for":"{{data.x}}","key":"k"},"itemTemplate":{"type":"text","text":"i"},"fallback":{"type":"text","text":"f"}}}""")
        )
    }

    @Test
    fun maxRepeatCountClampsSpecMaxCount() {
        val quotas = KweaveQuotas(maxRepeatCount = 5)
        val compiled = assertIs<CompileResult.Success>(
            compiler(quotas).compile(
                """{"templateId":"t","root":{"type":"column","repeat":{"for":"{{data.x}}","key":"k","maxCount":999},"itemTemplate":{"type":"text","text":"i"}}}"""
            )
        )
        assertEquals(5, compiled.template.root.repeat?.maxCount)

        val negative = assertIs<CompileResult.Success>(
            compiler(quotas).compile(
                """{"templateId":"t","root":{"type":"column","repeat":{"for":"{{data.x}}","key":"k","maxCount":-3},"itemTemplate":{"type":"text","text":"i"}}}"""
            )
        )
        assertEquals(0, negative.template.root.repeat?.maxCount)
    }

    // ---------- Invalid visible / repeat degrade without failing compile ----------

    @Test
    fun invalidVisibleExpressionCompilesToInvalidButSucceeds() {
        val telemetry = RecordingTelemetry()
        val result = compiler(telemetry = telemetry).compile(
            """{"templateId":"t","root":{"type":"text","text":"hi","visible":"{{data.a + 1}}"}}"""
        )
        assertIs<CompileResult.Success>(result)
        assertIs<CompiledVisible.Invalid>(result.template.root.visible)
        assertTrue(telemetry.exprErrors.isNotEmpty())
    }

    @Test
    fun invalidRepeatForPathDropsRepeatButCompiles() {
        val telemetry = RecordingTelemetry()
        val result = compiler(telemetry = telemetry).compile(
            """{"templateId":"t","root":{"type":"column","repeat":{"for":"{{bad path!!}}","key":"k"},"itemTemplate":{"type":"text","text":"i"}}}"""
        )
        assertIs<CompileResult.Success>(result)
        assertEquals(null, result.template.root.repeat)
        assertTrue(telemetry.exprErrors.any { it.contains("bad path") })
    }

    // ---------- Static fragment (ref) expansion ----------

    @Test
    fun refNodesExpandDefsAtSameDepth() {
        val tpl = """
            {
              "templateId": "t",
              "defs": {
                "header": { "type": "text", "text": "expanded" }
              },
              "root": {
                "type": "column",
                "children": [
                  { "type": "ref", "name": "header" }
                ]
              }
            }
        """.trimIndent()
        val compiled = assertIs<CompileResult.Success>(compiler().compile(tpl))
        val expanded = compiled.template.root.children.single()
        assertIs<io.kweave.core.contract.TextNode>(expanded.raw)
    }

    @Test
    fun cyclicRefsFailCompilation() {
        val tpl = """
            {
              "templateId": "t",
              "defs": {
                "a": { "type": "ref", "name": "b" },
                "b": { "type": "ref", "name": "a" }
              },
              "root": { "type": "ref", "name": "a" }
            }
        """.trimIndent()
        val result = compiler().compile(tpl)
        val failure = assertIs<CompileResult.Failure>(result)
        assertTrue("Cyclic" in failure.reason)
    }

    @Test
    fun missingRefTargetCompilesAsPlainSemanticNode() {
        val tpl = """
            {
              "templateId": "t",
              "root": { "type": "ref", "name": "doesNotExist" }
            }
        """.trimIndent()
        val compiled = assertIs<CompileResult.Success>(compiler().compile(tpl))
        assertIs<io.kweave.core.contract.SemanticNode>(compiled.template.root.raw)
    }

    // ---------- Engine-level caching ----------

    @Test
    fun cacheHitOnSameIdAndHashMissOnDifferentHash() {
        val telemetry = RecordingTelemetry()
        val engine = KweaveEngine.Builder().telemetry(telemetry).build()
        val tpl = textTemplate(id = "cache_t")

        engine.compile(tpl, templateId = "cache_t", templateHash = "h1")
        engine.compile(tpl, templateId = "cache_t", templateHash = "h1")
        engine.compile(tpl, templateId = "cache_t", templateHash = "h2")

        assertEquals(listOf(false, true, false), telemetry.cacheHits)
    }

    @Test
    fun failedCompilesAreNotCached() {
        val telemetry = RecordingTelemetry()
        val engine = KweaveEngine.Builder().telemetry(telemetry).build()
        val bad = "{not json"

        assertIs<CompileResult.Failure>(engine.compile(bad, templateId = "bad", templateHash = "h1"))
        assertIs<CompileResult.Failure>(engine.compile(bad, templateId = "bad", templateHash = "h1"))
        assertEquals(listOf(false, false), telemetry.cacheHits)
    }

    @Test
    fun contentHashKeyingDependsOnJsonContent() {
        val telemetry = RecordingTelemetry()
        val engine = KweaveEngine.Builder().telemetry(telemetry).build()
        val tpl = textTemplate(id = "content_t")

        // No explicit id/hash: keyed by content hash
        engine.compile(tpl)
        engine.compile(tpl)
        engine.compile(tpl.replace("hi", "hey"))

        assertEquals(listOf(false, true, false), telemetry.cacheHits)
    }

    @Test
    fun clearCacheEvictsEverything() {
        val engine = KweaveEngine.Builder().build()
        engine.compile(textTemplate(id = "evict_me"), templateId = "evict_me", templateHash = "h")
        assertEquals(1, engine.cacheSize())
        engine.clearCache()
        assertEquals(0, engine.cacheSize())
    }

    @Test
    fun precompileCountsOnlySuccessfulCompiles() {
        val engine = KweaveEngine.Builder().build()
        val count = engine.precompile(
            listOf(
                textTemplate(id = "ok1"),
                "{broken",
                textTemplate(id = "ok2"),
            )
        )
        assertEquals(2, count)
    }

    @Test
    fun repeatedEvaluationOfSameCompiledTemplateIsConsistent() {
        val engine = KweaveEngine.Builder().build()
        val tpl = textTemplate(id = "consistency")
        val first = assertIs<EvaluateResult.Rendered>(engine.evaluate(tpl, """{}""", templateId = "consistency", templateHash = "h"))
        val second = assertIs<EvaluateResult.Rendered>(engine.evaluate(tpl, """{}""", templateId = "consistency", templateHash = "h"))
        assertEquals(
            assertIs<EvaluatedNode.Text>(first.root).text,
            assertIs<EvaluatedNode.Text>(second.root).text,
        )
    }

    @Test
    fun invalidDataJsonDegradesBeforeCompile() {
        val engine = KweaveEngine.Builder().build()
        val result = engine.evaluate(textTemplate(id = "t"), "{broken data")
        val degraded = assertIs<EvaluateResult.Degraded>(result)
        assertTrue("Invalid data JSON" in degraded.reason)
    }
}
