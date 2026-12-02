package io.kweave.kuikly.compose

import io.kweave.core.KweaveEngine
import io.kweave.core.registry.KweaveComponentRenderer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Wiring-level tests for the Kuikly Compose adapter: SPI registration, renderer type contracts,
 * and engine-registry integration. Rendering itself is verified on-device (iOS/Android hosts).
 */
class ComposeAdapterWiringTest {

    @Test
    fun registerComposeBuiltinComponentsRegistersAllFiveTypes() {
        val engine = KweaveEngine.Builder()
            .registerComposeBuiltinComponents(clock = { 0L })
            .build()
        for (type in listOf("coupon", "countdown", "banner", "collapsible", "skeleton")) {
            assertTrue(engine.componentRegistry.contains(type), "missing compose component: $type")
        }
    }

    @Test
    fun composeRenderersImplementSemanticSpiWithCorrectTypes() {
        val renderers: List<KweaveComponentRenderer> = listOf(
            ComposeCouponComponentRenderer(),
            ComposeCountdownComponentRenderer(clock = { 0L }),
            ComposeBannerComponentRenderer(),
            ComposeCollapsibleComponentRenderer(),
            ComposeSkeletonComponentRenderer(),
        )
        val expected = listOf("coupon", "countdown", "banner", "collapsible", "skeleton")
        assertEquals(expected, renderers.map { it.type })
        for (renderer in renderers) {
            assertIs<KuiklyComposeSemanticRenderer>(renderer)
        }
    }

    @Test
    fun capabilityHeadersReflectRegisteredComposeComponents() {
        val engine = KweaveEngine.Builder()
            .registerComposeBuiltinComponents(clock = { 0L })
            .build()
        val header = engine.capabilityHeaders()["X-Kweave-Components"]
        assertNotNull(header)
        assertEquals(
            listOf("banner", "collapsible", "countdown", "coupon", "skeleton"),
            header.split(",").sorted(),
        )
    }

    @Test
    fun registrationIsIdempotentAcrossRepeatedCalls() {
        val builder = KweaveEngine.Builder()
            .registerComposeBuiltinComponents(clock = { 0L })
            .registerComposeBuiltinComponents(clock = { 0L })
        val engine = builder.build()
        // Re-registration replaces rather than duplicates: registry keys stay unique by type.
        assertTrue(engine.componentRegistry.contains("coupon"))
        val header = engine.capabilityHeaders().getValue("X-Kweave-Components")
        assertEquals(5, header.split(",").size)
    }
}
