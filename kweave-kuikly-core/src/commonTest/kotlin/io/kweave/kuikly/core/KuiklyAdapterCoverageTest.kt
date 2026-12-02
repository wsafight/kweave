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
import io.kweave.kuikly.core.internal.computeHorizontalInsetDp
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame

class KuiklyAdapterCoverageTest {

    // ---------- KuiklyThemeMapper ----------

    @Test
    fun themeMapperResolvesEveryLightColorToken() {
        val expected = mapOf(
            "surface.page" to 0xFFF5F6F7,
            "surface.card" to 0xFFFFFFFF,
            "surface.subtle" to 0xFFF0F2F5,
            "text.primary" to 0xFF1F2329,
            "text.secondary" to 0xFF646A73,
            "text.muted" to 0xFF8F959E,
            "text.onBrand" to 0xFFFFFFFF,
            "brand" to 0xFFFF5500,
            "brand.primary" to 0xFFFF5500,
            "brand.subtle" to 0xFFFFF2EB,
            "border.subtle" to 0xFFE5E6EB,
            "border.strong" to 0xFFC9CDD4,
        )
        for ((token, hex) in expected) {
            assertEquals(Color(hex).toString(), KuiklyThemeMapper.color(KweaveTheme.Light, token).toString(), "token=$token")
        }
    }

    @Test
    fun themeMapperResolvesEveryDarkColorToken() {
        val expected = mapOf(
            "surface.page" to 0xFF111214,
            "surface.card" to 0xFF1C1E22,
            "surface.subtle" to 0xFF26292E,
            "text.primary" to 0xFFF2F3F5,
            "text.secondary" to 0xFFA6ABB5,
            "text.muted" to 0xFF7B818C,
            "text.onBrand" to 0xFFFFFFFF,
            "brand" to 0xFFFF6A1F,
            "brand.primary" to 0xFFFF6A1F,
            "brand.subtle" to 0xFF332018,
            "border.subtle" to 0xFF2E3138,
            "border.strong" to 0xFF454952,
        )
        for ((token, hex) in expected) {
            assertEquals(Color(hex).toString(), KuiklyThemeMapper.color(KweaveTheme.Dark, token).toString(), "token=$token")
        }
    }

    @Test
    fun themeMapperFallsBackOnNullUnknownAndEmptyTokens() {
        // null token -> default
        assertEquals(Color(0xFF1F2329).toString(), KuiklyThemeMapper.color(KweaveTheme.Light, null).toString())
        // unknown token -> caller-provided default
        assertEquals(Color(0xFFABCDEF).toString(), KuiklyThemeMapper.color(KweaveTheme.Light, "nope", 0xFFABCDEF).toString())
        // empty token is not a key in the map -> default
        assertEquals(Color(0xFF123456).toString(), KuiklyThemeMapper.color(KweaveTheme.Light, "", 0xFF123456).toString())
        // unknown token with library default
        assertEquals(Color(0xFF1F2329).toString(), KuiklyThemeMapper.color(KweaveTheme.Dark, "unknown.token").toString())
    }

    @Test
    fun themeMapperDarkAndLightDivergeOnSameToken() {
        val light = KuiklyThemeMapper.color(KweaveTheme.Light, "text.primary").toString()
        val dark = KuiklyThemeMapper.color(KweaveTheme.Dark, "text.primary").toString()
        kotlin.test.assertNotEquals(light, dark)
    }

    // ---------- computeHorizontalInsetDp (pure layout math) ----------

    @Test
    fun horizontalInsetIsZeroWhenNoPaddingOrMargin() {
        assertEquals(0f, computeHorizontalInsetDp(KweaveTheme.Light, null, null, null))
    }

    @Test
    fun horizontalInsetDoublesPaddingAndMarginBecauseBothSides() {
        // space.md = 12 -> 12*2 = 24
        assertEquals(24f, computeHorizontalInsetDp(KweaveTheme.Light, "space.md", null, null))
        // padding 12 + margin 8 -> (12+8)*2 = 40
        assertEquals(40f, computeHorizontalInsetDp(KweaveTheme.Light, "space.md", null, "space.sm"))
    }

