package io.kweave.core

import io.kweave.core.debug.KweaveInspector
import io.kweave.core.evaluator.EvaluatedNode
import io.kweave.core.state.KweaveCardController
import io.kweave.core.state.KweaveCardState
import io.kweave.core.state.KweaveViewport
import io.kweave.core.state.KweaveWindowSizeClass
import io.kweave.core.telemetry.KweaveTelemetry
import io.kweave.core.theme.KweaveTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class KweaveCardControllerTest {

    @Test
    fun controllerHotUpdatesDataWithoutRecompilingTemplateAndReactsToThemeAndViewport() {
        var compileCount = 0
        val engine = KweaveEngine.Builder()
            .telemetry(object : KweaveTelemetry {
                override fun onTemplateCompiled(templateId: String, nodeCount: Int, success: Boolean, reason: String?) {
                    compileCount++
                }
            })
            .build()

        val controller = KweaveCardController(engine = engine, platform = "ios")
        val emissions = mutableListOf<KweaveCardState>()
        val unsubscribe = controller.subscribe { emissions.add(it) }

        val template = """
            {
              "templateId": "ctrl_card",
              "templateHash": "h1",
              "root": {
                "type": "column",
                "children": [
                  { "type": "text", "text": "Coupon: {{data.claimed}}" },
                  { "type": "text", "text": "Dark", "visible": "{{env.darkMode == true}}" }
                ]
              }
            }
        """.trimIndent()

        // 1. Initial bind compiles template once and increments generation
        controller.bind(template, """{"claimed": false}""", templateId = "ctrl_card", templateHash = "h1")
        assertEquals(1, compileCount)
        assertEquals(1L, controller.generation)
        val firstCol = assertIs<EvaluatedNode.Column>(assertIs<EvaluateResult.Rendered>(controller.state.result).root)
        assertEquals(1, firstCol.children.size)
        assertEquals("Coupon: false", assertIs<EvaluatedNode.Text>(firstCol.children[0]).text)

        // 2. Identical data update produces equal snapshot -> no redundant listener notification
        controller.updateDataJson("""{"claimed": false}""")
        assertEquals(1, emissions.size)

        // 3. Hot-path data update does NOT recompile template
        controller.updateDataJson("""{"claimed": true}""")
        assertEquals(1, compileCount)
        val secondCol = assertIs<EvaluatedNode.Column>(assertIs<EvaluateResult.Rendered>(controller.state.result).root)
        assertEquals("Coupon: true", assertIs<EvaluatedNode.Text>(secondCol.children[0]).text)

        // 4. Dark mode theme switch re-evaluates env.darkMode without recompiling template
        controller.updateTheme(KweaveTheme.Dark, darkMode = true)
        assertEquals(1, compileCount)
        val darkCol = assertIs<EvaluatedNode.Column>(assertIs<EvaluateResult.Rendered>(controller.state.result).root)
        assertEquals(2, darkCol.children.size)
        assertEquals(KweaveTheme.Dark, controller.state.theme)

        // 5. Viewport switch triggers compact -> expanded breakpoint
        controller.updateViewport(KweaveViewport(widthDp = 800f))
        assertEquals(KweaveWindowSizeClass.EXPANDED, controller.state.viewport.sizeClass)
        assertEquals(4, emissions.size)

        // 6. Unsubscribe stops further notifications
        unsubscribe()
        controller.updateViewport(KweaveViewport(widthDp = 390f))
        assertEquals(4, emissions.size)

        // 7. Inspector snapshot formats tree cleanly
        val snapshot = KweaveInspector.inspect(controller.state.result)
        assertEquals("RENDERED", snapshot.status)
        assertEquals(3, snapshot.nodeCount)
        assertTrue(snapshot.treeDump.contains("Coupon: true"))
        assertTrue(snapshot.treeDump.contains("Dark"))
    }

    @Test
    fun staleAsyncUpdateIsDroppedAfterCardRecycleBind() {
        val engine = KweaveEngine.Builder().build()
        val controller = KweaveCardController(engine = engine)
        val tpl = """{"templateId":"feed_card","root":{"type":"text","text":"{{data.label}}"}}"""

        // Bind card A (generation = 1)
        controller.bind(tpl, """{"label":"Card A"}""")
        val cardAGen = controller.generation
        assertEquals(1L, cardAGen)

        // Feed recycles the view and binds card B (generation = 2)
        controller.bind(tpl, """{"label":"Card B"}""")
        assertEquals(2L, controller.generation)

        // Late async response from Card A arrives with expectedGeneration = 1 -> MUST be ignored!
        controller.updateDataJson("""{"label":"Card A Claimed"}""", expectedGeneration = cardAGen)
        val root = assertIs<EvaluatedNode.Text>(assertIs<EvaluateResult.Rendered>(controller.state.result).root)
        assertEquals("Card B", root.text)

        // Fresh async response for Card B (expectedGeneration = 2) -> applied!
        controller.updateDataJson("""{"label":"Card B Claimed"}""", expectedGeneration = controller.generation)
        val updated = assertIs<EvaluatedNode.Text>(assertIs<EvaluateResult.Rendered>(controller.state.result).root)
        assertEquals("Card B Claimed", updated.text)
    }

    @Test
    fun reentrantMutationsInsideListenerAreQueuedInStrictFifoOrder() {
        val engine = KweaveEngine.Builder().build()
        val controller = KweaveCardController(engine = engine)
        val tpl = """{"templateId":"reentry","root":{"type":"text","text":"{{data.step}}"}}"""

        val observedSteps = mutableListOf<String>()
        var triggeredReentry = false
        controller.subscribe { snap ->
            val text = (snap.result as? EvaluateResult.Rendered)?.root?.let { (it as EvaluatedNode.Text).text }
            if (text != null) {
                observedSteps.add(text)
                if (text == "step-1" && !triggeredReentry) {
                    triggeredReentry = true
                    controller.updateDataJson("""{"step":"step-2"}""")
                    controller.updateDataJson("""{"step":"step-3"}""")
                }
            }
        }

        controller.bind(tpl, """{"step":"step-1"}""")
        assertEquals(listOf("step-1", "step-2", "step-3"), observedSteps)
    }

    @Test
    fun destroyIsIdempotentAndIgnoresSubsequentMutations() {
        val engine = KweaveEngine.Builder().build()
        val controller = KweaveCardController(engine = engine)
        val tpl = """{"templateId":"lifecycle","root":{"type":"text","text":"{{data.v}}"}}"""

        var notifications = 0
        controller.subscribe { notifications++ }
        controller.bind(tpl, """{"v":"initial"}""")
        assertEquals(1, notifications)
        assertFalse(controller.isDestroyed)

        controller.destroy()
        controller.destroy() // idempotent second call
        assertTrue(controller.isDestroyed)

        // All subsequent mutations and subscriptions are silently ignored
        controller.subscribe { notifications++ }
        controller.updateDataJson("""{"v":"after_destroy"}""")
        controller.bind(tpl, """{"v":"rebind_after_destroy"}""")
        assertEquals(1, notifications)
    }

    @Test
    fun fallbackTemplateJsonRescuesEmptyOrBrokenPrimaryTemplateWithLiveData() {
        val engine = KweaveEngine.Builder().build()
        val controller = KweaveCardController(engine = engine)
        val bundledFallback = """{"templateId":"bundled_vip","root":{"type":"text","text":"Fallback: {{data.name}}"}}"""

        // 1. Empty remote template -> falls back cleanly to bundled template with live data
        controller.bind(
            templateJson = "",
            dataJsonString = """{"name":"VIP User"}""",
            fallbackTemplateJson = bundledFallback,
        )
        val rendered1 = assertIs<EvaluateResult.Rendered>(controller.state.result)
        assertEquals("Fallback: VIP User", assertIs<EvaluatedNode.Text>(rendered1.root).text)

        // 2. Corrupted remote template -> falls back cleanly
        controller.bind(
            templateJson = "{broken_json",
            dataJsonString = """{"name":"Guest"}""",
            fallbackTemplateJson = bundledFallback,
        )
        val rendered2 = assertIs<EvaluateResult.Rendered>(controller.state.result)
        assertEquals("Fallback: Guest", assertIs<EvaluatedNode.Text>(rendered2.root).text)

        // 3. Broken primary without fallback -> Degraded (so degradedFallback UI slot activates)
        controller.bind(templateJson = "{broken_json", dataJsonString = "{}")
        assertIs<EvaluateResult.Degraded>(controller.state.result)
    }
}
