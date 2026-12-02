package io.kweave.core

import io.kweave.core.contract.ActionSpec
import io.kweave.core.contract.BadgeNode
import io.kweave.core.contract.ButtonNode
import io.kweave.core.contract.CarouselNode
import io.kweave.core.contract.ColumnNode
import io.kweave.core.contract.DividerNode
import io.kweave.core.contract.GridNode
import io.kweave.core.contract.ImageNode
import io.kweave.core.contract.KweaveNode
import io.kweave.core.contract.KweaveNodeSerializer
import io.kweave.core.contract.ProgressNode
import io.kweave.core.contract.RichTextNode
import io.kweave.core.contract.RichTextSpan
import io.kweave.core.contract.RowNode
import io.kweave.core.contract.ScrollRowNode
import io.kweave.core.contract.SemanticNode
import io.kweave.core.contract.SpacerNode
import io.kweave.core.contract.StackNode
import io.kweave.core.contract.TextNode
import io.kweave.core.contract.TrackSpec
import io.kweave.core.debug.KweaveInspector
import io.kweave.core.evaluator.EvaluatedAction
import io.kweave.core.evaluator.EvaluatedNode
import io.kweave.core.evaluator.EvaluatedTrack
import io.kweave.core.theme.KweaveTheme
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ThemeInspectorAndSerializerTest {

    // ------------------------------------------------------------------
    // KweaveTheme
    // ------------------------------------------------------------------

    @Test
    fun resolveColorReturnsTokenValueOrDefault() {
        val theme = KweaveTheme.Light
        assertEquals(0xFFFF5500, theme.resolveColor("brand"))
        assertEquals(0xFF1F2329, theme.resolveColor("nonexistent.token"))
        assertEquals(0xFF1F2329, theme.resolveColor(null))
        assertEquals(0xFF000000, theme.resolveColor(null, defaultHex = 0xFF000000))
    }

    @Test
    fun resolveSpacingAndRadiusReturnTokenValueOrDefault() {
        val theme = KweaveTheme.Light
        assertEquals(12f, theme.resolveSpacing("space.md"))
        assertEquals(0f, theme.resolveSpacing("space.unknown"))
        assertEquals(7f, theme.resolveSpacing(null, defaultDp = 7f))

        assertEquals(999f, theme.resolveRadius("radius.pill"))
        assertEquals(0f, theme.resolveRadius("radius.unknown"))
        assertEquals(3f, theme.resolveRadius(null, defaultDp = 3f))
    }

    @Test
    fun resolveTextStyleFallsBackToBodyThenDefault() {
        val theme = KweaveTheme.Light
        assertEquals(18f, theme.resolveTextStyle("title").fontSizeSp)
        // Unknown token falls back to the theme's own "body" style.
        assertEquals(theme.textStyles.getValue("body"), theme.resolveTextStyle("no.such.style"))
        assertEquals(theme.textStyles.getValue("body"), theme.resolveTextStyle(null))

        // A custom theme without any "body" style falls back to the built-in default body.
        val emptyTheme = KweaveTheme(
            isDark = false,
            colors = emptyMap(),
            spacing = emptyMap(),
            radii = emptyMap(),
            textStyles = emptyMap(),
        )
        val fallback = emptyTheme.resolveTextStyle("anything")
        assertEquals(14f, fallback.fontSizeSp)
        assertEquals(20f, fallback.lineHeightSp)
        assertEquals(400, fallback.fontWeight)
        assertEquals(0xFF1F2329, fallback.colorHex)
    }

    @Test
    fun darkThemeDiffersInColorsButSharesGeometry() {
        assertEquals(false, KweaveTheme.Light.isDark)
        assertEquals(true, KweaveTheme.Dark.isDark)

        assertTrue(KweaveTheme.Light.resolveColor("surface.page") != KweaveTheme.Dark.resolveColor("surface.page"))
        assertTrue(KweaveTheme.Light.resolveColor("text.primary") != KweaveTheme.Dark.resolveColor("text.primary"))

        // Spacing and radii tokens are shared between light and dark.
        assertEquals(KweaveTheme.Light.spacing, KweaveTheme.Dark.spacing)
        assertEquals(KweaveTheme.Light.radii, KweaveTheme.Dark.radii)

        // Text styles adapt per theme.
        assertTrue(
            KweaveTheme.Light.resolveTextStyle("body").colorHex !=
                KweaveTheme.Dark.resolveTextStyle("body").colorHex
        )
    }

    // ------------------------------------------------------------------
    // KweaveInspector
    // ------------------------------------------------------------------

    private fun evaluatedText(key: String, text: String): EvaluatedNode.Text = EvaluatedNode.Text(
        key = key,
        text = text,
        textStyle = "body",
        color = null,
        maxLines = 2,
        ellipsis = true,
        align = null,
        margin = null,
        accessibilityLabel = null,
    )

    @Test
    fun dumpTreeRendersIndentedHierarchyWithNodeDetails() {
        val tree = EvaluatedNode.Column(
            key = "root",
            padding = null, margin = null, gap = null, bg = null, radius = null,
            maxWidth = null, align = null,
            children = listOf(
                evaluatedText("t1", "hello"),
                EvaluatedNode.Row(
                    key = "r1",
                    padding = null, margin = null, gap = null, bg = null, radius = null,
                    maxWidth = null, align = null,
                    children = listOf(
                        EvaluatedNode.Image(
                            key = "i1",
                            src = "https://cdn.example.com/x.png",
                            aspectRatio = null, width = null, height = null, radius = null,
                            margin = null, contentScale = "cover", accessibilityLabel = null,
                        ),
                    ),
                ),
            ),
        )

        val dump = KweaveInspector.dumpTree(tree)
        val lines = dump.lines()
        assertEquals(4, lines.size)
        assertEquals("column [key=root]", lines[0])
        assertEquals("  text [key=t1] text=\"hello\"", lines[1])
        assertEquals("  row [key=r1]", lines[2])
        assertEquals("    image [key=i1] src=\"https://cdn.example.com/x.png\"", lines[3])
    }

    @Test
    fun dumpTreeIncludesActionSpmProgressAndSpans() {
        val tree = EvaluatedNode.Column(
            key = "root",
            padding = null, margin = null, gap = null, bg = null, radius = null,
            maxWidth = null, align = null,
            children = listOf(
                EvaluatedNode.Button(
                    key = "b1",
                    text = "Buy",
                    tone = "brand",
                    radius = "radius.pill",
                    enabled = true,
                    accessibilityLabel = null,
                    action = EvaluatedAction.Navigate(url = "myapp://sku/1", fallbackUrl = null),
                    track = EvaluatedTrack(spm = "home.buy.btn", eventId = null, params = JsonObject(emptyMap())),
                ),
                EvaluatedNode.Progress(key = "p1", value = 0.4f, tone = "brand", height = 6f, radius = "radius.pill"),
                EvaluatedNode.RichText(
                    key = "rt1",
                    spans = emptyList(),
                    maxLines = 2,
                    ellipsis = true,
                    margin = null,
                    accessibilityLabel = null,
                ),
                EvaluatedNode.Semantic(
                    key = "s1",
                    type = "coupon",
                    props = JsonObject(mapOf("amount" to JsonPrimitive("15"))),
                ),
            ),
        )

        val dump = KweaveInspector.dumpTree(tree)
        assertTrue(dump.contains("button [key=b1] text=\"Buy\""))
        assertTrue(dump.contains("action=Navigate"))
        assertTrue(dump.contains("spm=home.buy.btn"))
        assertTrue(dump.contains("progress [key=p1] value=0.4"))
        assertTrue(dump.contains("richText [key=rt1] spans=0"))
        assertTrue(dump.contains("coupon [key=s1] props={\"amount\":\"15\"}"))
    }

    @Test
    fun countNodesCountsEntireSubtree() {
        val leaf = evaluatedText("leaf", "x")
        assertEquals(1, KweaveInspector.countNodes(leaf))

        val tree = EvaluatedNode.Column(
            key = "root",
            padding = null, margin = null, gap = null, bg = null, radius = null,
            maxWidth = null, align = null,
            children = listOf(
                leaf,
                EvaluatedNode.Stack(
                    key = "st",
                    padding = null, margin = null, bg = null, radius = null, maxWidth = null,
                    children = listOf(evaluatedText("a", "a"), evaluatedText("b", "b")),
                ),
            ),
        )
        assertEquals(5, KweaveInspector.countNodes(tree))
    }

    @Test
    fun inspectProducesSnapshotPerResultKind() {
        val rendered = EvaluateResult.Rendered(templateId = "tpl1", root = evaluatedText("k", "hi"))
        val renderedSnap = KweaveInspector.inspect(rendered)
        assertEquals("tpl1", renderedSnap.templateId)
        assertEquals("RENDERED", renderedSnap.status)
        assertEquals(1, renderedSnap.nodeCount)
        assertNull(renderedSnap.reason)
        assertTrue(renderedSnap.treeDump.contains("text [key=k]"))

        val hiddenSnap = KweaveInspector.inspect(EvaluateResult.Hidden(templateId = "tpl2"))
        assertEquals("HIDDEN", hiddenSnap.status)
        assertEquals(0, hiddenSnap.nodeCount)
        assertEquals("<hidden>", hiddenSnap.treeDump)

        val degradedSnap = KweaveInspector.inspect(EvaluateResult.Degraded(templateId = "tpl3", reason = "payload too large"))
        assertEquals("DEGRADED", degradedSnap.status)
        assertEquals(0, degradedSnap.nodeCount)
        assertEquals("payload too large", degradedSnap.reason)
        assertTrue(degradedSnap.treeDump.contains("payload too large"))
    }

    // ------------------------------------------------------------------
    // KweaveNodeSerializer
    // ------------------------------------------------------------------

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private fun roundTrip(node: KweaveNode): KweaveNode {
        val encoded = json.encodeToString(KweaveNodeSerializer, node)
        return json.decodeFromString(KweaveNodeSerializer, encoded)
    }

    @Test
    fun primitiveNodesSurviveRoundTrip() {
        val primitives: List<KweaveNode> = listOf(
            ColumnNode(gap = "space.sm", children = listOf(TextNode(text = "child"))),
            RowNode(align = "center", children = listOf(TextNode(text = "row child"))),
            StackNode(bg = "surface.card"),
            ScrollRowNode(gap = "space.xs"),
            CarouselNode(autoPlayMs = 3000L, indicator = false, aspectRatio = 2.0f),
            GridNode(),
            ImageNode(src = "https://cdn.example.com/a.png", aspectRatio = 1.5f),
            TextNode(text = "hello", textStyle = "title", maxLines = 1, ellipsis = false),
            RichTextNode(spans = listOf(RichTextSpan(text = "span1", textStyle = "emphasis", strikethrough = true))),
            ButtonNode(text = "Go", tone = "subtle"),
            BadgeNode(text = "NEW"),
            ProgressNode(value = "{{data.p}}"),
            DividerNode(thickness = 2f),
            SpacerNode(size = "space.lg"),
        )
        for (node in primitives) {
            assertEquals(node, roundTrip(node), "round-trip failed for ${node.type}")
        }
    }

    @Test
    fun actionTrackFallbackAndVisibleSurviveRoundTrip() {
        val node = ButtonNode(
            text = "Claim",
            visible = "{{data.count > 0}}",
            action = ActionSpec(
                type = ActionSpec.TYPE_DISPATCH,
                name = "claim_coupon",
                params = JsonObject(mapOf("id" to JsonPrimitive("c1"))),
            ),
            track = TrackSpec(spm = "home.coupon.btn", eventId = "click_claim"),
            fallback = TextNode(text = "fallback text"),
        )
        assertEquals(node, roundTrip(node))

        val navigate = ImageNode(
            src = "https://cdn.example.com/a.png",
            action = ActionSpec(
                type = ActionSpec.TYPE_NAVIGATE,
                url = "myapp://promo/1",
                fallbackUrl = "https://m.example.com/promo/1",
            ),
        )
        assertEquals(navigate, roundTrip(navigate))
    }

    @Test
    fun unknownTypeDeserializesToSemanticNodePreservingProps() {
        val raw = """
            {
              "type": "coupon",
              "amount": "{{item.amount}}",
              "count": 3,
              "visible": "{{data.x}}",
              "action": { "type": "dispatch", "name": "claim" },
              "track": { "spm": "home.coupon" }
            }
        """.trimIndent()
        val node = json.decodeFromString(KweaveNodeSerializer, raw)
        val semantic = assertIs<SemanticNode>(node)
        assertEquals("coupon", semantic.type)
        assertEquals("{{item.amount}}", semantic.props["amount"]?.jsonPrimitive?.content)
        assertEquals("{{data.x}}", semantic.visible)
        assertEquals("claim", semantic.action?.name)
        assertEquals("home.coupon", semantic.track?.spm)
        // Reserved meta keys must not leak into props.
        assertNull(semantic.props["type"])
        assertNull(semantic.props["visible"])
        assertNull(semantic.props["action"])
        assertNull(semantic.props["track"])
    }

    @Test
    fun malformedPrimitiveDegradesToSemanticNodePreservingFallback() {
        // image requires `src` — its absence makes primitive decoding fail.
        val raw = """
            {
              "type": "image",
              "fallback": { "type": "text", "text": "placeholder" }
            }
        """.trimIndent()
        val node = json.decodeFromString(KweaveNodeSerializer, raw)
        val semantic = assertIs<SemanticNode>(node)
        assertEquals("image", semantic.type)
        val fallback = assertIs<TextNode>(semantic.fallback)
        assertEquals("placeholder", fallback.text)
    }

    @Test
    fun nonObjectJsonDeserializesToUnknownSemanticNode() {
        val node = json.decodeFromString(KweaveNodeSerializer, "\"just a string\"")
        val semantic = assertIs<SemanticNode>(node)
        assertEquals("unknown", semantic.type)
        assertEquals(0, semantic.props.size)
    }

    @Test
    fun missingTypeDeserializesToUnknownSemanticNode() {
        val node = json.decodeFromString(KweaveNodeSerializer, """{"text":"no type field"}""")
        val semantic = assertIs<SemanticNode>(node)
        assertEquals("unknown", semantic.type)
    }

    @Test
    fun nestedTypedObjectsBecomeSlotsForSemanticNodes() {
        val raw = """
            {
              "type": "skuCard",
              "title": "SKU",
              "content": { "type": "text", "text": "slot body" },
              "headerSlot": { "type": "badge", "text": "HOT" },
              "trailingNode": { "type": "image", "src": "https://cdn.example.com/t.png" },
              "priceTag": { "type": "column", "children": [] },
              "meta": { "note": "plain object stays a prop" }
            }
        """.trimIndent()
        val node = assertIs<SemanticNode>(json.decodeFromString(KweaveNodeSerializer, raw))

        // Recognized slot prop names.
        assertIs<TextNode>(node.slots["content"])
        // *Slot / *Node suffixes.
        assertIs<BadgeNode>(node.slots["headerSlot"])
        assertIs<ImageNode>(node.slots["trailingNode"])
        // Known primitive type in any prop name.
        assertIs<ColumnNode>(node.slots["priceTag"])
        // Object without a typed node stays a plain prop.
        assertTrue("meta" in node.props)
        assertNull(node.slots["meta"])
    }

    @Test
    fun semanticNodeSurvivesRoundTrip() {
        val node = SemanticNode(
            type = "countdown",
            props = JsonObject(
                mapOf(
                    "deadline" to JsonPrimitive("{{data.endTime}}"),
                    "extra" to JsonPrimitive(42),
                )
            ),
            slots = mapOf("content" to TextNode(text = "slot text")),
            visible = "{{data.show}}",
            action = ActionSpec(type = ActionSpec.TYPE_NAVIGATE, url = "myapp://x"),
            track = TrackSpec(spm = "home.countdown"),
            fallback = TextNode(text = "fb"),
        )
        val decoded = roundTrip(node)
        val semantic = assertIs<SemanticNode>(decoded)
        assertEquals("countdown", semantic.type)
        assertEquals("{{data.endTime}}", semantic.props["deadline"]?.jsonPrimitive?.content)
        assertEquals("{{data.show}}", semantic.visible)
        assertEquals("myapp://x", semantic.action?.url)
        assertEquals("home.countdown", semantic.track?.spm)
        assertIs<TextNode>(semantic.fallback)
        assertNotNull(semantic.slots["content"])
    }

    @Test
    fun deeplyNestedChildrenRoundTripRecursively() {
        val tree = ColumnNode(
            children = listOf(
                RowNode(
                    children = listOf(
                        StackNode(
                            children = listOf(
                                TextNode(text = "deep leaf", maxLines = 3)
                            )
                        )
                    )
                ),
                ScrollRowNode(children = listOf(BadgeNode(text = "b"))),
                GridNode(children = listOf(SpacerNode())),
                CarouselNode(children = listOf(DividerNode())),
            )
        )
        assertEquals(tree, roundTrip(tree))
    }
}
