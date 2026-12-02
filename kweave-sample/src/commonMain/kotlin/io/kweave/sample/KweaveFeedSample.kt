package io.kweave.sample

import com.tencent.kuikly.core.base.Color
import com.tencent.kuikly.core.base.ViewContainer
import com.tencent.kuikly.core.views.Text
import com.tencent.kuikly.core.views.View
import io.kweave.components.registerBuiltinComponents
import io.kweave.core.EvaluateResult
import io.kweave.core.KweaveEngine
import io.kweave.core.cache.KweaveTemplateStore
import io.kweave.core.cache.TemplateResolveResult
import io.kweave.core.debug.KweaveInspector
import io.kweave.core.evaluator.EvaluatedNode
import io.kweave.core.registry.KweaveActionHandler
import io.kweave.core.registry.KweaveClock
import io.kweave.core.registry.KweaveTrackHandler
import io.kweave.core.render.ExposureTracker
import io.kweave.core.render.KweaveClickDebouncer
import io.kweave.core.render.KweaveRenderContext
import io.kweave.core.state.KweaveCardController
import io.kweave.core.state.KweaveViewport
import io.kweave.core.theme.KweaveTheme
import io.kweave.dsl.KweaveTokens
import io.kweave.dsl.dispatchAction
import io.kweave.dsl.kweaveTemplate
import io.kweave.dsl.navigateAction
import io.kweave.dsl.toJsonString
import io.kweave.dsl.trackSpec
import io.kweave.kuikly.core.KuiklyNodeOverrideRenderer
import io.kweave.kuikly.core.KuiklyRenderContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put

/**
 * Sample custom UI override replacing the default `button` primitive with a host-styled brand button.
 */
class BrandButtonOverrideRenderer : KuiklyNodeOverrideRenderer {
    override val type: String = "button"

    override fun ViewContainer<*, *>.renderOverride(node: EvaluatedNode, ctx: KuiklyRenderContext) {
        val btn = node as? EvaluatedNode.Button ?: return
        View {
            attr {
                allCenter()
                padding(top = 10f, bottom = 10f, left = 20f, right = 20f)
                backgroundColor(Color(ctx.theme.resolveColor(btn.tone)))
                borderRadius(ctx.theme.resolveRadius(btn.radius, 999f))
            }
            event {
                if (btn.enabled && btn.action != null) {
                    click { ctx.handleClick(btn) }
                }
            }
            Text {
                attr {
                    text(btn.text)
                    fontSize(15f)
                    fontWeightBold()
                    color(Color(ctx.theme.resolveColor("text.onBrand", 0xFFFFFFFF)))
                }
            }
        }
    }
}

data class SampleRunSummary(
    val primaryTreeDump: String,
    val fallbackTreeDump: String,
    val darkModeEvaluated: Boolean,
    val exposedEvents: List<String>,
    val navigatedUrls: List<String>,
)

/**
 * Minimal end-to-end sample demonstrating:
 * 1. Type-safe server template generation via `kweave-dsl-builder`
 * 2. Multi-tier template distribution & offline bundled fallback via `KweaveTemplateStore`
 * 3. Reactive hot-path data & dark-mode switching via `KweaveCardController`
 * 4. Custom UI override (`BrandButtonOverrideRenderer`) + click/exposure telemetry
 */
object KweaveFeedSample {

    fun buildPromoTemplateJson(): String = kweaveTemplate(
        templateId = "sample_promo_card",
        templateHash = "v1",
        minEngineVersion = "0.1.0",
    ) {
        column(
            padding = KweaveTokens.Space.MD,
            gap = KweaveTokens.Space.SM,
            bg = KweaveTokens.Color.SURFACE_CARD,
            radius = KweaveTokens.Radius.CARD,
            track = trackSpec("feed.promo_card"),
        ) {
            row(justify = "spaceBetween", align = "center") {
                text(text = "{{data.title ?? '限时特惠'}}", textStyle = KweaveTokens.TextStyle.TITLE)
                badge(text = "{{data.sold | numberCompact}} 已购", tone = KweaveTokens.Color.BRAND_PRIMARY)
            }
            scrollRow(gap = KweaveTokens.Space.SM) {
                repeat(`for` = "{{data.coupons}}", key = "{{item.id}}", maxCount = 6) {
                    root {
                        semantic(
                            type = "coupon",
                            action = dispatchAction("claim_coupon") { put("id", "{{item.id}}") },
                        ) {
                            put("amount", "{{item.amountFen | fenToYuan}}")
                            put("title", "{{item.title}}")
                            put("claimed", "{{item.claimed}}")
                        }
                    }
                }
            }
            button(
                text = "立即前往会场",
                action = navigateAction("https://m.example.com/promo"),
                track = trackSpec("feed.promo_card.cta"),
            )
        }
    }.toJsonString()

