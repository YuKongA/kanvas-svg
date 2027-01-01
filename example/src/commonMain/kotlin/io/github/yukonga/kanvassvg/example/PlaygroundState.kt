package io.github.yukonga.kanvassvg.example

import io.github.yukonga.kanvassvg.ParsedSvgDocument
import io.github.yukonga.kanvassvg.SvgFailureReason
import io.github.yukonga.kanvassvg.SvgImageRaster
import io.github.yukonga.kanvassvg.SvgInput
import io.github.yukonga.kanvassvg.SvgParseOptions
import io.github.yukonga.kanvassvg.SvgRect
import io.github.yukonga.kanvassvg.SvgRenderOptions
import io.github.yukonga.kanvassvg.SvgResult
import io.github.yukonga.kanvassvg.SvgSize
import io.github.yukonga.kanvassvg.coil3.KanvasSvgDecoder
import io.github.yukonga.kanvassvg.parseSvgDocumentResult
import kotlin.time.DurationUnit
import kotlin.time.TimeSource

internal enum class RenderMode(val label: String) {
    GpuDirect("GPU Direct"),
    Raster("Raster"),
}

internal enum class PreviewLoader(val label: String) {
    KanvasSvg("KanvasSVG"),
    Coil3("Coil 3"),
}

internal enum class PreviewBackground(val label: String) {
    Checkerboard("Grid"),
    Light("Light"),
    Dark("Dark"),
}

internal enum class ZoomMode(val label: String) {
    Fit("Fit"),
    Actual100("100%"),
    Zoom200("200%"),
}

internal sealed interface PlaygroundSource {
    val label: String
    val isEditableText: Boolean

    fun toBytes(): ByteArray

    data class Text(
        override val label: String,
        val xml: String,
    ) : PlaygroundSource {
        override val isEditableText: Boolean get() = true
        override fun toBytes(): ByteArray = xml.encodeToByteArray()
    }

    class Binary(
        override val label: String,
        val bytes: ByteArray,
    ) : PlaygroundSource {
        override val isEditableText: Boolean get() = false
        override fun toBytes(): ByteArray = bytes
    }
}

internal data class PlaygroundRenderConfig(
    val renderMode: RenderMode = RenderMode.GpuDirect,
    val loader: PreviewLoader = PreviewLoader.KanvasSvg,
    val inputMode: SvgInput = SvgInput.Default,
    val darkMode: Boolean = false,
    val maxBytes: Int = SvgParseOptions.DEFAULT_MAX_BYTES,
    val maxRasterSide: Int = SvgRenderOptions.DEFAULT_MAX_RASTER_SIDE,
    val maxRasterScale: Float = SvgRenderOptions.DEFAULT_MAX_RASTER_SCALE,
    val viewportWidthText: String = "",
    val viewportHeightText: String = "",
    val fragment: String = "",
    val additionalCss: String = "",
    val previewBackground: PreviewBackground = PreviewBackground.Checkerboard,
    val zoomMode: ZoomMode = ZoomMode.Fit,
)

internal sealed interface ViewportParseResult {
    data object None : ViewportParseResult
    data class Valid(val size: SvgSize) : ViewportParseResult
    data class Invalid(val message: String) : ViewportParseResult
}

internal fun parseViewportInput(widthText: String, heightText: String): ViewportParseResult {
    val trimmedW = widthText.trim()
    val trimmedH = heightText.trim()
    if (trimmedW.isEmpty() && trimmedH.isEmpty()) return ViewportParseResult.None
    if (trimmedW.isEmpty() || trimmedH.isEmpty()) {
        return ViewportParseResult.Invalid("Enter both width and height.")
    }
    val w = trimmedW.toIntOrNull()
    val h = trimmedH.toIntOrNull()
    if (w == null || h == null || w <= 0 || h <= 0) {
        return ViewportParseResult.Invalid("Use positive integers for width and height.")
    }
    return ViewportParseResult.Valid(SvgSize(w, h))
}

internal class CoilPreviewInput(
    val bytes: ByteArray,
    val decoder: KanvasSvgDecoder.Factory,
)

internal class PlaygroundRenderSnapshot(
    val renderMode: RenderMode,
    val sourceBytesCount: Int,
    val intrinsicWidth: Float?,
    val intrinsicHeight: Float?,
    val viewBox: SvgRect?,
    val document: ParsedSvgDocument?,
    val renderOptions: SvgRenderOptions?,
    val layoutWidth: Int?,
    val layoutHeight: Int?,
    val raster: SvgImageRaster?,
    val failure: SvgResult.Failure?,
    val parseDurationMs: Double,
    val renderDurationMs: Double,
    val reusedParsedDocument: Boolean,
    val animationDurationMillis: Long? = document?.animationDurationMillis,
    val coilInput: CoilPreviewInput? = null,
    val preserveDynamicLock: Boolean = false,
) {
    val isDirectDraw: Boolean get() = renderMode == RenderMode.GpuDirect && coilInput == null
    val isAnimated: Boolean get() = document != null && animationDurationMillis != 0L
    val isDynamicDocument: Boolean
        get() = isAnimated || document?.isInteractive == true || preserveDynamicLock
}

