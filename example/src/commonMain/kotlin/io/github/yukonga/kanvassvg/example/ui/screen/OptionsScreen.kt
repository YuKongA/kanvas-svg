package io.github.yukonga.kanvassvg.example.ui.screen

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.yukonga.kanvassvg.SvgInput
import io.github.yukonga.kanvassvg.example.CssPreset
import io.github.yukonga.kanvassvg.example.PlaygroundRenderConfig
import io.github.yukonga.kanvassvg.example.RenderMode
import io.github.yukonga.kanvassvg.example.SvgSample
import io.github.yukonga.kanvassvg.example.ViewportParseResult
import io.github.yukonga.kanvassvg.example.parseViewportInput
import io.github.yukonga.kanvassvg.example.ui.component.AdaptivePlaygroundTopBar
import io.github.yukonga.kanvassvg.example.ui.component.GlassActionIconButton
import io.github.yukonga.kanvassvg.example.ui.component.LocalCardHorizontalPadding
import io.github.yukonga.kanvassvg.example.ui.component.PlaygroundSymbols
import io.github.yukonga.kanvassvg.example.ui.component.TwoColumnEndTitleMargin
import io.github.yukonga.kanvassvg.example.ui.component.TwoColumnRow
import io.github.yukonga.kanvassvg.example.ui.component.TwoColumnStartTitleMargin
import io.github.yukonga.kanvassvg.example.ui.component.playgroundScrollColumn
import io.github.yukonga.kanvassvg.example.ui.component.rememberControlledTextFieldState
import io.github.yukonga.kanvassvg.example.ui.component.rememberIsTwoColumn
import io.github.yukonga.kanvassvg.example.ui.component.rememberScreenContentPadding
import io.github.yukonga.kanvassvg.example.ui.theme.AppColorMode
import io.github.yukonga.kanvassvg.example.ui.theme.LocalPageBackdrop
import io.github.yukonga.kanvassvg.example.ui.theme.PlaygroundStatusColors
import io.github.yukonga.kanvassvg.example.ui.theme.rememberBlurBackdrop
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.max

private val ScaleOptions = listOf(1f, 2f, 3f, 4f)
private val SideOptions = listOf(512, 1024, 2048, 4096)
private val MaxBytesMiBOptions = listOf(2, 4, 8, 16)
private val ViewportPresets = listOf("240" to "160", "480" to "320", "640" to "400")
private val NumberKeyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
private val AsciiKeyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii)
private val MultiLineFourLines = TextFieldLineLimits.MultiLine(maxHeightInLines = 4)
private val PresetPillAnimSpec = tween<Color>(180)