    fun buildBundledFallbackTemplateJson(): String = kweaveTemplate(
        templateId = "sample_promo_card",
        templateHash = "bundled",
    ) {
        column(padding = KweaveTokens.Space.MD, bg = KweaveTokens.Color.SURFACE_CARD, radius = KweaveTokens.Radius.CARD) {
            text(text = "精彩活动加载中，敬请期待", textStyle = KweaveTokens.TextStyle.SUBTITLE)
        }
    }.toJsonString()

    fun runEndToEnd(): SampleRunSummary {
        var nowMs = 1_700_000_000_000L
        val clock = KweaveClock { nowMs }
        val engine = KweaveEngine.Builder()
            .clock(clock)
            .registerBuiltinComponents(clock)
            .registerComponent(BrandButtonOverrideRenderer())
            .allowedSchemes(setOf("https", "myapp"))
            .allowedHosts(setOf("m.example.com"))
            .allowedDispatchNames(setOf("claim_coupon"))
            .failClosed(true)
            .build()

        val primaryTemplate = buildPromoTemplateJson()
        val bundledFallback = buildBundledFallbackTemplateJson()

        val store = KweaveTemplateStore(
            engine = engine,
            fetcher = { id, hash -> if (id == "sample_promo_card" && hash == "v1") primaryTemplate else null },
            bundledTemplates = mapOf("sample_promo_card" to bundledFallback),
        )

        val primaryHit = store.resolve("sample_promo_card", "v1") as TemplateResolveResult.Hit
        val offlineFallbackHit = store.resolve("sample_promo_card", "v_offline") as TemplateResolveResult.Hit

        val controller = KweaveCardController(engine = engine, initialViewport = KweaveViewport(widthDp = 390f))
        val initialData = """
            {
              "title": "超级品牌日",
              "sold": 25400,
              "coupons": [
                { "id": "cp1", "amountFen": 1500, "title": "满99减15", "claimed": false },
                { "id": "cp2", "amountFen": 3000, "title": "满199减30", "claimed": true }
              ]
            }
        """.trimIndent()
        val state1 = controller.bind(primaryHit.rawJson, initialData, templateId = "sample_promo_card", templateHash = "v1")
        val darkState = controller.updateTheme(KweaveTheme.Dark, darkMode = true)

        val navigated = mutableListOf<String>()
        val exposed = mutableListOf<String>()
        val actionHandler = object : KweaveActionHandler {
            override fun onNavigate(url: String, fallbackUrl: String?) { navigated.add(url) }
            override fun onDispatch(name: String, params: JsonObject) = Unit
        }
        val trackHandler = object : KweaveTrackHandler {
            override fun onClick(spm: String, eventId: String?, params: JsonObject) = Unit
            override fun onExpose(spm: String, eventId: String?, params: JsonObject) { exposed.add(spm) }
        }
        val tracker = ExposureTracker(clock = clock, trackHandler = trackHandler, minDwellMs = 300L)
        val renderCtx = KweaveRenderContext(
            engine = engine,
            theme = darkState.theme,
            actionHandler = actionHandler,
            trackHandler = trackHandler,
            exposureTracker = tracker,
            clickDebounceMs = 500L,
            clickDebouncer = KweaveClickDebouncer(),
        )

        val rendered = state1.result as EvaluateResult.Rendered
        val rootCol = rendered.root as EvaluatedNode.Column
        renderCtx.handleVisibility(rootCol, 0.8f)
        nowMs += 350L
        tracker.flushPending()

        val ctaButton = rootCol.children.last()
        renderCtx.handleClick(ctaButton)
        // Rapid duplicate tap within 500ms is suppressed
        nowMs += 100L
        renderCtx.handleClick(ctaButton)

        val fallbackEval = engine.evaluate(offlineFallbackHit.rawJson, "{}")

        return SampleRunSummary(
            primaryTreeDump = KweaveInspector.dumpTree(rendered.root),
            fallbackTreeDump = KweaveInspector.inspect(fallbackEval).treeDump,
            darkModeEvaluated = darkState.darkMode && darkState.theme.isDark,
            exposedEvents = exposed,
            navigatedUrls = navigated,
        )
    }
}
