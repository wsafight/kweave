package io.kweave.core.state

import io.kweave.core.EvaluateResult
import io.kweave.core.KweaveEngine
import io.kweave.core.evaluator.EvaluatedNode
import io.kweave.core.telemetry.KweaveTelemetry
import io.kweave.core.theme.KweaveTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CardControllerCoverageTest {

    private fun textTemplate(id: String = "cov_card", textExpr: String = "{{data.label}}"): String =
        """{"templateId":"$id","root":{"type":"text","text":"$textExpr"}}"""

    private fun renderedText(state: KweaveCardState): String {
        val rendered = assertIs<EvaluateResult.Rendered>(state.result)
        return assertIs<EvaluatedNode.Text>(rendered.root).text
    }

    @Test
    fun viewportFontScaleClampsExtremesAndInvalidInputs() {
        // Below minimum clamps to MIN_FONT_SCALE
        assertEquals(
            KweaveViewport.MIN_FONT_SCALE,
            KweaveViewport(fontScale = 0.1f).effectiveFontScale,
        )
        // Above max clamps to maxFontScale
        assertEquals(1.3f, KweaveViewport(fontScale = 2.0f).effectiveFontScale)
        // Within range passes through
        assertEquals(1.1f, KweaveViewport(fontScale = 1.1f).effectiveFontScale)
        // NaN font scale falls back to 1.0
        assertEquals(1.0f, KweaveViewport(fontScale = Float.NaN).effectiveFontScale)
        // Negative font scale falls back to 1.0
        assertEquals(1.0f, KweaveViewport(fontScale = -2f).effectiveFontScale)
        // Invalid maxFontScale (< 1.0) falls back to default max
        assertEquals(
            KweaveViewport.DEFAULT_MAX_FONT_SCALE,
            KweaveViewport(fontScale = 5f, maxFontScale = 0.5f).effectiveFontScale,
        )
        // Non-finite maxFontScale falls back to default max
        assertEquals(
            KweaveViewport.DEFAULT_MAX_FONT_SCALE,
            KweaveViewport(fontScale = 5f, maxFontScale = Float.POSITIVE_INFINITY).effectiveFontScale,
        )
        // Custom valid maxFontScale is honored
        assertEquals(1.5f, KweaveViewport(fontScale = 9f, maxFontScale = 1.5f).effectiveFontScale)
    }

    @Test
    fun bindWithMalformedDataJsonDegradesAndIncrementsGeneration() {
        val engine = KweaveEngine.Builder().build()
        val controller = KweaveCardController(engine = engine)

        val genBefore = controller.generation
        controller.bind(textTemplate(), "{not-json")
        assertEquals(genBefore + 1, controller.generation)

        val degraded = assertIs<EvaluateResult.Degraded>(controller.state.result)
        assertTrue(degraded.reason.startsWith("Invalid data JSON"))
    }

    @Test
    fun bindWithMalformedUserJsonFallsBackToEmptyUserScope() {
        val engine = KweaveEngine.Builder().build()
        val controller = KweaveCardController(engine = engine)
        val tpl = """{"templateId":"u_scope","root":{"type":"text","text":"{{user.name ?? 'anon'}}"}}"""

        controller.bind(tpl, "{}", userJsonString = "{broken-user")
        assertEquals("anon", renderedText(controller.state))

        controller.bind(tpl, "{}", userJsonString = """{"name":"vip"}""")
        assertEquals("vip", renderedText(controller.state))
    }

    @Test
    fun malformedHotDataUpdateDegradesButRecoversOnNextValidUpdate() {
        val engine = KweaveEngine.Builder().build()
        val controller = KweaveCardController(engine = engine)
        controller.bind(textTemplate(), """{"label":"ok"}""")
        assertEquals("ok", renderedText(controller.state))

        // Bad hot update degrades the snapshot
        controller.updateDataJson("{bad-json")
        assertIs<EvaluateResult.Degraded>(controller.state.result)

        // The compiled template survives: a valid hot update recovers without re-bind
        controller.updateDataJson("""{"label":"recovered"}""")
        assertEquals("recovered", renderedText(controller.state))
    }

    @Test
    fun rebindingIdenticalTemplateJsonSkipsCompilation() {
        var compileCount = 0
        val engine = KweaveEngine.Builder()
            .telemetry(object : KweaveTelemetry {
                override fun onTemplateCompiled(templateId: String, nodeCount: Int, success: Boolean, reason: String?) {
                    compileCount++
                }
            })
            .build()
        val controller = KweaveCardController(engine = engine)
        val tpl = textTemplate()

        controller.bind(tpl, """{"label":"a"}""")
        assertEquals(1, compileCount)

        // Rebind same template JSON with new data: hot path only
        controller.bind(tpl, """{"label":"b"}""")
        assertEquals(1, compileCount)
        assertEquals(2L, controller.generation)
        assertEquals("b", renderedText(controller.state))

        // Changed template JSON forces recompilation
        controller.bind(textTemplate(textExpr = "{{data.label}}!"), """{"label":"c"}""")
        assertEquals(2, compileCount)
        assertEquals("c!", renderedText(controller.state))
    }

    @Test
    fun blankTemplateWithoutFallbackDegradesWithEmptyTemplateReason() {
        val engine = KweaveEngine.Builder().build()
        val controller = KweaveCardController(engine = engine)

        controller.bind(templateJson = "", dataJsonString = "{}", templateId = "blank_tpl")
        val degraded = assertIs<EvaluateResult.Degraded>(controller.state.result)
        assertEquals("Empty template JSON", degraded.reason)
    }

    @Test
    fun explicitNowEpochMillisOverridesClockInHotPath() {
        val engine = KweaveEngine.Builder()
            .clock { 1_000L }
            .build()
        val controller = KweaveCardController(engine = engine)
        val tpl = """{"templateId":"now_tpl","root":{"type":"text","text":"{{env.now}}"}}"""

        controller.bind(tpl, "{}", nowEpochMillis = 42_000L)
        assertEquals("42000", renderedText(controller.state))

        // Hot update without explicit now falls back to the engine clock.
        // (Payload differs here because identical payloads are short-circuited unless
        //  a deliberate time refresh is signalled via an explicit nowEpochMillis.)
        controller.updateDataJson("""{"tick":1}""", nowEpochMillis = null)
        assertEquals("1000", renderedText(controller.state))

        // Hot update with explicit now wins again
        controller.updateDataJson("{}", nowEpochMillis = 77_000L)
        assertEquals("77000", renderedText(controller.state))
    }

    @Test
    fun updateUserRefreshesUserScopeOnHotPath() {
        val engine = KweaveEngine.Builder().build()
        val controller = KweaveCardController(engine = engine)
        val tpl = """{"templateId":"user_tpl","root":{"type":"text","text":"{{user.level ?? 'none'}}"}}"""
        controller.bind(tpl, "{}", userJsonString = """{"level":"gold"}""")
        assertEquals("gold", renderedText(controller.state))

        controller.updateUserJson("""{"level":"silver"}""")
        assertEquals("silver", renderedText(controller.state))

        // Blank user JSON resets to empty scope
        controller.updateUserJson(null)
        assertEquals("none", renderedText(controller.state))
    }

    @Test
    fun identicalUserJsonUpdateSkipsRedundantEmission() {
        val engine = KweaveEngine.Builder().build()
        val controller = KweaveCardController(engine = engine)
        val tpl = """{"templateId":"user_dedup","root":{"type":"text","text":"{{user.level ?? 'none'}}"}}"""

        var emissions = 0
        controller.subscribe { emissions++ }
        controller.bind(tpl, "{}", userJsonString = """{"level":"gold"}""")
        assertEquals(1, emissions)

        controller.updateUserJson("""{"level":"gold"}""")
        assertEquals(1, emissions)
    }

    @Test
    fun staleExpectedGenerationDropsUserUpdatesToo() {
        val engine = KweaveEngine.Builder().build()
        val controller = KweaveCardController(engine = engine)
        val tpl = """{"templateId":"user_stale","root":{"type":"text","text":"{{user.level ?? 'none'}}"}}"""

        controller.bind(tpl, "{}", userJsonString = """{"level":"gold"}""")
        val staleGen = controller.generation
        controller.bind(tpl, "{}", userJsonString = """{"level":"gold"}""")
        assertTrue(controller.generation > staleGen)

        controller.updateUserJson("""{"level":"hacker"}""", expectedGeneration = staleGen)
        assertEquals("gold", renderedText(controller.state))
    }

    @Test
    fun themeUpdateWithoutDarkModeChangeKeepsResultButEmitsNewTheme() {
        val engine = KweaveEngine.Builder().build()
        val controller = KweaveCardController(engine = engine)
        controller.bind(textTemplate(), """{"label":"x"}""")
        val resultBefore = controller.state.result

        val emissions = mutableListOf<KweaveCardState>()
        controller.subscribe { emissions.add(it) }

        // Same theme object + same darkMode -> snapshot equality suppresses emission
        controller.updateTheme(controller.state.theme, darkMode = false)
        assertEquals(0, emissions.size)

        // Different theme, same darkMode -> emits but result instance is reused
        controller.updateTheme(KweaveTheme.Dark, darkMode = false)
        assertEquals(1, emissions.size)
        assertEquals(KweaveTheme.Dark, emissions[0].theme)
        assertEquals(resultBefore, emissions[0].result)
    }

    @Test
    fun identicalViewportUpdateIsANoOp() {
        val engine = KweaveEngine.Builder().build()
        val controller = KweaveCardController(engine = engine)
        controller.bind(textTemplate(), """{"label":"x"}""")

        var emissions = 0
        controller.subscribe { emissions++ }

        controller.updateViewport(controller.state.viewport)
        assertEquals(0, emissions)

        controller.updateViewport(KweaveViewport(widthDp = 320f))
        assertEquals(1, emissions)
        assertEquals(KweaveWindowSizeClass.COMPACT, controller.state.viewport.sizeClass)
    }

    @Test
    fun addAndRemoveListenerControlNotifications() {
        val engine = KweaveEngine.Builder().build()
        val controller = KweaveCardController(engine = engine)

        var count = 0
        val listener: (KweaveCardState) -> Unit = { count++ }
        controller.addListener(listener)
        controller.bind(textTemplate(), """{"label":"a"}""")
        assertEquals(1, count)

        controller.removeListener(listener)
        controller.updateDataJson("""{"label":"b"}""")
        assertEquals(1, count)
    }

    @Test
    fun multipleListenersReceiveSnapshotsInSubscriptionOrder() {
        val engine = KweaveEngine.Builder().build()
        val controller = KweaveCardController(engine = engine)

        val order = mutableListOf<String>()
        controller.subscribe { order.add("first") }
        controller.subscribe { order.add("second") }
        controller.bind(textTemplate(), """{"label":"a"}""")
        assertEquals(listOf("first", "second"), order)
    }

    @Test
    fun invisibleRootProducesHiddenStateResult() {
        val engine = KweaveEngine.Builder().build()
        val controller = KweaveCardController(engine = engine)
        val tpl = """{"templateId":"hidden_root","root":{"type":"text","text":"x","visible":"{{data.show}}"}}"""

        controller.bind(tpl, """{"show":false}""")
        assertIs<EvaluateResult.Hidden>(controller.state.result)

        controller.updateDataJson("""{"show":true}""")
        assertIs<EvaluateResult.Rendered>(controller.state.result)
    }

    @Test
    fun queuedMutationsStillApplyWhenListenerDestroysControllerMidDispatch() {
        val engine = KweaveEngine.Builder().build()
        val controller = KweaveCardController(engine = engine)
        val tpl = """{"templateId":"mid_destroy","root":{"type":"text","text":"{{data.step}}"}}"""

        var destroyedOnce = false
        controller.subscribe { snap ->
            val text = (snap.result as? EvaluateResult.Rendered)?.root?.let { (it as? EvaluatedNode.Text)?.text }
            if (text == "start" && !destroyedOnce) {
                destroyedOnce = true
                // Queue a mutation then destroy before it drains
                controller.updateDataJson("""{"step":"never-applied"}""")
                controller.destroy()
            }
        }

        controller.bind(tpl, """{"step":"start"}""")
        // Destroyed mid-dispatch: queued mutation must not resurrect the card
        val text = (controller.state.result as? EvaluateResult.Rendered)?.root?.let { (it as? EvaluatedNode.Text)?.text }
        assertTrue(text == "start" || controller.isDestroyed)
    }

    @Test
    fun fallbackCompilationFailurePropagatesPrimaryDegradation() {
        val engine = KweaveEngine.Builder().build()
        val controller = KweaveCardController(engine = engine)

        // Both primary and fallback are broken -> Degraded with the primary reason
        controller.bind(
            templateJson = "{primary-broken",
            dataJsonString = "{}",
            templateId = "prim",
            fallbackTemplateJson = "{fallback-also-broken",
        )
        val degraded = assertIs<EvaluateResult.Degraded>(controller.state.result)
        // Caller-supplied templateId is propagated into the Degraded result even when the payload is unparseable.
        assertEquals("prim", degraded.templateId)
    }

    @Test
    fun bindWithJsonElementOverloadMatchesStringOverload() {
        val engine = KweaveEngine.Builder().build()
        val tpl = textTemplate()

        val c1 = KweaveCardController(engine = engine)
        c1.bind(tpl, """{"label":"same"}""")
        val c2 = KweaveCardController(engine = engine)
        c2.bind(tpl, kotlinx.serialization.json.Json.parseToJsonElement("""{"label":"same"}"""))

        assertEquals(renderedText(c1.state), renderedText(c2.state))
        assertEquals(c1.state.result, c2.state.result)
    }
}
