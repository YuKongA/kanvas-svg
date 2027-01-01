package io.github.yukonga.kanvassvg.example.ui.screen

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import kotlinx.coroutines.channels.Channel
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.yukonga.kanvassvg.SvgAnimationController
import io.github.yukonga.kanvassvg.SvgResult
import io.github.yukonga.kanvassvg.SvgSize
import io.github.yukonga.kanvassvg.coil3.rememberKanvasSvgAnimation
import io.github.yukonga.kanvassvg.rememberSvgAnimationController
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.TextButton
import io.github.yukonga.kanvassvg.example.PlaygroundRenderConfig
import io.github.yukonga.kanvassvg.example.PlaygroundRenderSnapshot
import io.github.yukonga.kanvassvg.example.PreviewBackground
import io.github.yukonga.kanvassvg.example.PreviewLoader
import io.github.yukonga.kanvassvg.example.RenderMode
import io.github.yukonga.kanvassvg.example.SvgSample
import io.github.yukonga.kanvassvg.example.ZoomMode
import io.github.yukonga.kanvassvg.example.formatDurationMs
import io.github.yukonga.kanvassvg.example.formatMetricFloat
import io.github.yukonga.kanvassvg.example.formatOneDecimal
import io.github.yukonga.kanvassvg.example.ui.component.AdaptivePlaygroundTopBar
import io.github.yukonga.kanvassvg.example.ui.component.BadgeLabel
import io.github.yukonga.kanvassvg.example.ui.component.GlassActionIconButton
import io.github.yukonga.kanvassvg.example.ui.component.LocalCardHorizontalPadding
import io.github.yukonga.kanvassvg.example.ui.component.LocalStageTouchGuard
import io.github.yukonga.kanvassvg.example.ui.component.PlaygroundSymbols
import io.github.yukonga.kanvassvg.example.ui.component.StageTouchGuardState
import io.github.yukonga.kanvassvg.example.ui.component.StatusBadge
import io.github.yukonga.kanvassvg.example.ui.component.TwoColumnEndTitleMargin
import io.github.yukonga.kanvassvg.example.ui.component.TwoColumnRow
import io.github.yukonga.kanvassvg.example.ui.component.playgroundScrollColumn
import io.github.yukonga.kanvassvg.example.ui.component.rememberIsTwoColumn
import io.github.yukonga.kanvassvg.example.ui.component.rememberScreenContentPadding
import io.github.yukonga.kanvassvg.example.ui.theme.LocalAppDarkMode
import io.github.yukonga.kanvassvg.example.ui.theme.LocalPageBackdrop
import io.github.yukonga.kanvassvg.example.ui.theme.PlaygroundStatusColors
import io.github.yukonga.kanvassvg.example.ui.theme.rememberBlurBackdrop
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.TabRowDefaults
import top.yukonga.miuix.kmp.basic.TabRowWithContour
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.RadioButtonLocation
import top.yukonga.miuix.kmp.preference.RadioButtonPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.squircle.squircleClip
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.theme.LocalDismissState
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.abs
import kotlin.time.DurationUnit
import kotlin.time.TimeSource

private val CardInsidePadding = PaddingValues(16.dp)
private val StageControlsPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
private val ResetPillFadeIn = fadeIn(tween(160))
private val ResetPillFadeOut = fadeOut(tween(160))
private val StatusColorAnimSpec = tween<Color>(220)
private val PipelineRatioAnimSpec = tween<Float>(420)

