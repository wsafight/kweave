package io.kweave.components

import io.kweave.core.KweaveEngine
import io.kweave.core.registry.KweaveClock
import io.kweave.core.schema.KweaveSemanticSchema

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
