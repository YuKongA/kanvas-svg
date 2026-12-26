package io.github.yukonga.kanvassvg.example.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.sp
import io.github.yukonga.kanvassvg.example.ui.theme.LocalIsWideScreen
import io.github.yukonga.kanvassvg.example.ui.theme.optionalLayerBackdrop
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.glass.GlassTopAppBarDefaults
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical as miuixOverScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

internal val TwoColumnBreakpoint = 840.dp
internal val TwoColumnStartPadding = PaddingValues(start = 12.dp, end = 6.dp)
internal val TwoColumnEndPadding = PaddingValues(start = 6.dp, end = 12.dp)
internal val TwoColumnStartTitleMargin = PaddingValues(start = 28.dp, top = 8.dp, end = 22.dp, bottom = 8.dp)
internal val TwoColumnEndTitleMargin = PaddingValues(start = 22.dp, top = 8.dp, end = 28.dp, bottom = 8.dp)

internal val LocalTopBarStartInset = staticCompositionLocalOf<() -> Dp> { { 0.dp } }
internal val LocalTopAppBarTitleAlpha = staticCompositionLocalOf<() -> Float> { { 1f } }
internal val LocalTopAppBarCenterObstructionStart = staticCompositionLocalOf<() -> Dp> { { Dp.Unspecified } }
internal val LocalCardHorizontalPadding = staticCompositionLocalOf { PaddingValues(horizontal = 12.dp) }
internal val LocalStageTouchGuard = staticCompositionLocalOf<StageTouchGuardState?> { null }

/**
 * Shields SVG preview stage gestures from ancestor [androidx.compose.foundation.pager.HorizontalPager]
 * and [androidx.compose.foundation.lazy.LazyColumn] Initial-pass takeovers during overscroll rebound.
 */
internal class StageTouchGuardState(
    private val isPreviewActive: () -> Boolean,
) {
    var isSheetOpen: Boolean = false
    var guardCoordinates: LayoutCoordinates? = null
    var contentCoordinates: LayoutCoordinates? = null
    var topBarPadding: PaddingValues? = null
    var density: Density? = null
    var stageCoordinates: LayoutCoordinates? = null
    var resetButtonCoordinates: LayoutCoordinates? = null

    fun shouldProtect(localDownPos: Offset): Boolean {
        if (!isPreviewActive() || isSheetOpen) return false
        val guardCoords = guardCoordinates?.takeIf { it.isAttached } ?: return false
        val stageRect = stageCoordinates?.takeIf { it.isAttached }?.boundsInWindow() ?: return false
        val windowPos = guardCoords.localToWindow(localDownPos)
        val topBarBottom = computeTopBarBottomInWindow()
        val clampedTop = if (topBarBottom.isFinite()) maxOf(stageRect.top, topBarBottom) else stageRect.top
        val visibleRect = stageRect.copy(top = clampedTop)
        if (visibleRect.height <= 0f || visibleRect.width <= 0f || !visibleRect.contains(windowPos)) {
            return false
        }
        val resetRect = resetButtonCoordinates?.takeIf { it.isAttached }?.boundsInWindow()
        return resetRect == null || !resetRect.contains(windowPos)
    }

    private fun computeTopBarBottomInWindow(): Float {
        val contentCoords = contentCoordinates?.takeIf { it.isAttached } ?: return Float.NEGATIVE_INFINITY
        val padding = topBarPadding ?: return Float.NEGATIVE_INFINITY
        val currentDensity = density ?: return Float.NEGATIVE_INFINITY
        return contentCoords.positionInWindow().y + with(currentDensity) { padding.calculateTopPadding().toPx() }
    }
}

private fun Modifier.startInsetOffset(startInset: () -> Dp): Modifier = layout { measurable, constraints ->
    val insetPx = startInset().roundToPx().coerceIn(0, constraints.maxWidth)
    val placeable = measurable.measure(constraints.offset(horizontal = -insetPx))
    layout(placeable.width + insetPx, placeable.height) {
        placeable.placeRelative(insetPx, 0)
    }
}

@Composable
internal fun Modifier.playgroundScrollColumn(
    backdrop: LayerBackdrop?,
    scrollBehavior: ScrollBehavior,
    imePadding: Boolean = false,
): Modifier {
    val startInset = LocalTopBarStartInset.current
    val displayCutout = WindowInsets.displayCutout
    val navigationBars = WindowInsets.navigationBars
    val horizontalInsets = remember(displayCutout, navigationBars) {
        displayCutout.union(navigationBars).only(WindowInsetsSides.Horizontal)
    }
    val scrollState = scrollBehavior.state
    val onOverscrollChanged: (Float) -> Unit = remember(scrollState) {
        { scrollState.overscrollOffset = it }
    }
    return this
        .fillMaxSize()
        .optionalLayerBackdrop(backdrop)
        .windowInsetsPadding(horizontalInsets)
        .startInsetOffset(startInset)
        .then(if (imePadding) Modifier.imePadding() else Modifier)
        .scrollEndHaptic()
        .miuixOverScrollVertical(onOffsetChanged = onOverscrollChanged)
        .nestedScroll(scrollBehavior.nestedScrollConnection)
}