@Composable
internal fun PreviewScreen(
    samples: List<SvgSample>,
    activeSample: SvgSample?,
    localFileLabel: String?,
    originalSourceLabel: String,
    config: PlaygroundRenderConfig,
    snapshot: PlaygroundRenderSnapshot?,
    isRendering: Boolean,
    bottomInnerPadding: Dp,
    onSelectSample: (SvgSample) -> Unit,
    onSelectLocalFile: () -> Unit,
    onConfigChange: (PlaygroundRenderConfig) -> Unit,
    onOpenFile: (() -> Unit)?,
) {
    val scrollBehavior = MiuixScrollBehavior()
    val backdrop = rememberBlurBackdrop()
    var showSampleSheet by rememberSaveable { mutableStateOf(false) }
    var coilResult by remember(snapshot) { mutableStateOf<SvgResult<SvgSize>?>(null) }
    val loading = isRendering || (snapshot?.coilInput != null && coilResult == null)
    var directDrawMs by remember(snapshot) { mutableDoubleStateOf(0.0) }
    var directDrawReplayed by remember(snapshot) { mutableStateOf(false) }
    var directDrawFailure by remember(snapshot) { mutableStateOf<SvgResult.Failure?>(null) }
    val previewFailure = snapshot?.failure ?: coilResult?.failureOrNull() ?: directDrawFailure
    val activeSampleKey = activeSample?.id ?: "local:${localFileLabel ?: originalSourceLabel}"
    val stageTouchGuard = LocalStageTouchGuard.current
    val density = LocalDensity.current

    SideEffect {
        stageTouchGuard?.isSheetOpen = showSampleSheet
        stageTouchGuard?.density = density
    }

    Scaffold(
        topBar = {
            AdaptivePlaygroundTopBar(
                title = "KanvasSVG",
                subtitle = activeSample?.title ?: originalSourceLabel,
                backdrop = backdrop,
                scrollBehavior = scrollBehavior,
                actions = {
                    if (onOpenFile != null) {
                        GlassActionIconButton(
                            icon = PlaygroundSymbols.OpenFile,
                            contentDescription = "Open SVG or SVGZ",
                            onClick = onOpenFile,
                        )
                    }
                },
            )
        },
        popupHost = { },
    ) { innerPadding ->
        SideEffect {
            stageTouchGuard?.topBarPadding = innerPadding
        }
        val contentPadding = rememberScreenContentPadding(
            innerPadding = innerPadding,
            outerBottomPadding = bottomInnerPadding,
            extraTop = 12.dp,
        )
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { stageTouchGuard?.contentCoordinates = it },
        ) {
            val isTwoColumn = rememberIsTwoColumn(maxWidth)
            LazyColumn(
                modifier = Modifier.playgroundScrollColumn(backdrop, scrollBehavior),
                contentPadding = contentPadding,
                overscrollEffect = null,
            ) {
                if (isTwoColumn) {
                    item(key = "preview_dashboard") {
                        TwoColumnRow(
                            startWeight = 1.15f,
                            endWeight = 1f,
                            modifier = Modifier.padding(bottom = 12.dp),
                            startContent = {
                                SvgHeroStageSection(
                                    onCoilResult = { coilResult = it },
                                    sampleKey = activeSampleKey,
                                    snapshot = snapshot,
                                    isRendering = loading,
                                    config = config,
                                    stageHeight = 380.dp,
                                    failure = previewFailure,
                                    onDirectDrawMetrics = { ms, replayed, failure ->
                                        directDrawMs = ms
                                        directDrawReplayed = replayed
                                        directDrawFailure = failure
                                    },
                                    onConfigChange = onConfigChange,
                                    bottomPadding = 0.dp,
                                )
                            },
                            endContent = {
                                DocumentControlCard(
                                    activeSample = activeSample,
                                    localFileLabel = localFileLabel,
                                    originalSourceLabel = originalSourceLabel,
                                    darkMode = config.darkMode,
                                    onOpenSamplePicker = { showSampleSheet = true },
                                    onDarkModeChange = { onConfigChange(config.copy(darkMode = it)) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(LocalCardHorizontalPadding.current)
                                        .padding(bottom = 6.dp),
                                )
                                SmallTitle(
                                    text = "Metrics",
                                    insideMargin = TwoColumnEndTitleMargin,
                                )
                                RenderStatusCard(
                                    coilOutput = coilResult?.getOrNull(),
                                    snapshot = snapshot,
                                    inputModeLabel = config.inputMode.name,
                                    directDrawMs = directDrawMs,
                                    directDrawReplayed = directDrawReplayed,
                                    failure = previewFailure,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(LocalCardHorizontalPadding.current),
                                )
                                Spacer(Modifier.height(12.dp))
                                TelemetrySection(
                                    snapshot = snapshot,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(LocalCardHorizontalPadding.current),
                                )
                            },
                        )
                    }
                } else {
                    item(key = "hero_stage") {
                        SvgHeroStageSection(
                            onCoilResult = { coilResult = it },
                            sampleKey = activeSampleKey,
                            snapshot = snapshot,
                            isRendering = loading,
                            config = config,
                            stageHeight = 256.dp,
                            failure = previewFailure,
                            onDirectDrawMetrics = { ms, replayed, failure ->
                                directDrawMs = ms
                                directDrawReplayed = replayed
                                directDrawFailure = failure
                            },
                            onConfigChange = onConfigChange,
                            bottomPadding = 6.dp,
                        )
                    }

                    item(key = "sample_title") {
                        SmallTitle(text = "Sample")
                    }

                    item(key = "sample_card") {
                        DocumentControlCard(
                            activeSample = activeSample,
                            localFileLabel = localFileLabel,
                            originalSourceLabel = originalSourceLabel,
                            darkMode = config.darkMode,
                            onOpenSamplePicker = { showSampleSheet = true },
                            onDarkModeChange = { onConfigChange(config.copy(darkMode = it)) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(LocalCardHorizontalPadding.current)
                                .padding(bottom = 6.dp),
                        )
                    }

                    item(key = "status_title") {
                        SmallTitle(text = "Metrics")
                    }

                    item(key = "status_hero") {
                        RenderStatusCard(
                            coilOutput = coilResult?.getOrNull(),
                            snapshot = snapshot,
                            inputModeLabel = config.inputMode.name,
                            directDrawMs = directDrawMs,
                            directDrawReplayed = directDrawReplayed,
                            failure = previewFailure,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(LocalCardHorizontalPadding.current),
                        )
                    }

                    item(key = "telemetry_spacer") {
                        Spacer(Modifier.height(12.dp))
                    }

                    item(key = "telemetry_card") {
                        TelemetrySection(
                            snapshot = snapshot,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(LocalCardHorizontalPadding.current)
                                .padding(bottom = 12.dp),
                        )
                    }
                }
            }
        }
    }

    SamplePickerSheet(
        show = showSampleSheet,
        samples = samples,
        activeSample = activeSample,
        localFileLabel = localFileLabel,
        onSelectSample = { sample ->
            onSelectSample(sample)
            showSampleSheet = false
        },
        onSelectLocalFile = {
            onSelectLocalFile()
            showSampleSheet = false
        },
        onDismiss = { showSampleSheet = false },
    )
}

@Composable
private fun DocumentControlCard(
    activeSample: SvgSample?,
    localFileLabel: String?,
    originalSourceLabel: String,
    darkMode: Boolean,
    onOpenSamplePicker: () -> Unit,
    onDarkModeChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val sampleTitle = activeSample?.title ?: localFileLabel ?: originalSourceLabel
    val sampleSummary = activeSample?.description ?: "Local SVG or SVGZ file"
    val categoryBadge = activeSample?.category ?: "Local"

    Card(modifier = modifier) {
        ArrowPreference(
            title = sampleTitle,
            summary = sampleSummary,
            endActions = { BadgeLabel(categoryBadge) },
            onClick = onOpenSamplePicker,
        )
        SwitchPreference(
            title = "SVG Dark Mode",
            summary = "Match prefers-color-scheme: dark",
            checked = darkMode,
            onCheckedChange = onDarkModeChange,
        )
    }
}

@Composable
private fun SamplePickerSheet(
    show: Boolean,
    samples: List<SvgSample>,
    activeSample: SvgSample?,
    localFileLabel: String?,
    onSelectSample: (SvgSample) -> Unit,
    onSelectLocalFile: () -> Unit,
    onDismiss: () -> Unit,
) {
    val backdrop = LocalPageBackdrop.current
    GlassBottomSheet(
        show = show,
        backdrop = backdrop,
        progressiveBlur = backdrop != null,
        title = "Samples",
        onDismissRequest = onDismiss,
        endAction = {
            val dismiss = LocalDismissState.current
            GlassActionIconButton(
                icon = PlaygroundSymbols.Close,
                contentDescription = "Close samples",
                onClick = { dismiss?.invoke() },
            )
        },
    ) { innerPadding ->
        val systemBars = WindowInsets.systemBars
        val displayCutout = WindowInsets.displayCutout
        val bottomSafeInsets = remember(systemBars, displayCutout) {
            systemBars.union(displayCutout).only(WindowInsetsSides.Bottom)
        }
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(bottomSafeInsets),
            contentPadding = PaddingValues(
                top = innerPadding.calculateTopPadding(),
                bottom = 12.dp,
            ),
        ) {
            item(key = "sample_list_card") {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    if (localFileLabel != null) {
                        RadioButtonPreference(
                            title = localFileLabel,
                            summary = "Local SVG or SVGZ file",
                            selected = activeSample == null,
                            radioButtonLocation = RadioButtonLocation.End,
                            endActions = { BadgeLabel("Local") },
                            onClick = onSelectLocalFile,
                        )
                    }
                    samples.forEach { sample ->
                        RadioButtonPreference(
                            title = sample.title,
                            summary = sample.description,
                            selected = sample.id == activeSample?.id,
                            radioButtonLocation = RadioButtonLocation.End,
                            endActions = { BadgeLabel(sample.category) },
                            onClick = { onSelectSample(sample) },
                        )
                    }
                }
            }
        }
    }
}