@Composable
internal fun OptionsScreen(
    config: PlaygroundRenderConfig,
    activeSample: SvgSample?,
    sourceLabel: String,
    colorMode: AppColorMode,
    blurEnabled: Boolean,
    bottomInnerPadding: Dp,
    onConfigChange: (PlaygroundRenderConfig) -> Unit,
    onColorModeChange: (AppColorMode) -> Unit,
    onBlurEnabledChange: (Boolean) -> Unit,
    onResetSample: () -> Unit,
) {
    val scrollBehavior = MiuixScrollBehavior()
    val backdrop = rememberBlurBackdrop()
    val pageBackdrop = LocalPageBackdrop.current
    val viewportValidation = remember(config.viewportWidthText, config.viewportHeightText) {
        parseViewportInput(config.viewportWidthText, config.viewportHeightText)
    }

    val renderModeItems = remember { RenderMode.entries.map { it.label } }
    val inputModeItems = remember { SvgInput.entries.map { it.name } }
    val maxBytesItems = remember { MaxBytesMiBOptions.map { "$it MiB" } }
    val scaleItems = remember { ScaleOptions.map { "${it.toInt()}x" } }
    val sideItems = remember { SideOptions.map { "$it px" } }
    val themeItems = remember { AppColorMode.entries.map { it.label } }

    val parsingSection: @Composable (Dp) -> Unit = { bottom ->
        ParsingCard(
            inputMode = config.inputMode,
            maxBytes = config.maxBytes,
            inputModeItems = inputModeItems,
            maxBytesItems = maxBytesItems,
            pageBackdrop = pageBackdrop,
            onInputModeChange = { onConfigChange(config.copy(inputMode = it)) },
            onMaxBytesChange = { onConfigChange(config.copy(maxBytes = it)) },
            bottomPadding = bottom,
        )
    }
    val renderingSection: @Composable (Dp) -> Unit = { bottom ->
        RenderingCard(
            renderMode = config.renderMode,
            maxRasterScale = config.maxRasterScale,
            maxRasterSide = config.maxRasterSide,
            renderModeItems = renderModeItems,
            scaleItems = scaleItems,
            sideItems = sideItems,
            pageBackdrop = pageBackdrop,
            onRenderModeChange = { onConfigChange(config.copy(renderMode = it)) },
            onMaxRasterScaleChange = { onConfigChange(config.copy(maxRasterScale = it)) },
            onMaxRasterSideChange = { onConfigChange(config.copy(maxRasterSide = it)) },
            bottomPadding = bottom,
        )
    }
    val viewportSection: @Composable (Dp) -> Unit = { bottom ->
        ViewportCard(
            viewportWidthText = config.viewportWidthText,
            viewportHeightText = config.viewportHeightText,
            viewportValidation = viewportValidation,
            onViewportChange = { w, h -> onConfigChange(config.copy(viewportWidthText = w, viewportHeightText = h)) },
            bottomPadding = bottom,
        )
    }
    val viewSection: @Composable (Dp) -> Unit = { bottom ->
        FragmentCard(
            fragment = config.fragment,
            suggestedFragments = activeSample?.suggestedFragments.orEmpty(),
            onFragmentChange = { onConfigChange(config.copy(fragment = it)) },
            bottomPadding = bottom,
        )
    }
    val stylesheetSection: @Composable (Dp) -> Unit = { bottom ->
        AdditionalCssCard(
            additionalCss = config.additionalCss,
            suggestedCssPresets = activeSample?.suggestedCssPresets.orEmpty(),
            onAdditionalCssChange = { onConfigChange(config.copy(additionalCss = it)) },
            bottomPadding = bottom,
        )
    }
    val appearanceSection: @Composable (Dp) -> Unit = { bottom ->
        AppearanceCard(
            colorMode = colorMode,
            blurEnabled = blurEnabled,
            themeItems = themeItems,
            pageBackdrop = pageBackdrop,
            onColorModeChange = onColorModeChange,
            onBlurEnabledChange = onBlurEnabledChange,
            bottomPadding = bottom,
        )
    }

    Scaffold(
        topBar = {
            AdaptivePlaygroundTopBar(
                title = "Options",
                subtitle = activeSample?.title ?: sourceLabel,
                backdrop = backdrop,
                scrollBehavior = scrollBehavior,
                actions = {
                    GlassActionIconButton(
                        icon = PlaygroundSymbols.Reset,
                        contentDescription = "Reset options",
                        onClick = onResetSample,
                    )
                },
            )
        },
        popupHost = { },
    ) { innerPadding ->
        val contentPadding = rememberScreenContentPadding(
            innerPadding = innerPadding,
            outerBottomPadding = bottomInnerPadding,
        )
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val isTwoColumn = rememberIsTwoColumn(maxWidth)
            LazyColumn(
                modifier = Modifier.playgroundScrollColumn(backdrop, scrollBehavior, imePadding = true),
                contentPadding = contentPadding,
                overscrollEffect = null,
            ) {
                if (isTwoColumn) {
                    item(key = "options_two_column") {
                        TwoColumnRow(
                            modifier = Modifier.padding(bottom = 12.dp),
                            startContent = {
                                SmallTitle(text = "Parsing", insideMargin = TwoColumnStartTitleMargin)
                                parsingSection(6.dp)
                                SmallTitle(text = "Rendering", insideMargin = TwoColumnStartTitleMargin)
                                renderingSection(6.dp)
                                SmallTitle(text = "Appearance", insideMargin = TwoColumnStartTitleMargin)
                                appearanceSection(0.dp)
                            },
                            endContent = {
                                SmallTitle(text = "Viewport", insideMargin = TwoColumnEndTitleMargin)
                                viewportSection(6.dp)
                                SmallTitle(text = "View", insideMargin = TwoColumnEndTitleMargin)
                                viewSection(6.dp)
                                SmallTitle(text = "Stylesheet", insideMargin = TwoColumnEndTitleMargin)
                                stylesheetSection(0.dp)
                            },
                        )
                    }
                } else {
                    item(key = "parsing_title") { SmallTitle(text = "Parsing") }
                    item(key = "parsing_card") { parsingSection(6.dp) }

                    item(key = "rendering_title") { SmallTitle(text = "Rendering") }
                    item(key = "rendering_card") { renderingSection(6.dp) }

                    item(key = "viewport_title") { SmallTitle(text = "Viewport") }
                    item(key = "viewport_card") { viewportSection(6.dp) }

                    item(key = "fragment_title") { SmallTitle(text = "View") }
                    item(key = "fragment_card") { viewSection(6.dp) }

                    item(key = "css_title") { SmallTitle(text = "Stylesheet") }
                    item(key = "css_card") { stylesheetSection(6.dp) }

                    item(key = "appearance_title") { SmallTitle(text = "Appearance") }
                    item(key = "appearance_card") { appearanceSection(12.dp) }
                }
            }
        }
    }
}

