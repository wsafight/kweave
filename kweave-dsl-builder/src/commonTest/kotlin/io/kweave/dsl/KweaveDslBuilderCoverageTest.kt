package io.kweave.dsl

import io.kweave.core.EvaluateResult
import io.kweave.core.KweaveEngine
import io.kweave.core.contract.BadgeNode
import io.kweave.core.contract.ButtonNode
import io.kweave.core.contract.CarouselNode
import io.kweave.core.contract.ColumnNode
import io.kweave.core.contract.DividerNode
import io.kweave.core.contract.GridNode
import io.kweave.core.contract.ImageNode
import io.kweave.core.contract.KweaveTemplate
import io.kweave.core.contract.ProgressNode
import io.kweave.core.contract.RichTextNode
import io.kweave.core.contract.RichTextSpan
import io.kweave.core.contract.RowNode
import io.kweave.core.contract.ScrollRowNode
import io.kweave.core.contract.SemanticNode
import io.kweave.core.contract.SpacerNode
import io.kweave.core.contract.StackNode
import io.kweave.core.contract.TextNode
import io.kweave.core.evaluator.EvaluatedNode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KweaveDslBuilderCoverageTest {

    private fun parse(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

    private fun templateJsonOf(root: KweaveChildrenBuilder.() -> Unit): String =
        kweaveTemplate(templateId = "t", root = root).toJsonString()

    // ---------- action / track helpers ----------

    @Test
    fun navigateActionBuildsNavigateSpecWithOptionalFallback() {
        val simple = navigateAction("https://m.example.com/a")
        assertEquals("navigate", simple.type)
        assertEquals("https://m.example.com/a", simple.url)
        assertNull(simple.fallbackUrl)
        assertNull(simple.name)

        val withFallback = navigateAction("myapp://promo/1", fallbackUrl = "https://m.example.com/promo/1")
        assertEquals("myapp://promo/1", withFallback.url)
        assertEquals("https://m.example.com/promo/1", withFallback.fallbackUrl)
    }

    @Test
    fun dispatchActionBuildsSpecWithParams() {
        val empty = dispatchAction("noop")
        assertEquals("dispatch", empty.type)
        assertEquals("noop", empty.name)
        assertTrue(empty.params.isEmpty())

        val withParams = dispatchAction("claim") {
            put("couponId", "c1")
            put("count", 3)
            put("enabled", true)
        }
        assertEquals("c1", withParams.params["couponId"]?.jsonPrimitive?.content)
        assertEquals(3, withParams.params["count"]?.jsonPrimitive?.int)
        assertEquals(true, withParams.params["enabled"]?.jsonPrimitive?.boolean)
    }

    @Test
    fun trackSpecBuildsSpmEventIdAndParams() {
        val minimal = trackSpec("home.card")
        assertEquals("home.card", minimal.spm)
        assertNull(minimal.eventId)
        assertTrue(minimal.params.isEmpty())

        val full = trackSpec("home.card.coupon", eventId = "click_coupon") {
            put("couponId", "{{item.id}}")
        }
        assertEquals("click_coupon", full.eventId)
        assertEquals("{{item.id}}", full.params["couponId"]?.jsonPrimitive?.content)
    }

    // ---------- container node builders ----------

    @Test
    fun columnSerializesAllStyleProperties() {
        val json = templateJsonOf {
            column(
                padding = KweaveTokens.Space.MD,
                margin = KweaveTokens.Space.XS,
                gap = KweaveTokens.Space.SM,
                bg = KweaveTokens.Color.SURFACE_CARD,
                radius = KweaveTokens.Radius.CARD,
                maxWidth = 480f,
                align = "center",
                justify = "spaceBetween",
                flex = 1f,
                visible = "{{data.show}}",
            ) {}
        }
        val root = parse(json)["root"]!!.jsonObject
        assertEquals("column", root["type"]!!.jsonPrimitive.content)
        assertEquals("space.md", root["padding"]!!.jsonPrimitive.content)
        assertEquals("space.xs", root["margin"]!!.jsonPrimitive.content)
        assertEquals("space.sm", root["gap"]!!.jsonPrimitive.content)
        assertEquals("surface.card", root["bg"]!!.jsonPrimitive.content)
        assertEquals("radius.card", root["radius"]!!.jsonPrimitive.content)
        assertEquals(480f, root["maxWidth"]!!.jsonPrimitive.float)
        assertEquals("center", root["align"]!!.jsonPrimitive.content)
        assertEquals("spaceBetween", root["justify"]!!.jsonPrimitive.content)
        assertEquals(1f, root["flex"]!!.jsonPrimitive.float)
        assertEquals("{{data.show}}", root["visible"]!!.jsonPrimitive.content)
    }

    @Test
    fun rowSerializesStyleProperties() {
        val json = templateJsonOf {
            row(
                padding = KweaveTokens.Space.SM,
                gap = KweaveTokens.Space.XS,
                align = "center",
                justify = "end",
                flex = 2f,
            ) {}
        }
        val root = parse(json)["root"]!!.jsonObject
        assertEquals("row", root["type"]!!.jsonPrimitive.content)
        assertEquals("space.sm", root["padding"]!!.jsonPrimitive.content)
        assertEquals("end", root["justify"]!!.jsonPrimitive.content)
        assertEquals(2f, root["flex"]!!.jsonPrimitive.float)
    }

    @Test
    fun stackSerializesChildrenAndStyle() {
        val json = templateJsonOf {
            stack(padding = KweaveTokens.Space.NONE, bg = KweaveTokens.Color.SURFACE_SUBTLE) {
                text(text = "bottom")
                text(text = "top")
            }
        }
        val root = parse(json)["root"]!!.jsonObject
        assertEquals("stack", root["type"]!!.jsonPrimitive.content)
        assertEquals("surface.subtle", root["bg"]!!.jsonPrimitive.content)
        val children = root["children"]!!.jsonArray
        assertEquals(2, children.size)
    }

    @Test
    fun scrollRowSerializesGapAndRepeat() {
        val json = templateJsonOf {
            scrollRow(gap = KweaveTokens.Space.SM, padding = KweaveTokens.Space.MD) {
                repeat(`for` = "{{data.items}}", key = "{{item.id}}", `as` = "it", maxCount = 7) {
                    root {
                        text(text = "{{it.name}}")
                    }
                }
            }
        }
        val root = parse(json)["root"]!!.jsonObject
        assertEquals("scrollRow", root["type"]!!.jsonPrimitive.content)
        val repeat = root["repeat"]!!.jsonObject
        assertEquals("{{data.items}}", repeat["for"]!!.jsonPrimitive.content)
        assertEquals("it", repeat["as"]!!.jsonPrimitive.content)
        assertEquals("{{item.id}}", repeat["key"]!!.jsonPrimitive.content)
        assertEquals(7, repeat["maxCount"]!!.jsonPrimitive.int)
        val itemTemplate = root["itemTemplate"]!!.jsonObject
        assertEquals("text", itemTemplate["type"]!!.jsonPrimitive.content)
        assertEquals("{{it.name}}", itemTemplate["text"]!!.jsonPrimitive.content)
    }

    @Test
    fun carouselSerializesPlaybackProperties() {
        val json = templateJsonOf {
            carousel(autoPlayMs = 3000L, indicator = false, aspectRatio = 2.0f, radius = KweaveTokens.Radius.SM) {
                image(src = "https://cdn.example.com/a.png")
            }
        }
        val root = parse(json)["root"]!!.jsonObject
        assertEquals("carousel", root["type"]!!.jsonPrimitive.content)
        assertEquals(3000L, root["autoPlayMs"]!!.jsonPrimitive.long)
        assertEquals(false, root["indicator"]!!.jsonPrimitive.boolean)
        assertEquals(2.0, root["aspectRatio"]!!.jsonPrimitive.double, 0.001)
        assertEquals("radius.sm", root["radius"]!!.jsonPrimitive.content)
        assertEquals(1, root["children"]!!.jsonArray.size)
    }

    @Test
    fun gridSerializesResponsiveColumns() {
        val json = templateJsonOf {
            grid(compactColumns = 3, expandedColumns = 6, gap = KweaveTokens.Space.XS) {
                text(text = "cell")
            }
        }
        val root = parse(json)["root"]!!.jsonObject
        assertEquals("grid", root["type"]!!.jsonPrimitive.content)
        val columns = root["columns"]!!.jsonObject
        assertEquals(3, columns["compact"]!!.jsonPrimitive.int)
        assertEquals(6, columns["expanded"]!!.jsonPrimitive.int)
    }

    @Test
    fun gridUsesDefaultColumnCounts() {
        val json = templateJsonOf {
            grid {}
        }
        val columns = parse(json)["root"]!!.jsonObject["columns"]!!.jsonObject
        assertEquals(2, columns["compact"]!!.jsonPrimitive.int)
        assertEquals(4, columns["expanded"]!!.jsonPrimitive.int)
    }

    // ---------- leaf node builders ----------

    @Test
    fun imageSerializesAllProperties() {
        val json = templateJsonOf {
            image(
                src = "https://cdn.example.com/pic.png",
                aspectRatio = 1.5f,
                width = 120f,
                height = 80f,
                radius = KweaveTokens.Radius.SM,
                contentScale = "fit",
                accessibilityLabel = "商品图",
                visible = "{{data.hasImage}}",
                action = navigateAction("https://m.example.com/detail"),
                track = trackSpec("home.banner"),
            )
        }
        val root = parse(json)["root"]!!.jsonObject
        assertEquals("image", root["type"]!!.jsonPrimitive.content)
        assertEquals("https://cdn.example.com/pic.png", root["src"]!!.jsonPrimitive.content)
        assertEquals(1.5, root["aspectRatio"]!!.jsonPrimitive.double, 0.001)
        assertEquals(120f, root["width"]!!.jsonPrimitive.float)
        assertEquals(80f, root["height"]!!.jsonPrimitive.float)
        assertEquals("fit", root["contentScale"]!!.jsonPrimitive.content)
        assertEquals("商品图", root["accessibilityLabel"]!!.jsonPrimitive.content)
        assertEquals("{{data.hasImage}}", root["visible"]!!.jsonPrimitive.content)
        assertEquals("navigate", root["action"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("home.banner", root["track"]!!.jsonObject["spm"]!!.jsonPrimitive.content)
    }

    @Test
    fun imageUsesCoverContentScaleByDefault() {
        val json = templateJsonOf {
            image(src = "https://cdn.example.com/x.png")
        }
        assertEquals("cover", parse(json)["root"]!!.jsonObject["contentScale"]!!.jsonPrimitive.content)
    }

    @Test
    fun imageSupportsFallbackNode() {
        val json = templateJsonOf {
            image(
                src = "{{data.maybeUrl}}",
                fallback = run {
                    val holder = KweaveSingleNodeBuilder()
                    holder.root { text(text = "暂无图片") }
                    holder.node
                },
            )
        }
        val fallback = parse(json)["root"]!!.jsonObject["fallback"]!!.jsonObject
        assertEquals("text", fallback["type"]!!.jsonPrimitive.content)
        assertEquals("暂无图片", fallback["text"]!!.jsonPrimitive.content)
    }

    @Test
    fun textSerializesTypographyProperties() {
        val json = templateJsonOf {
            text(
                text = "标题",
                textStyle = KweaveTokens.TextStyle.TITLE,
                color = KweaveTokens.Color.TEXT_PRIMARY,
                maxLines = 3,
                ellipsis = false,
                align = "center",
                strikethrough = true,
                flex = 1f,
            )
        }
        val root = parse(json)["root"]!!.jsonObject
        assertEquals("text", root["type"]!!.jsonPrimitive.content)
        assertEquals("标题", root["text"]!!.jsonPrimitive.content)
        assertEquals("title", root["textStyle"]!!.jsonPrimitive.content)
        assertEquals("text.primary", root["color"]!!.jsonPrimitive.content)
        assertEquals(3, root["maxLines"]!!.jsonPrimitive.int)
        assertEquals(false, root["ellipsis"]!!.jsonPrimitive.boolean)
        assertEquals("center", root["align"]!!.jsonPrimitive.content)
        assertEquals(true, root["strikethrough"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun textDefaultsToBodyTwoLinesEllipsis() {
        val json = templateJsonOf {
            text(text = "x")
        }
        val root = parse(json)["root"]!!.jsonObject
        assertEquals("body", root["textStyle"]!!.jsonPrimitive.content)
        assertEquals(2, root["maxLines"]!!.jsonPrimitive.int)
        assertEquals(true, root["ellipsis"]!!.jsonPrimitive.boolean)
        assertEquals(false, root["strikethrough"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun richTextSerializesSpans() {
        val json = templateJsonOf {
            richText(
                spans = listOf(
                    RichTextSpan(text = "价格：", textStyle = "body"),
                    RichTextSpan(text = "{{data.price | fenToYuan}}", textStyle = "emphasis", color = "brand.primary"),
                    RichTextSpan(text = "¥99", strikethrough = true),
                ),
                maxLines = 1,
            )
        }
        val root = parse(json)["root"]!!.jsonObject
        assertEquals("richText", root["type"]!!.jsonPrimitive.content)
        assertEquals(1, root["maxLines"]!!.jsonPrimitive.int)
        val spans = root["spans"]!!.jsonArray
        assertEquals(3, spans.size)
        assertEquals("价格：", spans[0].jsonObject["text"]!!.jsonPrimitive.content)
        assertEquals("emphasis", spans[1].jsonObject["textStyle"]!!.jsonPrimitive.content)
        assertEquals(true, spans[2].jsonObject["strikethrough"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun buttonSerializesToneRadiusEnabled() {
        val json = templateJsonOf {
            button(
                text = "立即抢购",
                tone = KweaveTokens.Color.BRAND_PRIMARY,
                radius = KweaveTokens.Radius.PILL,
                enabled = kotlinx.serialization.json.JsonPrimitive(false),
                action = dispatchAction("buy") { put("sku", "s1") },
            )
        }
        val root = parse(json)["root"]!!.jsonObject
        assertEquals("button", root["type"]!!.jsonPrimitive.content)
        assertEquals("立即抢购", root["text"]!!.jsonPrimitive.content)
        assertEquals("brand.primary", root["tone"]!!.jsonPrimitive.content)
        assertEquals("radius.pill", root["radius"]!!.jsonPrimitive.content)
        assertEquals(false, root["enabled"]!!.jsonPrimitive.boolean)
        assertEquals("buy", root["action"]!!.jsonObject["name"]!!.jsonPrimitive.content)
        assertEquals("s1", root["action"]!!.jsonObject["params"]!!.jsonObject["sku"]!!.jsonPrimitive.content)
    }

    @Test
    fun badgeProgressDividerSpacerSerializeDefaultsAndCustomValues() {
        val json = templateJsonOf {
            column {
                badge(text = "新品")
                badge(text = "HOT", tone = KweaveTokens.Color.BRAND_SUBTLE, align = "end", radius = KweaveTokens.Radius.PILL)
                progress(value = "{{data.soldPercent}}")
                progress(value = "0.6", height = 8f, radius = KweaveTokens.Radius.NONE)
                divider()
                divider(color = KweaveTokens.Color.BORDER_STRONG, thickness = 2f)
                spacer()
                spacer(size = KweaveTokens.Space.XL)
            }
        }
        val children = parse(json)["root"]!!.jsonObject["children"]!!.jsonArray
        assertEquals(8, children.size)

        assertEquals("badge", children[0].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("radius.sm", children[0].jsonObject["radius"]!!.jsonPrimitive.content)
        assertEquals("end", children[1].jsonObject["align"]!!.jsonPrimitive.content)
        assertEquals("radius.pill", children[1].jsonObject["radius"]!!.jsonPrimitive.content)

        assertEquals("progress", children[2].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("{{data.soldPercent}}", children[2].jsonObject["value"]!!.jsonPrimitive.content)
        assertEquals(6f, children[2].jsonObject["height"]!!.jsonPrimitive.float)
        assertEquals(8f, children[3].jsonObject["height"]!!.jsonPrimitive.float)

        assertEquals("divider", children[4].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals(1f, children[4].jsonObject["thickness"]!!.jsonPrimitive.float)
        assertEquals("border.strong", children[5].jsonObject["color"]!!.jsonPrimitive.content)
        assertEquals(2f, children[5].jsonObject["thickness"]!!.jsonPrimitive.float)

        assertEquals("spacer", children[6].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("space.sm", children[6].jsonObject["size"]!!.jsonPrimitive.content)
        assertEquals("space.xl", children[7].jsonObject["size"]!!.jsonPrimitive.content)
    }

    @Test
    fun semanticSerializesPropsSlotsAndFallback() {
        val slotHolder = KweaveSingleNodeBuilder()
        slotHolder.root { badge(text = "券") }
        val fallbackHolder = KweaveSingleNodeBuilder()
        fallbackHolder.root { text(text = "fallback") }

        val json = templateJsonOf {
            semantic(
                type = "coupon",
                action = dispatchAction("claim_coupon") { put("id", "{{item.id}}") },
                track = trackSpec("home.coupon", eventId = "expose"),
                fallback = fallbackHolder.node,
                slots = mapOf("leading" to slotHolder.node!!),
            ) {
                put("amount", "{{item.amountFen | fenToYuan}}")
                put("count", 5)
            }
        }
        // SemanticNode serializes flat: props and slots are merged at the node's top level
        val root = parse(json)["root"]!!.jsonObject
        assertEquals("coupon", root["type"]!!.jsonPrimitive.content)
        assertEquals("{{item.amountFen | fenToYuan}}", root["amount"]!!.jsonPrimitive.content)
        assertEquals(5, root["count"]!!.jsonPrimitive.int)
        assertEquals("badge", root["leading"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("text", root["fallback"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("expose", root["track"]!!.jsonObject["eventId"]!!.jsonPrimitive.content)
    }

    // ---------- builder structural rules ----------

    @Test
    fun nestedChildrenComposeCorrectTreeShape() {
        val json = templateJsonOf {
            column {
                row {
                    text(text = "a")
                    column {
                        text(text = "b")
                        text(text = "c")
                    }
                }
                text(text = "d")
            }
        }
        val root = parse(json)["root"]!!.jsonObject
        val level1 = root["children"]!!.jsonArray
        assertEquals(2, level1.size)
        val rowChildren = level1[0].jsonObject["children"]!!.jsonArray
        assertEquals(2, rowChildren.size)
        val nestedColumnChildren = rowChildren[1].jsonObject["children"]!!.jsonArray
        assertEquals(2, nestedColumnChildren.size)
        assertEquals("b", nestedColumnChildren[0].jsonObject["text"]!!.jsonPrimitive.content)
    }

    @Test
    fun kweaveTemplateRejectsZeroOrMultipleRoots() {
        assertFailsWith<IllegalArgumentException> {
            kweaveTemplate(templateId = "empty") {}
        }
        assertFailsWith<IllegalArgumentException> {
            kweaveTemplate(templateId = "two") {
                text(text = "a")
                text(text = "b")
            }
        }
    }

    @Test
    fun repeatRejectsEmptyItemTemplate() {
        assertFailsWith<IllegalArgumentException> {
            kweaveTemplate(templateId = "bad_repeat") {
                scrollRow {
                    repeat(`for` = "{{data.items}}", key = "{{item.id}}") {}
                }
            }
        }
    }

    @Test
    fun templateCarriesSchemaVersionIdHashAndMinEngineVersion() {
        val template = kweaveTemplate(
            templateId = "promo",
            templateHash = "sha256:abc",
            minEngineVersion = "0.1.0",
        ) {
            text(text = "hi")
        }
        assertEquals(KweaveTemplate.CURRENT_SCHEMA_VERSION, template.schemaVersion)
        assertEquals("promo", template.templateId)
        assertEquals("sha256:abc", template.templateHash)
        assertEquals("0.1.0", template.minEngineVersion)

        val json = parse(template.toJsonString())
        assertEquals(1, json["schemaVersion"]!!.jsonPrimitive.int)
        assertEquals("promo", json["templateId"]!!.jsonPrimitive.content)
        assertEquals("sha256:abc", json["templateHash"]!!.jsonPrimitive.content)
        assertEquals("0.1.0", json["minEngineVersion"]!!.jsonPrimitive.content)
    }

    @Test
    fun prettyPrintProducesMultilineJson() {
        val template = kweaveTemplate(templateId = "t") { text(text = "hi") }
        val compact = template.toJsonString(prettyPrint = false)
        val pretty = template.toJsonString(prettyPrint = true)
        assertTrue(!compact.contains("\n"), "compact output should be single-line")
        assertTrue(pretty.contains("\n"), "pretty output should be multi-line")
    }

    @Test
    fun serializedJsonRoundTripsBackToEquivalentTemplate() {
        val original = kweaveTemplate(templateId = "rt", templateHash = "h1") {
            column(padding = KweaveTokens.Space.LG, gap = KweaveTokens.Space.MD) {
                text(text = "标题", textStyle = KweaveTokens.TextStyle.TITLE, maxLines = 1)
                image(src = "https://cdn.example.com/x.png", aspectRatio = 2f)
                button(text = "go", action = navigateAction("https://m.example.com/x", fallbackUrl = "https://m.example.com/f"))
                semantic(type = "coupon") {
                    put("amount", "10")
                }
            }
        }
        val decoded = Json { encodeDefaults = true }.decodeFromString(
            KweaveTemplate.serializer(),
            original.toJsonString(),
        )
        assertEquals(original, decoded)
    }

    // ---------- node type correctness on typed tree ----------

    @Test
    fun buildersEmitCorrectTypedNodeInstances() {
        val template = kweaveTemplate(templateId = "typed") {
            column {
                row {}
                stack {}
                scrollRow {}
                carousel {}
                grid {}
                image(src = "https://cdn.example.com/i.png")
                text(text = "t")
                richText(spans = listOf(RichTextSpan(text = "s")))
                button(text = "b")
                badge(text = "bd")
                progress(value = "0.5")
                divider()
                spacer()
                semantic(type = "custom") {}
            }
        }
        val children = (template.root as ColumnNode).children
        assertIs<RowNode>(children[0])
        assertIs<StackNode>(children[1])
        assertIs<ScrollRowNode>(children[2])
        assertIs<CarouselNode>(children[3])
        assertIs<GridNode>(children[4])
        assertIs<ImageNode>(children[5])
        assertIs<TextNode>(children[6])
        assertIs<RichTextNode>(children[7])
        assertIs<ButtonNode>(children[8])
        assertIs<BadgeNode>(children[9])
        assertIs<ProgressNode>(children[10])
        assertIs<DividerNode>(children[11])
        assertIs<SpacerNode>(children[12])
        val semantic = assertIs<SemanticNode>(children[13])
        assertEquals("custom", semantic.type)
    }

    // ---------- round-trip through the real engine ----------

    @Test
    fun dslBuiltTemplateEvaluatesEndToEndThroughEngine() {
        val template = kweaveTemplate(templateId = "e2e", templateHash = "v1") {
            column(padding = KweaveTokens.Space.MD, gap = KweaveTokens.Space.SM) {
                text(text = "{{data.title ?? '默认标题'}}", textStyle = KweaveTokens.TextStyle.TITLE)
                scrollRow(gap = KweaveTokens.Space.XS) {
                    repeat(`for` = "{{data.items}}", key = "{{item.id}}", maxCount = 5) {
                        root {
                            text(text = "{{item.name}}")
                        }
                    }
                }
                text(text = "hidden", visible = "{{data.showExtra}}")
                button(
                    text = "立即参与",
                    action = navigateAction("https://m.example.com/act"),
                    track = trackSpec("promo.cta", eventId = "click") { put("pos", "1") },
                )
            }
        }

        val engine = KweaveEngine.Builder()
            .allowedSchemes(setOf("https"))
            .allowedHosts(setOf("m.example.com"))
            .build()

        val dataJson = """
            {
              "title": null,
              "showExtra": false,
              "items": [
                { "id": "i1", "name": "苹果" },
                { "id": "i2", "name": "香蕉" },
                { "id": "i3", "name": "橙子" }
              ]
            }
        """.trimIndent()

        val rendered = assertIs<EvaluateResult.Rendered>(engine.evaluate(template.toJsonString(), dataJson))
        val col = assertIs<EvaluatedNode.Column>(rendered.root)

        // hidden text is removed by visible expression
        assertEquals(3, col.children.size)

        val title = assertIs<EvaluatedNode.Text>(col.children[0])
        assertEquals("默认标题", title.text)

        val scroll = assertIs<EvaluatedNode.ScrollRow>(col.children[1])
        assertEquals(3, scroll.children.size)
        assertEquals("苹果", assertIs<EvaluatedNode.Text>(scroll.children[0]).text)
        assertEquals("橙子", assertIs<EvaluatedNode.Text>(scroll.children[2]).text)

        val button = assertIs<EvaluatedNode.Button>(col.children[2])
        assertEquals("立即参与", button.text)
        assertNotNull(button.action)
    }

    @Test
    fun dslBuiltTemplateCompilesOnceThenCachesOnSecondEvaluate() {
        val template = kweaveTemplate(templateId = "cache_check", templateHash = "h") {
            text(text = "{{data.msg}}")
        }
        val engine = KweaveEngine.Builder().build()
        val json = template.toJsonString()
        val first = engine.evaluate(json, """{"msg":"a"}""", templateId = "cache_check", templateHash = "h")
        val second = engine.evaluate(json, """{"msg":"b"}""", templateId = "cache_check", templateHash = "h")
        assertIs<EvaluateResult.Rendered>(first)
        val secondRendered = assertIs<EvaluateResult.Rendered>(second)
        // same compiled template, new data -> hot path re-evaluates interpolation
        assertEquals("b", assertIs<EvaluatedNode.Text>(secondRendered.root).text)
    }

    @Test
    fun repeatInsideColumnAndCarouselSerializeItemTemplate() {
        val json = templateJsonOf {
            column {
                carousel {
                    repeat(`for` = "{{data.banners}}", key = "{{item.id}}") {
                        root {
                            image(src = "{{item.url}}", aspectRatio = 2.4f)
                        }
                    }
                }
                grid {
                    repeat(`for` = "{{data.cells}}", key = "{{item.id}}", maxCount = 8) {
                        root {
                            text(text = "{{item.label}}")
                        }
                    }
                }
            }
        }
        val children = parse(json)["root"]!!.jsonObject["children"]!!.jsonArray
        val carouselNode = children[0].jsonObject
        assertNotNull(carouselNode["repeat"])
        assertEquals("image", carouselNode["itemTemplate"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        val gridNode = children[1].jsonObject
        assertEquals(8, gridNode["repeat"]!!.jsonObject["maxCount"]!!.jsonPrimitive.int)
        assertEquals("text", gridNode["itemTemplate"]!!.jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun visibleAndInterpolationPipesPassThroughVerbatim() {
        val json = templateJsonOf {
            column(visible = "{{data.count > 0 && !data.hidden}}") {
                text(text = "{{data.price | fenToYuan}} 元")
                text(text = "{{data.ts | date('MM-dd HH:mm')}} 截止")
                text(text = "{{data.title | truncate(10)}}")
                text(text = "{{data.views | numberCompact}}")
            }
        }
        val root = parse(json)["root"]!!.jsonObject
        assertEquals("{{data.count > 0 && !data.hidden}}", root["visible"]!!.jsonPrimitive.content)
        val texts = root["children"]!!.jsonArray
        assertEquals("{{data.price | fenToYuan}} 元", texts[0].jsonObject["text"]!!.jsonPrimitive.content)
        assertEquals("{{data.ts | date('MM-dd HH:mm')}} 截止", texts[1].jsonObject["text"]!!.jsonPrimitive.content)
        assertEquals("{{data.title | truncate(10)}}", texts[2].jsonObject["text"]!!.jsonPrimitive.content)
        assertEquals("{{data.views | numberCompact}}", texts[3].jsonObject["text"]!!.jsonPrimitive.content)
    }
}
