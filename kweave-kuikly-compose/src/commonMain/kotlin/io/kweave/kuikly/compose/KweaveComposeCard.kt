package io.kweave.kuikly.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.tencent.kuikly.compose.foundation.layout.Box
import com.tencent.kuikly.compose.ui.Modifier
import io.kweave.core.EvaluateResult
import io.kweave.core.KweaveEngine
import io.kweave.core.evaluator.EvaluatedNode
import io.kweave.core.registry.KweaveActionHandler
import io.kweave.core.registry.KweaveComponentRenderer
import io.kweave.core.registry.KweaveTrackHandler
import io.kweave.core.render.ExposureTracker
import io.kweave.core.render.KweaveClickDebouncer
import io.kweave.core.render.KweaveRenderContext
import io.kweave.core.state.KweaveCardController
import io.kweave.core.state.KweaveViewport
import io.kweave.core.theme.KweaveTheme
import io.kweave.kuikly.compose.internal.RenderComposeNode

/**
 * Kuikly Compose SPI for host-registered business semantic components (`@Composable`).
 */
public interface KuiklyComposeSemanticRenderer : KweaveComponentRenderer {
    @Composable
    public fun Render(node: EvaluatedNode.Semantic, ctx: KweaveRenderContext, viewport: KweaveViewport)
}

/**
 * Adapter override SPI allowing hosts to replace ANY built-in Primitive (`button`, `image`, etc.)
 * with their own `@Composable` UI while keeping Kweave's defaults for all other nodes.
 */
public interface KuiklyComposeNodeOverrideRenderer : KweaveComponentRenderer {
    @Composable
    public fun RenderOverride(node: EvaluatedNode, ctx: KweaveRenderContext, viewport: KweaveViewport)
}

private class LastBoundState(
    var dataJson: String? = null,
    var userJson: String? = null,
)

/**
 * Drop-in `@Composable` Kuikly Compose card backed by [KweaveCardController].
 * Separates cold template binding (`templateJson`) from hot data/theme/viewport updates via [LaunchedEffect].
 */
@Composable
public fun KweaveComposeCard(
    engine: KweaveEngine,
    templateJson: String,
    dataJson: String,
    actionHandler: KweaveActionHandler,
    modifier: Modifier = Modifier,
    fallbackTemplateJson: String? = null,
    userJson: String? = null,
    templateId: String? = null,
    templateHash: String? = null,
    theme: KweaveTheme = engine.currentTheme(),
    darkMode: Boolean = theme.isDark,
    viewport: KweaveViewport = KweaveViewport(),
    trackHandler: KweaveTrackHandler? = null,
    exposureTracker: ExposureTracker? = null,
    clickDebounceMs: Long = 0L,
    degradedFallback: (@Composable (reason: String) -> Unit)? = null,
) {
    val controller = remember(engine) {
        KweaveCardController(
            engine = engine,
            initialTheme = theme,
            initialViewport = viewport,
            initialDarkMode = darkMode,
        )
    }
    var cardState by remember(controller) { mutableStateOf(controller.state) }
    val lastBound = remember(controller) { LastBoundState() }
    val clickDebouncer = remember(controller) { KweaveClickDebouncer() }

    DisposableEffect(controller) {
        val unsubscribe = controller.subscribe { cardState = it }
        onDispose {
            unsubscribe()
            clickDebouncer.clear()
            controller.destroy()
        }
    }

    LaunchedEffect(controller, templateJson, fallbackTemplateJson, templateId, templateHash) {
        lastBound.dataJson = dataJson
        lastBound.userJson = userJson
        controller.bind(
            templateJson = templateJson,
            dataJsonString = dataJson,
            userJsonString = userJson,
            templateId = templateId,
            templateHash = templateHash,
            fallbackTemplateJson = fallbackTemplateJson,
        )
    }
    LaunchedEffect(controller, dataJson) {
        if (controller.generation > 0L && dataJson != lastBound.dataJson) {
            lastBound.dataJson = dataJson
            controller.updateDataJson(dataJson)
        }
    }
    LaunchedEffect(controller, userJson) {
        if (controller.generation > 0L && userJson != lastBound.userJson) {
            lastBound.userJson = userJson
            controller.updateUserJson(userJson)
        }
    }
    LaunchedEffect(controller, theme, darkMode) {
        controller.updateTheme(theme, darkMode)
    }
    LaunchedEffect(controller, viewport) {
        controller.updateViewport(viewport)
    }

    when (val result = cardState.result) {
        is EvaluateResult.Rendered -> {
            val renderCtx = remember(engine, cardState.theme, actionHandler, trackHandler, exposureTracker, clickDebounceMs, clickDebouncer) {
                KweaveRenderContext(
                    engine = engine,
                    theme = cardState.theme,
                    actionHandler = actionHandler,
                    trackHandler = trackHandler,
                    exposureTracker = exposureTracker,
                    clickDebounceMs = clickDebounceMs,
                    clickDebouncer = clickDebouncer,
                )
            }
            Box(modifier = modifier) {
                RenderComposeNode(result.root, renderCtx, cardState.viewport)
            }
        }
        is EvaluateResult.Degraded -> {
            if (degradedFallback != null) {
                Box(modifier = modifier) {
                    degradedFallback(result.reason)
                }
            }
        }
        is EvaluateResult.Hidden -> Unit
    }
}
