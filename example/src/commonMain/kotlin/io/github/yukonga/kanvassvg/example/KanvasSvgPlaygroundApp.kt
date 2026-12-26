package io.github.yukonga.kanvassvg.example

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.yukonga.kanvassvg.SvgInput
import io.github.yukonga.kanvassvg.example.ui.component.LocalStageTouchGuard
import io.github.yukonga.kanvassvg.example.ui.component.LocalTopAppBarCenterObstructionStart
import io.github.yukonga.kanvassvg.example.ui.component.LocalTopAppBarTitleAlpha
import io.github.yukonga.kanvassvg.example.ui.component.LocalTopBarStartInset
import io.github.yukonga.kanvassvg.example.ui.component.PlaygroundSymbols
import io.github.yukonga.kanvassvg.example.ui.component.StageTouchGuardState
import io.github.yukonga.kanvassvg.example.ui.screen.OptionsScreen
import io.github.yukonga.kanvassvg.example.ui.screen.PreviewScreen
import io.github.yukonga.kanvassvg.example.ui.screen.SourceScreen
import io.github.yukonga.kanvassvg.example.ui.theme.AppColorMode
import io.github.yukonga.kanvassvg.example.ui.theme.LocalIsWideScreen
import io.github.yukonga.kanvassvg.example.ui.theme.PageBackdropBox
import io.github.yukonga.kanvassvg.example.ui.theme.PlaygroundTheme
import io.github.yukonga.kanvassvg.example.ui.theme.optionalLayerBackdrop
import io.github.yukonga.kanvassvg.example.ui.theme.rememberBlurBackdrop
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.glass.GlassNavigationBar
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.glass.GlassNavigationRail
import top.yukonga.miuix.kmp.glass.GlassNavigationRailDefaults
import top.yukonga.miuix.kmp.glass.rememberGlassNavigationRailState
import top.yukonga.miuix.kmp.utils.PagerGestureNestedScrollConnection
import top.yukonga.miuix.kmp.utils.PagerNavigationSpringSpec
import top.yukonga.miuix.kmp.utils.pagerGestureOverride
import top.yukonga.miuix.kmp.utils.springAnimateToPage

private enum class PlaygroundTab(
    val label: String,
    val iconProvider: () -> ImageVector,
) {
    Preview("Preview", { PlaygroundSymbols.Preview }),
    Options("Options", { PlaygroundSymbols.Options }),
    Source("Source", { PlaygroundSymbols.Source }),
}

@Stable
private class PlaygroundPagerState(
    val pagerState: PagerState,
    private val coroutineScope: CoroutineScope,
    private val animatePageChanges: () -> Boolean,
) {
    var selectedPage by mutableIntStateOf(pagerState.currentPage)
        private set

    private var isNavigating = false
    private var navJob: Job? = null

    fun animateToPage(targetIndex: Int) {
        if (targetIndex == selectedPage) return
        navJob?.cancel()
        selectedPage = targetIndex
        isNavigating = true
        navJob = coroutineScope.launch {
            val myJob = coroutineContext.job
            try {
                if (animatePageChanges()) {
                    pagerState.springAnimateToPage(targetIndex)
                } else {
                    pagerState.scrollToPage(targetIndex)
                }
            } finally {
                if (navJob == myJob) {
                    isNavigating = false
                    if (pagerState.currentPage != targetIndex) {
                        selectedPage = pagerState.currentPage
                    }
                }
            }
        }
    }

    fun syncPage() {
        if (!isNavigating && selectedPage != pagerState.currentPage) {
            selectedPage = pagerState.currentPage
        }
    }
}

/**
 * Interactive multiplatform playground for testing KanvasSVG parsing, options, and rasterization.
 */
@Composable
public fun KanvasSvgExampleApp(
    modifier: Modifier = Modifier,
    initialColorMode: Int = 0,
    onColorModeChange: ((Int) -> Unit)? = null,
) {
    KanvasSvgExampleAppInternal(
        modifier = modifier,
        initialColorMode = initialColorMode,
        onColorModeChange = onColorModeChange,
        onOpenFile = null,
    )
}

