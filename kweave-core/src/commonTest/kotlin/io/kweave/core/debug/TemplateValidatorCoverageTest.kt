package io.kweave.core.debug

import io.kweave.core.contract.KweaveQuotas
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TemplateValidatorCoverageTest {

    private fun simpleTemplate(
        templateId: String = "demo_card",
        rootChildren: String = """{ "type": "text", "text": "Hello {{data.name ?? 'world'}}" }""",
    ): String = """
        {
          "schemaVersion": 1,
          "templateId": "$templateId",
          "root": {
            "type": "column",
            "children": [ $rootChildren ]
          }
        }
    """.trimIndent()

    private fun errorCategories(report: ValidationReport): List<String> =
        report.issues.filter { it.severity == ValidationSeverity.ERROR }.map { it.category }

    // ---------- happy path ----------

    @Test
    fun validTemplatePassesWithTreeDumpAndNodeCount() {
        val report = KweaveTemplateValidator().validate(simpleTemplate(), """{"name": "Kweave"}""")

        assertTrue(report.valid)
        assertEquals("demo_card", report.templateId)
        assertTrue(report.compiledNodeCount > 0)
        assertTrue(report.issues.isEmpty())
        val dump = assertNotNull(report.treeDump)
        assertTrue("Hello Kweave" in dump)
    }

    @Test
    fun registeredComponentTypeDoesNotReportUnknownNode() {
        val template = simpleTemplate(
            rootChildren = """{ "type": "coupon", "amount": "{{data.amount}}" }"""
        )
        val report = KweaveTemplateValidator(registeredComponentTypes = setOf("coupon"))
            .validate(template, """{"amount": "15"}""")

        assertTrue(report.valid)
        assertTrue(report.issues.none { it.category == "unknown_node" })
    }

    @Test
    fun hiddenRootYieldsHiddenMarkerDumpButStaysValid() {
        val template = """
            {
              "templateId": "hidden_card",
              "root": {
                "type": "column",
                "visible": "{{false}}",
                "children": [{ "type": "text", "text": "never" }]
              }
            }
        """.trimIndent()

        val report = KweaveTemplateValidator().validate(template)
        assertTrue(report.valid)
        assertEquals("<hidden: hidden_card>", report.treeDump)
    }

    // ---------- compile-time failures ----------

    @Test
    fun malformedTemplateJsonIsInvalid() {
        val report = KweaveTemplateValidator().validate("{ this is not json")

        assertFalse(report.valid)
        assertNull(report.treeDump)
        assertTrue(report.issues.isNotEmpty())
        assertTrue(errorCategories(report).any { it == "degraded" || it == "compile" })
    }

    @Test
    fun missingRequiredTemplateFieldsIsInvalid() {
        // no "root" field at all -> kotlinx deserialization failure
        val report = KweaveTemplateValidator().validate("""{"templateId": "no_root"}""")
        assertFalse(report.valid)
        assertTrue(report.issues.isNotEmpty())
    }

    @Test
    fun unsupportedSchemaVersionIsInvalid() {
        val template = """
            {
              "schemaVersion": 99,
              "templateId": "future_card",
              "root": { "type": "text", "text": "hi" }
            }
        """.trimIndent()

        val report = KweaveTemplateValidator().validate(template)
        assertFalse(report.valid)
        assertTrue(report.issues.any { "schemaVersion" in it.message })
    }

    @Test
    fun tooNewMinEngineVersionIsInvalid() {
        val template = """
            {
              "templateId": "versioned_card",
              "minEngineVersion": "99.0.0",
              "root": { "type": "text", "text": "hi" }
            }
        """.trimIndent()

        val report = KweaveTemplateValidator().validate(template)
        assertFalse(report.valid)
        assertTrue(report.issues.any { "minEngineVersion" in it.message })
    }

    @Test
    fun payloadExceedingQuotaIsInvalid() {
        val validator = KweaveTemplateValidator(quotas = KweaveQuotas(maxPayloadBytes = 128))
        val report = validator.validate(simpleTemplate())
        assertFalse(report.valid)
        assertTrue(errorCategories(report).any { it == "quota" || it == "degraded" })
        assertTrue(report.issues.any { "maxPayloadBytes" in it.message })
    }

    // ---------- expression & interpolation failures ----------

    @Test
    fun invalidVisibleExpressionIsReportedAsExpressionError() {
        val template = simpleTemplate(
            rootChildren = """{ "type": "text", "text": "x", "visible": "{{data.a + }}" }"""
        )
        val report = KweaveTemplateValidator().validate(template, "{}")
        assertFalse(report.valid)
        assertTrue("expression" in errorCategories(report))
    }

    @Test
    fun invalidInterpolationInTextIsReported() {
        val template = simpleTemplate(
            rootChildren = """{ "type": "text", "text": "{{data.a | nonexistentPipe(}}" }"""
        )
        val report = KweaveTemplateValidator().validate(template, "{}")
        assertFalse(report.valid)
        assertTrue(report.issues.isNotEmpty())
    }

    // ---------- unknown semantic components ----------

    @Test
    fun unknownComponentWithoutFallbackIsError() {
        val template = simpleTemplate(
            rootChildren = """{ "type": "mystery_widget", "foo": "bar" }"""
        )
        val report = KweaveTemplateValidator().validate(template)
        assertFalse(report.valid)

        val issue = report.issues.first { it.category == "unknown_node" }
        assertEquals(ValidationSeverity.ERROR, issue.severity)
        assertTrue("mystery_widget" in issue.message)
        assertTrue("missing" in issue.message)
    }

    @Test
    fun unknownComponentWithFallbackIsWarningAndStaysValid() {
        val template = simpleTemplate(
            rootChildren = """
                {
                  "type": "mystery_widget",
                  "fallback": { "type": "text", "text": "degraded gracefully" }
                }
            """.trimIndent()
        )
        val report = KweaveTemplateValidator().validate(template)

        val issue = report.issues.first { it.category == "unknown_node" }
        assertEquals(ValidationSeverity.WARNING, issue.severity)
        assertTrue("used" in issue.message)
        assertTrue(report.valid, "warning-only report should stay valid: ${report.issues}")
        val dump = assertNotNull(report.treeDump)
        assertTrue("degraded gracefully" in dump)
    }

    // ---------- security policy ----------

    @Test
    fun insecureImageUrlIsReportedAsSecurityError() {
        val template = simpleTemplate(
            rootChildren = """{ "type": "image", "src": "http://insecure.example.com/x.png", "aspectRatio": 1.0 }"""
        )
        val report = KweaveTemplateValidator().validate(template)
        assertFalse(report.valid)
        assertTrue("security" in errorCategories(report))
        assertTrue(report.issues.any { "image.src" in it.message })
    }

    @Test
    fun disallowedNavigateSchemeIsReportedAsSecurityError() {
        val template = simpleTemplate(
            rootChildren = """
                {
                  "type": "button",
                  "text": "click",
                  "action": { "type": "navigate", "url": "javascript:alert(1)" }
                }
            """.trimIndent()
        )
        val report = KweaveTemplateValidator().validate(template)
        assertFalse(report.valid)
        assertTrue(report.issues.any { "navigate.url" in it.message })
    }

    @Test
    fun unwhitelistedDispatchNameIsReportedAsSecurityError() {
        val template = simpleTemplate(
            rootChildren = """
                {
                  "type": "button",
                  "text": "click",
                  "action": { "type": "dispatch", "name": "steal_token" }
                }
            """.trimIndent()
        )
        val report = KweaveTemplateValidator(allowedDispatchNames = setOf("safe_action")).validate(template)
        assertFalse(report.valid)
        assertTrue(report.issues.any { "dispatch.name" in it.message })
    }

    // ---------- mock data handling ----------

    @Test
    fun invalidMockDataJsonIsDataError() {
        val report = KweaveTemplateValidator().validate(simpleTemplate(), "{broken json")
        assertFalse(report.valid)
        assertTrue("data" in errorCategories(report))
        assertNull(report.treeDump)
    }

    @Test
    fun mockUserJsonIsAcceptedAndMalformedUserJsonFallsBackToEmpty() {
        val template = simpleTemplate(
            rootChildren = """{ "type": "text", "text": "VIP {{user.level}}" }"""
        )
        val good = KweaveTemplateValidator().validate(template, "{}", """{"level": 3}""")
        assertTrue(good.valid)
        assertTrue("VIP 3" in assertNotNull(good.treeDump))

        // malformed user JSON must not crash validation; falls back to empty user object
        val bad = KweaveTemplateValidator().validate(template, "{}", "{broken")
        assertTrue(bad.valid)
    }

    // ---------- multiple issues ----------

    @Test
    fun multipleIndependentErrorsAreCollectedTogether() {
        val template = simpleTemplate(
            rootChildren = """
                { "type": "image", "src": "http://insecure.example.com/x.png", "aspectRatio": 1.0 },
                { "type": "unknown_thing" }
            """.trimIndent()
        )
        val report = KweaveTemplateValidator().validate(template)
        assertFalse(report.valid)
        val categories = errorCategories(report)
        assertTrue("security" in categories)
        assertTrue("unknown_node" in categories)
    }

    @Test
    fun reportCapturesCompileAndEvalTimings() {
        val report = KweaveTemplateValidator().validate(simpleTemplate(), "{}")
        assertTrue(report.valid)
        assertTrue(report.compileDurationMicros >= 0L)
        assertTrue(report.evalDurationMicros >= 0L)
    }
}