    @Test
    fun horizontalInsetPrefersPaddingHorizontalOverPadding() {
        // paddingHorizontal space.lg=16 wins over padding space.md=12 -> 16*2 = 32
        assertEquals(32f, computeHorizontalInsetDp(KweaveTheme.Light, "space.md", "space.lg", null))
        // paddingHorizontal without padding
        assertEquals(8f, computeHorizontalInsetDp(KweaveTheme.Light, null, "space.xs", null))
    }

    @Test
    fun horizontalInsetUnknownTokensResolveToZero() {
        assertEquals(0f, computeHorizontalInsetDp(KweaveTheme.Light, "space.unknown", null, "margin.unknown"))
        // unknown padding but known margin -> only margin counts
        assertEquals(32f, computeHorizontalInsetDp(KweaveTheme.Light, "space.unknown", null, "space.lg"))
    }

    @Test
    fun horizontalInsetIsThemeIndependentForSharedSpacing() {
        // Light and Dark share the same spacing table
        assertEquals(
            computeHorizontalInsetDp(KweaveTheme.Light, "space.md", null, "space.md"),
            computeHorizontalInsetDp(KweaveTheme.Dark, "space.md", null, "space.md"),
        )
    }

    // ---------- KuiklyRenderContext width math ----------

    private fun stubCtx(viewportWidth: Float): KuiklyRenderContext {
        val engine = KweaveEngine.Builder().build()
        return KuiklyRenderContext(
            core = KweaveRenderContext(
                engine = engine,
                theme = KweaveTheme.Light,
                actionHandler = object : KweaveActionHandler {
                    override fun onNavigate(url: String, fallbackUrl: String?) {}
                    override fun onDispatch(name: String, params: JsonObject) {}
                },
            ),
            viewport = KweaveViewport(widthDp = viewportWidth),
        )
    }

    @Test
    fun availableWidthDefaultsToViewportWidth() {
        val ctx = stubCtx(390f)
        assertEquals(390f, ctx.availableWidthDp)
    }

    @Test
    fun withAvailableWidthCoercesToAtLeastOne() {
        val ctx = stubCtx(390f)
        assertEquals(100f, ctx.withAvailableWidth(100f).availableWidthDp)
        assertEquals(1f, ctx.withAvailableWidth(0f).availableWidthDp)
        assertEquals(1f, ctx.withAvailableWidth(-50f).availableWidthDp)
    }

    @Test
    fun withReducedWidthSubtractsInsetAndFloorsAtOne() {
        val ctx = stubCtx(390f)
        assertEquals(350f, ctx.withReducedWidth(40f).availableWidthDp)
        // inset larger than width -> floored to 1
        assertEquals(1f, ctx.withReducedWidth(10_000f).availableWidthDp)
    }

    @Test
    fun withReducedWidthIsIdentityForNonPositiveInset() {
        val ctx = stubCtx(390f)
        assertSame(ctx, ctx.withReducedWidth(0f))
        assertSame(ctx, ctx.withReducedWidth(-8f))
    }

    @Test
    fun withAvailableWidthKeepsViewportAndCoreReference() {
        val ctx = stubCtx(390f)
        val narrowed = ctx.withAvailableWidth(120f)
        assertNotSame(ctx, narrowed)
        assertEquals(ctx.viewport, narrowed.viewport)
        assertSame(ctx.core, narrowed.core)
    }

    @Test
    fun reducedWidthComposesAcrossNestedContainers() {
        val ctx = stubCtx(390f)
        val inner = ctx.withReducedWidth(24f).withReducedWidth(24f)
        assertEquals(342f, inner.availableWidthDp)
    }

    // ---------- KuiklyRenderContext viewport size class exposure ----------