@Composable
internal fun KanvasSvgExampleAppInternal(
    modifier: Modifier = Modifier,
    initialColorMode: Int = 0,
    onColorModeChange: ((Int) -> Unit)? = null,
    onOpenFile: (() -> PlaygroundSource?)? = null,
) {
    var activeSample by remember { mutableStateOf<SvgSample?>(SvgSampleCatalog.defaultSample) }
    var lastOpenedFile by remember { mutableStateOf<PlaygroundSource?>(null) }
    var originalSource by remember {
        mutableStateOf<PlaygroundSource>(
            PlaygroundSource.Text(
                label = SvgSampleCatalog.defaultSample.title,
                xml = SvgSampleCatalog.defaultSample.svg,
            ),
        )
    }
    var source by remember { mutableStateOf(originalSource) }
    var config by remember {
        mutableStateOf(
            PlaygroundRenderConfig(
                inputMode = SvgSampleCatalog.defaultSample.defaultInput,
                darkMode = SvgSampleCatalog.defaultSample.defaultDarkMode,
            ),
        )
    }
    var colorMode by remember { mutableStateOf(AppColorMode.fromCode(initialColorMode)) }
    var blurEnabled by remember { mutableStateOf(true) }
    var snapshot by remember { mutableStateOf<PlaygroundRenderSnapshot?>(null) }
    var isRendering by remember { mutableStateOf(true) }
    val renderSession = remember { PlaygroundRenderSession() }
    val currentOnColorModeChange by rememberUpdatedState(onColorModeChange)

    LaunchedEffect(colorMode) {
        currentOnColorModeChange?.invoke(colorMode.code)
    }

    LaunchedEffect(
        source,
        config.renderMode,
        config.inputMode,
        config.darkMode,
        config.maxBytes,
        config.maxRasterSide,
        config.maxRasterScale,
        config.viewportWidthText,
        config.viewportHeightText,
        config.fragment,
        config.additionalCss,
    ) {
        isRendering = true
        if (source.isEditableText) {
            delay(80)
        }
        val bytes = source.toBytes()
        val result = withContext(Dispatchers.Default) {
            renderSession.render(bytes, config)
        }
        snapshot = result
        isRendering = false
    }

    fun selectLocalSource(local: PlaygroundSource) {
        activeSample = null
        originalSource = local
        source = local
        config = config.copy(
            fragment = "",
            additionalCss = "",
        )
    }

    val openFileAction: (() -> Unit)? = onOpenFile?.let { loader ->
        {
            val loaded = loader()
            if (loaded != null) {
                lastOpenedFile = loaded
                selectLocalSource(loaded)
            }
        }
    }

    val resetSample: () -> Unit = {
        source = originalSource
        config = config.copy(
            inputMode = activeSample?.defaultInput ?: SvgInput.Static,
            darkMode = activeSample?.defaultDarkMode ?: false,
            viewportWidthText = "",
            viewportHeightText = "",
            fragment = "",
            additionalCss = "",
        )
    }

    PlaygroundTheme(
        colorMode = colorMode,
        blurEnabled = blurEnabled,
    ) {
        // Root Scaffold hosts glass popups above PageBackdropBox to avoid self-sampling.
        Scaffold(
            modifier = modifier.fillMaxSize(),
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0),
        ) {
            PageBackdropBox(modifier = Modifier.fillMaxSize()) {
                KanvasSvgPlaygroundShell { tab, bottomInnerPadding ->
                    when (tab) {
                        PlaygroundTab.Preview -> PreviewScreen(
                            samples = SvgSampleCatalog.samples,
                            activeSample = activeSample,
                            localFileLabel = lastOpenedFile?.label,
                            originalSourceLabel = originalSource.label,
                            config = config,
                            snapshot = snapshot,
                            isRendering = isRendering,
                            bottomInnerPadding = bottomInnerPadding,
                            onSelectSample = { sample ->
                                val nextSource = PlaygroundSource.Text(label = sample.title, xml = sample.svg)
                                activeSample = sample
                                originalSource = nextSource
                                source = nextSource
                                config = config.copy(
                                    inputMode = sample.defaultInput,
                                    darkMode = sample.defaultDarkMode,
                                    fragment = "",
                                    additionalCss = "",
                                )
                            },
                            onSelectLocalFile = { lastOpenedFile?.let(::selectLocalSource) },
                            onConfigChange = { config = it },
                            onOpenFile = openFileAction,
                        )

                        PlaygroundTab.Options -> OptionsScreen(
                            config = config,
                            activeSample = activeSample,
                            sourceLabel = originalSource.label,
                            colorMode = colorMode,
                            blurEnabled = blurEnabled,
                            bottomInnerPadding = bottomInnerPadding,
                            onConfigChange = { config = it },
                            onColorModeChange = { colorMode = it },
                            onBlurEnabledChange = { blurEnabled = it },
                            onResetSample = resetSample,
                        )

                        PlaygroundTab.Source -> SourceScreen(
                            source = source,
                            snapshot = snapshot,
                            bottomInnerPadding = bottomInnerPadding,
                            onXmlChange = { editedXml ->
                                val editedLabel = if (editedXml == (originalSource as? PlaygroundSource.Text)?.xml) {
                                    originalSource.label
                                } else {
                                    "${originalSource.label} (edited)"
                                }
                                source = PlaygroundSource.Text(label = editedLabel, xml = editedXml)
                            },
                            onResetSample = resetSample,
                            onOpenFile = openFileAction,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun KanvasSvgPlaygroundShell(
    modifier: Modifier = Modifier,
    pageContent: @Composable (tab: PlaygroundTab, bottomInnerPadding: Dp) -> Unit,
) {
    val pagerState = rememberPagerState(pageCount = { PlaygroundTab.entries.size })
    val scope = rememberCoroutineScope()
    val navigationItems = remember {
        PlaygroundTab.entries.map { tab ->
            GlassNavigationItem(
                icon = tab.iconProvider(),
                label = tab.label,
                contentDescription = tab.label,
            )
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isWideScreen = maxWidth >= 600.dp
        val railState = if (isWideScreen) {
            rememberGlassNavigationRailState(initialExpanded = maxWidth >= 900.dp)
        } else {
            null
        }
        val currentRailState by rememberUpdatedState(railState)
        val mainPagerState = remember(pagerState, scope) {
            PlaygroundPagerState(
                pagerState = pagerState,
                coroutineScope = scope,
                animatePageChanges = { currentRailState?.expanded != true },
            )
        }
        LaunchedEffect(mainPagerState, pagerState) {
            snapshotFlow { pagerState.currentPage }.collect {
                mainPagerState.syncPage()
            }
        }

        CompositionLocalProvider(LocalIsWideScreen provides isWideScreen) {
            if (railState != null) {
                val railBackdrop = rememberBlurBackdrop()
                val expandedWidth = GlassNavigationRailDefaults.Margin + GlassNavigationRailDefaults.ExpandedWidth
                val startInsetProvider: () -> Dp = remember(railState, expandedWidth) {
                    { expandedWidth * railState.progress }
                }
                val titleAlphaProvider: () -> Float = remember(railState) {
                    { railState.progress }
                }
                val centerObstructionStartProvider: () -> Dp = remember(railState) {
                    {
                        if (!railState.expanded && railState.collapsedWidth > 0.dp) {
                            railState.collapsedStart
                        } else {
                            Dp.Unspecified
                        }
                    }
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    Box(modifier = Modifier.fillMaxSize().optionalLayerBackdrop(railBackdrop)) {
                        CompositionLocalProvider(
                            LocalTopBarStartInset provides startInsetProvider,
                            LocalTopAppBarTitleAlpha provides titleAlphaProvider,
                            LocalTopAppBarCenterObstructionStart provides centerObstructionStartProvider,
                        ) {
                            PlaygroundPager(
                                pagerState = pagerState,
                                bottomInnerPadding = 0.dp,
                                pageContent = pageContent,
                            )
                        }
                    }

                    GlassNavigationRail(
                        items = navigationItems,
                        selectedIndex = mainPagerState.selectedPage,
                        onSelect = mainPagerState::animateToPage,
                        backdrop = railBackdrop,
                        state = railState,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            } else {
                val bottomBarBackdrop = rememberBlurBackdrop()
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    popupHost = { },
                    bottomBar = {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .pointerInput(Unit) { detectTapGestures { } },
                            contentAlignment = Alignment.Center,
                        ) {
                            GlassNavigationBar(
                                items = navigationItems,
                                selectedIndex = mainPagerState.selectedPage,
                                onSelect = mainPagerState::animateToPage,
                                backdrop = bottomBarBackdrop,
                                modifier = Modifier
                                    .padding(horizontal = 24.dp)
                                    .widthIn(max = 400.dp),
                            )
                        }
                    },
                ) { innerPadding ->
                    Box(modifier = Modifier.fillMaxSize().optionalLayerBackdrop(bottomBarBackdrop)) {
                        PlaygroundPager(
                            pagerState = pagerState,
                            bottomInnerPadding = innerPadding.calculateBottomPadding(),
                            pageContent = pageContent,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaygroundPager(
    pagerState: PagerState,
    bottomInnerPadding: Dp,
    pageContent: @Composable (tab: PlaygroundTab, bottomInnerPadding: Dp) -> Unit,
) {
    val flingBehavior = PagerDefaults.flingBehavior(
        state = pagerState,
        snapAnimationSpec = PagerNavigationSpringSpec,
    )
    val stageTouchGuard = remember(pagerState) {
        StageTouchGuardState(
            isPreviewActive = {
                pagerState.currentPage == PlaygroundTab.Preview.ordinal && !pagerState.isScrollInProgress
            },
        )
    }

    CompositionLocalProvider(LocalStageTouchGuard provides stageTouchGuard) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { stageTouchGuard.guardCoordinates = it }
                .pointerInput(stageTouchGuard) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        if (!stageTouchGuard.shouldProtect(down.position)) return@awaitEachGesture
                        down.consume()
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.changes.none { it.pressed }) break
                            event.changes.forEach { it.consume() }
                        }
                    }
                },
        ) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .fillMaxSize()
                    .pagerGestureOverride(pagerState, flingBehavior),
                userScrollEnabled = false,
                beyondViewportPageCount = 1,
                flingBehavior = flingBehavior,
                pageNestedScrollConnection = PagerGestureNestedScrollConnection,
                overscrollEffect = null,
            ) { page ->
                pageContent(PlaygroundTab.entries[page], bottomInnerPadding)
            }
        }
    }
}
