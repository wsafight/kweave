package io.kweave.components

import io.kweave.core.KweaveEngine
import io.kweave.core.registry.KweaveClock
import io.kweave.core.schema.KweaveSemanticSchema
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

internal fun JsonObject.stringProp(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull

internal fun JsonObject.booleanProp(key: String): Boolean? =
    (this[key] as? JsonPrimitive)?.booleanOrNull

internal fun JsonObject.intProp(key: String): Int? =
    (this[key] as? JsonPrimitive)?.intOrNull

internal fun JsonObject.longProp(key: String): Long? {
    val prim = this[key] as? JsonPrimitive ?: return null
    return prim.longOrNull ?: prim.contentOrNull?.toLongOrNull()
}

internal fun JsonObject.floatProp(key: String): Float? =
    (this[key] as? JsonPrimitive)?.floatOrNull?.takeIf { it.isFinite() }

/**
 * Convenience helpers to register all built-in reference semantic components and export their JSON Schemas.
 */
public object KweaveBuiltinComponents {
    public fun schemas(): List<KweaveSemanticSchema> = listOf(
        CouponComponentRenderer.SCHEMA,
        CountdownComponentRenderer.SCHEMA,
        BannerComponentRenderer.SCHEMA,
        CollapsibleComponentRenderer.SCHEMA,
        SkeletonComponentRenderer.SCHEMA,
    )
}

public fun KweaveEngine.Builder.registerBuiltinComponents(
    clock: KweaveClock = KweaveClock { 0L },
): KweaveEngine.Builder = apply {
    registerComponent(CouponComponentRenderer())
    registerComponent(CountdownComponentRenderer(clock))
    registerComponent(BannerComponentRenderer())
    registerComponent(CollapsibleComponentRenderer())
    registerComponent(SkeletonComponentRenderer())
}