    @Test
    fun viewportSizeClassFlipsAtExpandedBreakpoint() {
        val engine = KweaveEngine.Builder().build()
        fun ctxFor(width: Float) = KuiklyRenderContext(
            core = KweaveRenderContext(
                engine = engine,
                theme = KweaveTheme.Light,
                actionHandler = object : KweaveActionHandler {
                    override fun onNavigate(url: String, fallbackUrl: String?) {}
                    override fun onDispatch(name: String, params: JsonObject) {}
                },
            ),
            viewport = KweaveViewport(widthDp = width),
        )
        assertEquals(KweaveWindowSizeClass.COMPACT, ctxFor(599f).viewport.sizeClass)
        assertEquals(KweaveWindowSizeClass.EXPANDED, ctxFor(600f).viewport.sizeClass)
        assertEquals(KweaveWindowSizeClass.EXPANDED, ctxFor(1024f).viewport.sizeClass)
    }

    // ---------- KuiklyRenderContext click / visibility delegation edge cases ----------

    private class RecordingActionHandler : KweaveActionHandler {
        val navigations = mutableListOf<Pair<String, String?>>()
        val dispatches = mutableListOf<String>()
        override fun onNavigate(url: String, fallbackUrl: String?) {
            navigations.add(url to fallbackUrl)
        }
        override fun onDispatch(name: String, params: JsonObject) {
            dispatches.add(name)
        }
    }

    private class RecordingTrackHandler : KweaveTrackHandler {
        val clicks = mutableListOf<String>()
        val exposes = mutableListOf<String>()
        override fun onClick(spm: String, eventId: String?, params: JsonObject) {
            clicks.add(spm)
        }
        override fun onExpose(spm: String, eventId: String?, params: JsonObject) {
            exposes.add(spm)
        }
    }

    private fun textNode(
        key: String = "root/0",
        action: EvaluatedAction? = null,
        track: EvaluatedTrack? = null,
    ): EvaluatedNode.Text = EvaluatedNode.Text(
        key = key,
        text = "tap",
        textStyle = "body",
        color = null,
        maxLines = 1,
        ellipsis = true,
        align = null,
        margin = null,
        accessibilityLabel = null,
        action = action,
        track = track,
    )

    @Test
    fun handleClickWithoutActionStillFiresClickTelemetry() {
        val actions = RecordingActionHandler()
        val tracks = RecordingTrackHandler()
        val engine = KweaveEngine.Builder().build()
        val ctx = KuiklyRenderContext(
            core = KweaveRenderContext(
                engine = engine,
                theme = KweaveTheme.Light,
                actionHandler = actions,
                trackHandler = tracks,
            ),
            viewport = KweaveViewport(widthDp = 390f),
        )
        ctx.handleClick(textNode(track = EvaluatedTrack("card.view", null, JsonObject(emptyMap()))))
        assertEquals(listOf("card.view"), tracks.clicks)
        assertEquals(emptyList<Pair<String, String?>>(), actions.navigations)
        assertEquals(emptyList<String>(), actions.dispatches)
    }

    @Test
    fun handleClickWithoutTrackStillDispatchesAction() {
        val actions = RecordingActionHandler()
        val tracks = RecordingTrackHandler()
        val engine = KweaveEngine.Builder().allowedSchemes(setOf("myapp")).build()
        val ctx = KuiklyRenderContext(
            core = KweaveRenderContext(
                engine = engine,
                theme = KweaveTheme.Light,
                actionHandler = actions,
                trackHandler = tracks,
            ),
            viewport = KweaveViewport(widthDp = 390f),
        )
        ctx.handleClick(textNode(action = EvaluatedAction.Navigate("myapp://detail/1", "https://fallback.example.com")))
        assertEquals(listOf<Pair<String, String?>>("myapp://detail/1" to "https://fallback.example.com"), actions.navigations)
        assertEquals(emptyList<String>(), tracks.clicks)
    }

