package io.kweave.core

import io.kweave.core.registry.KweaveComponentRenderer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Contract tests pinning the exact wire format of capability negotiation headers.
 * The server side keys template selection on these values — format drift is a silent protocol break.
 */
class CapabilityHeaderContractTest {

    private fun stub(type: String): KweaveComponentRenderer = object : KweaveComponentRenderer {
        override val type: String = type
    }

    @Test
    fun headerNamesAndSchemaVersionArePinned() {
        val headers = KweaveEngine.Builder().build().capabilityHeaders()
        assertEquals(setOf("X-Kweave-Schema", "X-Kweave-Engine", "X-Kweave-Cap", "X-Kweave-Components"), headers.keys)
        // Must stay in lockstep with the contract constant the server validates against.
        assertEquals(
            io.kweave.core.contract.KweaveTemplate.CURRENT_SCHEMA_VERSION.toString(),
            headers["X-Kweave-Schema"],
        )
        assertEquals(KweaveEngine.DEFAULT_ENGINE_VERSION, headers["X-Kweave-Engine"])
    }

    @Test
    fun componentsHeaderIsSortedCommaSeparatedWithoutSpaces() {
        val engine = KweaveEngine.Builder()
            .registerComponent(stub("zebra"))
            .registerComponent(stub("alpha"))
            .registerComponent(stub("mid"))
            .build()
        // Sorted order guarantees the server sees one canonical form regardless of registration order.
        assertEquals("alpha,mid,zebra", engine.capabilityHeaders()["X-Kweave-Components"])
    }

    @Test
    fun capDigestIsDeterministicEightLowerHexChars() {
        val build = {
            KweaveEngine.Builder()
                .registerComponent(stub("coupon"))
                .registerComponent(stub("countdown"))
                .build()
        }
        val h1 = build().capabilityHeaders().getValue("X-Kweave-Cap")
        val h2 = build().capabilityHeaders().getValue("X-Kweave-Cap")
        assertEquals(h1, h2)
        assertTrue(h1.matches(Regex("[0-9a-f]{8}")), "cap digest must be 8 lowercase hex chars, got <$h1>")
    }

    @Test
    fun capDigestDependsOnlyOnTypeSetNotRegistrationOrder() {
        val forward = KweaveEngine.Builder()
            .registerComponent(stub("aaa"))
            .registerComponent(stub("bbb"))
            .build()
        val backward = KweaveEngine.Builder()
            .registerComponent(stub("bbb"))
            .registerComponent(stub("aaa"))
            .build()
        assertEquals(
            forward.capabilityHeaders()["X-Kweave-Cap"],
            backward.capabilityHeaders()["X-Kweave-Cap"],
        )
    }

    @Test
    fun capDigestChangesWhenComponentSetChanges() {
        val base = KweaveEngine.Builder().registerComponent(stub("coupon")).build()
        val extended = KweaveEngine.Builder()
            .registerComponent(stub("coupon"))
            .registerComponent(stub("banner"))
            .build()
        assertTrue(
            base.capabilityHeaders()["X-Kweave-Cap"] != extended.capabilityHeaders()["X-Kweave-Cap"],
            "adding a component must change the capability digest so the server re-negotiates",
        )
    }

    @Test
    fun emptyRegistryStillProducesWellFormedHeaders() {
        val headers = KweaveEngine.Builder().build().capabilityHeaders()
        assertEquals("", headers["X-Kweave-Components"])
        assertTrue(headers.getValue("X-Kweave-Cap").matches(Regex("[0-9a-f]{8}")))
    }
}
