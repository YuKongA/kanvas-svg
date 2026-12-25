package io.github.yukonga.kanvassvg.example

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.yukonga.kanvassvg.SvgInput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private enum class InspectorTab(val label: String) {
    Options("Options"),
    Source("Source"),
}

private enum class CompactTab(val label: String) {
    Preview("Preview"),
    Options("Options"),
    Source("Source"),
}

/**
 * Interactive multiplatform playground for testing KanvasSVG parsing, options, and rasterization.
 */
@Composable
public fun KanvasSvgExampleApp(
    modifier: Modifier = Modifier,
) {
    KanvasSvgExampleAppInternal(
        modifier = modifier,
        onOpenFile = null,
    )
}

@Composable
internal fun KanvasSvgExampleAppInternal(
    modifier: Modifier = Modifier,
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
    var appDarkTheme by remember { mutableStateOf(false) }
    var snapshot by remember { mutableStateOf<PlaygroundRenderSnapshot?>(null) }
    var isRendering by remember { mutableStateOf(true) }
    val renderSession = remember { PlaygroundRenderSession() }

    LaunchedEffect(
        source,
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

    KanvasSvgPlaygroundContent(
        samples = SvgSampleCatalog.samples,
        activeSample = activeSample,
        lastOpenedFileLabel = lastOpenedFile?.label,
        originalSourceLabel = originalSource.label,
        source = source,
        config = config,
        snapshot = snapshot,
        isRendering = isRendering,
        appDarkTheme = appDarkTheme,
        onToggleAppTheme = { appDarkTheme = !appDarkTheme },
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
        onSelectLocalFile = {
            val local = lastOpenedFile
            if (local != null) {
                activeSample = null
                originalSource = local
                source = local
                config = config.copy(
                    fragment = "",
                    additionalCss = "",
                )
            }
        },
        onXmlChange = { editedXml ->
            val editedLabel = if (editedXml == (originalSource as? PlaygroundSource.Text)?.xml) {
                originalSource.label
            } else {
                "${originalSource.label} (edited)"
            }
            source = PlaygroundSource.Text(label = editedLabel, xml = editedXml)
        },
        onResetSample = {
            source = originalSource
            config = config.copy(
                inputMode = activeSample?.defaultInput ?: SvgInput.Static,
                darkMode = activeSample?.defaultDarkMode ?: false,
                viewportWidthText = "",
                viewportHeightText = "",
                fragment = "",
                additionalCss = "",
            )
        },
        onConfigChange = { config = it },
        onOpenFile = onOpenFile?.let { loader ->
            {
                val loaded = loader()
                if (loaded != null) {
                    activeSample = null
                    lastOpenedFile = loaded
                    originalSource = loaded
                    source = loaded
                    config = config.copy(
                        fragment = "",
                        additionalCss = "",
                    )
                }
            }
        },
        modifier = modifier,
    )
}

@Composable
internal fun KanvasSvgPlaygroundContent(
    samples: List<SvgSample>,
    activeSample: SvgSample?,
    lastOpenedFileLabel: String?,
    originalSourceLabel: String,
    source: PlaygroundSource,
    config: PlaygroundRenderConfig,
    snapshot: PlaygroundRenderSnapshot?,
    isRendering: Boolean,
    appDarkTheme: Boolean,
    onToggleAppTheme: () -> Unit,
    onSelectSample: (SvgSample) -> Unit,
    onSelectLocalFile: () -> Unit,
    onXmlChange: (String) -> Unit,
    onResetSample: () -> Unit,
    onConfigChange: (PlaygroundRenderConfig) -> Unit,
    onOpenFile: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val palette = if (appDarkTheme) darkPlaygroundPalette else lightPlaygroundPalette
    var wideInspectorTab by remember { mutableStateOf(InspectorTab.Options) }
    var compactTab by remember { mutableStateOf(CompactTab.Preview) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(palette.background),
    ) {
        PlaygroundHeader(
            subtitle = activeSample?.description ?: "Local file: $originalSourceLabel",
            appDarkTheme = appDarkTheme,
            palette = palette,
            onToggleAppTheme = onToggleAppTheme,
            onOpenFile = onOpenFile,
        )

        SampleBar(
            samples = samples,
            activeSample = activeSample,
            localFileLabel = lastOpenedFileLabel,
            palette = palette,
            onSelectSample = onSelectSample,
            onSelectLocalFile = onSelectLocalFile,
        )

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(12.dp),
        ) {
            val isWide = maxWidth >= 860.dp
            if (isWide) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1.25f)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        SvgPreviewStage(
                            snapshot = snapshot,
                            isRendering = isRendering,
                            config = config,
                            palette = palette,
                            onBackgroundChange = { onConfigChange(config.copy(previewBackground = it)) },
                            onZoomModeChange = { onConfigChange(config.copy(zoomMode = it)) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                        )
                        MetadataStrip(
                            snapshot = snapshot,
                            palette = palette,
                        )
                    }

                    Column(
                        modifier = Modifier
                            .weight(0.95f)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            InspectorTab.entries.forEach { tab ->
                                PlaygroundChip(
                                    label = tab.label,
                                    selected = wideInspectorTab == tab,
                                    palette = palette,
                                    onClick = { wideInspectorTab = tab },
                                )
                            }
                        }

                        when (wideInspectorTab) {
                            InspectorTab.Options -> RenderOptionsPanel(
                                config = config,
                                activeSample = activeSample,
                                palette = palette,
                                onConfigChange = onConfigChange,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                            )

                            InspectorTab.Source -> SourceEditorPanel(
                                source = source,
                                palette = palette,
                                onXmlChange = onXmlChange,
                                onResetSample = onResetSample,
                                onOpenFile = onOpenFile,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                            )
                        }
                    }
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CompactTab.entries.forEach { tab ->
                            PlaygroundChip(
                                label = tab.label,
                                selected = compactTab == tab,
                                palette = palette,
                                onClick = { compactTab = tab },
                            )
                        }
                    }

                    when (compactTab) {
                        CompactTab.Preview -> {
                            SvgPreviewStage(
                                snapshot = snapshot,
                                isRendering = isRendering,
                                config = config,
                                palette = palette,
                                onBackgroundChange = { onConfigChange(config.copy(previewBackground = it)) },
                                onZoomModeChange = { onConfigChange(config.copy(zoomMode = it)) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                            )
                            MetadataStrip(
                                snapshot = snapshot,
                                palette = palette,
                            )
                        }

                        CompactTab.Options -> RenderOptionsPanel(
                            config = config,
                            activeSample = activeSample,
                            palette = palette,
                            onConfigChange = onConfigChange,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                        )

                        CompactTab.Source -> SourceEditorPanel(
                            source = source,
                            palette = palette,
                            onXmlChange = onXmlChange,
                            onResetSample = onResetSample,
                            onOpenFile = onOpenFile,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaygroundHeader(
    subtitle: String,
    appDarkTheme: Boolean,
    palette: PlaygroundPalette,
    onToggleAppTheme: () -> Unit,
    onOpenFile: (() -> Unit)?,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(palette.surface)
            .border(width = 1.dp, color = palette.border, shape = RoundedCornerShape(0.dp))
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            BasicText(
                text = "KanvasSVG Playground",
                style = TextStyle(
                    color = palette.textPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                ),
            )
            BasicText(
                text = subtitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(
                    color = palette.textMuted,
                    fontSize = 12.sp,
                ),
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onOpenFile != null) {
                PlaygroundActionButton(
                    label = "Open File…",
                    palette = palette,
                    emphasized = true,
                    onClick = onOpenFile,
                )
            }
            PlaygroundActionButton(
                label = if (appDarkTheme) "UI: Dark" else "UI: Light",
                palette = palette,
                onClick = onToggleAppTheme,
            )
        }
    }
}

@Composable
private fun SampleBar(
    samples: List<SvgSample>,
    activeSample: SvgSample?,
    localFileLabel: String?,
    palette: PlaygroundPalette,
    onSelectSample: (SvgSample) -> Unit,
    onSelectLocalFile: () -> Unit,
) {
    val scrollState = rememberScrollState()
    LaunchedEffect(activeSample, localFileLabel) {
        if (activeSample == null && localFileLabel != null) {
            scrollState.scrollTo(0)
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(palette.surfaceElevated)
            .horizontalScroll(scrollState)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SectionLabel("SAMPLES", palette, modifier = Modifier.padding(end = 4.dp))
        if (localFileLabel != null) {
            PlaygroundChip(
                label = "File: $localFileLabel",
                selected = activeSample == null,
                palette = palette,
                onClick = onSelectLocalFile,
                modifier = Modifier.widthIn(max = 220.dp),
            )
        }
        samples.forEach { sample ->
            PlaygroundChip(
                label = sample.title,
                selected = sample.id == activeSample?.id,
                palette = palette,
                onClick = { onSelectSample(sample) },
            )
        }
    }
}
