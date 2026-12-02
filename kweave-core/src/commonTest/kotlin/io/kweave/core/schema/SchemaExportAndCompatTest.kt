package io.kweave.core.schema

import io.kweave.core.contract.KweaveTemplate
import io.kweave.core.registry.ComponentRegistry
import io.kweave.core.registry.KweaveComponentRenderer
import io.kweave.core.theme.KweaveTheme
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SchemaExportAndCompatTest {

    private fun schemaWith(
        tokenEnums: Map<String, List<String>> = mapOf(
            "ColorToken" to listOf("brand.primary", "surface.card"),
            "SpaceToken" to listOf("space.md"),
            "RadiusToken" to listOf("radius.sm"),
            "TextStyleToken" to listOf("body"),
        ),
        nodes: Map<String, Pair<List<String>, List<String>>> = mapOf(
            // nodeType -> (properties, required)
            "text" to (listOf("type", "text", "maxLines") to listOf("type", "text")),
            "image" to (listOf("type", "src", "aspectRatio") to listOf("type", "src")),
        ),
    ): JsonObject = buildJsonObject {
        putJsonObject("\$defs") {
            for ((name, values) in tokenEnums) {
                putJsonObject(name) {
                    put("type", "string")
                    putJsonArray("enum") { values.forEach { add(JsonPrimitive(it)) } }
                }
            }
            putJsonObject("KweaveNode") {
                putJsonArray("oneOf") {
                    for ((nodeType, spec) in nodes) {
                        add(buildJsonObject {
                            put("type", "object")
                            putJsonArray("required") { spec.second.forEach { add(JsonPrimitive(it)) } }
                            putJsonObject("properties") {
                                spec.first.forEach { prop ->
                                    if (prop == "type") {
                                        putJsonObject("type") { put("const", nodeType) }
                                    } else {
                                        putJsonObject(prop) { put("type", "string") }
                                    }
                                }
                            }
                        })
                    }
                }
            }
        }
    }

    // ---------- KweaveSchemaExporter ----------

    @Test
    fun exportedSchemaIsValidJsonWithExpectedTopLevelShape() {
        val exporter = KweaveSchemaExporter(theme = KweaveTheme.Light)
        val jsonStr = exporter.exportJsonString()

        // Must round-trip as valid JSON
        val reparsed = Json.parseToJsonElement(jsonStr) as JsonObject
        assertEquals("https://json-schema.org/draft/2020-12/schema", reparsed["\$schema"]?.jsonPrimitive?.content)
        assertEquals(
            "https://kweave.dev/schema/v${KweaveTemplate.CURRENT_SCHEMA_VERSION}/template.schema.json",
            reparsed["\$id"]?.jsonPrimitive?.content
        )
        assertEquals("KweaveTemplate", reparsed["title"]?.jsonPrimitive?.content)
        assertEquals("object", reparsed["type"]?.jsonPrimitive?.content)

        val required = reparsed["required"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf("templateId", "root"), required)

        val props = reparsed["properties"]!!.jsonObject
        assertEquals(
            KweaveTemplate.CURRENT_SCHEMA_VERSION,
            props["schemaVersion"]!!.jsonObject["const"]!!.jsonPrimitive.int
        )
        assertEquals("#/\$defs/KweaveNode", props["root"]!!.jsonObject["\$ref"]?.jsonPrimitive?.content)
    }

    @Test
    fun exportedSchemaContainsAllFourteenPrimitiveNodeTypes() {
        val schema = KweaveSchemaExporter().exportJsonObject()
        val oneOf = schema["\$defs"]!!.jsonObject["KweaveNode"]!!.jsonObject["oneOf"]!!.jsonArray

        val nodeTypes = oneOf.map { item ->
            item.jsonObject["properties"]!!.jsonObject["type"]!!.jsonObject["const"]!!.jsonPrimitive.content
        }.toSet()

        val expected = setOf(
            "column", "row", "stack", "scrollRow", "carousel", "grid",
            "image", "text", "richText", "button", "badge", "progress", "divider", "spacer",
        )
        assertEquals(expected, nodeTypes)
    }

    @Test
    fun schemaExportIsDeterministicAcrossInvocationsAndInstances() {
        val a = KweaveSchemaExporter().exportJsonString()
        val b = KweaveSchemaExporter().exportJsonString()
        assertEquals(a, b)
    }

    @Test
    fun tokenEnumsAreDerivedFromThemeAndSorted() {
        val schema = KweaveSchemaExporter(theme = KweaveTheme.Light).exportJsonObject()
        val defs = schema["\$defs"]!!.jsonObject

        val spaceTokens = defs["SpaceToken"]!!.jsonObject["enum"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(KweaveTheme.Light.spacing.keys.sorted(), spaceTokens)
        assertTrue("space.md" in spaceTokens)

        val radiusTokens = defs["RadiusToken"]!!.jsonObject["enum"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(KweaveTheme.Light.radii.keys.sorted(), radiusTokens)

        val textStyleTokens = defs["TextStyleToken"]!!.jsonObject["enum"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(KweaveTheme.Light.textStyles.keys.sorted(), textStyleTokens)
    }

    @Test
    fun imageNodeHasAntiLayoutShiftAnyOfContract() {
        val schema = KweaveSchemaExporter().exportJsonObject()
        val oneOf = schema["\$defs"]!!.jsonObject["KweaveNode"]!!.jsonObject["oneOf"]!!.jsonArray
        val imageDef = oneOf.first {
            it.jsonObject["properties"]!!.jsonObject["type"]!!.jsonObject["const"]!!.jsonPrimitive.content == "image"
        }.jsonObject

        val required = imageDef["required"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertTrue("type" in required)
        assertTrue("src" in required)

        val anyOf = imageDef["anyOf"]!!.jsonArray
        assertEquals(2, anyOf.size)
        val branches = anyOf.map { branch ->
            branch.jsonObject["required"]!!.jsonArray.map { it.jsonPrimitive.content }.toSet()
        }
        assertTrue(setOf("aspectRatio") in branches)
        assertTrue(setOf("width", "height") in branches)
    }

    @Test
    fun registryTypesAreMergedAsBareSemanticsAndExplicitSchemaWins() {
        val registry = ComponentRegistry()
        registry.register(object : KweaveComponentRenderer {
            override val type: String = "countdown"
        })
        registry.register(object : KweaveComponentRenderer {
            override val type: String = "coupon"
        })

        val schema = KweaveSchemaExporter().exportJsonObject(
            semanticSchemas = listOf(
                KweaveSemanticSchema(
                    type = "coupon",
                    description = "Explicit coupon schema",
                    requiredProps = listOf("amount"),
                    properties = mapOf("amount" to "string"),
                )
            ),
            registry = registry,
        )

        val oneOf = schema["\$defs"]!!.jsonObject["KweaveNode"]!!.jsonObject["oneOf"]!!.jsonArray
        val byType = oneOf.associateBy {
            it.jsonObject["properties"]!!.jsonObject["type"]!!.jsonObject["const"]!!.jsonPrimitive.content
        }

        // countdown: bare registration with only 'type' required
        val countdown = assertNotNull(byType["countdown"]).jsonObject
        val countdownRequired = countdown["required"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf("type"), countdownRequired)

        // coupon: explicit schema wins over the bare registry entry (single occurrence)
        val couponOccurrences = oneOf.count {
            it.jsonObject["properties"]!!.jsonObject["type"]!!.jsonObject["const"]!!.jsonPrimitive.content == "coupon"
        }
        assertEquals(1, couponOccurrences)
        val coupon = assertNotNull(byType["coupon"]).jsonObject
        assertEquals("Explicit coupon schema", coupon["description"]?.jsonPrimitive?.content)
        val couponRequired = coupon["required"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertTrue("amount" in couponRequired)
    }

    @Test
    fun semanticSchemaNodeTypedPropertyReferencesKweaveNode() {
        val schema = KweaveSchemaExporter().exportJsonObject(
            semanticSchemas = listOf(
                KweaveSemanticSchema(
                    type = "collapsible",
                    properties = mapOf("header" to "node", "collapsed" to "boolean"),
                )
            )
        )
        val oneOf = schema["\$defs"]!!.jsonObject["KweaveNode"]!!.jsonObject["oneOf"]!!.jsonArray
        val collapsible = oneOf.first {
            it.jsonObject["properties"]!!.jsonObject["type"]!!.jsonObject["const"]!!.jsonPrimitive.content == "collapsible"
        }.jsonObject
        val props = collapsible["properties"]!!.jsonObject
        assertEquals("#/\$defs/KweaveNode", props["header"]!!.jsonObject["\$ref"]?.jsonPrimitive?.content)
        assertEquals("boolean", props["collapsed"]!!.jsonObject["type"]?.jsonPrimitive?.content)
    }

    @Test
    fun repeatSpecIsBoundedByQuotas() {
        val schema = KweaveSchemaExporter().exportJsonObject()
        val repeat = schema["\$defs"]!!.jsonObject["RepeatSpec"]!!.jsonObject
        val required = repeat["required"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf("for", "key"), required)
        val maxCount = repeat["properties"]!!.jsonObject["maxCount"]!!.jsonObject
        assertEquals(1, maxCount["minimum"]!!.jsonPrimitive.int)
        assertEquals(
            io.kweave.core.contract.KweaveQuotas.DEFAULT_MAX_REPEAT_COUNT,
            maxCount["maximum"]!!.jsonPrimitive.int
        )
    }

    // ---------- KweaveSchemaCompatibilityChecker ----------

    @Test
    fun identicalSchemasAreCompatible() {
        val schema = schemaWith()
        assertTrue(KweaveSchemaCompatibilityChecker.check(schema, schema).isEmpty())
    }

    @Test
    fun missingDefsInCandidateIsBreaking() {
        val baseline = schemaWith()
        val candidate = buildJsonObject { put("type", "object") }
        val issues = KweaveSchemaCompatibilityChecker.check(baseline, candidate)
        assertEquals(1, issues.size)
        assertEquals("\$defs", issues[0].path)
    }

    @Test
    fun addingTokenValueIsCompatibleRemovingIsBreaking() {
        val baseline = schemaWith()

        val added = schemaWith(
            tokenEnums = mapOf(
                "ColorToken" to listOf("brand.primary", "surface.card", "surface.new"),
                "SpaceToken" to listOf("space.md"),
                "RadiusToken" to listOf("radius.sm"),
                "TextStyleToken" to listOf("body"),
            )
        )
        assertTrue(KweaveSchemaCompatibilityChecker.check(baseline, added).isEmpty())

        val removed = schemaWith(
            tokenEnums = mapOf(
                "ColorToken" to listOf("brand.primary"),
                "SpaceToken" to listOf("space.md"),
                "RadiusToken" to listOf("radius.sm"),
                "TextStyleToken" to listOf("body"),
            )
        )
        val issues = KweaveSchemaCompatibilityChecker.check(baseline, removed)
        assertEquals(1, issues.size)
        assertEquals("\$defs.ColorToken.enum", issues[0].path)
        assertTrue("surface.card" in issues[0].message)
    }

    @Test
    fun removingNodeTypeIsBreaking() {
        val baseline = schemaWith()
        val candidate = schemaWith(
            nodes = mapOf(
                "text" to (listOf("type", "text", "maxLines") to listOf("type", "text")),
            )
        )
        val issues = KweaveSchemaCompatibilityChecker.check(baseline, candidate)
        assertEquals(1, issues.size)
        assertEquals("\$defs.KweaveNode.oneOf[image]", issues[0].path)
        assertTrue("image" in issues[0].message)
    }

    @Test
    fun addingNewNodeTypeIsCompatible() {
        val baseline = schemaWith()
        val candidate = schemaWith(
            nodes = mapOf(
                "text" to (listOf("type", "text", "maxLines") to listOf("type", "text")),
                "image" to (listOf("type", "src", "aspectRatio") to listOf("type", "src")),
                "coupon" to (listOf("type", "amount") to listOf("type")),
            )
        )
        assertTrue(KweaveSchemaCompatibilityChecker.check(baseline, candidate).isEmpty())
    }

    @Test
    fun removingNodePropertyIsBreaking() {
        val baseline = schemaWith()
        val candidate = schemaWith(
            nodes = mapOf(
                "text" to (listOf("type", "text") to listOf("type", "text")), // maxLines removed
                "image" to (listOf("type", "src", "aspectRatio") to listOf("type", "src")),
            )
        )
        val issues = KweaveSchemaCompatibilityChecker.check(baseline, candidate)
        assertEquals(1, issues.size)
        assertEquals("\$defs.KweaveNode.oneOf[text].properties.maxLines", issues[0].path)
    }

    @Test
    fun addingRequiredFieldToExistingNodeIsBreaking() {
        val baseline = schemaWith()
        val candidate = schemaWith(
            nodes = mapOf(
                "text" to (listOf("type", "text", "maxLines") to listOf("type", "text", "maxLines")),
                "image" to (listOf("type", "src", "aspectRatio") to listOf("type", "src")),
            )
        )
        val issues = KweaveSchemaCompatibilityChecker.check(baseline, candidate)
        assertEquals(1, issues.size)
        assertEquals("\$defs.KweaveNode.oneOf[text].required", issues[0].path)
        assertTrue("maxLines" in issues[0].message)
    }

    @Test
    fun addingOptionalPropertyAndDroppingRequiredConstraintAreCompatible() {
        val baseline = schemaWith()
        val candidate = schemaWith(
            nodes = mapOf(
                // added optional 'color' prop; dropped 'text' from required
                "text" to (listOf("type", "text", "maxLines", "color") to listOf("type")),
                "image" to (listOf("type", "src", "aspectRatio") to listOf("type", "src")),
            )
        )
        assertTrue(KweaveSchemaCompatibilityChecker.check(baseline, candidate).isEmpty())
    }

    @Test
    fun multipleBreakingChangesAreAllReported() {
        val baseline = schemaWith()
        val candidate = schemaWith(
            tokenEnums = mapOf(
                "ColorToken" to listOf("brand.primary"), // surface.card removed
                "SpaceToken" to emptyList(), // space.md removed
                "RadiusToken" to listOf("radius.sm"),
                "TextStyleToken" to listOf("body"),
            ),
            nodes = mapOf(
                "text" to (listOf("type", "text") to listOf("type", "text")), // maxLines removed
                // image node removed entirely
            )
        )
        val issues = KweaveSchemaCompatibilityChecker.check(baseline, candidate)
        // color token + space token + image removal + maxLines removal
        assertEquals(4, issues.size)
        val paths = issues.map { it.path }
        assertTrue("\$defs.ColorToken.enum" in paths)
        assertTrue("\$defs.SpaceToken.enum" in paths)
        assertTrue("\$defs.KweaveNode.oneOf[image]" in paths)
        assertTrue("\$defs.KweaveNode.oneOf[text].properties.maxLines" in paths)
    }

    @Test
    fun realExportedSchemaIsSelfCompatible() {
        val exported = KweaveSchemaExporter().exportJsonObject()
        assertTrue(KweaveSchemaCompatibilityChecker.check(exported, exported).isEmpty())
    }
}