private class StageSvgBounds {
    var left: Float = 0f
    var top: Float = 0f
    var drawnWidth: Float = 0f
    var drawnHeight: Float = 0f
    var layoutWidth: Float = 1f
    var layoutHeight: Float = 1f
    var valid: Boolean = false

    fun mapToSvg(pos: Offset, scale: Float, pan: Offset): Offset? {
        if (!valid || drawnWidth <= 0f || drawnHeight <= 0f || scale <= 0f) return null
        val centerX = left + pan.x + drawnWidth / 2f
        val centerY = top + pan.y + drawnHeight / 2f
        val unscaledX = (pos.x - centerX) / scale + drawnWidth / 2f
        val unscaledY = (pos.y - centerY) / scale + drawnHeight / 2f
        if (unscaledX < 0f || unscaledX > drawnWidth || unscaledY < 0f || unscaledY > drawnHeight) return null
        return Offset(
            x = unscaledX / drawnWidth * layoutWidth,
            y = unscaledY / drawnHeight * layoutHeight,
        )
    }
}

private val SpeedOptions = listOf(0.5f, 1f, 2f)
private val SpeedLabels = listOf("0.5×", "1×", "2×")

private val RenderMode.coilLabel: String
    get() = when (this) {
        RenderMode.GpuDirect -> "Vector"
        RenderMode.Raster -> "Bitmap"
    }

