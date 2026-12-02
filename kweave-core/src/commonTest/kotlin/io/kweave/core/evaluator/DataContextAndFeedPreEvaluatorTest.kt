package io.kweave.core.evaluator

import io.kweave.core.EvaluateResult
import io.kweave.core.KweaveEngine
import io.kweave.core.compiler.DataPath
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class DataContextAndFeedPreEvaluatorTest {

    private val richData = Json.parseToJsonElement(
        """
        {
          "user": { "name": "Alice", "vip": true, "empty": "" },
          "tags": ["vip", "promo"],
          "emptyList": [],
          "nested": { "list": [ { "id": 1 }, { "id": 2 } ] },
          "nullable": null,
          "count": 42
        }
        """.trimIndent()
    )

    private fun ctx(
        dataJson: String? = null,
        userJson: String = "{}",
        now: Long = 1000L,
        platform: String = "ios",
        darkMode: Boolean = false,
        locals: Map<String, kotlinx.serialization.json.JsonElement> = emptyMap(),
    ): DataContext = DataContext(
        data = dataJson?.let { Json.parseToJsonElement(it) } ?: richData,
        user = Json.parseToJsonElement(userJson),
        env = KweaveEnv(now = now, platform = platform, darkMode = darkMode),
        locals = locals,
    )

    private fun resolve(ctx: DataContext, path: String) = ctx.resolve(
        assertNotNull(DataPath.parse(path), "path '$path' must parse")
    )

    // ---------- DataContext.resolve ----------

    @Test
    fun nestedObjectAndArrayPathsResolve() {
        val c = ctx()
        assertEquals("Alice", resolve(c, "data.user.name")?.let { (it as JsonPrimitive).content })
        assertEquals(JsonPrimitive(true), resolve(c, "data.user.vip"))
        assertEquals(JsonPrimitive("vip"), resolve(c, "data.tags[0]"))
        assertEquals(JsonPrimitive("promo"), resolve(c, "data.tags[1]"))
        assertEquals(JsonPrimitive(1), resolve(c, "data.nested.list[0].id"))
        assertEquals(JsonPrimitive(2), resolve(c, "data.nested.list[1].id"))
        assertEquals(JsonPrimitive(42), resolve(c, "data.count"))
    }

    @Test
    fun missingPropertiesAndNullValuesResolveToNull() {
        val c = ctx()
        assertNull(resolve(c, "data.missing"))
        assertNull(resolve(c, "data.missing.deep.field"))
        assertNull(resolve(c, "data.nullable"))
        assertNull(resolve(c, "data.nullable.anything"))
        assertNull(resolve(c, "data.count.propertyOnNumber"))
    }

    @Test
    fun lengthAndIsEmptyPseudoPropertiesWork() {
        val c = ctx()
        assertEquals(JsonPrimitive(2), resolve(c, "data.tags.length"))
        assertEquals(JsonPrimitive(false), resolve(c, "data.tags.isEmpty"))
        assertEquals(JsonPrimitive(0), resolve(c, "data.emptyList.length"))
        assertEquals(JsonPrimitive(true), resolve(c, "data.emptyList.isEmpty"))
        assertEquals(JsonPrimitive(5), resolve(c, "data.user.name.length"))
        assertEquals(JsonPrimitive(false), resolve(c, "data.user.name.isEmpty"))
        assertEquals(JsonPrimitive(true), resolve(c, "data.user.empty.isEmpty"))
        // Unsupported pseudo-property on arrays/strings and on non-primitives
        assertNull(resolve(c, "data.tags.size"))
        assertNull(resolve(c, "data.user.size"))
    }

    @Test
    fun arrayIndexingIsBoundsCheckedAndTypeChecked() {
        val c = ctx()
        assertNull(resolve(c, "data.tags[2]"))
        assertNull(resolve(c, "data.tags[99]"))
        assertNull(resolve(c, "data.count[0]")) // indexing into non-array
        assertNull(resolve(c, "data.user.name[0]")) // indexing into string
    }

    @Test
    fun envScopeResolvesDirectly() {
        val c = ctx(now = 123_456L, platform = "android", darkMode = true)
        assertEquals(JsonPrimitive(123_456L), resolve(c, "env.now"))
        assertEquals(JsonPrimitive("android"), resolve(c, "env.platform"))
        assertEquals(JsonPrimitive(true), resolve(c, "env.darkMode"))
        assertNull(resolve(c, "env.unknownProp"))
        assertNull(resolve(c, "env[0]")) // first env segment must be a property
        val bareEnv = resolve(c, "env")
        assertIs<JsonObject>(bareEnv)
        assertEquals(JsonPrimitive(123_456L), bareEnv["now"])
        assertEquals(JsonPrimitive("android"), bareEnv["platform"])
        assertEquals(JsonPrimitive(true), bareEnv["darkMode"])
    }

    @Test
    fun userScopeResolves() {
        val c = ctx(userJson = """{"vip": true, "name": "Bob"}""")
        assertEquals(JsonPrimitive(true), resolve(c, "user.vip"))
        assertEquals(JsonPrimitive("Bob"), resolve(c, "user.name"))
        assertNull(resolve(c, "user.missing"))
    }

    @Test
    fun unknownRootFallsBackToLocalsThenNull() {
        val c = ctx(locals = mapOf("theme" to JsonPrimitive("dark")))
        assertEquals(JsonPrimitive("dark"), resolve(c, "theme"))
        assertNull(resolve(c, "unknownRoot"))
    }

    @Test
    fun withLocalFramesResolveItemsAndShadowing() {
        val base = ctx()
        val outer = base.withLocal(alias = "item", item = JsonPrimitive("outer-item"), index = 0)
        assertEquals(JsonPrimitive("outer-item"), resolve(outer, "item"))
        assertEquals(JsonPrimitive(0), resolve(outer, "index"))

        // Inner frame shadows the outer alias
        val inner = outer.withLocal(alias = "item", item = JsonPrimitive("inner-item"), index = 3)
        assertEquals(JsonPrimitive("inner-item"), resolve(inner, "item"))
        assertEquals(JsonPrimitive(3), resolve(inner, "index"))

        // A differently-named inner alias does not shadow; lookup walks the parent chain
        val innerOther = outer.withLocal(alias = "sub", item = JsonPrimitive("sub-item"), index = 7)
        assertEquals(JsonPrimitive("sub-item"), resolve(innerOther, "sub"))
        assertEquals(JsonPrimitive("outer-item"), resolve(innerOther, "item"))
        // `index` always resolves from the innermost frame
        assertEquals(JsonPrimitive(7), resolve(innerOther, "index"))

        // Item properties/indexes resolve through the frame alias
        val aliased = base.withLocal(
            alias = "coupon",
            item = Json.parseToJsonElement("""{"id": "c9", "tags": ["x", "y"]}"""),
            index = 2,
        )
        assertEquals(JsonPrimitive("c9"), resolve(aliased, "coupon.id"))
        assertEquals(JsonPrimitive("y"), resolve(aliased, "coupon.tags[1]"))
    }

    @Test
    fun localsFallbackAppliesWhenFrameExistsButDoesNotMatch() {
        val base = ctx(locals = mapOf("theme" to JsonPrimitive("dark")))
        val framed = base.withLocal(alias = "item", item = JsonPrimitive("x"), index = 0)
        assertEquals(JsonPrimitive("dark"), resolve(framed, "theme"))
    }

    // ---------- KweaveFeedPreEvaluator ----------

    private val templateJson = """{"templateId":"t","root":{"type":"text","text":"hi"}}"""

    private fun engine(): KweaveEngine = KweaveEngine.Builder()
        .clock { 1_000L }
        .build()

    private fun request(key: String) = FeedCardRequest(
        cardKey = key,
        templateJson = templateJson,
        dataJson = "{}",
    )

    @Test
    fun preEvaluateCountsOnlyNewlyEvaluatedCards() {
        val pre = KweaveFeedPreEvaluator(engine(), maxCapacity = 8)
        assertEquals(3, pre.preEvaluate(listOf(request("a"), request("b"), request("c"))))
        assertEquals(3, pre.size)
        // All keys already cached -> nothing re-evaluated
        assertEquals(0, pre.preEvaluate(listOf(request("a"), request("b"))))
        // Mixed batch counts only the new key
        assertEquals(1, pre.preEvaluate(listOf(request("a"), request("d"))))
        assertEquals(4, pre.size)
    }

    @Test
    fun peekReturnsWithoutConsuming() {
        val pre = KweaveFeedPreEvaluator(engine(), maxCapacity = 8)
        pre.preEvaluate(listOf(request("a")))
        val peeked = pre.peek("a")
        assertIs<EvaluateResult.Rendered>(peeked)
        assertEquals("t", peeked.templateId)
        assertEquals(1, pre.size)
        // Peeking again returns the same cached result
        assertIs<EvaluateResult.Rendered>(pre.peek("a"))
        assertNull(pre.peek("missing"))
    }

    @Test
    fun consumeRemovesTheEntry() {
        val pre = KweaveFeedPreEvaluator(engine(), maxCapacity = 8)
        pre.preEvaluate(listOf(request("a")))
        assertIs<EvaluateResult.Rendered>(pre.consume("a"))
        assertEquals(0, pre.size)
        assertNull(pre.consume("a"))
        assertNull(pre.consume("missing"))
    }

    @Test
    fun invalidateAndClearRemoveEntries() {
        val pre = KweaveFeedPreEvaluator(engine(), maxCapacity = 8)
        pre.preEvaluate(listOf(request("a"), request("b")))
        pre.invalidate("a")
        assertNull(pre.peek("a"))
        assertEquals(1, pre.size)
        pre.clear()
        assertEquals(0, pre.size)
        assertNull(pre.peek("b"))
    }

    @Test
    fun lruEvictionDropsEldestInsertionBeyondCapacity() {
        val pre = KweaveFeedPreEvaluator(engine(), maxCapacity = 2)
        pre.preEvaluate(listOf(request("a"), request("b")))
        assertEquals(2, pre.size)
        pre.preEvaluate(listOf(request("c")))
        assertEquals(2, pre.size)
        assertNull(pre.peek("a"), "eldest entry 'a' must be evicted")
        assertIs<EvaluateResult.Rendered>(pre.peek("b"))
        assertIs<EvaluateResult.Rendered>(pre.peek("c"))
    }

    @Test
    fun constructorRejectsNonPositiveCapacity() {
        assertFailsWith<IllegalArgumentException> {
            KweaveFeedPreEvaluator(engine(), maxCapacity = 0)
        }
        assertFailsWith<IllegalArgumentException> {
            KweaveFeedPreEvaluator(engine(), maxCapacity = -1)
        }
    }
}
