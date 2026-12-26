package io.github.yukonga.kanvassvg.example.ui.screen

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.yukonga.kanvassvg.example.PlaygroundRenderSnapshot
import io.github.yukonga.kanvassvg.example.PlaygroundSource
import io.github.yukonga.kanvassvg.example.ui.component.AdaptivePlaygroundTopBar
import io.github.yukonga.kanvassvg.example.ui.component.GlassActionIconButton
import io.github.yukonga.kanvassvg.example.ui.component.PlaygroundSymbols
import io.github.yukonga.kanvassvg.example.ui.component.StatusBadge
import io.github.yukonga.kanvassvg.example.ui.component.playgroundScrollColumn
import io.github.yukonga.kanvassvg.example.ui.component.rememberControlledTextFieldState
import io.github.yukonga.kanvassvg.example.ui.component.rememberScreenContentPadding
import io.github.yukonga.kanvassvg.example.ui.theme.PlaygroundStatusColors
import io.github.yukonga.kanvassvg.example.ui.theme.rememberBlurBackdrop
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val SourceBadgeAnimSpec = tween<Color>(200)
private val SourceMetaPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)
private val WarningCardPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
private val BinaryCardPadding = PaddingValues(16.dp)
private val EditorInsideMargin = DpSize(16.dp, 14.dp)
private val EditorLineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 18)

@Composable
internal fun SourceScreen(
    source: PlaygroundSource,
    snapshot: PlaygroundRenderSnapshot?,
    bottomInnerPadding: Dp,
    onXmlChange: (String) -> Unit,
    onResetSample: () -> Unit,
    onOpenFile: (() -> Unit)?,
) {
    val scrollBehavior = MiuixScrollBehavior()
    val backdrop = rememberBlurBackdrop()
    val lineCount = remember(source) {
        when (source) {
            is PlaygroundSource.Text -> source.xml.count { it == '\n' } + 1
            is PlaygroundSource.Binary -> 0
        }
    }
    val byteCount = remember(source, snapshot?.sourceBytesCount) {
        snapshot?.sourceBytesCount ?: source.toBytes().size
    }

    Scaffold(
        topBar = {
            AdaptivePlaygroundTopBar(
                title = "Source",
                subtitle = source.label,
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
                    GlassActionIconButton(
                        icon = PlaygroundSymbols.Reset,
                        contentDescription = "Reset source",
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
            extraTop = 12.dp,
        )
        LazyColumn(
            modifier = Modifier.playgroundScrollColumn(backdrop, scrollBehavior, imePadding = true),
            contentPadding = contentPadding,
            overscrollEffect = null,
        ) {
            item(key = "source_meta") {
                val failure = snapshot?.failure
                val badgeBg by animateColorAsState(
                    targetValue = when {
                        snapshot == null -> MiuixTheme.colorScheme.secondaryContainer
                        failure != null -> PlaygroundStatusColors.errorContainer()
                        else -> PlaygroundStatusColors.successContainer()
                    },
                    animationSpec = SourceBadgeAnimSpec,
                    label = "sourceBadgeBg",
                )
                val badgeFg by animateColorAsState(
                    targetValue = when {
                        snapshot == null -> MiuixTheme.colorScheme.onSecondaryContainer
                        failure != null -> PlaygroundStatusColors.errorContent()
                        else -> PlaygroundStatusColors.successContent()
                    },
                    animationSpec = SourceBadgeAnimSpec,
                    label = "sourceBadgeFg",
                )
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, bottom = 6.dp),
                    insideMargin = SourceMetaPadding,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = if (source.isEditableText) "SVG Markup" else "SVGZ Binary",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MiuixTheme.colorScheme.onSurfaceContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = if (source.isEditableText) {
                                    "$lineCount lines · $byteCount B · Live preview"
                                } else {
                                    "$byteCount B · Read-only"
                                },
                                fontSize = 12.sp,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        StatusBadge(
                            text = when {
                                snapshot == null -> "Pending"
                                failure != null -> failure.reason.name
                                else -> "Valid"
                            },
                            containerColor = badgeBg,
                            contentColor = badgeFg,
                        )
                    }
                }
            }

            item(key = "source_error") {
                val failure = snapshot?.failure
                AnimatedVisibility(
                    visible = failure != null,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically(),
                ) {
                    if (failure != null) {
                        SourceErrorCard(
                            title = failure.reason.name,
                            message = failure.message ?: "Unable to parse or render SVG.",
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }

            item(key = "editor_title") {
                SmallTitle(text = if (source.isEditableText) "Editor" else "Payload")
            }

            item(key = "editor_body") {
                when (source) {
                    is PlaygroundSource.Text -> {
                        val state = rememberControlledTextFieldState(source.xml, onXmlChange)
                        val editorTextColor = MiuixTheme.colorScheme.onBackground
                        val editorTextStyle = remember(editorTextColor) {
                            TextStyle(
                                color = editorTextColor,
                                fontSize = 13.sp,
                                lineHeight = 19.sp,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                        TextField(
                            state = state,
                            insideMargin = EditorInsideMargin,
                            lineLimits = EditorLineLimits,
                            textStyle = editorTextStyle,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
                                .heightIn(min = 380.dp),
                        )
                    }

                    is PlaygroundSource.Binary -> {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                            insideMargin = BinaryCardPadding,
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text(
                                    text = "Read-only binary stream",
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MiuixTheme.colorScheme.onSurfaceContainer,
                                )
                                Text(
                                    text = "SVGZ files are rasterized directly and can't be edited as text.",
                                    fontSize = 13.sp,
                                    lineHeight = 19.sp,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                )
                                TextButton(
                                    text = "Reset Sample",
                                    onClick = onResetSample,
                                    colors = ButtonDefaults.textButtonColorsPrimary(),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceErrorCard(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
) {
    val container = PlaygroundStatusColors.errorContainer()
    val content = PlaygroundStatusColors.errorContent()
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.defaultColors(
            color = container,
            contentColor = content,
        ),
        insideMargin = WarningCardPadding,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace,
                color = content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = message,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = content.copy(alpha = 0.9f),
            )
        }
    }
}