@Composable
private fun SvgHeroStageSection(
    sampleKey: String,
    snapshot: PlaygroundRenderSnapshot?,
    isRendering: Boolean,
    config: PlaygroundRenderConfig,
    stageHeight: Dp,
    onCoilResult: (SvgResult<SvgSize>?) -> Unit,
    failure: SvgResult.Failure?,
    onDirectDrawMetrics: (Double, Boolean, SvgResult.Failure?) -> Unit,
    onConfigChange: (PlaygroundRenderConfig) -> Unit,
    bottomPadding: Dp,
    modifier: Modifier = Modifier,
) {
    val zoomMode = config.zoomMode
    val loaderLabels = remember { PreviewLoader.entries.map { it.label } }
    val renderModeLabels = remember(config.loader) {
        RenderMode.entries.map { if (config.loader == PreviewLoader.Coil3) it.coilLabel else it.label }
    }
    val backgroundLabels = remember { PreviewBackground.entries.map { it.label } }
    val zoomLabels = remember { ZoomMode.entries.map { it.label } }
    val stageBorderColor = MiuixTheme.colorScheme.outline.copy(alpha = 0.25f)
    var interactiveScale by remember { mutableFloatStateOf(1f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }
    val currentZoomMode by rememberUpdatedState(zoomMode)
    val doc = snapshot?.document
    val renderOptions = snapshot?.renderOptions
    val isDynamic = snapshot?.isDynamicDocument == true
    var stageVisible by remember { mutableStateOf(true) }
    val isAnimated = snapshot?.isAnimated == true
    val duration = snapshot?.animationDurationMillis
    val animation = if (snapshot?.coilInput != null && isAnimated) {
        rememberKanvasSvgAnimation(active = stageVisible, loop = duration != null)
    } else null
    val controller = when {
        animation != null -> animation.controller
        doc != null && isDynamic -> rememberSvgAnimationController(
            document = doc,
            autoPlay = isAnimated,
            loop = isAnimated && duration != null && !doc.isInteractive,
        )
        else -> null
    }
    val stageBounds = remember(doc) { StageSvgBounds() }
    val hasContent = snapshot != null && failure == null && (
        snapshot.coilInput != null || snapshot.raster != null ||
            (snapshot.isDirectDraw && doc != null && renderOptions != null)
        )
    val currentHasContent by rememberUpdatedState(hasContent)
    val currentOnDirectDrawMetrics by rememberUpdatedState(onDirectDrawMetrics)
    val stageTouchGuard = LocalStageTouchGuard.current
    val recordedDisplayListKeys = remember(doc) { LinkedHashSet<Any>() }

    LaunchedEffect(sampleKey, zoomMode) {
        interactiveScale = 1f
        panOffset = Offset.Zero
    }

    DisposableEffect(stageTouchGuard) {
        onDispose {
            stageTouchGuard?.stageCoordinates = null
            stageTouchGuard?.resetButtonCoordinates = null
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(LocalCardHorizontalPadding.current)
            .padding(bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(stageHeight)
                .squircleClip(16.dp)
                .squircleBorder(1.dp, stageBorderColor, 16.dp)
                .onGloballyPositioned {
                    stageTouchGuard?.stageCoordinates = it
                    stageVisible = !it.boundsInWindow().isEmpty
                }
                .pointerInput(controller, renderOptions, doc?.isInteractive) {
                    if (controller == null || renderOptions == null || !controller.document.isInteractive) return@pointerInput
                    val touchSlop = viewConfiguration.touchSlop
                    try {
                        awaitPointerEventScope {
                            var activePointerId: PointerId? = null
                            var pressOrigin: Offset? = null
                            var draggedOrMultiTouch = false
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val pressedCount = event.changes.count { it.pressed }
                                val change = activePointerId?.let { id ->
                                    event.changes.firstOrNull { it.id == id }
                                } ?: event.changes.firstOrNull() ?: continue
                                val mapped = stageBounds.mapToSvg(change.position, interactiveScale, panOffset)
                                when (event.type) {
                                    PointerEventType.Enter, PointerEventType.Move -> {
                                        if (activePointerId != null) {
                                            val origin = pressOrigin
                                            if (pressedCount > 1 || (origin != null && (change.position - origin).getDistance() > touchSlop)) {
                                                if (!draggedOrMultiTouch) {
                                                    draggedOrMultiTouch = true
                                                    controller.pointerExit(renderOptions)
                                                }
                                            } else if (!draggedOrMultiTouch) {
                                                if (mapped != null) controller.pointerMove(mapped.x, mapped.y, renderOptions)
                                                else controller.pointerExit(renderOptions)
                                            }
                                        } else {
                                            if (mapped != null && stageTouchGuard?.isOverResetButton(change.position) != true) {
                                                controller.pointerMove(mapped.x, mapped.y, renderOptions)
                                            } else {
                                                controller.pointerExit(renderOptions)
                                            }
                                        }
                                    }

                                    PointerEventType.Press -> {
                                        if (stageTouchGuard?.isOverResetButton(change.position) == true) continue
                                        if (activePointerId != null || pressedCount > 1) {
                                            draggedOrMultiTouch = true
                                            controller.pointerExit(renderOptions)
                                        } else if (mapped != null) {
                                            activePointerId = change.id
                                            pressOrigin = change.position
                                            draggedOrMultiTouch = false
                                            controller.pointerDown(mapped.x, mapped.y, renderOptions)
                                        }
                                    }

                                    PointerEventType.Release -> {
                                        if (change.id == activePointerId) {
                                            if (!draggedOrMultiTouch && !change.isConsumed && mapped != null) {
                                                controller.pointerUp(mapped.x, mapped.y, renderOptions)
                                            }
                                            if (change.type == PointerType.Touch) controller.pointerExit(renderOptions)
                                        }
                                        if (pressedCount == 0) {
                                            activePointerId = null
                                            pressOrigin = null
                                            draggedOrMultiTouch = false
                                        }
                                    }

                                    PointerEventType.Exit -> {
                                        activePointerId = null
                                        pressOrigin = null
                                        draggedOrMultiTouch = false
                                        controller.pointerExit(renderOptions)
                                    }
                                }
                            }
                        }
                    } finally {
                        controller.pointerExit(renderOptions)
                    }
                }
                .pointerInput(Unit) {
                    val touchSlop = viewConfiguration.touchSlop
                    val doubleTapTimeout = viewConfiguration.doubleTapTimeoutMillis
                    var lastTapTimeMs = 0L
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var totalDrag = 0f
                        var multiTouchSeen = false
                        var lastUpTime = down.uptimeMillis

                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            var pressedCount = 0
                            for (i in event.changes.indices) {
                                if (event.changes[i].pressed) pressedCount++
                            }
                            if (pressedCount == 0) {
                                event.changes.lastOrNull()?.let { lastUpTime = it.uptimeMillis }
                                break
                            }
                            if (pressedCount > 1) {
                                multiTouchSeen = true
                            }

                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val centroid = event.calculateCentroid(useCurrent = false)
                            totalDrag += panChange.getDistance()

                            if (currentHasContent && (zoomChange != 1f || panChange != Offset.Zero)) {
                                val prevScale = interactiveScale
                                val nextScale = (prevScale * zoomChange).coerceIn(0.5f, 6f)
                                val center = Offset(size.width / 2f, size.height / 2f)
                                val rawOffset = if (zoomChange != 1f && centroid != Offset.Unspecified) {
                                    val focal = centroid - center
                                    val ratio = nextScale / prevScale
                                    (panOffset - focal) * ratio + focal + panChange
                                } else {
                                    panOffset + panChange
                                }
                                val modeMultiplier = when (currentZoomMode) {
                                    ZoomMode.Fit -> 1f
                                    ZoomMode.Actual100 -> 1.25f
                                    ZoomMode.Zoom200 -> 2.25f
                                }
                                val maxPanX = (size.width * 0.65f * nextScale * modeMultiplier).coerceAtLeast(size.width * 0.5f)
                                val maxPanY = (size.height * 0.65f * nextScale * modeMultiplier).coerceAtLeast(size.height * 0.5f)
                                interactiveScale = nextScale
                                panOffset = Offset(
                                    x = rawOffset.x.coerceIn(-maxPanX, maxPanX),
                                    y = rawOffset.y.coerceIn(-maxPanY, maxPanY),
                                )
                            }

                            for (i in event.changes.indices) {
                                val change = event.changes[i]
                                if (change.positionChanged() || multiTouchSeen) {
                                    change.consume()
                                }
                            }
                        }

                        if (currentHasContent && !multiTouchSeen && totalDrag < touchSlop) {
                            if (lastUpTime - lastTapTimeMs <= doubleTapTimeout) {
                                interactiveScale = 1f
                                panOffset = Offset.Zero
                                lastTapTimeMs = 0L
                            } else {
                                lastTapTimeMs = lastUpTime
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            PreviewStageBackdrop(
                background = config.previewBackground,
                modifier = Modifier.fillMaxSize(),
            )

            val raster = snapshot?.raster
            val directDoc = doc
            val directOptions = renderOptions
            when {
                failure != null -> {
                    stageBounds.valid = false
                    StageFailureBox(
                        failure = failure,
                        modifier = Modifier.padding(16.dp),
                    )
                }

                snapshot?.isDirectDraw == true && directDoc != null && directOptions != null -> {
                    val layoutW = (snapshot.layoutWidth ?: 300).coerceAtLeast(1).toFloat()
                    val layoutH = (snapshot.layoutHeight ?: 150).coerceAtLeast(1).toFloat()
                    val zoomScale = when (zoomMode) {
                        ZoomMode.Fit -> null
                        ZoomMode.Actual100 -> 1f
                        ZoomMode.Zoom200 -> 2f
                    }
                    val drawMetricsRecorded = remember(snapshot, zoomMode) { booleanArrayOf(false) }
                    val metricsChannel = remember(snapshot, zoomMode) {
                        Channel<Triple<Double, Boolean, SvgResult.Failure?>>(Channel.CONFLATED)
                    }
                    LaunchedEffect(metricsChannel) {
                        for ((ms, replayed, failure) in metricsChannel) {
                            currentOnDirectDrawMetrics(ms, replayed, failure)
                        }
                    }
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        // Subscribe draw phase to animation ticks without recomposing PreviewScreen.
                        @Suppress("UNUSED_EXPRESSION")
                        controller?.revision
                        val paddingPx = 16.dp.toPx()
                        val (baseW, baseH) = if (zoomScale == null) {
                            val availW = (size.width - paddingPx * 2f).coerceAtLeast(1f)
                            val availH = (size.height - paddingPx * 2f).coerceAtLeast(1f)
                            val fitScale = minOf(availW / layoutW, availH / layoutH)
                            (layoutW * fitScale) to (layoutH * fitScale)
                        } else {
                            (layoutW * zoomScale * density) to (layoutH * zoomScale * density)
                        }
                        val baseLeft = (size.width - baseW) / 2f
                        val baseTop = (size.height - baseH) / 2f
                        stageBounds.left = baseLeft
                        stageBounds.top = baseTop
                        stageBounds.drawnWidth = baseW
                        stageBounds.drawnHeight = baseH
                        stageBounds.layoutWidth = layoutW
                        stageBounds.layoutHeight = layoutH
                        stageBounds.valid = true
                        val left = baseLeft + panOffset.x
                        val top = baseTop + panOffset.y
                        val frameOptions = controller?.renderOptions(directOptions) ?: directOptions
                        val mark = TimeSource.Monotonic.markNow()
                        var outcome: SvgResult<*> = SvgResult.Success(Unit)
                        withTransform({
                            translate(left = left, top = top)
                            scale(
                                scaleX = interactiveScale,
                                scaleY = interactiveScale,
                                pivot = Offset(baseW / 2f, baseH / 2f),
                            )
                        }) {
                            outcome = directDoc.drawResult(drawContext.canvas, Size(baseW, baseH), frameOptions)
                        }
                        val elapsedMs = mark.elapsedNow().toDouble(DurationUnit.MILLISECONDS)
                        val drawFailure = outcome as? SvgResult.Failure
                        val displayKey = Triple(frameOptions, baseW.toBits(), baseH.toBits())
                        val wasPreviouslyRecorded = displayKey in recordedDisplayListKeys
                        if (drawFailure == null && !isDynamic) {
                            recordedDisplayListKeys.remove(displayKey)
                            recordedDisplayListKeys.add(displayKey)
                            while (recordedDisplayListKeys.size > 4) {
                                recordedDisplayListKeys.remove(recordedDisplayListKeys.first())
                            }
                        }
                        if (!drawMetricsRecorded[0] || drawFailure != null) {
                            drawMetricsRecorded[0] = true
                            val replayed = !isDynamic && wasPreviouslyRecorded && elapsedMs < 1.0
                            metricsChannel.trySend(Triple(elapsedMs, replayed, drawFailure))
                        }
                    }
                }

                raster != null || snapshot?.coilInput != null -> {
                    val scaleFactor = when (zoomMode) {
                        ZoomMode.Fit -> null
                        ZoomMode.Actual100 -> 1f
                        ZoomMode.Zoom200 -> 2f
                    }
                    val transformModifier = Modifier.graphicsLayer {
                        translationX = panOffset.x
                        translationY = panOffset.y
                        scaleX = interactiveScale
                        scaleY = interactiveScale
                    }
                    val contentScale = if (scaleFactor == null) ContentScale.Fit else ContentScale.FillBounds
                    val imageModifier = if (scaleFactor == null) {
                        Modifier.fillMaxSize().padding(16.dp)
                    } else {
                        Modifier.requiredSize(
                            width = (checkNotNull(snapshot.layoutWidth) * scaleFactor).dp,
                            height = (checkNotNull(snapshot.layoutHeight) * scaleFactor).dp,
                        )
                    }.then(transformModifier)
                    val input = snapshot.coilInput
                    if (input != null) {
                        // A bitmap needs a new request size. Vectors can scale without restarting playback.
                        key(zoomMode.takeIf { input.decoder.renderToBitmap }) {
                            CoilPreview(input, contentScale, imageModifier, animation, onCoilResult)
                        }
                    } else {
                        Image(
                            bitmap = checkNotNull(raster).bitmap,
                            contentDescription = "Rendered SVG preview",
                            contentScale = contentScale,
                            modifier = imageModifier,
                        )
                    }
                }

                else -> {
                    Text(
                        text = "Rendering preview…",
                        fontSize = 13.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }

            if (isRendering) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp)
                        .squircleBackground(PlaygroundStatusColors.infoContainer(), 6.dp)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    CircularProgressIndicator(
                        size = 11.dp,
                        strokeWidth = 1.6.dp,
                    )
                    Text(
                        text = "Rendering",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = PlaygroundStatusColors.infoContent(),
                        maxLines = 1,
                    )
                }
            }

            StageResetPill(
                hasRaster = hasContent,
                scaleProvider = { interactiveScale },
                panOffsetProvider = { panOffset },
                stageTouchGuard = stageTouchGuard,
                onReset = {
                    interactiveScale = 1f
                    panOffset = Offset.Zero
                },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(10.dp),
            )
        }

        if (isDynamic && doc != null && controller != null) {
            AnimationPlaybackCard(
                controller = controller,
                isAnimated = isAnimated,
                isInteractive = doc.isInteractive,
                durationMillis = duration,
            )
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            insideMargin = StageControlsPadding,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!isDynamic || doc?.isInteractive == false) {
                    StageControlRow(
                        label = "Loader",
                        options = loaderLabels,
                        selectedIndex = config.loader.ordinal,
                        onSelect = { onConfigChange(config.copy(loader = PreviewLoader.entries[it])) },
                    )
                }
                if (!isDynamic) {
                    StageControlRow(
                        label = "Mode",
                        options = renderModeLabels,
                        selectedIndex = config.renderMode.ordinal,
                        onSelect = { onConfigChange(config.copy(renderMode = RenderMode.entries[it])) },
                    )
                }
                StageControlRow(
                    label = "Canvas",
                    options = backgroundLabels,
                    selectedIndex = config.previewBackground.ordinal,
                    onSelect = { onConfigChange(config.copy(previewBackground = PreviewBackground.entries[it])) },
                )
                StageControlRow(
                    label = "Zoom",
                    options = zoomLabels,
                    selectedIndex = zoomMode.ordinal,
                    onSelect = { index ->
                        interactiveScale = 1f
                        panOffset = Offset.Zero
                        onConfigChange(config.copy(zoomMode = ZoomMode.entries[index]))
                    },
                )
            }
        }
    }
}