    @Test
    fun handleClickDebouncesRapidTapsWithinWindow() {
        var now = 1_000L
        val actions = RecordingActionHandler()
        val engine = KweaveEngine.Builder()
            .clock { now }
            .allowedDispatchNames(setOf("ping"))
            .build()
        val ctx = KuiklyRenderContext(
            core = KweaveRenderContext(
                engine = engine,
                theme = KweaveTheme.Light,
                actionHandler = actions,
                clickDebounceMs = 500L,
            ),
            viewport = KweaveViewport(widthDp = 390f),
        )
        val node = textNode(action = EvaluatedAction.Dispatch("ping", JsonObject(emptyMap())))

        ctx.handleClick(node)
        ctx.handleClick(node) // within window -> suppressed
        assertEquals(listOf("ping"), actions.dispatches)

        now += 499L
        ctx.handleClick(node) // still within window
        assertEquals(listOf("ping"), actions.dispatches)

        now += 1L // 500ms after first click
        ctx.handleClick(node)
        assertEquals(listOf("ping", "ping"), actions.dispatches)
    }

    @Test
    fun debounceWindowIsKeyedPerNode() {
        var now = 0L
        val actions = RecordingActionHandler()
        val engine = KweaveEngine.Builder()
            .clock { now }
            .allowedDispatchNames(setOf("ping"))
            .build()
        val ctx = KuiklyRenderContext(
            core = KweaveRenderContext(
                engine = engine,
                theme = KweaveTheme.Light,
                actionHandler = actions,
                clickDebounceMs = 500L,
            ),
            viewport = KweaveViewport(widthDp = 390f),
        )
        ctx.handleClick(textNode(key = "root/0", action = EvaluatedAction.Dispatch("ping", JsonObject(emptyMap()))))
        // a different node key is not debounced even at the same timestamp
        ctx.handleClick(textNode(key = "root/1", action = EvaluatedAction.Dispatch("ping", JsonObject(emptyMap()))))
        assertEquals(listOf("ping", "ping"), actions.dispatches)
    }

    @Test
    fun handleVisibilityWithoutTrackerOrTrackIsSilentNoOp() {
        val engine = KweaveEngine.Builder().build()
        val ctx = KuiklyRenderContext(
            core = KweaveRenderContext(
                engine = engine,
                theme = KweaveTheme.Light,
                actionHandler = RecordingActionHandler(),
                exposureTracker = null,
            ),
            viewport = KweaveViewport(widthDp = 390f),
        )
        // no crash, no-op: tracker null
        ctx.handleVisibility(textNode(track = EvaluatedTrack("spm.x", null, JsonObject(emptyMap()))), 0.9f)

        // tracker present but node.track null -> no-op
        var now = 0L
        val tracks = RecordingTrackHandler()
        val ctx2 = KuiklyRenderContext(
            core = KweaveRenderContext(
                engine = engine,
                theme = KweaveTheme.Light,
                actionHandler = RecordingActionHandler(),
                trackHandler = tracks,
                exposureTracker = ExposureTracker(clock = { now }, trackHandler = tracks),
            ),
            viewport = KweaveViewport(widthDp = 390f),
        )
        ctx2.handleVisibility(textNode(track = null), 0.9f)
        now += 10_000L
        assertEquals(emptyList<String>(), tracks.exposes)
    }

    @Test
    fun handleVisibilityRoutesNodeKeyAndTrackIntoTracker() {
        var now = 0L
        val tracks = RecordingTrackHandler()
        val engine = KweaveEngine.Builder().build()
        val tracker = ExposureTracker(clock = { now }, trackHandler = tracks)
        val ctx = KuiklyRenderContext(
            core = KweaveRenderContext(
                engine = engine,
                theme = KweaveTheme.Light,
                actionHandler = RecordingActionHandler(),
                trackHandler = tracks,
                exposureTracker = tracker,
            ),
            viewport = KweaveViewport(widthDp = 390f),
        )
        val node = textNode(key = "feed/3", track = EvaluatedTrack("feed.card", "exp_evt", JsonObject(emptyMap())))
        ctx.handleVisibility(node, 0.6f)
        now += 350L
        tracker.flushPending()
        assertEquals(listOf("feed.card"), tracks.exposes)
        // deduped afterwards
        ctx.handleVisibility(node, 0.9f)
        now += 1_000L
        tracker.flushPending()
        assertEquals(listOf("feed.card"), tracks.exposes)
    }
}