@Composable
private fun OptionsCard(
    bottomPadding: Dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(LocalCardHorizontalPadding.current)
            .padding(bottom = bottomPadding),
        content = content,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PresetPillRow(
    content: @Composable FlowRowScope.() -> Unit,
) {
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
private fun ParsingCard(
    inputMode: SvgInput,
    maxBytes: Int,
    inputModeItems: List<String>,
    maxBytesItems: List<String>,
    pageBackdrop: LayerBackdrop?,
    onInputModeChange: (SvgInput) -> Unit,
    onMaxBytesChange: (Int) -> Unit,
    bottomPadding: Dp,
) {
    OptionsCard(bottomPadding = bottomPadding) {
        GlassDropdownPreference(
            title = "Input Mode",
            summary = if (inputMode == SvgInput.Static) {
                "Full SVG/SVGZ with CSS, resolvers & foreignObject"
            } else {
                "Restricted subset; external CSS & resolvers disabled"
            },
            items = inputModeItems,
            selectedIndex = inputMode.ordinal,
            onSelectedIndexChange = { onInputModeChange(SvgInput.entries[it]) },
            backdrop = pageBackdrop,
        )
        val selectedBytesIndex = MaxBytesMiBOptions.indexOfFirst { it * 1024 * 1024 == maxBytes }
            .coerceAtLeast(0)
        GlassDropdownPreference(
            title = "Max Input Size",
            summary = "Parse byte budget",
            items = maxBytesItems,
            selectedIndex = selectedBytesIndex,
            onSelectedIndexChange = { onMaxBytesChange(MaxBytesMiBOptions[it] * 1024 * 1024) },
            backdrop = pageBackdrop,
        )
    }
}

@Composable
private fun RenderingCard(
    renderMode: RenderMode,
    maxRasterScale: Float,
    maxRasterSide: Int,
    renderModeItems: List<String>,
    scaleItems: List<String>,
    sideItems: List<String>,
    pageBackdrop: LayerBackdrop?,
    onRenderModeChange: (RenderMode) -> Unit,
    onMaxRasterScaleChange: (Float) -> Unit,
    onMaxRasterSideChange: (Int) -> Unit,
    bottomPadding: Dp,
) {
    OptionsCard(bottomPadding = bottomPadding) {
        GlassDropdownPreference(
            title = "Render Mode",
            summary = if (renderMode == RenderMode.GpuDirect) {
                "Direct vector drawing onto Compose GPU Canvas"
            } else {
                "Offscreen ImageBitmap rasterization"
            },
            items = renderModeItems,
            selectedIndex = renderMode.ordinal,
            onSelectedIndexChange = { onRenderModeChange(RenderMode.entries[it]) },
            backdrop = pageBackdrop,
        )
        AnimatedVisibility(
            visible = renderMode == RenderMode.Raster,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            GlassDropdownPreference(
                title = "Max Raster Scale",
                summary = "Output bitmap scale factor",
                items = scaleItems,
                selectedIndex = ScaleOptions.indexOf(maxRasterScale).coerceAtLeast(0),
                onSelectedIndexChange = { onMaxRasterScaleChange(ScaleOptions[it]) },
                backdrop = pageBackdrop,
            )
        }
        GlassDropdownPreference(
            title = "Max Raster Side",
            summary = if (renderMode == RenderMode.GpuDirect) {
                "Offscreen effect surface limit"
            } else {
                "Maximum bitmap width or height"
            },
            items = sideItems,
            selectedIndex = SideOptions.indexOf(maxRasterSide).coerceAtLeast(0),
            onSelectedIndexChange = { onMaxRasterSideChange(SideOptions[it]) },
            backdrop = pageBackdrop,
        )
    }
}

@Composable
private fun ViewportCard(
    viewportWidthText: String,
    viewportHeightText: String,
    viewportValidation: ViewportParseResult,
    onViewportChange: (String, String) -> Unit,
    bottomPadding: Dp,
) {
    val isInvalid = viewportValidation is ViewportParseResult.Invalid
    OptionsCard(bottomPadding = bottomPadding) {
        InlineEditPreference(
            title = "Width (px)",
            value = viewportWidthText,
            onValueChange = { onViewportChange(it, viewportHeightText) },
            textHint = "Auto",
            keyboardOptions = NumberKeyboardOptions,
            isError = isInvalid,
        )
        InlineEditPreference(
            title = "Height (px)",
            value = viewportHeightText,
            onValueChange = { onViewportChange(viewportWidthText, it) },
            textHint = "Auto",
            keyboardOptions = NumberKeyboardOptions,
            isError = isInvalid,
        )
        AnimatedVisibility(
            visible = isInvalid,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            val message = (viewportValidation as? ViewportParseResult.Invalid)?.message.orEmpty()
            Text(
                text = message,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = PlaygroundStatusColors.errorContent(),
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
            )
        }
        PresetPillRow {
            PresetPill(
                label = "Auto",
                selected = viewportWidthText.isBlank() && viewportHeightText.isBlank(),
                onClick = { onViewportChange("", "") },
            )
            ViewportPresets.forEach { (w, h) ->
                PresetPill(
                    label = "${w}×$h",
                    selected = viewportWidthText.trim() == w && viewportHeightText.trim() == h,
                    onClick = { onViewportChange(w, h) },
                )
            }
        }
    }
}

@Composable
private fun FragmentCard(
    fragment: String,
    suggestedFragments: List<String>,
    onFragmentChange: (String) -> Unit,
    bottomPadding: Dp,
) {
    OptionsCard(bottomPadding = bottomPadding) {
        InlineEditPreference(
            title = "Fragment",
            summary = "ID or svgView(...)",
            value = fragment,
            onValueChange = onFragmentChange,
            textHint = "Full SVG",
            keyboardOptions = AsciiKeyboardOptions,
        )
        if (suggestedFragments.isNotEmpty()) {
            PresetPillRow {
                suggestedFragments.forEach { frag ->
                    PresetPill(
                        label = if (frag.isEmpty()) "Full SVG" else "#$frag",
                        selected = fragment.trim() == frag,
                        onClick = { onFragmentChange(frag) },
                    )
                }
            }
        }
    }
}

@Composable
private fun AdditionalCssCard(
    additionalCss: String,
    suggestedCssPresets: List<CssPreset>,
    onAdditionalCssChange: (String) -> Unit,
    bottomPadding: Dp,
) {
    OptionsCard(bottomPadding = bottomPadding) {
        InlineEditPreference(
            title = "Custom CSS",
            summary = "Static mode only",
            value = additionalCss,
            onValueChange = onAdditionalCssChange,
            textHint = "None",
            singleLine = false,
            keyboardOptions = AsciiKeyboardOptions,
        )
        if (suggestedCssPresets.isNotEmpty() || additionalCss.isNotEmpty()) {
            PresetPillRow {
                suggestedCssPresets.forEach { preset ->
                    PresetPill(
                        label = preset.label,
                        selected = additionalCss.trim() == preset.css,
                        onClick = { onAdditionalCssChange(preset.css) },
                    )
                }
                if (additionalCss.isNotEmpty()) {
                    PresetPill(
                        label = "Clear",
                        selected = false,
                        onClick = { onAdditionalCssChange("") },
                    )
                }
            }
        }
    }
}

@Composable
private fun AppearanceCard(
    colorMode: AppColorMode,
    blurEnabled: Boolean,
    themeItems: List<String>,
    pageBackdrop: LayerBackdrop?,
    onColorModeChange: (AppColorMode) -> Unit,
    onBlurEnabledChange: (Boolean) -> Unit,
    bottomPadding: Dp,
) {
    OptionsCard(bottomPadding = bottomPadding) {
        GlassDropdownPreference(
            title = "Theme",
            items = themeItems,
            selectedIndex = colorMode.ordinal,
            onSelectedIndexChange = { onColorModeChange(AppColorMode.entries[it]) },
            backdrop = pageBackdrop,
        )
        if (isRuntimeShaderSupported()) {
            SwitchPreference(
                title = "Blur & Glass",
                summary = "Frosted bars and floating menus",
                checked = blurEnabled,
                onCheckedChange = onBlurEnabledChange,
            )
        }
    }
}

@Composable
private fun PresetPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bg by animateColorAsState(
        targetValue = if (selected) {
            MiuixTheme.colorScheme.primaryContainer
        } else {
            MiuixTheme.colorScheme.secondaryContainer
        },
        animationSpec = PresetPillAnimSpec,
        label = "presetPillBg",
    )
    val fg by animateColorAsState(
        targetValue = if (selected) {
            MiuixTheme.colorScheme.onPrimaryContainer
        } else {
            MiuixTheme.colorScheme.onSecondaryContainer
        },
        animationSpec = PresetPillAnimSpec,
        label = "presetPillFg",
    )
    Box(
        modifier = modifier
            .squircleSurface(bg, 10.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Inline preference row with title/summary on the start and right-aligned text input on the end.
 */
@Composable
private fun InlineEditPreference(
    title: String,
    value: String,
    onValueChange: (String) -> Unit,
    summary: String? = null,
    textHint: String = "",
    singleLine: Boolean = true,
    isError: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
) {
    val field = rememberControlledTextFieldState(value, onValueChange)
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val focusRequester = remember { FocusRequester() }
    val valueColor = when {
        isError -> PlaygroundStatusColors.errorContent()
        isFocused -> MiuixTheme.colorScheme.onSurface
        else -> MiuixTheme.colorScheme.onSurfaceVariantSummary
    }
    val hintColor = MiuixTheme.colorScheme.onSurfaceVariantActions
    val body2Style = MiuixTheme.textStyles.body2
    val inputTextStyle = remember(body2Style, valueColor) {
        body2Style.copy(textAlign = TextAlign.End, color = valueColor)
    }
    val hintTextStyle = remember(body2Style, hintColor) {
        body2Style.copy(textAlign = TextAlign.End, color = hintColor)
    }
    val primaryColor = MiuixTheme.colorScheme.primary
    val cursorBrush = remember(primaryColor) { SolidColor(primaryColor) }
    val showHint by remember(field, textHint) {
        derivedStateOf { field.text.isEmpty() && textHint.isNotEmpty() }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(
                indication = null,
                interactionSource = null,
            ) {
                focusRequester.requestFocus()
            }
            .padding(16.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Layout(
            content = {
                Text(
                    text = title,
                    fontSize = MiuixTheme.textStyles.headline1.fontSize,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                summary?.let {
                    Text(
                        text = it,
                        fontSize = MiuixTheme.textStyles.body2.fontSize,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    state = field,
                    modifier = Modifier
                        .focusRequester(focusRequester)
                        .semantics {
                            onClick {
                                focusRequester.requestFocus()
                                true
                            }
                        },
                    lineLimits = if (singleLine) {
                        TextFieldLineLimits.SingleLine
                    } else {
                        MultiLineFourLines
                    },
                    textStyle = inputTextStyle,
                    keyboardOptions = keyboardOptions,
                    cursorBrush = cursorBrush,
                    interactionSource = interactionSource,
                    decorator = { innerTextField ->
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.CenterEnd,
                        ) {
                            if (showHint) {
                                Text(
                                    text = textHint,
                                    style = hintTextStyle,
                                    softWrap = false,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            innerTextField()
                        }
                    },
                )
            },
        ) { measurables, constraints ->
            val leftConstraints = constraints.copy(minWidth = 0, maxWidth = constraints.maxWidth / 2)
            val hasSummary = measurables.size > 2
            val titlePlaceable = measurables[0].measure(leftConstraints)
            val summaryPlaceable = (if (hasSummary) measurables[1] else null)?.measure(leftConstraints)
            val leftWidth = max(titlePlaceable.width, summaryPlaceable?.width ?: 0)
            val leftHeight = titlePlaceable.height + (summaryPlaceable?.height ?: 0)
            val gapPx = 16.dp.roundToPx()
            val rightWidth = (constraints.maxWidth - leftWidth - gapPx).coerceAtLeast(0)
            val rightConstraints = constraints.copy(minWidth = rightWidth, maxWidth = rightWidth)
            val inputPlaceable = (if (hasSummary) measurables[2] else measurables[1]).measure(rightConstraints)
            val totalHeight = max(leftHeight, inputPlaceable.height)
            layout(constraints.maxWidth, totalHeight) {
                val leftY = (totalHeight - leftHeight) / 2
                titlePlaceable.placeRelative(0, leftY)
                summaryPlaceable?.placeRelative(0, leftY + titlePlaceable.height)
                inputPlaceable.placeRelative(
                    constraints.maxWidth - inputPlaceable.width,
                    (totalHeight - inputPlaceable.height) / 2,
                )
            }
        }
    }
}
