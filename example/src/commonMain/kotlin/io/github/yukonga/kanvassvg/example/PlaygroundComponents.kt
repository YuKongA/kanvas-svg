package io.github.yukonga.kanvassvg.example

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.yukonga.kanvassvg.SvgInput
import io.github.yukonga.kanvassvg.SvgResult

@Composable
internal fun PlaygroundChip(
    label: String,
    selected: Boolean,
    palette: PlaygroundPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(999.dp)
    val bg = if (selected) palette.accent else palette.surfaceMuted
    val border = if (selected) palette.accent else palette.border
    val fg = if (selected) palette.onAccent else palette.textSecondary

    Box(
        modifier = modifier
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape)
            .selectable(
                selected = selected,
                role = Role.Tab,
                onClick = onClick,
            )
            .padding(horizontal = 11.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            text = label,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(
                color = fg,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            ),
        )
    }
}

@Composable
internal fun PlaygroundActionButton(
    label: String,
    palette: PlaygroundPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    emphasized: Boolean = false,
) {
    val shape = RoundedCornerShape(8.dp)
    val bg = if (emphasized) palette.accentSoft else palette.surfaceElevated
    val border = if (emphasized) palette.accent else palette.borderStrong
    val fg = if (emphasized) palette.accent else palette.textPrimary

    Box(
        modifier = modifier
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            text = label,
            maxLines = 1,
            style = TextStyle(
                color = fg,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            ),
        )
    }
}

@Composable
internal fun SectionLabel(
    title: String,
    palette: PlaygroundPalette,
    modifier: Modifier = Modifier,
) {
    BasicText(
        text = title,
        modifier = modifier,
        style = TextStyle(
            color = palette.textMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.6.sp,
        ),
    )
}

@Composable
internal fun PlaygroundTextInput(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    palette: PlaygroundPalette,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    monospace: Boolean = false,
) {
    val state = rememberTextFieldState(initialText = value)
    val latestValue by rememberUpdatedState(value)
    val latestOnValueChange by rememberUpdatedState(onValueChange)

    LaunchedEffect(value) {
        if (state.text.toString() != value) {
            state.setTextAndPlaceCursorAtEnd(value)
        }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }.collect { current ->
            if (current != latestValue) {
                latestOnValueChange(current)
            }
        }
    }

    val shape = RoundedCornerShape(8.dp)
    val scrollState = rememberScrollState()
    BasicTextField(
        state = state,
        lineLimits = if (singleLine) TextFieldLineLimits.SingleLine else TextFieldLineLimits.MultiLine(),
        scrollState = scrollState,
        cursorBrush = SolidColor(palette.accent),
        textStyle = TextStyle(
            color = palette.codeText,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
        ),
        decorator = { innerTextField ->
            Box(
                modifier = (if (singleLine) Modifier.fillMaxWidth() else Modifier.fillMaxSize())
                    .clip(shape)
                    .background(palette.codeBackground)
                    .border(1.dp, palette.borderStrong, shape)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                if (state.text.isEmpty()) {
                    BasicText(
                        text = placeholder,
                        maxLines = if (singleLine) 1 else 3,
                        overflow = TextOverflow.Ellipsis,
                        style = TextStyle(
                            color = palette.textMuted,
                            fontSize = 12.sp,
                            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
                        ),
                    )
                }
                innerTextField()
            }
        },
        modifier = modifier,
    )
}

