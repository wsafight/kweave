package io.kweave.core.schema

import io.kweave.core.contract.KweaveQuotas
import io.kweave.core.contract.KweaveTemplate
import io.kweave.core.registry.ComponentRegistry
import io.kweave.core.theme.KweaveTheme
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Optional schema descriptor that a semantic component renderer can provide so
 * [KweaveSchemaExporter] merges business components into the Single-Source-of-Truth JSON Schema.
 */
public data class KweaveSemanticSchema(
    val type: String,
    val description: String = "",
    val requiredProps: List<String> = emptyList(),
    val properties: Map<String, String> = emptyMap(), // propName -> JSON Schema primitive type ("string"|"number"|"boolean")
)

/**
 * Contract-as-Code JSON Schema (Draft 2020-12) exporter.
 *
 * Exports a single standard JSON Schema describing:
 * - Top-level [KweaveTemplate] contract
 * - All 14 frozen Primitives (including `image` anti-layout-shift `anyOf` constraint)
 * - Design Token enums derived directly from [KweaveTheme]
 * - Any registered business semantic components
 */
public class KweaveSchemaExporter(
    private val theme: KweaveTheme = KweaveTheme.Light,
    private val quotas: KweaveQuotas = KweaveQuotas(),
) {
    private val prettyJson = Json { prettyPrint = true }

    public fun exportJsonObject(
        semanticSchemas: List<KweaveSemanticSchema> = emptyList(),
        registry: ComponentRegistry? = null,
    ): JsonObject {
        val mergedSemantics = LinkedHashMap<String, KweaveSemanticSchema>()
        for (s in semanticSchemas) {
            mergedSemantics[s.type] = s
        }
        registry?.registeredTypes()?.forEach { type ->
            if (type !in mergedSemantics) {
                mergedSemantics[type] = KweaveSemanticSchema(type = type)
            }
        }

        val colorTokens = theme.colors.keys.sorted()
        val spaceTokens = theme.spacing.keys.sorted()
        val radiusTokens = theme.radii.keys.sorted()
        val textStyleTokens = theme.textStyles.keys.sorted()

        return buildJsonObject {
            put("\$schema", "https://json-schema.org/draft/2020-12/schema")
            put("\$id", "https://kweave.dev/schema/v${KweaveTemplate.CURRENT_SCHEMA_VERSION}/template.schema.json")
            put("title", "KweaveTemplate")
            put("type", "object")
            putJsonArray("required") {
                add(JsonPrimitive("templateId"))
                add(JsonPrimitive("root"))
            }
            putJsonObject("properties") {
                putJsonObject("schemaVersion") {
                    put("type", "integer")
                    put("const", KweaveTemplate.CURRENT_SCHEMA_VERSION)
                }
                putJsonObject("templateId") { put("type", "string"); put("minLength", 1) }
                putJsonObject("templateHash") { put("type", "string") }
                putJsonObject("minEngineVersion") { put("type", "string") }
                putJsonObject("root") { put("\$ref", "#/\$defs/KweaveNode") }
            }
            putJsonObject("\$defs") {
                put("ColorToken", enumString(colorTokens))
                put("SpaceToken", enumString(spaceTokens))
                put("RadiusToken", enumString(radiusTokens))
                put("TextStyleToken", enumString(textStyleTokens))
                put("RepeatSpec", buildRepeatSpecDef())
                put("ActionSpec", buildActionSpecDef())
                put("TrackSpec", buildTrackSpecDef())
                put("RichTextSpan", buildRichTextSpanDef())

                putJsonObject("KweaveNode") {
                    putJsonArray("oneOf") {
                        add(primitiveContainerDef("column", supportsRepeat = true))
                        add(primitiveContainerDef("row", supportsRepeat = true))
                        add(primitiveContainerDef("stack", supportsRepeat = false))
                        add(primitiveContainerDef("scrollRow", supportsRepeat = true))
                        add(primitiveContainerDef("carousel", supportsRepeat = true))
                        add(primitiveContainerDef("grid", supportsRepeat = true))
                        add(imageNodeDef())
                        add(textNodeDef())
                        add(richTextNodeDef())
                        add(buttonNodeDef())
                        add(badgeNodeDef())
                        add(progressNodeDef())
                        add(dividerNodeDef())
                        add(spacerNodeDef())
                        for (semantic in mergedSemantics.values) {
                            add(semanticNodeDef(semantic))
                        }
                    }
                }
            }
        }
    }

    public fun exportJsonString(
        semanticSchemas: List<KweaveSemanticSchema> = emptyList(),
        registry: ComponentRegistry? = null,
    ): String = prettyJson.encodeToString(JsonObject.serializer(), exportJsonObject(semanticSchemas, registry))

    private fun enumString(values: List<String>): JsonObject = buildJsonObject {
        put("type", "string")
        put("enum", JsonArray(values.map { JsonPrimitive(it) }))
    }

    private fun commonNodeProps(): Map<String, JsonObject> = mapOf(
        "visible" to buildJsonObject { put("type", "string"); put("maxLength", quotas.maxExpressionLength) },
        "action" to buildJsonObject { put("\$ref", "#/\$defs/ActionSpec") },
        "track" to buildJsonObject { put("\$ref", "#/\$defs/TrackSpec") },
        "fallback" to buildJsonObject { put("\$ref", "#/\$defs/KweaveNode") },
    )

    private fun buildRepeatSpecDef(): JsonObject = buildJsonObject {
        put("type", "object")
        putJsonArray("required") {
            add(JsonPrimitive("for"))
            add(JsonPrimitive("key"))
        }
        putJsonObject("properties") {
            putJsonObject("for") { put("type", "string") }
            putJsonObject("as") { put("type", "string"); put("default", "item") }
            putJsonObject("key") { put("type", "string") }
            putJsonObject("maxCount") {
                put("type", "integer")
                put("minimum", 1)
                put("maximum", quotas.maxRepeatCount)
            }
        }
    }

    private fun buildActionSpecDef(): JsonObject = buildJsonObject {
        put("type", "object")
        putJsonArray("required") { add(JsonPrimitive("type")) }
        putJsonObject("properties") {
            put("type", enumString(listOf("navigate", "dispatch")))
            putJsonObject("url") { put("type", "string") }
            putJsonObject("fallbackUrl") { put("type", "string") }
            putJsonObject("name") { put("type", "string") }
            putJsonObject("params") { put("type", "object") }
        }
    }

    private fun buildTrackSpecDef(): JsonObject = buildJsonObject {
        put("type", "object")
        putJsonArray("required") { add(JsonPrimitive("spm")) }
        putJsonObject("properties") {
            putJsonObject("spm") { put("type", "string"); put("minLength", 1) }
            putJsonObject("eventId") { put("type", "string") }
            putJsonObject("params") { put("type", "object") }
        }
    }

    private fun buildRichTextSpanDef(): JsonObject = buildJsonObject {
        put("type", "object")
        putJsonArray("required") { add(JsonPrimitive("text")) }
        putJsonObject("properties") {
            putJsonObject("text") { put("type", "string") }
            putJsonObject("textStyle") { put("\$ref", "#/\$defs/TextStyleToken") }
            putJsonObject("color") { put("\$ref", "#/\$defs/ColorToken") }
            putJsonObject("strikethrough") { put("type", "boolean") }
        }
    }

    private fun primitiveContainerDef(typeName: String, supportsRepeat: Boolean): JsonObject = buildJsonObject {
        put("type", "object")
        putJsonArray("required") { add(JsonPrimitive("type")) }
        putJsonObject("properties") {
            putJsonObject("type") { put("const", typeName) }
            putJsonObject("padding") { put("\$ref", "#/\$defs/SpaceToken") }
            putJsonObject("paddingHorizontal") { put("\$ref", "#/\$defs/SpaceToken") }
            putJsonObject("paddingVertical") { put("\$ref", "#/\$defs/SpaceToken") }
            putJsonObject("margin") { put("\$ref", "#/\$defs/SpaceToken") }
            putJsonObject("gap") { put("\$ref", "#/\$defs/SpaceToken") }
            putJsonObject("bg") { put("\$ref", "#/\$defs/ColorToken") }
            putJsonObject("radius") { put("\$ref", "#/\$defs/RadiusToken") }
            putJsonObject("borderColor") { put("\$ref", "#/\$defs/ColorToken") }
            putJsonObject("borderWidth") { put("type", "number"); put("minimum", 0) }
            putJsonObject("opacity") { put("type", "number"); put("minimum", 0); put("maximum", 1) }
            putJsonObject("maxWidth") { put("type", "number") }
            putJsonObject("align") { put("type", "string") }
            putJsonObject("justify") {
                put("type", "string")
                put("enum", JsonArray(listOf("start", "center", "end", "spaceBetween", "spaceAround", "spaceEvenly").map { JsonPrimitive(it) }))
            }
            putJsonObject("flex") { put("type", "number"); put("exclusiveMinimum", 0) }
            putJsonObject("children") {
                put("type", "array")
                putJsonObject("items") { put("\$ref", "#/\$defs/KweaveNode") }
            }
            if (supportsRepeat) {
                putJsonObject("repeat") { put("\$ref", "#/\$defs/RepeatSpec") }
                putJsonObject("itemTemplate") { put("\$ref", "#/\$defs/KweaveNode") }
            }
            for ((k, v) in commonNodeProps()) put(k, v)
        }
    }

    private fun imageNodeDef(): JsonObject = buildJsonObject {
        put("type", "object")
        putJsonArray("required") {
            add(JsonPrimitive("type"))
            add(JsonPrimitive("src"))
        }
        // Anti-layout-shift contract: require aspectRatio OR explicit width + height
        putJsonArray("anyOf") {
            add(buildJsonObject {
                putJsonArray("required") { add(JsonPrimitive("aspectRatio")) }
            })
            add(buildJsonObject {
                putJsonArray("required") {
                    add(JsonPrimitive("width"))
                    add(JsonPrimitive("height"))
                }
            })
        }
        putJsonObject("properties") {
            putJsonObject("type") { put("const", "image") }
            putJsonObject("src") { put("type", "string") }
            putJsonObject("aspectRatio") { put("type", "number"); put("exclusiveMinimum", 0) }
            putJsonObject("width") { put("type", "number"); put("exclusiveMinimum", 0) }
            putJsonObject("height") { put("type", "number"); put("exclusiveMinimum", 0) }
            putJsonObject("radius") { put("\$ref", "#/\$defs/RadiusToken") }
            putJsonObject("placeholder") { put("\$ref", "#/\$defs/ColorToken") }
            putJsonObject("flex") { put("type", "number"); put("exclusiveMinimum", 0) }
            putJsonObject("accessibilityLabel") { put("type", "string") }
            for ((k, v) in commonNodeProps()) put(k, v)
        }
    }

    private fun textNodeDef(): JsonObject = buildJsonObject {
        put("type", "object")
        putJsonArray("required") {
            add(JsonPrimitive("type"))
            add(JsonPrimitive("text"))
        }
        putJsonObject("properties") {
            putJsonObject("type") { put("const", "text") }
            putJsonObject("text") { put("type", "string") }
            putJsonObject("textStyle") { put("\$ref", "#/\$defs/TextStyleToken") }
            putJsonObject("color") { put("\$ref", "#/\$defs/ColorToken") }
            putJsonObject("maxLines") { put("type", "integer"); put("minimum", 1) }
            putJsonObject("ellipsis") { put("type", "boolean") }
            putJsonObject("strikethrough") { put("type", "boolean") }
            putJsonObject("flex") { put("type", "number"); put("exclusiveMinimum", 0) }
            for ((k, v) in commonNodeProps()) put(k, v)
        }
    }

    private fun richTextNodeDef(): JsonObject = buildJsonObject {
        put("type", "object")
        putJsonArray("required") {
            add(JsonPrimitive("type"))
            add(JsonPrimitive("spans"))
        }
        putJsonObject("properties") {
            putJsonObject("type") { put("const", "richText") }
            putJsonObject("spans") {
                put("type", "array")
                putJsonObject("items") { put("\$ref", "#/\$defs/RichTextSpan") }
            }
            putJsonObject("maxLines") { put("type", "integer"); put("minimum", 1) }
            putJsonObject("ellipsis") { put("type", "boolean") }
            putJsonObject("flex") { put("type", "number"); put("exclusiveMinimum", 0) }
            for ((k, v) in commonNodeProps()) put(k, v)
        }
    }

    private fun buttonNodeDef(): JsonObject = buildJsonObject {
        put("type", "object")
        putJsonArray("required") {
            add(JsonPrimitive("type"))
            add(JsonPrimitive("text"))
        }
        putJsonObject("properties") {
            putJsonObject("type") { put("const", "button") }
            putJsonObject("text") { put("type", "string") }
            putJsonObject("tone") { put("type", "string") }
            putJsonObject("radius") { put("\$ref", "#/\$defs/RadiusToken") }
            putJsonObject("enabled") {
                putJsonArray("oneOf") {
                    add(buildJsonObject { put("type", "boolean") })
                    add(buildJsonObject { put("type", "string"); put("maxLength", quotas.maxExpressionLength) })
                }
            }
            putJsonObject("borderColor") { put("\$ref", "#/\$defs/ColorToken") }
            putJsonObject("borderWidth") { put("type", "number"); put("minimum", 0) }
            putJsonObject("flex") { put("type", "number"); put("exclusiveMinimum", 0) }
            for ((k, v) in commonNodeProps()) put(k, v)
        }
    }

    private fun badgeNodeDef(): JsonObject = buildJsonObject {
        put("type", "object")
        putJsonArray("required") {
            add(JsonPrimitive("type"))
            add(JsonPrimitive("text"))
        }
        putJsonObject("properties") {
            putJsonObject("type") { put("const", "badge") }
            putJsonObject("text") { put("type", "string") }
            putJsonObject("tone") { put("type", "string") }
            putJsonObject("radius") { put("\$ref", "#/\$defs/RadiusToken") }
            for ((k, v) in commonNodeProps()) put(k, v)
        }
    }

    private fun progressNodeDef(): JsonObject = buildJsonObject {
        put("type", "object")
        putJsonArray("required") {
            add(JsonPrimitive("type"))
            add(JsonPrimitive("value"))
        }
        putJsonObject("properties") {
            putJsonObject("type") { put("const", "progress") }
            putJsonObject("value") { put("type", "string") }
            putJsonObject("trackColor") { put("\$ref", "#/\$defs/ColorToken") }
            putJsonObject("indicatorColor") { put("\$ref", "#/\$defs/ColorToken") }
            putJsonObject("height") { put("type", "number") }
            for ((k, v) in commonNodeProps()) put(k, v)
        }
    }

    private fun dividerNodeDef(): JsonObject = buildJsonObject {
        put("type", "object")
        putJsonArray("required") { add(JsonPrimitive("type")) }
        putJsonObject("properties") {
            putJsonObject("type") { put("const", "divider") }
            putJsonObject("color") { put("\$ref", "#/\$defs/ColorToken") }
            putJsonObject("thickness") { put("type", "number") }
            putJsonObject("margin") { put("\$ref", "#/\$defs/SpaceToken") }
            for ((k, v) in commonNodeProps()) put(k, v)
        }
    }

    private fun spacerNodeDef(): JsonObject = buildJsonObject {
        put("type", "object")
        putJsonArray("required") { add(JsonPrimitive("type")) }
        putJsonObject("properties") {
            putJsonObject("type") { put("const", "spacer") }
            putJsonObject("size") { put("\$ref", "#/\$defs/SpaceToken") }
            putJsonObject("width") { put("type", "number") }
            putJsonObject("height") { put("type", "number") }
            for ((k, v) in commonNodeProps()) put(k, v)
        }
    }

    private fun semanticNodeDef(schema: KweaveSemanticSchema): JsonObject = buildJsonObject {
        put("type", "object")
        if (schema.description.isNotEmpty()) put("description", schema.description)
        putJsonArray("required") {
            add(JsonPrimitive("type"))
            for (req in schema.requiredProps) add(JsonPrimitive(req))
        }
        putJsonObject("properties") {
            putJsonObject("type") { put("const", schema.type) }
            for ((propName, propType) in schema.properties) {
                if (propType == "node" || propType == "KweaveNode") {
                    putJsonObject(propName) { put("\$ref", "#/\$defs/KweaveNode") }
                } else {
                    putJsonObject(propName) { put("type", propType) }
                }
            }
            for ((k, v) in commonNodeProps()) put(k, v)
        }
    }
}
