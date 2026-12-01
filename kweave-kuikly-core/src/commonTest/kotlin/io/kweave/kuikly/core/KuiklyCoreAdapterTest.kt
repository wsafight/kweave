package io.kweave.kuikly.core

import com.tencent.kuikly.core.base.Color
import io.kweave.core.KweaveEngine
import io.kweave.core.evaluator.EvaluatedAction
import io.kweave.core.evaluator.EvaluatedNode
import io.kweave.core.evaluator.EvaluatedTrack
import io.kweave.core.registry.KweaveActionHandler
import io.kweave.core.registry.KweaveTrackHandler
import io.kweave.core.render.ExposureTracker
import io.kweave.core.render.KweaveRenderContext
import io.kweave.core.state.KweaveViewport
import io.kweave.core.state.KweaveWindowSizeClass
import io.kweave.core.theme.KweaveTheme
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals

class KuiklyCoreAdapterTest {

    @Test
    fun themeMapperResolvesLightDarkAndFallbackColors() {
        assertEquals(Color(0xFFFFFFFF).toString(), KuiklyThemeMapper.color(KweaveTheme.Light, "surface.card").toString())
        assertEquals(Color(0xFF1C1E22).toString(), KuiklyThemeMapper.color(KweaveTheme.Dark, "surface.card").toString())
        assertEquals(Color(0xFFABCDEF).toString(), KuiklyThemeMapper.color(KweaveTheme.Light, "missing.color", 0xFFABCDEF).toString())
    }

    @Test
    fun kuiklyRenderContextDelegatesClicksExposuresAndViewportSizeClass() {
        var now = 0L
        val clicks = mutableListOf<String>()
        val exposures = mutableListOf<String>()
        val dispatches = mutableListOf<String>()

        val engine = KweaveEngine.Builder().allowedDispatchNames(setOf("ping")).build()
        val trackHandler = object : KweaveTrackHandler {
            override fun onClick(spm: String, eventId: String?, params: JsonObject) {
                clicks.add(spm)
            }
            override fun onExpose(spm: String, eventId: String?, params: JsonObject) {
                exposures.add(spm)
            }
        }
        val tracker = ExposureTracker(clock = { now }, trackHandler = trackHandler)
        val kuiklyCtx = KuiklyRenderContext(
            core = KweaveRenderContext(
                engine = engine,
                theme = KweaveTheme.Dark,
                actionHandler = object : KweaveActionHandler {
                    override fun onNavigate(url: String, fallbackUrl: String?) {}
                    override fun onDispatch(name: String, params: JsonObject) {
                        dispatches.add(name)
                    }
                },
                trackHandler = trackHandler,
                exposureTracker = tracker,
            ),
            viewport = KweaveViewport(widthDp = 720f),
        )

        assertEquals(KweaveWindowSizeClass.EXPANDED, kuiklyCtx.viewport.sizeClass)
        assertEquals(KweaveTheme.Dark, kuiklyCtx.theme)

        val node = EvaluatedNode.Text(
            key = "root/0",
            text = "Tap me",
            textStyle = "body",
            color = null,
            maxLines = 1,
            ellipsis = true,
            align = null,
            margin = null,
            accessibilityLabel = null,
            action = EvaluatedAction.Dispatch("ping", JsonObject(emptyMap())),
            track = EvaluatedTrack("card.tap", null, JsonObject(emptyMap())),
        )

        kuiklyCtx.handleClick(node)
        assertEquals(listOf("card.tap"), clicks)
        assertEquals(listOf("ping"), dispatches)

        kuiklyCtx.handleVisibility(node, 0.8f)
        now += 350L
        tracker.flushPending()
        assertEquals(listOf("card.tap"), exposures)
    }

    @Test
    fun hostCanRegisterCustomOverrideRendererForBuiltInPrimitive() {
        val customButton = object : KuiklyNodeOverrideRenderer {
            override val type: String = "button"
            override fun com.tencent.kuikly.core.base.ViewContainer<*, *>.renderOverride(
                node: EvaluatedNode,
                ctx: KuiklyRenderContext,
            ) {
                // Custom host button UI implementation
            }
        }
        val engine = KweaveEngine.Builder()
            .registerComponent(customButton)
            .build()

        val resolved = engine.componentRegistry.get("button")
        assertEquals(customButton, resolved)
    }
}