@Composable
internal fun rememberIsTwoColumn(maxWidth: Dp): Boolean {
    val startInset = LocalTopBarStartInset.current
    val isTwoColumn by remember(maxWidth, startInset) {
        derivedStateOf { (maxWidth - startInset()) >= TwoColumnBreakpoint }
    }
    return isTwoColumn
}

@Composable
internal fun TwoColumnRow(
    startWeight: Float = 1f,
    endWeight: Float = 1f,
    modifier: Modifier = Modifier,
    startContent: @Composable ColumnScope.() -> Unit,
    endContent: @Composable ColumnScope.() -> Unit,
) {
    Row(modifier = modifier.fillMaxWidth()) {
        CompositionLocalProvider(LocalCardHorizontalPadding provides TwoColumnStartPadding) {
            Column(modifier = Modifier.weight(startWeight), content = startContent)
        }
        CompositionLocalProvider(LocalCardHorizontalPadding provides TwoColumnEndPadding) {
            Column(modifier = Modifier.weight(endWeight), content = endContent)
        }
    }
}

@Composable
internal fun rememberScreenContentPadding(
    innerPadding: PaddingValues,
    outerBottomPadding: Dp,
    extraTop: Dp = 0.dp,
): PaddingValues {
    val navInsets = WindowInsets.navigationBars.asPaddingValues()
    return remember(innerPadding, outerBottomPadding, navInsets, extraTop) {
        object : PaddingValues {
            override fun calculateLeftPadding(layoutDirection: LayoutDirection): Dp = 0.dp
            override fun calculateRightPadding(layoutDirection: LayoutDirection): Dp = 0.dp
            override fun calculateTopPadding(): Dp = innerPadding.calculateTopPadding() + extraTop
            override fun calculateBottomPadding(): Dp = maxOf(
                innerPadding.calculateBottomPadding(),
                outerBottomPadding,
                navInsets.calculateBottomPadding(),
            )
        }
    }
}

@Composable
internal fun AdaptivePlaygroundTopBar(
    title: String,
    subtitle: String = "",
    backdrop: LayerBackdrop?,
    scrollBehavior: ScrollBehavior,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val startInset = LocalTopBarStartInset.current
    val titleAlpha = LocalTopAppBarTitleAlpha.current
    val centerObstructionStart = LocalTopAppBarCenterObstructionStart.current()
    val surfaceColor = MiuixTheme.colorScheme.surface
    val bandBrush = remember(surfaceColor) { GlassTopAppBarDefaults.bandBrush(surfaceColor) }
    val isScrolled by remember(scrollBehavior) {
        derivedStateOf {
            val state = scrollBehavior.state
            state.contentOffset < -1f || state.overscrollOffset < -1f
        }
    }

    GlassTopAppBar(
        title = title,
        subtitle = subtitle,
        isContentScrolled = isScrolled,
        contentModifier = Modifier.startInsetOffset(startInset),
        expandable = !LocalIsWideScreen.current,
        progressiveBlur = backdrop != null,
        backdrop = backdrop,
        scrollBehavior = scrollBehavior,
        bandBrush = bandBrush,
        bandOverhang = GlassTopAppBarDefaults.BandOverhang,
        titleAlpha = titleAlpha,
        centerObstructionStart = centerObstructionStart,
        actions = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), content = actions)
        },
    )
}

@Composable
internal fun GlassActionIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    GlassIconButton(
        onClick = onClick,
        modifier = modifier,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = MiuixTheme.colorScheme.onSurface,
            modifier = Modifier.size(28.dp),
        )
    }
}

@Composable
internal fun BadgeLabel(
    text: String,
    modifier: Modifier = Modifier,
) {
    StatusBadge(
        text = text,
        containerColor = MiuixTheme.colorScheme.secondaryContainer,
        contentColor = MiuixTheme.colorScheme.primary,
        fontWeight = FontWeight.Medium,
        verticalPadding = 2.dp,
        modifier = modifier,
    )
}

@Composable
internal fun StatusBadge(
    text: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight = FontWeight.SemiBold,
    verticalPadding: Dp = 3.dp,
) {
    Text(
        text = text,
        modifier = modifier
            .squircleBackground(containerColor, 6.dp)
            .padding(horizontal = 8.dp, vertical = verticalPadding),
        fontSize = 11.sp,
        fontWeight = fontWeight,
        color = contentColor,
        maxLines = 1,
        softWrap = false,
    )
}

/**
 * Bidirectional sync between a hoisted [String] value and Compose [TextFieldState] without
 * resetting cursor/IME state when the model echoes back a user edit.
 */
@Composable
internal fun rememberControlledTextFieldState(
    value: String,
    onValueChange: (String) -> Unit,
): TextFieldState {
    val field = remember { TextFieldState(value, TextRange.Zero) }
    val currentValue by rememberUpdatedState(value)
    val updateValue by rememberUpdatedState(onValueChange)
    LaunchedEffect(field) {
        var lastValue = value
        var lastText = value
        snapshotFlow { currentValue to field.text }.collect { (model, input) ->
            val modelChanged = model != lastValue
            lastValue = model
            if (modelChanged && model != lastText && !model.contentEquals(input)) {
                lastText = model
                field.setTextAndPlaceCursorAtEnd(model)
            } else if (!lastText.contentEquals(input)) {
                lastText = input.toString()
                if (lastText != model) updateValue(lastText)
            }
        }
    }
    return field
}
