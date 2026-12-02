package io.kweave.components

import io.kweave.core.EvaluateResult
import io.kweave.core.KweaveEngine
import io.kweave.core.evaluator.EvaluatedNode
import io.kweave.core.schema.KweaveSchemaExporter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BuiltinComponentsCoverageTest {

    private fun engine(clockMs: Long = 1_764_500_000_000L): KweaveEngine = KweaveEngine.Builder()
        .clock { clockMs }
        .registerBuiltinComponents(clock = { clockMs })
        .build()

    private fun evalRoot(engine: KweaveEngine, template: String, data: String = "{}"): EvaluatedNode =
        assertIs<EvaluateResult.Rendered>(engine.evaluate(template, data)).root

    private fun semanticOf(node: EvaluatedNode): EvaluatedNode.Semantic = assertIs(node)

    // ---------- formatDuration boundary coverage ----------

    @Test
    fun countdownFormatDurationCoversBoundariesAndLargeHours() {
        assertEquals("00:00:01", KweaveCountdownView.formatDuration(1000L))
        // Sub-second remainders truncate toward zero
        assertEquals("00:00:00", KweaveCountdownView.formatDuration(999L))
        assertEquals("00:00:59", KweaveCountdownView.formatDuration(59_000L))
        assertEquals("00:01:00", KweaveCountdownView.formatDuration(60_000L))
        assertEquals("00:59:59", KweaveCountdownView.formatDuration(3_599_000L))
        assertEquals("01:00:00", KweaveCountdownView.formatDuration(3_600_000L))
        assertEquals("23:59:59", KweaveCountdownView.formatDuration(86_399_000L))
        // Hours are NOT capped at 24 — multi-day countdowns keep counting up
        assertEquals("24:00:00", KweaveCountdownView.formatDuration(86_400_000L))
        assertEquals("100:00:00", KweaveCountdownView.formatDuration(360_000_000L))
    }

    // ---------- schema metadata ----------

    @Test
    fun semanticSchemasDeclareConsistentMetadata() {
        val schemas = KweaveBuiltinComponents.schemas()
        assertEquals(
            listOf("coupon", "countdown", "banner", "collapsible", "skeleton"),
            schemas.map { it.type },
        )
        for (schema in schemas) {
            assertTrue(schema.description.isNotEmpty(), "${schema.type} should have a description")
            // Every required prop must be declared in properties
            for (req in schema.requiredProps) {
                assertTrue(req in schema.properties, "${schema.type} required prop '$req' missing from properties")
            }
        }
        assertEquals(listOf("amount"), CouponComponentRenderer.SCHEMA.requiredProps)
        assertEquals(listOf("deadline"), CountdownComponentRenderer.SCHEMA.requiredProps)
        assertEquals(listOf("imageUrl"), BannerComponentRenderer.SCHEMA.requiredProps)
        assertEquals(listOf("title", "content"), CollapsibleComponentRenderer.SCHEMA.requiredProps)
        assertTrue(SkeletonComponentRenderer.SCHEMA.requiredProps.isEmpty())
        assertEquals("coupon", CouponComponentRenderer().type)
        assertEquals("countdown", CountdownComponentRenderer(clock = { 0L }).type)
        assertEquals("banner", BannerComponentRenderer().type)
        assertEquals("collapsible", CollapsibleComponentRenderer().type)
        assertEquals("skeleton", SkeletonComponentRenderer().type)
    }

    // ---------- registration ----------

    @Test
    fun registerBuiltinComponentsRegistersAllFiveTypes() {
        val eng = engine()
        for (type in listOf("coupon", "countdown", "banner", "collapsible", "skeleton")) {
            assertTrue(eng.componentRegistry.contains(type), "missing component: $type")
        }
        val componentsHeader = eng.capabilityHeaders()["X-Kweave-Components"]
        assertNotNull(componentsHeader)
        val listed = componentsHeader.split(",").sorted()
        assertEquals(listOf("banner", "collapsible", "countdown", "coupon", "skeleton"), listed)
    }

    // ---------- internal prop extraction helpers ----------

    @Test
    fun propHelpersExtractTypedValuesAndRejectWrongTypes() {
        val props = JsonObject(
            mapOf(
                "str" to JsonPrimitive("hello"),
                "bool" to JsonPrimitive(true),
                "int" to JsonPrimitive(42),
                "long" to JsonPrimitive(1764600000000L),
                "longAsString" to JsonPrimitive("1764600000000"),
                "float" to JsonPrimitive(2.5f),
                "obj" to JsonObject(emptyMap()),
            ),
        )
        assertEquals("hello", props.stringProp("str"))
        assertNull(props.stringProp("missing"))
        assertNull(props.stringProp("obj"))

        assertEquals(true, props.booleanProp("bool"))
        assertNull(props.booleanProp("str"))
        assertNull(props.booleanProp("missing"))

        assertEquals(42, props.intProp("int"))
        assertNull(props.intProp("str"))

        assertEquals(1764600000000L, props.longProp("long"))
        // longProp tolerates numeric strings (loose server payloads)
        assertEquals(1764600000000L, props.longProp("longAsString"))
        assertNull(props.longProp("str"))
        assertNull(props.longProp("missing"))

        assertEquals(2.5f, props.floatProp("float"))
        assertNull(props.floatProp("str"))
    }

    // ---------- end-to-end: coupon ----------

    @Test
    fun couponPropsInterpolateAndPreserveTypesThroughEvaluation() {
        val tpl = """
            {
              "templateId": "coupon_e2e",
              "root": {
                "type": "coupon",
                "amount": "{{data.amountFen | fenToYuan}}",
                "title": "{{data.title}}",
                "expireText": "{{data.expireAt | date('MM-dd')}} 到期",
                "claimed": "{{data.claimed}}"
              }
            }
        """.trimIndent()
        val root = evalRoot(
            engine(),
            tpl,
            """{"amountFen": 550, "title": "新人专享", "expireAt": 1764600000000, "claimed": true}""",
        )
        val semantic = semanticOf(root)
        assertEquals("coupon", semantic.type)
        assertEquals("5.5", semantic.props["amount"]?.jsonPrimitive?.content)
        assertEquals("新人专享", semantic.props["title"]?.jsonPrimitive?.content)
        assertTrue(semantic.props["expireText"]?.jsonPrimitive?.content.orEmpty().endsWith("到期"))
        // Whole-string interpolation preserves the boolean JSON type (not stringified)
        assertEquals(true, semantic.props["claimed"]?.jsonPrimitive?.booleanOrNull)
        // Props that were never declared do not appear
        assertNull(semantic.props["deadlineText"])
    }

    @Test
    fun couponOptionalPropsCanBeOmittedEntirely() {
        val tpl = """
            {
              "templateId": "coupon_minimal",
              "root": { "type": "coupon", "amount": "10" }
            }
        """.trimIndent()
        val semantic = semanticOf(evalRoot(engine(), tpl))
        assertEquals("10", semantic.props["amount"]?.jsonPrimitive?.content)
        assertNull(semantic.props["title"])
        assertNull(semantic.props["claimed"])
    }

    // ---------- end-to-end: countdown ----------

    @Test
    fun countdownDeadlineInterpolatesAndStaysNumeric() {
        val tpl = """
            {
              "templateId": "countdown_e2e",
              "root": {
                "type": "countdown",
                "deadline": "{{data.endTime}}",
                "prefix": "距抢光 ",
                "expiredText": "已抢光"
              }
            }
        """.trimIndent()
        val root = evalRoot(engine(), tpl, """{"endTime": 1764600000000}""")
        val semantic = semanticOf(root)
        assertEquals("countdown", semantic.type)
        assertEquals(1764600000000L, semantic.props["deadline"]?.jsonPrimitive?.longOrNull)
        assertEquals("距抢光 ", semantic.props["prefix"]?.jsonPrimitive?.content)
        assertEquals("已抢光", semantic.props["expiredText"]?.jsonPrimitive?.content)
    }

    @Test
    fun countdownVisibleExpressionHidesNodeAfterDeadline() {
        val now = 1_764_600_000_000L
        val tpl = """
            {
              "templateId": "countdown_hidden",
              "root": {
                "type": "countdown",
                "deadline": "{{data.endTime}}",
                "visible": "{{data.endTime > env.now}}"
              }
            }
        """.trimIndent()
        // Deadline already passed relative to the fixed engine clock → whole card hidden
        val hidden = engine(now).evaluate(tpl, """{"endTime": ${now - 1000}}""")
        assertIs<EvaluateResult.Hidden>(hidden)

        // Deadline in the future → still rendered
        val shown = engine(now).evaluate(tpl, """{"endTime": ${now + 60_000}}""")
        assertIs<EvaluateResult.Rendered>(shown)
    }

    // ---------- end-to-end: banner ----------

    @Test
    fun bannerPropsEvaluateWithNumericAspectRatio() {
        val tpl = """
            {
              "templateId": "banner_e2e",
              "root": {
                "type": "banner",
                "imageUrl": "{{data.img}}",
                "title": "{{data.title ?? ''}}",
                "badgeText": "{{data.badge}}",
                "aspectRatio": "{{data.ratio}}"
              }
            }
        """.trimIndent()
        val root = evalRoot(
            engine(),
            tpl,
            """{"img": "https://cdn.example.com/hero.png", "title": null, "badge": "HOT", "ratio": 2.0}""",
        )
        val semantic = semanticOf(root)
        assertEquals("banner", semantic.type)
        assertEquals("https://cdn.example.com/hero.png", semantic.props["imageUrl"]?.jsonPrimitive?.content)
        assertEquals("HOT", semantic.props["badgeText"]?.jsonPrimitive?.content)
        assertEquals(2.0f, semantic.props["aspectRatio"]?.jsonPrimitive?.floatOrNull)
    }

    // ---------- end-to-end: skeleton ----------

    @Test
    fun skeletonPropsEvaluateWithIntegerLines() {
        val tpl = """
            {
              "templateId": "skeleton_e2e",
              "root": {
                "type": "skeleton",
                "lines": "{{data.rows}}",
                "lineHeight": 16
              }
            }
        """.trimIndent()
        val root = evalRoot(engine(), tpl, """{"rows": 5}""")
        val semantic = semanticOf(root)
        assertEquals("skeleton", semantic.type)
        assertEquals(5, semantic.props["lines"]?.jsonPrimitive?.intOrNull)
        assertEquals(16, semantic.props["lineHeight"]?.jsonPrimitive?.intOrNull)
    }

    // ---------- end-to-end: collapsible ----------

    @Test
    fun collapsiblePropsAndDefaultExpandedFlowThroughEvaluation() {
        val tpl = """
            {
              "templateId": "collapsible_e2e",
              "root": {
                "type": "collapsible",
                "title": "{{data.title}}",
                "collapsedTitle": "收起",
                "defaultExpanded": true,
                "content": {
                  "type": "text",
                  "text": "{{data.body}}"
                }
              }
            }
        """.trimIndent()
        val root = evalRoot(engine(), tpl, """{"title": "规则详情", "body": "满减不可叠加"}""")
        val semantic = semanticOf(root)
        assertEquals("collapsible", semantic.type)
        assertEquals("规则详情", semantic.props["title"]?.jsonPrimitive?.content)
        assertEquals("收起", semantic.props["collapsedTitle"]?.jsonPrimitive?.content)
        assertEquals(true, semantic.props["defaultExpanded"]?.jsonPrimitive?.booleanOrNull)
        // `content` is a recognized slot prop name → pre-evaluated into slots with data binding applied
        val slot = assertIs<EvaluatedNode.Text>(semantic.slots["content"])
        assertEquals("满减不可叠加", slot.text)
    }

    @Test
    fun evaluateContentNodeEvaluatesValidContentAndRejectsInvalidInput() {
        val eng = engine()
        val content = Json.parseToJsonElement("""{"type":"text","text":"hello"}""")
        val node = CollapsibleComponentRenderer.evaluateContentNode(eng, content)
        assertIs<EvaluatedNode.Text>(node)
        assertEquals("hello", (node as EvaluatedNode.Text).text)

        // null / non-object content cannot be evaluated
        assertNull(CollapsibleComponentRenderer.evaluateContentNode(eng, null))
        assertNull(CollapsibleComponentRenderer.evaluateContentNode(eng, JsonPrimitive("not an object")))
        assertNull(CollapsibleComponentRenderer.evaluateContentNode(eng, Json.parseToJsonElement("[1,2,3]")))
    }

    @Test
    fun evaluateContentNodeInterpolatesAgainstEmptyDataOnly() {
        val eng = engine()
        // Interpolation that depends on `data` resolves empty (wrapper evaluates with empty data),
        // so static content survives but dynamic expressions degrade to empty strings.
        val content = Json.parseToJsonElement("""{"type":"text","text":"静态文案"}""")
        assertEquals("静态文案", assertIs<EvaluatedNode.Text>(CollapsibleComponentRenderer.evaluateContentNode(eng, content)).text)
    }

    // ---------- semantic nodes inside repeat ----------

    @Test
    fun semanticComponentsInsideRepeatBindPerItemKeysAndProps() {
        val tpl = """
            {
              "templateId": "coupon_repeat",
              "root": {
                "type": "scrollRow",
                "repeat": {
                  "for": "{{data.coupons}}",
                  "as": "item",
                  "key": "{{item.id}}",
                  "maxCount": 5
                },
                "itemTemplate": {
                  "type": "coupon",
                  "amount": "{{item.amountFen | fenToYuan}}",
                  "claimed": "{{item.claimed}}"
                }
              }
            }
        """.trimIndent()
        val root = evalRoot(
            engine(),
            tpl,
            """{"coupons": [
                {"id": "a", "amountFen": 100, "claimed": false},
                {"id": "b", "amountFen": 2050, "claimed": true},
                {"id": "c", "amountFen": 300, "claimed": false}
            ]}""",
        )
        val row = assertIs<EvaluatedNode.ScrollRow>(root)
        assertEquals(3, row.children.size)
        val first = semanticOf(row.children[0])
        val second = semanticOf(row.children[1])
        assertEquals("1", first.props["amount"]?.jsonPrimitive?.content)
        assertEquals("20.5", second.props["amount"]?.jsonPrimitive?.content)
        assertEquals(false, first.props["claimed"]?.jsonPrimitive?.booleanOrNull)
        assertEquals(true, second.props["claimed"]?.jsonPrimitive?.booleanOrNull)
        assertTrue(first.key.contains("[a]"))
        assertTrue(second.key.contains("[b]"))
    }

    // ---------- schema export integration ----------

    @Test
    fun exportedSchemaContainsSemanticNodeDefinitionsWithRequiredProps() {
        val exported = KweaveSchemaExporter().exportJsonString(
            semanticSchemas = KweaveBuiltinComponents.schemas(),
        )
        val root = Json.parseToJsonElement(exported).jsonObject
        val oneOf = root.getValue("\$defs").jsonObject.getValue("KweaveNode").jsonObject.getValue("oneOf").jsonArray

        fun defFor(type: String): JsonObject {
            val entry = oneOf.firstOrNull {
                it.jsonObject["properties"]?.jsonObject?.get("type")?.jsonObject?.get("const")?.jsonPrimitive?.content == type
            }
            return assertNotNull(entry, "schema should contain a node def for $type").jsonObject
        }

        fun requiredOf(type: String): List<String> =
            defFor(type).getValue("required").jsonArray.map { it.jsonPrimitive.content }

        assertTrue("amount" in requiredOf("coupon"))
        assertTrue("deadline" in requiredOf("countdown"))
        assertTrue("imageUrl" in requiredOf("banner"))
        assertTrue("title" in requiredOf("collapsible"))
        assertTrue("content" in requiredOf("collapsible"))
        assertEquals(listOf("type"), requiredOf("skeleton"))

        // `content` prop of collapsible is typed as a recursive KweaveNode reference
        val collapsibleContent = defFor("collapsible").getValue("properties").jsonObject.getValue("content").jsonObject
        assertEquals("#/\$defs/KweaveNode", collapsibleContent["\$ref"]?.jsonPrimitive?.content)

        // Primitive props carry their declared JSON types
        assertEquals(
            "boolean",
            defFor("coupon").getValue("properties").jsonObject.getValue("claimed").jsonObject["type"]?.jsonPrimitive?.content,
        )
        assertEquals(
            "integer",
            defFor("skeleton").getValue("properties").jsonObject.getValue("lines").jsonObject["type"]?.jsonPrimitive?.content,
        )
    }
}
