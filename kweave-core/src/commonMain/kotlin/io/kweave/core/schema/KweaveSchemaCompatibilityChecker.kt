package io.kweave.core.schema

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Breaking-change diagnostic emitted by [KweaveSchemaCompatibilityChecker].
 */
public data class SchemaBreakingChange(
    val path: String,
    val message: String,
)

/**
 * Pure-KMP JSON Schema backward-compatibility checker.
 *
 * Guards published Kweave contracts in CI by ensuring a candidate schema never:
 * 1. Removes an existing Design Token enum value (`ColorToken`, `SpaceToken`, `RadiusToken`, `TextStyleToken`).
 * 2. Removes an existing node `type` from `$defs.KweaveNode.oneOf`.
 * 3. Removes an existing property from any node definition.
 * 4. Adds a brand-new `required` field to an existing node definition.
 */
public object KweaveSchemaCompatibilityChecker {

    private val tokenEnumDefs: List<String> = listOf(
        "ColorToken",
        "SpaceToken",
        "RadiusToken",
        "TextStyleToken",
    )

    public fun check(baseline: JsonObject, candidate: JsonObject): List<SchemaBreakingChange> {
        val issues = ArrayList<SchemaBreakingChange>()
        val baseDefs = baseline["\$defs"] as? JsonObject ?: return issues
        val candDefs = candidate["\$defs"] as? JsonObject
        if (candDefs == null) {
            issues.add(SchemaBreakingChange("\$defs", "Missing \$defs section in candidate schema"))
            return issues
        }

        // 1. Check Design Token enums
        for (defName in tokenEnumDefs) {
            val baseEnum = extractStringSet((baseDefs[defName] as? JsonObject)?.get("enum") as? JsonArray)
            val candEnum = extractStringSet((candDefs[defName] as? JsonObject)?.get("enum") as? JsonArray)
            for (removed in baseEnum - candEnum) {
                issues.add(
                    SchemaBreakingChange(
                        path = "\$defs.$defName.enum",
                        message = "Removed existing Design Token '$removed'",
                    )
                )
            }
        }

        // 2. Check KweaveNode.oneOf variants
        val baseNodes = extractNodeVariants(baseDefs)
        val candNodes = extractNodeVariants(candDefs)

        for ((nodeType, baseObj) in baseNodes) {
            val candObj = candNodes[nodeType]
            if (candObj == null) {
                issues.add(
                    SchemaBreakingChange(
                        path = "\$defs.KweaveNode.oneOf[$nodeType]",
                        message = "Removed existing node type '$nodeType'",
                    )
                )
                continue
            }

            // 3. Check removed properties
            val baseProps = (baseObj["properties"] as? JsonObject)?.keys ?: emptySet()
            val candProps = (candObj["properties"] as? JsonObject)?.keys ?: emptySet()
            for (removedProp in baseProps - candProps) {
                issues.add(
                    SchemaBreakingChange(
                        path = "\$defs.KweaveNode.oneOf[$nodeType].properties.$removedProp",
                        message = "Removed existing property '$removedProp' from node '$nodeType'",
                    )
                )
            }

            // 4. Check newly added required fields
            val baseRequired = extractStringSet(baseObj["required"] as? JsonArray)
            val candRequired = extractStringSet(candObj["required"] as? JsonArray)
            for (addedReq in candRequired - baseRequired) {
                issues.add(
                    SchemaBreakingChange(
                        path = "\$defs.KweaveNode.oneOf[$nodeType].required",
                        message = "Added new required field '$addedReq' to existing node '$nodeType'",
                    )
                )
            }
        }

        return issues
    }

    private fun extractStringSet(arr: JsonArray?): Set<String> {
        if (arr == null) return emptySet()
        return arr.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet()
    }

    private fun extractNodeVariants(defs: JsonObject): Map<String, JsonObject> {
        val nodeDef = defs["KweaveNode"] as? JsonObject ?: return emptyMap()
        val oneOf = nodeDef["oneOf"] as? JsonArray ?: return emptyMap()
        val result = LinkedHashMap<String, JsonObject>()
        for (item in oneOf) {
            val obj = item as? JsonObject ?: continue
            val props = obj["properties"] as? JsonObject ?: continue
            val typeProp = props["type"] as? JsonObject ?: continue
            val typeConst = (typeProp["const"] as? JsonPrimitive)?.contentOrNull ?: continue
            result[typeConst] = obj
        }
        return result
    }
}
