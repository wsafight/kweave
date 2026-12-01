package io.kweave.core.registry

import io.kweave.core.EvaluateResult
import io.kweave.core.KweaveEngine
import io.kweave.core.evaluator.EvaluatedAction
import io.kweave.core.evaluator.EvaluatedNode
import io.kweave.core.render.KweaveRenderContext
import io.kweave.core.theme.KweaveTheme
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SecurityPolicyAndPrimitivesTest {

    @Test
    fun securityPolicyDefendsAgainstSchemeSpoofingAndHostBypass() {
        val policy = KweaveSecurityPolicy(
            allowedSchemes = setOf("myapp", "https"),
            allowedHosts = setOf("m.example.com"),
            allowedImageHosts = setOf("cdn.example.com"),
            allowedDispatchNames = setOf("claim_coupon"),
        )

        // Valid routes
        assertTrue(policy.isNavigateUrlAllowed("myapp://promo/1"))
        assertTrue(policy.isNavigateUrlAllowed("https://m.example.com/activity?id=1"))
        assertTrue(policy.isNavigateUrlAllowed("HTTPS://M.EXAMPLE.COM:443/path"))

        // Blocked routes & attacks
        assertFalse(policy.isNavigateUrlAllowed(""))
        assertFalse(policy.isNavigateUrlAllowed("javascript:alert(1)"))
        assertFalse(policy.isNavigateUrlAllowed("file:///etc/passwd"))
        assertFalse(policy.isNavigateUrlAllowed("data:text/html,<script>alert(1)</script>"))
        assertFalse(policy.isNavigateUrlAllowed("http://m.example.com/non-https"))
        assertFalse(policy.isNavigateUrlAllowed("https://evil.com/phish"))
        // Userinfo spoofing: host after '@' is evil.com, MUST be rejected!
        assertFalse(policy.isNavigateUrlAllowed("https://m.example.com@evil.com/phish"))
        // Backslash authority spoofing & control characters MUST be rejected!
        assertFalse(policy.isNavigateUrlAllowed("https://m.example.com\\@evil.com/phish"))
        assertFalse(policy.isNavigateUrlAllowed("https://m.example.com/ok\r\nInjected"))
        assertFalse(policy.isImageUrlAllowed("https://cdn.example.com/a.png\n"))

        // Image URLs: HTTPS only + CDN host whitelist
        assertTrue(policy.isImageUrlAllowed("https://cdn.example.com/img.webp"))
        assertFalse(policy.isImageUrlAllowed("http://cdn.example.com/img.webp"))
        assertFalse(policy.isImageUrlAllowed("https://other.com/img.webp"))
        assertFalse(policy.isImageUrlAllowed("myapp://local/img.png"))

        // Dispatch whitelist
        assertTrue(policy.isDispatchAllowed("claim_coupon"))
        assertFalse(policy.isDispatchAllowed("delete_account"))
        assertFalse(policy.isDispatchAllowed("   "))
    }

    @Test
    fun all14FrozenPrimitivesCompileAndEvaluateCleanly() {
        val engine = KweaveEngine.Builder()
            .allowedSchemes(setOf("https", "myapp"))
            .build()

        val tpl = """
            {
              "templateId": "all_14_primitives",
              "root": {
                "type": "column",
                "padding": "space.md",
                "children": [
                  {
                    "type": "row",
                    "gap": "space.sm",
                    "children": [
                      { "type": "text", "text": "Title", "textStyle": "title" },
                      { "type": "spacer", "size": "space.sm" },
                      { "type": "badge", "text": "HOT", "align": "topEnd" }
                    ]
                  },
                  {
                    "type": "stack",
                    "children": [
                      { "type": "image", "src": "https://cdn.example.com/hero.png", "width": 120, "height": 80 }
                    ]
                  },
                  {
                    "type": "scrollRow",
                    "children": [
                      { "type": "button", "text": "Go", "enabled": true }
                    ]
                  },
                  {
                    "type": "carousel",
                    "aspectRatio": 2.0,
                    "children": [
                      { "type": "image", "src": "https://cdn.example.com/s1.png", "aspectRatio": 2.0 }
                    ]
                  },
                  {
                    "type": "grid",
                    "columns": { "compact": 2, "expanded": 4 },
                    "children": [
                      { "type": "text", "text": "Cell 1" },
                      { "type": "text", "text": "Cell 2" }
                    ]
                  },
                  {
                    "type": "richText",
                    "spans": [
                      { "text": "满", "textStyle": "body" },
                      { "text": "100", "textStyle": "emphasis" }
                    ]
                  },
                  { "type": "progress", "value": "1.5" },
                  { "type": "progress", "value": "-0.3" },
                  { "type": "divider", "thickness": 1.0 }
                ]
              }
            }
        """.trimIndent()

        val rendered = assertIs<EvaluateResult.Rendered>(engine.evaluate(tpl, "{}"))
        val root = assertIs<EvaluatedNode.Column>(rendered.root)
        assertEquals(9, root.children.size)

        val row = assertIs<EvaluatedNode.Row>(root.children[0])
        assertIs<EvaluatedNode.Text>(row.children[0])
        assertIs<EvaluatedNode.Spacer>(row.children[1])
        assertIs<EvaluatedNode.Badge>(row.children[2])

        val stack = assertIs<EvaluatedNode.Stack>(root.children[1])
        val fixedImg = assertIs<EvaluatedNode.Image>(stack.children[0])
        assertEquals(120f, fixedImg.width)
        assertEquals(80f, fixedImg.height)
        assertEquals(null, fixedImg.aspectRatio)

        assertIs<EvaluatedNode.ScrollRow>(root.children[2])
        assertIs<EvaluatedNode.Carousel>(root.children[3])
        val grid = assertIs<EvaluatedNode.Grid>(root.children[4])
        assertEquals(2, grid.columns.compact)
        assertEquals(4, grid.columns.expanded)

        assertIs<EvaluatedNode.RichText>(root.children[5])
        // Progress values clamped into [0f, 1f]
        assertEquals(1f, assertIs<EvaluatedNode.Progress>(root.children[6]).value)
        assertEquals(0f, assertIs<EvaluatedNode.Progress>(root.children[7]).value)
        assertIs<EvaluatedNode.Divider>(root.children[8])
    }

    @Test
    fun renderContextWorksWithoutTrackHandlerOrExposureTracker() {
        val navigated = mutableListOf<String>()
        val engine = KweaveEngine.Builder().allowedSchemes(setOf("myapp")).build()
        val ctx = KweaveRenderContext(
            engine = engine,
            theme = KweaveTheme.Light,
            actionHandler = object : KweaveActionHandler {
                override fun onNavigate(url: String, fallbackUrl: String?) {
                    navigated.add(url)
                }
                override fun onDispatch(name: String, params: JsonObject) {}
            },
            trackHandler = null,
            exposureTracker = null,
        )

        val btn = EvaluatedNode.Button(
            key = "root/0",
            text = "Open",
            tone = "brand",
            radius = "radius.pill",
            enabled = true,
            accessibilityLabel = null,
            action = EvaluatedAction.Navigate("myapp://home", null),
            track = null,
        )
        ctx.handleVisibility(btn, 1.0f)
        ctx.handleClick(btn)
        assertEquals(listOf("myapp://home"), navigated)
    }

    @Test
    fun themeResolvesLightDarkAndUnknownTokenFallbacks() {
        assertEquals(0xFFFFFFFF, KweaveTheme.Light.resolveColor("surface.card"))
        assertEquals(0xFF1C1E22, KweaveTheme.Dark.resolveColor("surface.card"))
        assertEquals(0xFF123456, KweaveTheme.Light.resolveColor("unknown.token", defaultHex = 0xFF123456))
        assertEquals(12f, KweaveTheme.Light.resolveSpacing("space.md"))
        assertEquals(99f, KweaveTheme.Light.resolveSpacing("space.unknown", defaultDp = 99f))
        assertEquals(12f, KweaveTheme.Light.resolveRadius("radius.card"))
        assertEquals(14f, KweaveTheme.Light.resolveTextStyle("unknown.style").fontSizeSp)
    }

    @Test
    fun malformedChildrenAndNonPositiveImageDimensionsDegradeGracefully() {
        val engine = KweaveEngine.Builder().build()
        val tpl = """
            {
              "templateId": "robust_degrade",
              "root": {
                "type": "column",
                "children": [
                  null,
                  123,
                  {
                    "type": "image",
                    "src": "https://cdn.example.com/a.png",
                    "aspectRatio": -2.0
                  },
                  { "type": "progress", "value": "NaN" },
                  { "type": "text", "text": "Survivor" }
                ]
              }
            }
        """.trimIndent()

        val rendered = assertIs<EvaluateResult.Rendered>(engine.evaluate(tpl, "{}"))
        val col = assertIs<EvaluatedNode.Column>(rendered.root)
        // null and 123 degrade to unregistered "unknown" SemanticNode without fallback -> omitted cleanly
        assertEquals(3, col.children.size)
        val img = assertIs<EvaluatedNode.Image>(col.children[0])
        // Negative aspectRatio falls back to safe default 16/9
        assertEquals(io.kweave.core.contract.ImageNode.DEFAULT_FALLBACK_ASPECT_RATIO, img.aspectRatio)
        // NaN progress falls back to 0f
        assertEquals(0f, assertIs<EvaluatedNode.Progress>(col.children[1]).value)
        assertEquals("Survivor", assertIs<EvaluatedNode.Text>(col.children[2]).text)
    }
}