@Composable
internal fun SvgPreviewStage(
    snapshot: PlaygroundRenderSnapshot?,
    isRendering: Boolean,
    config: PlaygroundRenderConfig,
    palette: PlaygroundPalette,
    onBackgroundChange: (PreviewBackground) -> Unit,
    onZoomModeChange: (ZoomMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val containerShape = RoundedCornerShape(12.dp)
    Column(
        modifier = modifier
            .clip(containerShape)
            .background(palette.surface)
            .border(1.dp, palette.border, containerShape),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.surfaceElevated)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SectionLabel("PREVIEW", palette)
                if (isRendering) {
                    BasicText(
                        text = "• Rendering…",
                        style = TextStyle(
                            color = palette.accent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                    )
                }
            }
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PreviewBackground.entries.forEach { bg ->
                    PlaygroundChip(
                        label = bg.label,
                        selected = config.previewBackground == bg,
                        palette = palette,
                        onClick = { onBackgroundChange(bg) },
                    )
                }
                Spacer(Modifier.width(4.dp))
                ZoomMode.entries.forEach { zoom ->
                    PlaygroundChip(
                        label = zoom.label,
                        selected = config.zoomMode == zoom,
                        palette = palette,
                        onClick = { onZoomModeChange(zoom) },
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentAlignment = Alignment.Center,
        ) {
            PreviewBackdrop(
                background = config.previewBackground,
                modifier = Modifier.fillMaxSize(),
            )

            val raster = snapshot?.raster
            val failure = snapshot?.failure
            when {
                failure != null -> {
                    FailureCard(
                        failure = failure,
                        palette = palette,
                        modifier = Modifier.padding(20.dp),
                    )
                }

                raster != null -> {
                    val scaleFactor = when (config.zoomMode) {
                        ZoomMode.Fit -> null
                        ZoomMode.Actual100 -> 1f
                        ZoomMode.Zoom200 -> 2f
                    }
                    if (scaleFactor == null) {
                        Image(
                            bitmap = raster.bitmap,
                            contentDescription = "Rendered SVG preview",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(20.dp),
                        )
                    } else {
                        val hScroll = rememberScrollState()
                        val vScroll = rememberScrollState()
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .horizontalScroll(hScroll)
                                .verticalScroll(vScroll)
                                .padding(20.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Image(
                                bitmap = raster.bitmap,
                                contentDescription = "Rendered SVG preview",
                                contentScale = ContentScale.FillBounds,
                                modifier = Modifier.size(
                                    width = (raster.width * scaleFactor).dp,
                                    height = (raster.height * scaleFactor).dp,
                                ),
                            )
                        }
                    }
                }

                else -> {
                    BasicText(
                        text = "Preparing SVG preview…",
                        style = TextStyle(color = palette.textMuted, fontSize = 13.sp),
                    )
                }
            }
        }
    }
}

@Composable
private fun PreviewBackdrop(
    background: PreviewBackground,
    modifier: Modifier = Modifier,
) {
    when (background) {
        PreviewBackground.Light -> Box(modifier.background(Color(0xFFFFFFFF)))
        PreviewBackground.Dark -> Box(modifier.background(Color(0xFF0F172A)))
        PreviewBackground.Checkerboard -> Canvas(modifier = modifier) {
            val cellSize = 14.dp.toPx()
            val light = Color(0xFFE5E7EB)
            val dark = Color(0xFFD1D5DB)
            drawRect(color = light)
            val cols = (size.width / cellSize).toInt() + 1
            val rows = (size.height / cellSize).toInt() + 1
            for (row in 0 until rows) {
                for (col in 0 until cols) {
                    if ((row + col) and 1 == 1) {
                        drawRect(
                            color = dark,
                            topLeft = Offset(col * cellSize, row * cellSize),
                            size = Size(cellSize, cellSize),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FailureCard(
    failure: SvgResult.Failure,
    palette: PlaygroundPalette,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(palette.surface)
            .border(1.5.dp, palette.error, shape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(palette.errorSoft)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
                BasicText(
                    text = "SvgResult.Failure",
                    style = TextStyle(
                        color = palette.error,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                    ),
                )
            }
            BasicText(
                text = failure.reason.name,
                style = TextStyle(
                    color = palette.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace,
                ),
            )
        }
        BasicText(
            text = failure.message ?: "No diagnostic message reported.",
            style = TextStyle(
                color = palette.textSecondary,
                fontSize = 13.sp,
                lineHeight = 18.sp,
            ),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MetadataStrip(
    snapshot: PlaygroundRenderSnapshot?,
    palette: PlaygroundPalette,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(10.dp)
    FlowRow(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(palette.surface)
            .border(1.dp, palette.border, shape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (snapshot == null) {
            MetricItem("Status", "Pending", palette.textMuted, palette)
            return@FlowRow
        }

        val failure = snapshot.failure
        val raster = snapshot.raster
        if (failure != null) {
            MetricItem("Status", failure.reason.name, palette.error, palette)
        } else {
            MetricItem("Status", "Success", palette.success, palette)
        }

        if (raster != null) {
            MetricItem("CSS Layout", "${raster.width} × ${raster.height}", palette.textPrimary, palette)
            MetricItem("Bitmap", "${raster.bitmap.width} × ${raster.bitmap.height} px", palette.textPrimary, palette)
        }

        if (snapshot.intrinsicWidth != null && snapshot.intrinsicHeight != null) {
            MetricItem(
                "Intrinsic",
                "${formatMetricFloat(snapshot.intrinsicWidth)} × ${formatMetricFloat(snapshot.intrinsicHeight)}",
                palette.textPrimary,
                palette,
            )
        }

        val vb = snapshot.viewBox
        MetricItem(
            "viewBox",
            if (vb != null) {
                "${formatMetricFloat(vb.minX)} ${formatMetricFloat(vb.minY)} ${formatMetricFloat(vb.width)} ${formatMetricFloat(vb.height)}"
            } else {
                "none"
            },
            palette.textPrimary,
            palette,
        )

        val parseLabel = if (snapshot.reusedParsedDocument) {
            "${formatOneDecimal(snapshot.parseDurationMs)} ms (reused)"
        } else {
            "${formatOneDecimal(snapshot.parseDurationMs)} ms"
        }
        MetricItem("Parse", parseLabel, palette.textSecondary, palette)
        MetricItem("Render", "${formatOneDecimal(snapshot.renderDurationMs)} ms", palette.textSecondary, palette)
        MetricItem("Input", "${snapshot.sourceBytesCount} B", palette.textSecondary, palette)
    }
}

@Composable
private fun MetricItem(
    label: String,
    value: String,
    valueColor: Color,
    palette: PlaygroundPalette,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        BasicText(
            text = label,
            style = TextStyle(
                color = palette.textMuted,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
            ),
        )
        BasicText(
            text = value,
            style = TextStyle(
                color = valueColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                fontFamily = FontFamily.Monospace,
            ),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RenderOptionsPanel(
    config: PlaygroundRenderConfig,
    activeSample: SvgSample?,
    palette: PlaygroundPalette,
    onConfigChange: (PlaygroundRenderConfig) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(12.dp)
    val scroll = rememberScrollState()
    val viewportValidation = parseViewportInput(config.viewportWidthText, config.viewportHeightText)

    Column(
        modifier = modifier
            .clip(shape)
            .background(palette.surface)
            .border(1.dp, palette.border, shape)
            .verticalScroll(scroll)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SectionLabel("INPUT MODE (SvgParseOptions.input)", palette)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SvgInput.entries.forEach { mode ->
                    PlaygroundChip(
                        label = mode.name,
                        selected = config.inputMode == mode,
                        palette = palette,
                        onClick = { onConfigChange(config.copy(inputMode = mode)) },
                    )
                }
            }
            BasicText(
                text = if (config.inputMode == SvgInput.Static) {
                    "Static: full SVG/SVGZ, stylesheets, resolvers, and supported XHTML foreignObject."
                } else {
                    "Readme: restricted subset for README/registry assets; external resolvers and CSS are ignored."
                },
                style = TextStyle(color = palette.textMuted, fontSize = 11.sp, lineHeight = 16.sp),
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SectionLabel("COLOR SCHEME (SvgRenderOptions.darkMode)", palette)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PlaygroundChip(
                    label = "Light (false)",
                    selected = !config.darkMode,
                    palette = palette,
                    onClick = { onConfigChange(config.copy(darkMode = false)) },
                )
                PlaygroundChip(
                    label = "Dark (true)",
                    selected = config.darkMode,
                    palette = palette,
                    onClick = { onConfigChange(config.copy(darkMode = true)) },
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SectionLabel("MAX RASTER SCALE (SvgRenderOptions.maxRasterScale)", palette)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1f, 2f, 3f, 4f).forEach { scale ->
                    PlaygroundChip(
                        label = "${scale.toInt()}x",
                        selected = config.maxRasterScale == scale,
                        palette = palette,
                        onClick = { onConfigChange(config.copy(maxRasterScale = scale)) },
                    )
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SectionLabel("MAX RASTER SIDE (SvgRenderOptions.maxRasterSide)", palette)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf(512, 1024, 2048, 4096).forEach { side ->
                    PlaygroundChip(
                        label = "${side}px",
                        selected = config.maxRasterSide == side,
                        palette = palette,
                        onClick = { onConfigChange(config.copy(maxRasterSide = side)) },
                    )
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SectionLabel("MAX INPUT BYTES (SvgParseOptions.maxBytes)", palette)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf(2, 4, 8, 16).forEach { mb ->
                    val bytes = mb * 1024 * 1024
                    PlaygroundChip(
                        label = "$mb MiB",
                        selected = config.maxBytes == bytes,
                        palette = palette,
                        onClick = { onConfigChange(config.copy(maxBytes = bytes)) },
                    )
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SectionLabel("EXPLICIT VIEWPORT (SvgSize)", palette)
                if (config.viewportWidthText.isNotEmpty() || config.viewportHeightText.isNotEmpty()) {
                    PlaygroundActionButton(
                        label = "Auto",
                        palette = palette,
                        onClick = {
                            onConfigChange(config.copy(viewportWidthText = "", viewportHeightText = ""))
                        },
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlaygroundTextInput(
                    value = config.viewportWidthText,
                    onValueChange = { onConfigChange(config.copy(viewportWidthText = it)) },
                    placeholder = "Width (px)",
                    palette = palette,
                    monospace = true,
                    modifier = Modifier.weight(1f),
                )
                BasicText("×", style = TextStyle(color = palette.textMuted, fontSize = 13.sp))
                PlaygroundTextInput(
                    value = config.viewportHeightText,
                    onValueChange = { onConfigChange(config.copy(viewportHeightText = it)) },
                    placeholder = "Height (px)",
                    palette = palette,
                    monospace = true,
                    modifier = Modifier.weight(1f),
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf("240" to "160", "480" to "320", "640" to "400").forEach { (w, h) ->
                    PlaygroundChip(
                        label = "${w}×$h",
                        selected = config.viewportWidthText.trim() == w && config.viewportHeightText.trim() == h,
                        palette = palette,
                        onClick = { onConfigChange(config.copy(viewportWidthText = w, viewportHeightText = h)) },
                    )
                }
            }
            if (viewportValidation is ViewportParseResult.Invalid) {
                BasicText(
                    text = viewportValidation.message,
                    style = TextStyle(color = palette.error, fontSize = 11.sp),
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SectionLabel("FRAGMENT / VIEW (SvgRenderOptions.fragment)", palette)
            PlaygroundTextInput(
                value = config.fragment,
                onValueChange = { onConfigChange(config.copy(fragment = it)) },
                placeholder = "e.g. icon-sun or svgView(viewBox(0,0,120,120))",
                palette = palette,
                monospace = true,
            )
            val suggestedFragments = activeSample?.suggestedFragments.orEmpty()
            if (suggestedFragments.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    suggestedFragments.forEach { frag ->
                        PlaygroundChip(
                            label = if (frag.isEmpty()) "Full SVG" else "#$frag",
                            selected = config.fragment.trim() == frag,
                            palette = palette,
                            onClick = { onConfigChange(config.copy(fragment = frag)) },
                        )
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SectionLabel("ADDITIONAL CSS (SvgRenderOptions.additionalCss)", palette)
                if (config.additionalCss.isNotEmpty()) {
                    PlaygroundActionButton(
                        label = "Clear",
                        palette = palette,
                        onClick = { onConfigChange(config.copy(additionalCss = "")) },
                    )
                }
            }
            PlaygroundTextInput(
                value = config.additionalCss,
                onValueChange = { onConfigChange(config.copy(additionalCss = it)) },
                placeholder = "/* Appended in SvgInput.Static mode */\npath { stroke: #f97316; }",
                palette = palette,
                singleLine = false,
                monospace = true,
                modifier = Modifier.height(78.dp),
            )
            val suggestedCssPresets = activeSample?.suggestedCssPresets.orEmpty()
            if (suggestedCssPresets.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    suggestedCssPresets.forEach { preset ->
                        PlaygroundChip(
                            label = preset.label,
                            selected = config.additionalCss.trim() == preset.css,
                            palette = palette,
                            onClick = { onConfigChange(config.copy(additionalCss = preset.css)) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun SourceEditorPanel(
    source: PlaygroundSource,
    palette: PlaygroundPalette,
    onXmlChange: (String) -> Unit,
    onResetSample: () -> Unit,
    onOpenFile: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(palette.surface)
            .border(1.dp, palette.border, shape),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.surfaceElevated)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                SectionLabel("SVG SOURCE", palette)
                BasicText(
                    text = source.label,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = TextStyle(
                        color = palette.textPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (onOpenFile != null) {
                    PlaygroundActionButton(
                        label = "Open SVG/SVGZ…",
                        palette = palette,
                        emphasized = true,
                        onClick = onOpenFile,
                    )
                }
                PlaygroundActionButton(
                    label = "Reset",
                    palette = palette,
                    onClick = onResetSample,
                )
            }
        }

        when (source) {
            is PlaygroundSource.Text -> {
                val state = rememberTextFieldState(initialText = source.xml)
                val latestXml by rememberUpdatedState(source.xml)
                val latestOnXmlChange by rememberUpdatedState(onXmlChange)

                LaunchedEffect(source.xml) {
                    if (state.text.toString() != source.xml) {
                        state.setTextAndPlaceCursorAtEnd(source.xml)
                    }
                }
                LaunchedEffect(state) {
                    snapshotFlow { state.text.toString() }.collect { current ->
                        if (current != latestXml) {
                            latestOnXmlChange(current)
                        }
                    }
                }

                val verticalScroll = rememberScrollState()
                BasicTextField(
                    state = state,
                    lineLimits = TextFieldLineLimits.MultiLine(),
                    cursorBrush = SolidColor(palette.accent),
                    textStyle = TextStyle(
                        color = palette.codeText,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        fontFamily = FontFamily.Monospace,
                    ),
                    scrollState = verticalScroll,
                    decorator = { innerTextField ->
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(palette.codeBackground)
                                .padding(12.dp),
                        ) {
                            innerTextField()
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                )
            }

            is PlaygroundSource.Binary -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .background(palette.codeBackground)
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    BasicText(
                        text = "Binary SVGZ loaded (${source.bytes.size} bytes)",
                        style = TextStyle(
                            color = palette.textPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        ),
                    )
                    BasicText(
                        text = "Compressed binary files are rendered directly without text editing. Use Reset or pick a built-in sample to edit XML.",
                        style = TextStyle(
                            color = palette.textMuted,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                        ),
                    )
                }
            }
        }
    }
}