/**
 * Caches the most recent [ParsedSvgDocument] keyed by input bytes and [SvgInput] mode,
 * so changing render-only options reuses the parsed tree without re-parsing XML.
 */
internal class PlaygroundRenderSession {
    private var cachedBytes: ByteArray? = null
    private var cachedInputMode: SvgInput? = null
    private var cachedMaxBytes: Int? = null
    private var cachedDocument: ParsedSvgDocument? = null
    private var lastParseDurationMs: Double = 0.0
    private var lastWasDynamic: Boolean = false

    fun render(
        bytes: ByteArray,
        config: PlaygroundRenderConfig,
    ): PlaygroundRenderSnapshot {
        val parseOptions = SvgParseOptions {
            input = config.inputMode
            maxBytes = config.maxBytes
        }

        val canReuse = cachedDocument != null &&
            cachedInputMode == config.inputMode &&
            cachedMaxBytes == config.maxBytes &&
            cachedBytes != null &&
            cachedBytes.contentEquals(bytes)

        val document: ParsedSvgDocument
        val parseDurationMs: Double
        if (canReuse) {
            document = cachedDocument!!
            parseDurationMs = lastParseDurationMs
        } else {
            val parseMark = TimeSource.Monotonic.markNow()
            val parseResult = parseSvgDocumentResult(bytes, parseOptions)
            parseDurationMs = parseMark.elapsedNow().toDouble(DurationUnit.MILLISECONDS)
            when (parseResult) {
                is SvgResult.Failure -> {
                    val keepDynamic = lastWasDynamic && cachedDocument != null
                    cachedBytes = null
                    cachedInputMode = null
                    cachedMaxBytes = null
                    cachedDocument = null
                    lastParseDurationMs = parseDurationMs
                    return PlaygroundRenderSnapshot(
                        renderMode = if (keepDynamic) RenderMode.GpuDirect else config.renderMode,
                        sourceBytesCount = bytes.size,
                        intrinsicWidth = null,
                        intrinsicHeight = null,
                        viewBox = null,
                        document = null,
                        renderOptions = null,
                        layoutWidth = null,
                        layoutHeight = null,
                        raster = null,
                        failure = parseResult,
                        parseDurationMs = parseDurationMs,
                        renderDurationMs = 0.0,
                        reusedParsedDocument = false,
                        preserveDynamicLock = keepDynamic,
                    )
                }

                is SvgResult.Success -> {
                    document = parseResult.value
                    cachedBytes = bytes.copyOf()
                    cachedInputMode = config.inputMode
                    cachedMaxBytes = config.maxBytes
                    cachedDocument = document
                    lastParseDurationMs = parseDurationMs
                }
            }
        }

        val viewportResult = parseViewportInput(config.viewportWidthText, config.viewportHeightText)
        if (viewportResult is ViewportParseResult.Invalid) {
            lastWasDynamic = document.isAnimated || document.isInteractive
            return PlaygroundRenderSnapshot(
                renderMode = if (lastWasDynamic) RenderMode.GpuDirect else config.renderMode,
                sourceBytesCount = bytes.size,
                intrinsicWidth = document.intrinsicWidth,
                intrinsicHeight = document.intrinsicHeight,
                viewBox = document.viewBox,
                document = document,
                renderOptions = null,
                layoutWidth = null,
                layoutHeight = null,
                raster = null,
                failure = SvgResult.Failure(SvgFailureReason.InvalidOptions, viewportResult.message),
                parseDurationMs = parseDurationMs,
                renderDurationMs = 0.0,
                reusedParsedDocument = canReuse,
            )
        }

        val explicitViewport = (viewportResult as? ViewportParseResult.Valid)?.size
        val renderOptions = SvgRenderOptions {
            viewport = explicitViewport
            darkMode = config.darkMode
            maxRasterSide = config.maxRasterSide
            maxRasterScale = config.maxRasterScale
            fragment = config.fragment.trim().ifEmpty { null }
            additionalCss = config.additionalCss.trim().ifEmpty { null }
            imageResolver = exampleImageResolver
            styleSheetLoader = exampleStyleSheetLoader
        }

        val duration = document.animationDurationMillis(renderOptions)
        val isDynamic = duration != 0L || document.isInteractive
        val effectiveRenderMode = if (isDynamic) RenderMode.GpuDirect else config.renderMode
        val useCoil = config.loader == PreviewLoader.Coil3 && !document.isInteractive
        lastWasDynamic = isDynamic
        if (useCoil || effectiveRenderMode == RenderMode.GpuDirect) {
            val measured = document.measureLayoutSizeResult(renderOptions)
            return when (measured) {
                is SvgResult.Failure -> PlaygroundRenderSnapshot(
                    renderMode = effectiveRenderMode,
                    animationDurationMillis = duration,
                    sourceBytesCount = bytes.size,
                    intrinsicWidth = document.intrinsicWidth,
                    intrinsicHeight = document.intrinsicHeight,
                    viewBox = document.viewBox,
                    document = document,
                    renderOptions = renderOptions,
                    layoutWidth = null,
                    layoutHeight = null,
                    raster = null,
                    failure = measured,
                    parseDurationMs = parseDurationMs,
                    renderDurationMs = 0.0,
                    reusedParsedDocument = canReuse,
                )

                is SvgResult.Success -> PlaygroundRenderSnapshot(
                    renderMode = effectiveRenderMode,
                    animationDurationMillis = duration,
                    sourceBytesCount = bytes.size,
                    intrinsicWidth = document.intrinsicWidth,
                    intrinsicHeight = document.intrinsicHeight,
                    viewBox = document.viewBox,
                    document = document,
                    renderOptions = renderOptions,
                    layoutWidth = measured.value.width,
                    layoutHeight = measured.value.height,
                    coilInput = if (useCoil) {
                        val decoder = KanvasSvgDecoder.Factory(
                            renderToBitmap = effectiveRenderMode == RenderMode.Raster,
                            parseOptions = parseOptions,
                            renderOptions = renderOptions,
                        )
                        CoilPreviewInput(bytes, decoder)
                    } else null,
                    raster = null,
                    failure = null,
                    parseDurationMs = parseDurationMs,
                    renderDurationMs = 0.0,
                    reusedParsedDocument = canReuse,
                )
            }
        }

        val renderMark = TimeSource.Monotonic.markNow()
        val renderResult = document.renderResult(renderOptions)
        val renderDurationMs = renderMark.elapsedNow().toDouble(DurationUnit.MILLISECONDS)

        return when (renderResult) {
            is SvgResult.Success -> PlaygroundRenderSnapshot(
                renderMode = effectiveRenderMode,
                animationDurationMillis = duration,
                sourceBytesCount = bytes.size,
                intrinsicWidth = document.intrinsicWidth,
                intrinsicHeight = document.intrinsicHeight,
                viewBox = document.viewBox,
                document = document,
                renderOptions = renderOptions,
                layoutWidth = renderResult.value.width,
                layoutHeight = renderResult.value.height,
                raster = renderResult.value,
                failure = null,
                parseDurationMs = parseDurationMs,
                renderDurationMs = renderDurationMs,
                reusedParsedDocument = canReuse,
            )

            is SvgResult.Failure -> PlaygroundRenderSnapshot(
                renderMode = effectiveRenderMode,
                animationDurationMillis = duration,
                sourceBytesCount = bytes.size,
                intrinsicWidth = document.intrinsicWidth,
                intrinsicHeight = document.intrinsicHeight,
                viewBox = document.viewBox,
                document = document,
                renderOptions = renderOptions,
                layoutWidth = null,
                layoutHeight = null,
                raster = null,
                failure = renderResult,
                parseDurationMs = parseDurationMs,
                renderDurationMs = renderDurationMs,
                reusedParsedDocument = canReuse,
            )
        }
    }
}

internal fun evaluatePlaygroundRender(
    source: PlaygroundSource,
    config: PlaygroundRenderConfig,
    session: PlaygroundRenderSession = PlaygroundRenderSession(),
): PlaygroundRenderSnapshot = session.render(source.toBytes(), config)

internal fun formatOneDecimal(value: Double): String {
    val tenths = kotlin.math.round(value * 10.0).toLong()
    val whole = tenths / 10L
    val frac = kotlin.math.abs(tenths % 10L)
    return "$whole.$frac"
}

internal fun formatDurationMs(valueMs: Double): String {
    if (valueMs <= 0.0) return "0 µs"
    if (valueMs < 0.1) {
        val micros = kotlin.math.round(valueMs * 1000.0).toLong().coerceAtLeast(1L)
        return "$micros µs"
    }
    return "${formatOneDecimal(valueMs)} ms"
}

internal fun formatMetricFloat(value: Float): String {
    val rounded = kotlin.math.round(value)
    return if (kotlin.math.abs(value - rounded) < 0.05f) {
        rounded.toInt().toString()
    } else {
        formatOneDecimal(value.toDouble())
    }
}