@Composable
private fun StageResetPill(
    hasRaster: Boolean,
    scaleProvider: () -> Float,
    panOffsetProvider: () -> Offset,
    stageTouchGuard: StageTouchGuardState?,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isTransformed by remember(hasRaster) {
        derivedStateOf {
            if (!hasRaster) {
                false
            } else {
                val scale = scaleProvider()
                val pan = panOffsetProvider()
                abs(scale - 1f) > 0.02f || abs(pan.x) > 2f || abs(pan.y) > 2f
            }
        }
    }
    val label by remember {
        derivedStateOf {
            val scale = scaleProvider()
            if (abs(scale - 1f) > 0.02f) {
                "${formatOneDecimal(scale.toDouble())}× · Reset"
            } else {
                "Reset View"
            }
        }
    }

    AnimatedVisibility(
        visible = isTransformed,
        enter = ResetPillFadeIn,
        exit = ResetPillFadeOut,
        modifier = modifier,
    ) {
        DisposableEffect(stageTouchGuard) {
            onDispose { stageTouchGuard?.resetButtonCoordinates = null }
        }
        Box(
            modifier = Modifier
                .onGloballyPositioned { stageTouchGuard?.resetButtonCoordinates = it }
                .squircleSurface(MiuixTheme.colorScheme.surfaceContainer.copy(alpha = 0.92f), 8.dp)
                .clickable(role = Role.Button, onClick = onReset)
                .padding(horizontal = 10.dp, vertical = 5.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = MiuixTheme.colorScheme.onSurfaceContainer,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun AnimationPlaybackCard(
    controller: SvgAnimationController,
    isAnimated: Boolean,
    isInteractive: Boolean,
    durationMillis: Long?,
    modifier: Modifier = Modifier,
) {
    val finiteDuration = durationMillis?.takeIf { it > 0L }
    val hasTimeline = isAnimated && (durationMillis == null || durationMillis > 0L)
    val sliderMax = (finiteDuration ?: 6_000L).toFloat()
    val currentTime = controller.currentTimeMillis
    val sliderValue = if (finiteDuration != null) {
        currentTime.coerceIn(0L, finiteDuration).toFloat()
    } else {
        (currentTime % 6_000L).toFloat()
    }
    val timeText = if (finiteDuration != null) {
        "${formatOneDecimal(currentTime / 1000.0)}s / ${formatOneDecimal(finiteDuration / 1000.0)}s"
    } else {
        "${formatOneDecimal(currentTime / 1000.0)}s · ∞"
    }
    val speedIndex = SpeedOptions.indexOfFirst { abs(it - controller.speed) < 0.05f }.let { if (it >= 0) it else 1 }

    Card(
        modifier = modifier.fillMaxWidth(),
        insideMargin = StageControlsPadding,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = if (hasTimeline) "Timeline" else "Interaction",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = MiuixTheme.colorScheme.onSurface,
                    )
                    if (isInteractive) {
                        BadgeLabel("Interactive")
                    }
                }
                if (hasTimeline) {
                    Text(
                        text = timeText,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }

            if (hasTimeline) {
                var isScrubbing by remember(controller) { mutableStateOf(false) }
                var wasPlayingBeforeScrub by remember(controller) { mutableStateOf(false) }
                var scrubCycleBase by remember(controller) { mutableLongStateOf(0L) }
                Slider(
                    value = sliderValue,
                    onValueChange = { raw ->
                        if (!isScrubbing) {
                            isScrubbing = true
                            wasPlayingBeforeScrub = controller.isPlaying
                            scrubCycleBase = if (finiteDuration != null) 0L else (controller.currentTimeMillis / 6_000L) * 6_000L
                            if (controller.isPlaying) controller.pause()
                        }
                        controller.seekTo(scrubCycleBase + raw.toLong())
                    },
                    onValueChangeFinished = {
                        val resume = isScrubbing && wasPlayingBeforeScrub
                        isScrubbing = false
                        wasPlayingBeforeScrub = false
                        if (resume) controller.play()
                    },
                    valueRange = 0f..sliderMax,
                    modifier = Modifier.fillMaxWidth(),
                )

                val controlHeight = 40.dp
                val tabInnerCorner = 8.dp
                val controlOuterCorner = tabInnerCorner + 5.dp
                val controlTextStyle = MiuixTheme.textStyles.button.copy(fontSize = 14.sp)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = { if (controller.isPlaying) controller.pause() else controller.play() },
                        modifier = Modifier.size(controlHeight),
                        cornerRadius = controlOuterCorner,
                        minWidth = controlHeight,
                        minHeight = controlHeight,
                        colors = if (controller.isPlaying) {
                            ButtonDefaults.buttonColors()
                        } else {
                            ButtonDefaults.buttonColorsPrimary()
                        },
                        insideMargin = PaddingValues(0.dp),
                    ) {
                        Icon(
                            imageVector = if (controller.isPlaying) PlaygroundSymbols.Pause else PlaygroundSymbols.Play,
                            contentDescription = if (controller.isPlaying) "Pause" else "Play",
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    TextButton(
                        text = "0s",
                        onClick = { controller.seekTo(0L) },
                        modifier = Modifier.height(controlHeight),
                        cornerRadius = controlOuterCorner,
                        minWidth = controlHeight,
                        minHeight = controlHeight,
                        insideMargin = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        textStyle = controlTextStyle,
                    )
                    if (finiteDuration != null) {
                        TextButton(
                            text = if (controller.loop) "Loop On" else "Loop Off",
                            onClick = { controller.loop = !controller.loop },
                            modifier = Modifier.height(controlHeight),
                            cornerRadius = controlOuterCorner,
                            minHeight = controlHeight,
                            colors = if (controller.loop) {
                                ButtonDefaults.textButtonColorsPrimary()
                            } else {
                                ButtonDefaults.textButtonColors()
                            },
                            insideMargin = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            textStyle = controlTextStyle,
                        )
                    }
                    TabRowWithContour(
                        tabs = SpeedLabels,
                        selectedTabIndex = speedIndex,
                        onTabSelected = { controller.speed = SpeedOptions[it] },
                        colors = TabRowDefaults.tabRowColors(),
                        height = controlHeight,
                        minWidth = 40.dp,
                        cornerRadius = tabInnerCorner,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            if (isInteractive) {
                Text(
                    text = "Hover or tap interactive elements on the stage above to trigger CSS transitions and SMIL events.",
                    fontSize = 12.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
    }
}

@Composable
private fun StageControlRow(
    label: String,
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.widthIn(min = 48.dp),
        )
        TabRowWithContour(
            tabs = options,
            selectedTabIndex = selectedIndex,
            onTabSelected = onSelect,
            colors = TabRowDefaults.tabRowColors(),
            height = 40.dp,
            minWidth = 52.dp,
            cornerRadius = 8.dp,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun PreviewStageBackdrop(
    background: PreviewBackground,
    modifier: Modifier = Modifier,
) {
    val isDark = LocalAppDarkMode.current
    when (background) {
        PreviewBackground.Light -> Box(modifier.background(Color(0xFFFFFFFF)))
        PreviewBackground.Dark -> Box(modifier.background(Color(0xFF0E131D)))
        PreviewBackground.Checkerboard -> {
            val light = if (isDark) Color(0xFF202531) else Color(0xFFECEFF4)
            val dark = if (isDark) Color(0xFF171B24) else Color(0xFFDCE2EC)
            Spacer(
                modifier = modifier.drawWithCache {
                    val cellSize = 12.dp.toPx()
                    val cols = (size.width / cellSize).toInt() + 1
                    val rows = (size.height / cellSize).toInt() + 1
                    val darkCells = Path().apply {
                        for (row in 0 until rows) {
                            for (col in 0 until cols) {
                                if ((row + col) and 1 == 1) {
                                    val left = col * cellSize
                                    val top = row * cellSize
                                    addRect(Rect(left, top, left + cellSize, top + cellSize))
                                }
                            }
                        }
                    }
                    onDrawBehind {
                        drawRect(color = light)
                        drawPath(path = darkCells, color = dark)
                    }
                },
            )
        }
    }
}

@Composable
private fun StageFailureBox(
    failure: SvgResult.Failure,
    modifier: Modifier = Modifier,
) {
    val errorBg = PlaygroundStatusColors.errorContainer()
    val errorFg = PlaygroundStatusColors.errorContent()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .squircleBackground(MiuixTheme.colorScheme.surfaceContainer, 14.dp)
            .squircleBorder(1.dp, errorFg.copy(alpha = 0.5f), 14.dp)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusBadge(
                text = "Failure",
                containerColor = errorBg,
                contentColor = errorFg,
            )
            Text(
                text = failure.reason.name,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace,
                color = MiuixTheme.colorScheme.onSurfaceContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = failure.message ?: "Unable to render SVG.",
            fontSize = 13.sp,
            lineHeight = 18.sp,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

@Composable
private fun RenderStatusCard(
    snapshot: PlaygroundRenderSnapshot?,
    inputModeLabel: String,
    directDrawMs: Double,
    directDrawReplayed: Boolean,
    coilOutput: SvgSize?,
    failure: SvgResult.Failure?,
    modifier: Modifier = Modifier,
) {
    val effectiveRenderMs = if (snapshot?.isDirectDraw == true) directDrawMs else (snapshot?.renderDurationMs ?: 0.0)
    val targetContainer = if (failure != null) {
        PlaygroundStatusColors.errorContainer()
    } else {
        MiuixTheme.colorScheme.surfaceContainer
    }
    val containerColor by animateColorAsState(
        targetValue = targetContainer,
        animationSpec = StatusColorAnimSpec,
        label = "statusCardContainer",
    )

    Card(
        modifier = modifier,
        colors = CardDefaults.defaultColors(color = containerColor),
        insideMargin = CardInsidePadding,
    ) {
        when {
            failure != null -> {
                val errorFg = PlaygroundStatusColors.errorContent()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .background(errorFg, CircleShape),
                        )
                        Text(
                            text = failure.reason.name,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = errorFg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    StatusBadge(
                        text = inputModeLabel,
                        containerColor = errorFg.copy(alpha = 0.14f),
                        contentColor = errorFg,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = failure.message ?: "Unable to render SVG.",
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = errorFg.copy(alpha = 0.9f),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            snapshot?.coilInput != null -> {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    InfoRow(PreviewLoader.Coil3.label, snapshot.renderMode.coilLabel)
                    InfoRow("Output", coilOutput?.let { "${it.width} × ${it.height}" } ?: "Loading…")
                }
            }

            snapshot != null -> {
                val parseColor = PlaygroundStatusColors.pipelineParse()
                val renderColor = PlaygroundStatusColors.pipelineRender()
                val totalMs = snapshot.parseDurationMs + effectiveRenderMs
                val targetParseRatio = if (totalMs > 0.0) {
                    (snapshot.parseDurationMs / totalMs).toFloat().coerceIn(0f, 1f)
                } else {
                    0.5f
                }
                val animatedParseRatio by animateFloatAsState(
                    targetValue = targetParseRatio,
                    animationSpec = PipelineRatioAnimSpec,
                    label = "pipelineParseRatio",
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .background(renderColor, CircleShape),
                        )
                        Text(
                            text = "Timing",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = MiuixTheme.colorScheme.onSurface,
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (snapshot.reusedParsedDocument) {
                            StatusBadge(
                                text = "Cached",
                                containerColor = PlaygroundStatusColors.successContainer(),
                                contentColor = PlaygroundStatusColors.successContent(),
                            )
                        }
                        BadgeLabel(snapshot.renderMode.label)
                        BadgeLabel(inputModeLabel)
                    }
                }

                Spacer(Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    PipelineMetricColumn(
                        label = "Parse",
                        value = formatDurationMs(snapshot.parseDurationMs),
                        dotColor = parseColor,
                        modifier = Modifier.weight(1f),
                    )
                    PipelineMetricColumn(
                        label = when {
                            !snapshot.isDirectDraw -> "Render"
                            directDrawReplayed -> "Replay (CPU)"
                            else -> "Record (CPU)"
                        },
                        value = formatDurationMs(effectiveRenderMs),
                        dotColor = renderColor,
                        modifier = Modifier.weight(1f),
                    )
                }

                Spacer(Modifier.height(10.dp))

                val trackColor = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.08f)
                Spacer(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .drawBehind {
                            val radius = CornerRadius(size.height / 2f, size.height / 2f)
                            drawRoundRect(color = trackColor, cornerRadius = radius)
                            if (totalMs <= 0.0) return@drawBehind
                            val gapPx = 3.dp.toPx()
                            val minSegPx = size.height
                            val hasParse = snapshot.parseDurationMs > 0.0
                            val hasRender = effectiveRenderMs > 0.0
                            when {
                                hasParse && hasRender -> {
                                    val available = (size.width - gapPx).coerceAtLeast(0f)
                                    val parseWidth = (available * animatedParseRatio)
                                        .coerceIn(minSegPx, (available - minSegPx).coerceAtLeast(minSegPx))
                                    val renderStart = parseWidth + gapPx
                                    val renderWidth = (size.width - renderStart).coerceAtLeast(0f)
                                    drawRoundRect(
                                        color = parseColor,
                                        size = Size(parseWidth, size.height),
                                        cornerRadius = radius,
                                    )
                                    if (renderWidth > 0f) {
                                        drawRoundRect(
                                            color = renderColor,
                                            topLeft = Offset(renderStart, 0f),
                                            size = Size(renderWidth, size.height),
                                            cornerRadius = radius,
                                        )
                                    }
                                }

                                hasParse -> drawRoundRect(color = parseColor, cornerRadius = radius)
                                hasRender -> drawRoundRect(color = renderColor, cornerRadius = radius)
                            }
                        },
                )
            }

            else -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Timing",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = MiuixTheme.colorScheme.onSurface,
                    )
                    BadgeLabel(inputModeLabel)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Waiting for first render…",
                    fontSize = 13.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
    }
}

@Composable
private fun PipelineMetricColumn(
    label: String,
    value: String,
    dotColor: Color,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .background(dotColor, CircleShape),
            )
            Text(
                text = label,
                fontSize = 12.sp,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 1,
            )
        }
        Text(
            text = value,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            color = MiuixTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun TelemetrySection(
    snapshot: PlaygroundRenderSnapshot?,
    modifier: Modifier = Modifier,
) {
    val raster = snapshot?.raster
    val layoutW = snapshot?.layoutWidth
    val layoutH = snapshot?.layoutHeight
    val vb = snapshot?.viewBox
    val viewBoxText = if (vb != null) {
        "${formatMetricFloat(vb.minX)} ${formatMetricFloat(vb.minY)} ${formatMetricFloat(vb.width)} ${formatMetricFloat(vb.height)}"
    } else {
        "None"
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (raster != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                MetricTileCard(
                    title = "Layout",
                    badge = "CSS",
                    value = "${raster.width} × ${raster.height}",
                    modifier = Modifier.weight(1f),
                )
                MetricTileCard(
                    title = "Bitmap",
                    badge = "PX",
                    value = "${raster.bitmap.width} × ${raster.bitmap.height}",
                    modifier = Modifier.weight(1f),
                )
            }
        } else if (snapshot?.isDirectDraw == true && snapshot.failure == null && layoutW != null && layoutH != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                MetricTileCard(
                    title = "Layout",
                    badge = "CSS",
                    value = "$layoutW × $layoutH",
                    modifier = Modifier.weight(1f),
                )
                MetricTileCard(
                    title = "Output",
                    badge = "GPU",
                    value = "Vector",
                    modifier = Modifier.weight(1f),
                )
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            insideMargin = CardInsidePadding,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Document",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurface,
                )
                BadgeLabel("SVG")
            }
            Column(
                modifier = Modifier.padding(top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (snapshot?.intrinsicWidth != null && snapshot.intrinsicHeight != null) {
                    InfoRow(
                        label = "Intrinsic",
                        value = "${formatMetricFloat(snapshot.intrinsicWidth)} × ${formatMetricFloat(snapshot.intrinsicHeight)}",
                    )
                }
                InfoRow(label = "viewBox", value = viewBoxText)
                if (snapshot != null) {
                    InfoRow(label = "Size", value = "${snapshot.sourceBytesCount} B")
                }
                val parsedDoc = snapshot?.document
                if (parsedDoc != null && snapshot.isDynamicDocument) {
                    val dynamicSummary = buildString {
                        if (snapshot.isAnimated) {
                            val dur = snapshot.animationDurationMillis
                            if (dur == null) {
                                if (!parsedDoc.isInteractive) append("Looping")
                            } else if (dur > 0L) {
                                append("${formatOneDecimal(dur / 1000.0)} s")
                            }
                        }
                        if (parsedDoc.isInteractive) {
                            if (isNotEmpty()) append(" · ")
                            append("Interactive")
                        }
                    }
                    if (dynamicSummary.isNotEmpty()) {
                        InfoRow(label = "Dynamic", value = dynamicSummary)
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricTileCard(
    title: String,
    badge: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier,
        insideMargin = CardInsidePadding,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 6.dp),
            )
            BadgeLabel(badge)
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = value,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            color = MiuixTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun InfoRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            maxLines = 1,
        )
        Text(
            text = value,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = MiuixTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 12.dp),
        )
    }
}
