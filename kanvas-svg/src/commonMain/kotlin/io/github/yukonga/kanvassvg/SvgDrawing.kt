package io.github.yukonga.kanvassvg

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import io.github.yukonga.kanvassvg.graphics.Bitmap
import io.github.yukonga.kanvassvg.graphics.BitmapShader
import io.github.yukonga.kanvassvg.graphics.BlendMode
import io.github.yukonga.kanvassvg.graphics.Canvas
import io.github.yukonga.kanvassvg.graphics.Color
import io.github.yukonga.kanvassvg.graphics.DashPathEffect
import io.github.yukonga.kanvassvg.graphics.DecodedSvgRaster
import io.github.yukonga.kanvassvg.graphics.Matrix
import io.github.yukonga.kanvassvg.graphics.Paint
import io.github.yukonga.kanvassvg.graphics.Path
import io.github.yukonga.kanvassvg.graphics.Rect
import io.github.yukonga.kanvassvg.graphics.RectF
import io.github.yukonga.kanvassvg.graphics.Shader
import io.github.yukonga.kanvassvg.graphics.decodeSvgRaster
import io.github.yukonga.kanvassvg.graphics.svgXmlBytes
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal class SvgDocumentMetrics(
    val intrinsicWidth: Float,
    val intrinsicHeight: Float,
    val viewBox: SvgRect?,
    val title: String?,
    val description: String?,
    val svgVersion: String?,
    val viewIds: Set<String>,
    val elementIds: Set<String>,
    val isAnimated: Boolean,
    val animationDurationMillis: Long?,
    val isInteractive: Boolean,
    val cssDurationMillis: Long? = 0L,
    val dynamicCssReferences: Boolean = false,
)

private fun imageDimension(style: SvgStyle, name: String, relative: Float, viewport: SvgViewport? = null): Float? =
    svgGeometrySize(style[name], relative, Float.NaN, fontSize(style), viewport).takeUnless(Float::isNaN)

private fun directDescriptiveText(root: SvgNode, tagName: String): String? {
    val child = root.children.firstOrNull { it.name == tagName } ?: return null
    val content = buildString {
        fun collect(node: SvgNode) {
            if (node.name == "#text") append(node.text)
            else for (grandchild in node.children) collect(grandchild)
        }
        collect(child)
    }.trim()
    return content.takeIf(String::isNotEmpty)
}

internal fun measureSvgDocument(parsed: ParsedSvgDocument): SvgDocumentMetrics {
    val document = parsed.svgDocument
    val input = parsed.input
    val node = document.root
    val parsedBox = node["viewBox"]?.let { svgViewBox(it, strictSyntax = input == SvgInput.Readme) }
    var metricStyles = try {
        SvgStyles(node, detachedSubtrees = document.detachedSubtrees, readme = input == SvgInput.Readme, ownerDocument = document)
    } catch (_: IllegalArgumentException) {
        null
    }
    val style = try {
        metricStyles?.resolve(node)
    } catch (_: IllegalArgumentException) {
        null
    }
    val width = if (style != null) imageDimension(style, "width", Float.NaN)
        else svgGeometrySize(node["width"], Float.NaN, Float.NaN, 16f, null).takeUnless(Float::isNaN)
    val height = if (style != null) imageDimension(style, "height", Float.NaN)
        else svgGeometrySize(node["height"], Float.NaN, Float.NaN, 16f, null).takeUnless(Float::isNaN)
    val box = parsedBox?.takeUnless(RectF::isEmpty)
    val ratio = box?.let { it.width() / it.height() }
    val intrinsicWidth = width ?: height?.let { if (ratio != null) it * ratio else null } ?: box?.width() ?: 300f
    val intrinsicHeight = height ?: width?.let { if (ratio != null) it / ratio else null } ?: box?.height() ?: 150f
    val viewBox = parsedBox?.let { SvgRect(it.left, it.top, it.width(), it.height()) }
    val viewIds = buildSet {
        for ((id, element) in document.ids) if (element.name == "view") add(id)
    }
    val elementIds = buildSet { addAll(document.ids.keys) }
    val smilPlan = document.smilPlan
    val (cssAnimated, initialCssEnd) = try {
        val viewport = SvgViewport(intrinsicWidth, intrinsicHeight)
        if (metricStyles?.hasViewportMediaQueries == true) {
            metricStyles = SvgStyles(node, mediaViewport = viewport,
                detachedSubtrees = document.detachedSubtrees, readme = input == SvgInput.Readme, ownerDocument = document)
        } else if (metricStyles?.hasCssAnimations == true) metricStyles.updateViewport(viewport)
        metricStyles?.cssAnimationSummary() ?: (false to 0L)
    } catch (_: IllegalArgumentException) {
        false to 0L
    }
    val dynamicReferences = metricStyles?.hasDynamicCssReferences == true
    val cssDuration = resolveCssDuration(parsed, SvgRenderOptions.Default, metricStyles, initialCssEnd)
    val animationDuration = combinedAnimationEnd(smilPlan.durationMillis, cssDuration)
    return SvgDocumentMetrics(
        intrinsicWidth = intrinsicWidth,
        intrinsicHeight = intrinsicHeight,
        viewBox = viewBox,
        title = directDescriptiveText(node, "title"),
        description = directDescriptiveText(node, "desc"),
        svgVersion = node["version"]?.takeIf(String::isNotEmpty),
        viewIds = viewIds,
        elementIds = elementIds,
        cssDurationMillis = cssDuration,
        dynamicCssReferences = dynamicReferences,
        isAnimated = smilPlan.isAnimated || cssAnimated || cssDuration != 0L,
        animationDurationMillis = animationDuration,
        isInteractive = metricStyles?.hasPointerSelectors == true || smilPlan.specs.any { spec ->
            spec.beginSpecs.any { it is SmilTimeSpec.Event } || spec.endSpecs.any { it is SmilTimeSpec.Event }
        },
    )
}

// A frozen SMIL set or a forwards CSS animation can leave a different paint
// server active. Only references still in use after the change extend playback.
internal fun resolveCssDuration(
    document: ParsedSvgDocument,
    options: SvgRenderOptions,
    styles: SvgStyles?,
    initialEnd: Long?,
): Long? {
    if (styles?.hasDynamicCssReferences != true) return initialEnd
    val smilEnd = document.svgDocument.smilPlan.durationMillis ?: return initialEnd
    val edge = styles.cssReferenceChangeEndMillis
    val end = maxOf(smilEnd, initialEnd ?: 0L, edge)
    val awaitingKeyframes = styles.hasViewportMediaQueries && !styles.hasCssAnimations
    val sample = CssAnimationSample(if (awaitingKeyframes) emptyMap() else null, end, rebind = awaitingKeyframes)
    // Reuse this measurement's stylesheets so both samples see the same resources.
    val samplingOptions = if (options.styleSheetLoader == null) options else options.newBuilder().apply {
        styleSheetLoader = SvgStyleSheetLoader { styles.loadedStyleSheets[it] }
    }.build()
    val state = options.interactionState ?: SvgInteractionState.Empty
    if (!sampleSvgCssTimeline(document, samplingOptions, end, state, sample)) return initialEnd
    return sample.endMillis?.let { maxOf(edge, it) }
}

internal fun svgIntrinsicViewport(
    style: SvgStyle, viewBox: String?, input: SvgInput, view: SvgView?, renderDpi: Float,
): SvgViewport {
    val parsedBox = viewBox?.let { svgViewBox(it, strictSyntax = input == SvgInput.Readme) }
    // SVG 2 §8.6 treats negative viewBox dimensions as if the attribute were absent.
    require(input != SvgInput.Readme || viewBox == null || parsedBox != null) { "Invalid SVG root viewBox" }
    val dpiViewport = SvgViewport(0f, 0f, dpi = renderDpi)
    val box = (view?.box ?: parsedBox)?.takeUnless(RectF::isEmpty)
    val width = imageDimension(style, "width", Float.NaN, dpiViewport)
    val height = imageDimension(style, "height", Float.NaN, dpiViewport)
    val ratio = box?.let { it.width() / it.height() }
    return SvgViewport(
        width ?: height?.let { if (ratio != null) it * ratio else null } ?: box?.width() ?: 300f,
        height ?: width?.let { if (ratio != null) it / ratio else null } ?: box?.height() ?: 150f,
        dpi = renderDpi,
    )
}

internal fun resolveEffectiveView(
    document: SvgDocument,
    fragment: String?,
    viewBoxOverride: SvgRect?,
    preserveAspectRatioOverride: String?,
    targetId: String?,
): SvgView? {
    val fragmentView = fragment?.takeUnless { it.isEmpty() || it == "#" }?.let(document::resolveView)
    val parsedAspectRatio = preserveAspectRatioOverride?.let { raw ->
        SvgAspectRatio.parse(raw) ?: throw SvgLimitException(
            SvgFailureReason.InvalidOptions,
            "Invalid preserveAspectRatio: $raw",
        )
    }
    val overrideBox = viewBoxOverride?.let { box ->
        if (!box.minX.isFinite() || !box.minY.isFinite() || !box.width.isFinite() || !box.height.isFinite() ||
            box.width < 0f || box.height < 0f
        ) {
            throw SvgLimitException(SvgFailureReason.InvalidOptions, "Invalid viewBox override: $box")
        }
        RectF(box.minX, box.minY, box.minX + box.width, box.minY + box.height)
    }
    val effectiveTarget = if (targetId != null) document.ids[targetId] else fragmentView?.target
    val effectiveBox = fragmentView?.box ?: overrideBox
    val effectiveAspectRatio = fragmentView?.aspectRatio ?: parsedAspectRatio
    val effectiveTransform = fragmentView?.transform
    if (effectiveTarget == null && effectiveBox == null && effectiveAspectRatio == null && effectiveTransform == null) {
        return null
    }
    return SvgView(effectiveTarget, effectiveBox, effectiveAspectRatio, effectiveTransform)
}

private fun <T> withMeasuredRenderer(
    document: SvgDocument,
    maxBytes: Int,
    maxSide: Int,
    rasterSide: Int,
    input: SvgInput,
    fragment: String?,
    documentViewport: SvgViewport?,
    imageResolver: SvgImageResolver?,
    darkMode: Boolean,
    fonts: SvgFontResources?,
    styleSheetLoader: ((String) -> String?)?,
    additionalCss: String?,
    defaultFontFamily: String?,
    defaultColor: String?,
    renderDpi: Float,
    viewBoxOverride: SvgRect?,
    preserveAspectRatioOverride: String?,
    targetId: String?,
    softwareFiltering: Boolean,
    sampleTimeMillis: Long,
    cssVariables: Map<String, String>,
    interaction: SvgInteractionState?,
    block: (renderer: SvgRenderer, viewport: SvgViewport, layoutWidth: Float, layoutHeight: Float) -> T,
): SvgResult<T> = try {
    if (maxSide <= 0 || rasterSide <= 0 || !renderDpi.isFinite() || renderDpi <= 0f ||
        sampleTimeMillis < 0L ||
        fragment != null && fragment.length > 65_536
    ) {
        throw SvgLimitException(SvgFailureReason.InvalidOptions, "Invalid SVG render options")
    }
    val static = input == SvgInput.Default
    val view = resolveEffectiveView(document, fragment, viewBoxOverride, preserveAspectRatioOverride, targetId)
    val styleSheets = if (static && (styleSheetLoader != null || additionalCss != null)) {
        SvgStyleSheets(document.styleSheetLinks, styleSheetLoader, additionalCss, maxBytes)
    } else null
    val effectiveCssVars = if (static) cssVariables else emptyMap()
    val renderer = SvgRenderer(document, rasterSide, maxBytes, SvgBudget(rasterSide, maxBytes), 0, view,
        imageResolver.takeIf { static }, darkMode, documentViewport, styleSheets, fonts.takeIf { static },
        defaultFontFamily.takeIf { static }, defaultColor = defaultColor, input = input, renderDpi = renderDpi,
        softwareFiltering = softwareFiltering, sampleTimeMillis = sampleTimeMillis, cssVariables = effectiveCssVars,
        interaction = interaction.takeIf { static })
    try {
        val viewport = documentViewport?.let(renderer::documentRootViewport) ?: renderer.intrinsicViewport()
        val (width, height) = documentViewport ?: viewport
        if (width > maxSide.toFloat() || height > maxSide.toFloat()) {
            throw SvgLimitException(
                SvgFailureReason.RenderLimitExceeded,
                "SVG layout size ${width}x$height exceeds maxLayoutSide $maxSide",
            )
        }
        require(width >= 1f && height >= 1f) { "SVG layout size is empty: ${width}x$height" }
        SvgResult.Success(block(renderer, viewport, width, height))
    } finally {
        renderer.close()
    }
} catch (error: SvgLimitException) {
    SvgResult.Failure(error.reason, error.message)
} catch (error: IllegalArgumentException) {
    val message = error.message
    val reason = if (message != null && (message.contains("exceed", ignoreCase = true) || message.contains("budget", ignoreCase = true))) {
        SvgFailureReason.RenderLimitExceeded
    } else SvgFailureReason.RenderError
    SvgResult.Failure(reason, message)
}

// Keep timing-only samples on the renderer's actual SMIL and CSS cascade. They have
// no painting side effects and cannot initiate image or font resolution.
internal fun sampleSvgCssTimeline(
    document: ParsedSvgDocument, options: SvgRenderOptions, timeMillis: Long,
    interaction: SvgInteractionState, sample: CssAnimationSample,
): Boolean {
    val viewport = options.viewport?.let { SvgViewport(it.width.toFloat(), it.height.toFloat(), dpi = options.renderDpi) }
    return withMeasuredRenderer(
        document.svgDocument, document.maxBytes, options.maxLayoutSide, options.maxRasterSide, document.input,
        options.fragment, viewport, imageResolver = null, darkMode = options.darkMode, fonts = null,
        styleSheetLoader = options.styleSheetLoader?.let { it::load }, additionalCss = options.additionalCss,
        defaultFontFamily = options.defaultFontFamily, defaultColor = options.currentColor.toCssColorString(),
        renderDpi = options.renderDpi, viewBoxOverride = options.viewBox, preserveAspectRatioOverride = options.preserveAspectRatio,
        targetId = options.targetId, softwareFiltering = options.softwareFiltering, sampleTimeMillis = timeMillis,
        cssVariables = options.cssVariables, interaction = interaction.withCss(null, sample),
    ) { renderer, layout, _, _ -> renderer.prepareRoot(layout) } is SvgResult.Success && sample.resolved
}

internal fun measureSvgLayoutSizeResult(
    document: SvgDocument,
    maxBytes: Int,
    maxSide: Int,
    rasterSide: Int,
    input: SvgInput,
    fragment: String? = null,
    documentViewport: SvgViewport? = null,
    imageResolver: SvgImageResolver? = null,
    darkMode: Boolean = false,
    fonts: SvgFontResources? = null,
    styleSheetLoader: ((String) -> String?)? = null,
    additionalCss: String? = null,
    defaultFontFamily: String? = null,
    defaultColor: String? = null,
    renderDpi: Float = 96f,
    viewBoxOverride: SvgRect? = null,
    preserveAspectRatioOverride: String? = null,
    targetId: String? = null,
    softwareFiltering: Boolean = false,
    sampleTimeMillis: Long = 0L,
    cssVariables: Map<String, String> = emptyMap(),
    interaction: SvgInteractionState? = null,
): SvgResult<Size> = withMeasuredRenderer(
    document, maxBytes, maxSide, rasterSide, input, fragment, documentViewport, imageResolver,
    darkMode, fonts, styleSheetLoader, additionalCss, defaultFontFamily, defaultColor, renderDpi,
    viewBoxOverride, preserveAspectRatioOverride, targetId, softwareFiltering, sampleTimeMillis, cssVariables, interaction,
) { _, _, width, height -> Size(width, height) }

internal fun measureSvgElementBoundsResult(
    document: SvgDocument,
    id: String,
    maxBytes: Int,
    maxSide: Int,
    rasterSide: Int,
    input: SvgInput,
    fragment: String? = null,
    documentViewport: SvgViewport? = null,
    imageResolver: SvgImageResolver? = null,
    darkMode: Boolean = false,
    fonts: SvgFontResources? = null,
    styleSheetLoader: ((String) -> String?)? = null,
    additionalCss: String? = null,
    defaultFontFamily: String? = null,
    defaultColor: String? = null,
    renderDpi: Float = 96f,
    viewBoxOverride: SvgRect? = null,
    preserveAspectRatioOverride: String? = null,
    targetId: String? = null,
    softwareFiltering: Boolean = false,
    sampleTimeMillis: Long = 0L,
    cssVariables: Map<String, String> = emptyMap(),
    interaction: SvgInteractionState? = null,
): SvgResult<SvgRect?> = withMeasuredRenderer(
    document, maxBytes, maxSide, rasterSide, input, fragment, documentViewport, imageResolver,
    darkMode, fonts, styleSheetLoader, additionalCss, defaultFontFamily, defaultColor, renderDpi,
    viewBoxOverride, preserveAspectRatioOverride, targetId, softwareFiltering, sampleTimeMillis, cssVariables, interaction,
) { renderer, viewport, _, _ ->
    val target = document.ids[id] ?: return@withMeasuredRenderer null
    renderer.measureElementBounds(target, viewport)
}

internal fun hitTestSvgResult(
    document: SvgDocument,
    x: Float,
    y: Float,
    maxBytes: Int,
    input: SvgInput,
    options: SvgRenderOptions,
    documentViewport: SvgViewport?,
    fonts: SvgFontResources?,
    defaultColor: String?,
): SvgResult<SvgHitResult?> = withMeasuredRenderer(
    document, maxBytes, options.maxLayoutSide, options.maxRasterSide, input, options.fragment, documentViewport,
    options.imageResolver, options.darkMode, fonts, options.styleSheetLoader?.let { loader -> loader::load },
    options.additionalCss, options.defaultFontFamily, defaultColor, options.renderDpi, options.viewBox,
    options.preserveAspectRatio, options.targetId, options.softwareFiltering, options.sampleTimeMillis,
    options.cssVariables, options.interactionState,
) { renderer, viewport, _, _ ->
    if (!x.isFinite() || !y.isFinite()) return@withMeasuredRenderer null
    renderer.hitTest(viewport, x, y)
}

internal fun renderSvgRasterResult(
    document: SvgDocument,
    maxBytes: Int,
    maxSide: Int,
    rasterSide: Int,
    input: SvgInput,
    fragment: String? = null,
    maxRasterScale: Float = 2f,
    rasterScale: ((Size) -> Float)? = null,
    documentViewport: SvgViewport? = null,
    imageResolver: SvgImageResolver? = null,
    darkMode: Boolean = false,
    fonts: SvgFontResources? = null,
    styleSheetLoader: ((String) -> String?)? = null,
    additionalCss: String? = null,
    defaultFontFamily: String? = null,
    defaultColor: String? = null,
    renderDpi: Float = 96f,
    viewBoxOverride: SvgRect? = null,
    preserveAspectRatioOverride: String? = null,
    targetId: String? = null,
    softwareFiltering: Boolean = false,
    sampleTimeMillis: Long = 0L,
    cssVariables: Map<String, String> = emptyMap(),
    interaction: SvgInteractionState? = null,
): SvgResult<SvgImageRaster> = try {
    if (maxSide <= 0 || rasterSide <= 0 || !maxRasterScale.isFinite() || maxRasterScale <= 0f ||
        !renderDpi.isFinite() || renderDpi <= 0f || sampleTimeMillis < 0L ||
        fragment != null && fragment.length > 65_536
    ) {
        throw SvgLimitException(SvgFailureReason.InvalidOptions, "Invalid SVG render options")
    }
    val static = input == SvgInput.Default
    val view = resolveEffectiveView(document, fragment, viewBoxOverride, preserveAspectRatioOverride, targetId)
    val styleSheets = if (static && (styleSheetLoader != null || additionalCss != null)) {
        SvgStyleSheets(document.styleSheetLinks, styleSheetLoader, additionalCss, maxBytes)
    } else null
    val effectiveCssVars = if (static) cssVariables else emptyMap()
    val renderer = SvgRenderer(document, rasterSide, maxBytes, SvgBudget(rasterSide, maxBytes), 0, view,
        imageResolver.takeIf { static }, darkMode, documentViewport, styleSheets, fonts.takeIf { static },
        defaultFontFamily.takeIf { static }, defaultColor = defaultColor, input = input, renderDpi = renderDpi,
        softwareFiltering = softwareFiltering, sampleTimeMillis = sampleTimeMillis, cssVariables = effectiveCssVars,
        interaction = interaction.takeIf { static })
    try {
        val viewport = documentViewport?.let(renderer::documentRootViewport) ?: renderer.intrinsicViewport()
        val (width, height) = documentViewport ?: viewport
        if (width > maxSide.toFloat() || height > maxSide.toFloat()) {
            throw SvgLimitException(
                SvgFailureReason.RenderLimitExceeded,
                "SVG layout size ${width}x$height exceeds maxLayoutSide $maxSide",
            )
        }
        require(width >= 1f && height >= 1f) { "SVG layout size is empty: ${width}x$height" }
        val requestedScale = rasterScale?.invoke(Size(width, height)) ?: maxRasterScale
        if (!requestedScale.isFinite() || requestedScale <= 0f) {
            throw SvgLimitException(SvgFailureReason.InvalidOptions, "Invalid raster scale: $requestedScale")
        }
        val scale = minOf(requestedScale, maxRasterScale, rasterSide / maxOf(width, height))
        val bitmap = Bitmap.createBitmap(
            (width * scale).roundToInt().coerceAtLeast(1), (height * scale).roundToInt().coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        var rendered = false
        try {
            val canvas = Canvas(bitmap)
            canvas.scale(bitmap.width / width, bitmap.height / height)
            renderer.drawRoot(canvas, viewport, bitmap)
            SvgResult.Success(
                SvgImageRaster(
                    bitmap = bitmap.asImageBitmap(),
                    width = width.roundToInt(),
                    height = height.roundToInt(),
                    linkRegions = renderer.collectedLinkRegions(),
                ),
            ).also {
                rendered = true
            }
        } finally {
            if (!rendered) bitmap.recycle()
        }
    } finally {
        renderer.close()
    }
} catch (error: SvgLimitException) {
    SvgResult.Failure(error.reason, error.message)
} catch (error: IllegalArgumentException) {
    val message = error.message
    val reason = if (message != null && (message.contains("exceed", ignoreCase = true) || message.contains("budget", ignoreCase = true))) {
        SvgFailureReason.RenderLimitExceeded
    } else SvgFailureReason.RenderError
    SvgResult.Failure(reason, message)
}

internal fun drawSvgToCanvasResult(
    document: SvgDocument,
    composeCanvas: ComposeCanvas,
    targetWidth: Float,
    targetHeight: Float,
    maxBytes: Int,
    maxSide: Int,
    rasterSide: Int,
    input: SvgInput,
    fragment: String? = null,
    documentViewport: SvgViewport? = null,
    imageResolver: SvgImageResolver? = null,
    darkMode: Boolean = false,
    fonts: SvgFontResources? = null,
    styleSheetLoader: ((String) -> String?)? = null,
    additionalCss: String? = null,
    defaultFontFamily: String? = null,
    defaultColor: String? = null,
    renderDpi: Float = 96f,
    viewBoxOverride: SvgRect? = null,
    preserveAspectRatioOverride: String? = null,
    targetId: String? = null,
    softwareFiltering: Boolean = false,
    sampleTimeMillis: Long = 0L,
    cssVariables: Map<String, String> = emptyMap(),
    interaction: SvgInteractionState? = null,
    frame: SvgStaticFrame? = null,
    cache: SvgDisplayListCache? = null,
    cacheKey: DisplayListCacheKey? = null,
    canCache: (() -> Boolean)? = null,
): SvgResult<List<SvgLinkRegion>> = try {
    if (maxSide <= 0 || rasterSide <= 0 || !renderDpi.isFinite() || renderDpi <= 0f || sampleTimeMillis < 0L ||
        !targetWidth.isFinite() || !targetHeight.isFinite() || targetWidth <= 0f || targetHeight <= 0f ||
        fragment != null && fragment.length > 65_536
    ) {
        throw SvgLimitException(SvgFailureReason.InvalidOptions, "Invalid SVG draw target or options")
    }
    val static = input == SvgInput.Default
    val view = resolveEffectiveView(document, fragment, viewBoxOverride, preserveAspectRatioOverride, targetId)
    val styleSheets = if (static && (styleSheetLoader != null || additionalCss != null)) {
        SvgStyleSheets(document.styleSheetLinks, styleSheetLoader, additionalCss, maxBytes)
    } else null
    val effectiveCssVars = if (static) cssVariables else emptyMap()
    val targetMaxSide = ceil(maxOf(targetWidth.toDouble(), targetHeight.toDouble()))
        .coerceAtMost(maxSide.toDouble() * 4.0)
        .toInt()
    val effectiveRasterSide = maxOf(rasterSide, targetMaxSide)
    val renderer = SvgRenderer(document, effectiveRasterSide, maxBytes, SvgBudget(effectiveRasterSide, maxBytes), 0, view,
        imageResolver.takeIf { static }, darkMode, documentViewport, styleSheets, fonts.takeIf { static },
        defaultFontFamily.takeIf { static }, defaultColor = defaultColor, input = input, renderDpi = renderDpi,
        softwareFiltering = softwareFiltering, sampleTimeMillis = sampleTimeMillis, cssVariables = effectiveCssVars,
        interaction = interaction.takeIf { static }, frame = frame)
    try {
        val viewport = documentViewport?.let(renderer::documentRootViewport) ?: renderer.intrinsicViewport()
        val (width, height) = documentViewport ?: viewport
        if (width > maxSide.toFloat() || height > maxSide.toFloat()) {
            throw SvgLimitException(
                SvgFailureReason.RenderLimitExceeded,
                "SVG layout size ${width}x$height exceeds maxLayoutSide $maxSide",
            )
        }
        require(width >= 1f && height >= 1f) { "SVG layout size is empty: ${width}x$height" }
        renderer.prepareRoot(viewport)
        val rasterScale = if (renderer.trackColorLayers) composeCanvas.svgDeviceScale() else null
        val drawInto: (Canvas) -> Unit = { canvas ->
            val save = canvas.save()
            try {
                canvas.clipRect(0f, 0f, targetWidth, targetHeight)
                canvas.scale(targetWidth / width, targetHeight / height)
                renderer.drawPreparedRoot(canvas, viewport, directViewport = documentViewport ?: viewport, rasterScale = rasterScale)
            } finally {
                canvas.restoreToCount(save)
            }
        }
        val recorded = if (cache != null && cacheKey != null) {
            recordSvgDisplayList(composeCanvas, targetWidth, targetHeight, drawInto)
        } else null
        if (recorded != null) {
            val links = renderer.collectedLinkRegions()
            val shouldStore = canCache?.invoke() ?: true
            if (shouldStore) {
                val entry = CachedDisplayList(cacheKey!!, recorded, links, rasterScale = rasterScale)
                if (entry.tryAcquire()) {
                    try {
                        cache!!.put(entry)
                        if (!entry.displayList.replay(composeCanvas, targetWidth, targetHeight)) {
                            // Extremely rare fallback if display list was immediately discarded.
                            val fallback = Canvas(
                                composeCanvas,
                                ceil(targetWidth).toInt().coerceAtLeast(1),
                                ceil(targetHeight).toInt().coerceAtLeast(1),
                            )
                            drawInto(fallback)
                        }
                    } finally {
                        entry.release()
                    }
                } else {
                    recorded.dispose()
                }
            } else {
                try {
                    recorded.replay(composeCanvas, targetWidth, targetHeight)
                } finally {
                    recorded.dispose()
                }
            }
            SvgResult.Success(links)
        } else {
            val canvas = Canvas(composeCanvas, ceil(targetWidth).toInt().coerceAtLeast(1), ceil(targetHeight).toInt().coerceAtLeast(1))
            drawInto(canvas)
            SvgResult.Success(renderer.collectedLinkRegions())
        }
    } finally {
        renderer.close()
    }
} catch (error: SvgLimitException) {
    SvgResult.Failure(error.reason, error.message)
} catch (error: IllegalArgumentException) {
    val message = error.message
    val reason = if (message != null && (message.contains("exceed", ignoreCase = true) || message.contains("budget", ignoreCase = true))) {
        SvgFailureReason.RenderLimitExceeded
    } else SvgFailureReason.RenderError
    SvgResult.Failure(reason, message)
}

private class SvgDrawing(
    val canvas: Canvas, val viewport: SvgViewport, val deviceToRoot: Matrix? = null, val background: Bitmap? = null,
    val backgroundBounds: Path? = null,
    val backgroundUnderlay: SvgDrawing? = null,
    val target: Bitmap? = background,
    val collectLinks: Boolean = false,
) {
    fun toRoot(): Matrix = Matrix().also { matrix ->
        canvas.getMatrix(matrix)
        deviceToRoot?.let(matrix::postConcat)
    }
}

private class ContextPaint(
    val style: SvgStyle,
    val drawing: SvgDrawing,
    val parent: ContextPaint?,
    bounds: () -> RectF,
) {
    // The same canvas may be transformed again before the paint server is used.
    val toDevice = Matrix().also(drawing.canvas::getMatrix)
    val toRoot = drawing.deviceToRoot?.let { Matrix(toDevice).apply { postConcat(it) } } ?: toDevice
    val bounds by lazy(bounds)
}

private sealed interface SvgClip {
    val bounds: RectF

    class Outline(val path: Path) : SvgClip {
        override val bounds: RectF get() = path.svgBounds()
    }

    class Coverage(override val bounds: RectF, val draw: (Canvas) -> Unit) : SvgClip
}

private val svgImageMimeTypes = svgRasterMimeTypes + SVG_MIME_TYPE
private val svgResourceMimeTypes = svgImageMimeTypes + svgIccMimeTypes + svgWebFontMimeTypes
private val svgDocumentMimeTypes = setOf(SVG_MIME_TYPE)
private const val SVG_MAX_RESOURCE_LOADS = 256
private const val SVG_MAX_ICC_PROFILES = 64
private const val SVG_MAX_INTERMEDIATE_LAYERS = 32L
private const val MAX_MASK_SHADER_INPUTS = 8
private const val MAX_PATTERN_TILE_CACHE = 64

private class SvgBudget(rasterSide: Int, maxBytes: Int) {
    var remaining = SVG_MAX_WORK
    var effectDepth = 0
    // Shared by nested effects and embedded SVGs. This only limits simultaneous retention.
    var availableMaskBatchPixels = MAX_FILTER_PIXELS
    var remainingPixels = rasterSide.toLong().let { side ->
        if (side <= 0L) 0L
        else if (side > Long.MAX_VALUE / side / SVG_MAX_INTERMEDIATE_LAYERS) Long.MAX_VALUE
        else side * side * SVG_MAX_INTERMEDIATE_LAYERS
    }
    var remainingResourceBytes = maxBytes
    var remainingSvgXmlBytes = maxBytes
    var remainingInflatedPngBytes = 512 * 1024 * 1024
    var remainingCmykSourcePixels = 16 * 1024 * 1024
    val resources by lazy { HashMap<String, SvgImageResource?>() }
    val resourceDocuments by lazy { HashMap<String, SvgDocument?>() }
    val rasterSamples by lazy { HashMap<String, SvgRasterSamples?>() }
    val webFontBytes by lazy { HashMap<String, SvgWebFontData?>() }
    var remainingWebFontBytes = maxBytes
    var remainingNativeWebFontBytes = maxBytes
    val filterWork = SvgFilterBudget()
}

private class SvgRenderer(
    private val document: SvgDocument,
    private val rasterSide: Int,
    private val maxBytes: Int,
    private val budget: SvgBudget,
    private val imageDepth: Int,
    private val view: SvgView? = null,
    private val imageResolver: SvgImageResolver? = null,
    private val darkMode: Boolean = false,
    private var mediaViewport: SvgViewport? = null,
    private val styleSheets: SvgStyleSheets? = null,
    private val fonts: SvgFontResources? = null,
    private val defaultFontFamily: String? = null,
    private val defaultColor: String? = null,
    private val input: SvgInput = SvgInput.Default,
    private val renderDpi: Float = 96f,
    private val softwareFiltering: Boolean = false,
    private val sampleTimeMillis: Long = 0L,
    private val cssVariables: Map<String, String> = emptyMap(),
    private val interaction: SvgInteractionState? = null,
    private val frame: SvgStaticFrame? = null,
) {
    private val importedDocuments by lazy { HashMap<SvgDocument, String>() }
    private val resolvedBases by lazy { HashMap<SvgXmlBase, String?>() }
    private var importedStyles: MutableMap<SvgNode, SvgStyles>? = null
    private var contextPaint: ContextPaint? = null
    private val iccProfiles by lazy { HashMap<IccProfileKey, SvgIccProfile?>() }
    private val namedIccProfiles by lazy { HashMap<SvgColorProfile, SvgIccProfile?>() }
    private val motionPathRefs = HashSet<SvgNode>()
    private var mpathBaseStyles: SvgStyles? = null
    private var smilSample: SmilEvaluatedSample = SmilEvaluatedSample.Empty
    private var styles: SvgStyles

    init {
        if (document.smilPlan.isAnimated) {
            try {
                smilSample = sampleAnimations()
            } finally {
                mpathBaseStyles?.closeFonts()
                mpathBaseStyles = null
            }
        }
        styles = SvgStyles(
            document.root, view?.target, mediaViewport, darkMode, styleSheets, fonts, defaultFontFamily,
            ::loadWebFont, defaultColor, document.detachedSubtrees, cssVariables, smilSample, sampleTimeMillis, interaction,
            readme = input == SvgInput.Readme, ownerDocument = document,
        )
    }

    private fun sampleAnimations(): SmilEvaluatedSample = evaluateSmilAnimations(
        plan = document.smilPlan,
        sampleTimeMillis = sampleTimeMillis,
        viewport = mediaViewport ?: (if (document.smilPlan.hasMixedPacing) smilBaseStyles().smilViewport else null)
            ?: SvgViewport(300f, 150f, dpi = renderDpi),
        events = interaction?.events.orEmpty(),
        shapeResolver = ::resolveSmilMpathReference,
        baseStyles = ::smilBaseStyles,
        darkMode = darkMode,
        rootViewBox = view?.box,
        chargeWork = { work ->
            budget.remaining -= work
            require(budget.remaining >= 0) { "SVG SMIL animation evaluation exceeds limits" }
        },
    )

    private fun nodeAttr(node: SvgNode, name: String): String? = smilSample.getOrNode(node, name)

    private fun smilBaseStyles(): SvgStyles {
        mpathBaseStyles?.let { return it }
        fun create(viewport: SvgViewport?) = SvgStyles(
            document.root, view?.target, viewport, darkMode, styleSheets, fonts, defaultFontFamily,
            defaultColor = defaultColor, detachedSubtrees = document.detachedSubtrees, rootCssVariables = cssVariables,
            animationTimeMillis = sampleTimeMillis, interaction = interaction, readme = input == SvgInput.Readme,
            ownerDocument = document,
        )
        var base = create(mediaViewport)
        if (mediaViewport == null) {
            // A to-animation starts at the cascaded value in the actual CSS viewport, not
            // at the value selected before the document's intrinsic dimensions were known.
            val root = document.root
            val viewport = svgIntrinsicViewport(base.resolve(root), root["viewBox"], input, view, renderDpi)
            if (base.hasViewportMediaQueries) {
                base.closeFonts()
                base = create(viewport)
            } else base.updateViewport(viewport)
        }
        mpathBaseStyles = base
        return base
    }

    private fun resolveSmilMpathReference(mpath: SvgNode): ResolvedMotionPath? {
        val href = mpath["href"] ?: return null
        val target = if (href.startsWith('#') && mpath.xmlBase == null) {
            svgHref(href)?.let(document.ids::get)
        } else {
            resolveReference(href, null, mpath.xmlBase)
        } ?: return null
        if (!motionPathRefs.add(target)) return null
        return try {
            val ownerStyles = importedStyles?.get(target) ?: smilBaseStyles()
            val targetStyle = ownerStyles.resolve(target)
            val vp = mediaViewport ?: SvgViewport(300f, 150f, dpi = renderDpi)
            val geometry = svgShape(target, vp, value = targetStyle::get, smilSample = smilSample) ?: return null
            val path = geometry.path
            elementTransform(target, targetStyle, vp) { path.svgBounds() }?.let(path::transform)
            ResolvedMotionPath(path, geometry.singleClosedSubpath, targetStyle.authorPathLength())
        } finally {
            motionPathRefs.remove(target)
        }
    }

    private inline fun withContextPaint(style: SvgStyle, drawing: SvgDrawing, noinline bounds: () -> RectF, draw: () -> Unit) =
        withContextPaint(ContextPaint(style, drawing, contextPaint, bounds), draw)

    private inline fun <T> withContextPaint(context: ContextPaint?, draw: () -> T): T {
        val previous = contextPaint
        contextPaint = context
        return try {
            draw()
        } finally {
            contextPaint = previous
        }
    }
    private val active = HashSet<SvgNode>()
    private val linked = HashSet<SvgNode>()
    private val loadedImages = HashMap<String, EmbeddedImage?>()
    private var profiledImages: HashMap<ProfiledImageKey, EmbeddedImage.Raster?>? = null
    private val patternTiles = LinkedHashMap<PatternTileKey, Bitmap>()
    private var openTextRuns: ArrayList<SvgTextRun>? = null
    // A zero-width or zero-height rectangle can still describe geometry such as a line.
    private val noBounds = RectF()
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var nearestBitmapPaintField: Paint? = null
    private val nearestBitmapPaint: Paint get() = nearestBitmapPaintField ?: Paint(Paint.ANTI_ALIAS_FLAG).also { nearestBitmapPaintField = it }
    private var highQualityBitmapPaintField: Paint? = null
    private val highQualityBitmapPaint: Paint get() = highQualityBitmapPaintField ?: Paint(Paint.ANTI_ALIAS_FLAG or Paint.HIGH_QUALITY_BITMAP_FLAG).also { highQualityBitmapPaintField = it }
    private val clipPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var viewportPaintField: Paint? = null
    private val viewportPaint: Paint get() = viewportPaintField ?: Paint(Paint.ANTI_ALIAS_FLAG).also { viewportPaintField = it }
    private val intersectPaint = Paint().apply { blendMode = BlendMode.DST_IN }
    private var replacePaintField: Paint? = null
    private val replacePaint: Paint get() = replacePaintField ?: Paint().apply { blendMode = BlendMode.SRC }.also { replacePaintField = it }
    private val aaPaintPool = ArrayList<Paint>(2)
    private val crispPaintPool = ArrayList<Paint>(1)

    private inline fun <T> withScratchPaint(antiAlias: Boolean, block: (Paint) -> T): T {
        val pool = if (antiAlias) aaPaintPool else crispPaintPool
        val paint = if (pool.isNotEmpty()) pool.removeAt(pool.lastIndex) else Paint(
            if (antiAlias) Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG else Paint.FILTER_BITMAP_FLAG,
        )
        try {
            return block(paint)
        } finally {
            paint.shader = null
            paint.pathEffect = null
            paint.blendMode = null
            pool.add(paint)
        }
    }
    private var hasExternalColorInterpolation = false
    val trackColorLayers
        get() = styles.hasColorInterpolationDeclarations || hasExternalColorInterpolation ||
            (imageResolver != null && styles.hasExternalNodeReferences)
    private val rootRasterMatrix = Matrix()
    private val rootRasterInverse = Matrix()
    private var hasRootRasterInverse = false
    private var linkRegions: ArrayList<SvgLinkRegion>? = null
    private lateinit var rootViewportRect: RectF

    fun collectedLinkRegions(): List<SvgLinkRegion> = linkRegions?.toList().orEmpty()
    private var imageViewBox: RectF? = null
    private var stretchImageViewBox = false
    private var constrainedRootMatrix: Matrix? = null

    fun close() {
        styles.closeFonts()
        importedStyles?.values?.toSet()?.forEach(SvgStyles::closeFonts)
        for (image in loadedImages.values) when (image) {
            is EmbeddedImage.Raster -> image.raster.bitmap.recycle()
            is EmbeddedImage.Vector -> image.renderer.close()
            null -> Unit
        }
        loadedImages.clear()
        profiledImages?.values?.forEach { it?.raster?.bitmap?.recycle() }
        profiledImages = null
        patternTiles.values.forEach(Bitmap::recycle)
        patternTiles.clear()
        openTextRuns?.forEach(SvgTextRun::close)
        openTextRuns = null
        bitmapPaint.close()
        nearestBitmapPaintField?.close()
        nearestBitmapPaintField = null
        highQualityBitmapPaintField?.close()
        highQualityBitmapPaintField = null
        clipPaint.close()
        viewportPaintField?.close()
        viewportPaintField = null
        intersectPaint.close()
        replacePaintField?.close()
        replacePaintField = null
        aaPaintPool.forEach(Paint::close)
        aaPaintPool.clear()
        crispPaintPool.forEach(Paint::close)
        crispPaintPool.clear()
    }

    fun drawRoot(
        canvas: Canvas,
        viewport: SvgViewport,
        bitmap: Bitmap? = null,
        stretchImage: Boolean = false,
    ) {
        prepareRoot(viewport)
        drawPreparedRoot(canvas, viewport, bitmap, stretchImage)
    }

    fun prepareRoot(viewport: SvgViewport) {
        updateRootStyles(viewport)
        if (imageDepth == 0 && input == SvgInput.Default) interaction?.cssSample?.let { sample ->
            // Scoped SMIL values can re-evaluate during timing traversal and charge this renderer.
            val remaining = budget.remaining
            try {
                sample.prepare(styles)
            } finally {
                budget.remaining = remaining
            }
        }
    }

    private fun updateRootStyles(viewport: SvgViewport) {
        if (mediaViewport == null || imageDepth > 0 && mediaViewport != viewport) {
            mediaViewport = viewport
            if (styles.hasViewportMediaQueries) {
                styles.closeFonts()
                styles = SvgStyles(
                    document.root, view?.target, viewport, darkMode, styleSheets, fonts, defaultFontFamily,
                    ::loadWebFont, defaultColor, document.detachedSubtrees, cssVariables, smilSample, sampleTimeMillis, interaction,
                    readme = input == SvgInput.Readme, ownerDocument = document,
                )
            } else {
                styles.updateViewport(viewport)
            }
        }
    }

    fun drawPreparedRoot(
        canvas: Canvas, viewport: SvgViewport, bitmap: Bitmap? = null, stretchImage: Boolean = false,
        directViewport: SvgViewport? = null, rasterScale: Size? = null,
    ) {
        // The caller's canvas has no readable backdrop. Isolate just the SVG when its children need
        // linear-light compositing, preserving the caller's transform and device-space link regions.
        if (directViewport != null && rasterScale != null) {
            val region = RectF(0f, 0f, directViewport.width, directViewport.height)
            val sampling = Matrix().also(canvas::getMatrix)
            sampling.postConcat(Matrix().apply { setScale(rasterScale.width, rasterScale.height) })
            val (width, height) = surfaceSize(canvas, region, contextToDevice = sampling)
            val layer = surface(region, width, height)
            try {
                layer.canvas.getMatrix(rootRasterMatrix)
                hasRootRasterInverse = rootRasterMatrix.invert(rootRasterInverse)
                rootRasterInverse.postConcat(Matrix().also(canvas::getMatrix))
                drawRootContent(layer.canvas, viewport, layer.bitmap, stretchImage)
                canvas.drawBitmap(layer.bitmap, null, region, bitmapPaint)
            } finally {
                layer.bitmap.recycle()
            }
            return
        }
        canvas.getMatrix(rootRasterMatrix)
        hasRootRasterInverse = if (directViewport != null) {
            rootRasterInverse.setScale(1f, 1f)
            true
        } else rootRasterMatrix.invert(rootRasterInverse)
        drawRootContent(canvas, viewport, bitmap, stretchImage)
    }

    private fun drawRootContent(canvas: Canvas, viewport: SvgViewport, bitmap: Bitmap?, stretchImage: Boolean) {
        val root = document.root
        val rootStyle = definition(root)
        val rootViewport = viewport.copy(rootFontSize = rootStyle.rootFontSize, dpi = renderDpi)
        val background = bitmap?.takeIf { rootStyle["enable-background"] == "new" }
        rootViewportRect = RectF(0f, 0f, viewport.width, viewport.height)
        // Paint the canvas background before applying root effects.
        val color = rootStyle["background-color"]
        val canvasInk = if (color != "transparent" && rootStyle["display"] != "none") {
            styleColor(rootStyle, "background-color", color)?.takeIf { Color.alpha(it) != 0 }
        } else null
        if (canvasInk != null) {
            val area = mediaViewport ?: viewport
            viewportPaint.color = canvasInk
            canvas.drawRect(0f, 0f, area.width, area.height, viewportPaint)
        }
        imageViewBox = if (imageDepth > 0 && view?.box == null && readViewBox(root["viewBox"]) == null) {
            synthesizedImageViewBox(root, rootViewport)
        } else null
        stretchImageViewBox = stretchImage || imageViewBox != null
        constrainedRootMatrix = null
        draw(
            root,
            SvgDrawing(canvas, rootViewport, background = background, target = bitmap, collectLinks = imageDepth == 0),
            null,
            rootViewportRect,
            hasCanvasBackground = canvasInk != null,
        )
    }

    fun measureElementBounds(target: SvgNode, viewport: SvgViewport): SvgRect? {
        val rootViewport = prepareLayoutQuery(viewport)
        return measureElementInTree(document.root, target, Matrix(), rootViewport, inherited = null, viewportOverride = rootViewportRect)
    }

    /** Returns the topmost hit element at layout point ([x], [y]), per SVG 2 §15.6. */
    fun hitTest(viewport: SvgViewport, x: Float, y: Float): SvgHitResult? {
        val rootViewport = prepareLayoutQuery(viewport)
        return hitTestTree(document.root, Matrix(), rootViewport, null, rootViewportRect, false, emptyList(), null, x, y, false)
    }

    private fun prepareLayoutQuery(viewport: SvgViewport): SvgViewport {
        updateRootStyles(viewport)
        rootRasterMatrix.setScale(1f, 1f)
        val rootStyle = definition(document.root)
        rootViewportRect = RectF(0f, 0f, viewport.width, viewport.height)
        imageViewBox = null
        stretchImageViewBox = false
        constrainedRootMatrix = null
        return viewport.copy(rootFontSize = rootStyle.rootFontSize, dpi = renderDpi)
    }

    // A sampled animation on a sibling cannot contribute to this element's CTM.
    private fun hasTransform(node: SvgNode, style: SvgStyle): Boolean =
        style.hasTransformProps || node.name == "use" || node["transform"] != null ||
            !smilSample.isEmpty && (smilSample.supplementalTransform(node) != null ||
                smilSample.motionMatrix(node) != null || smilSample.attribute(node, "transform") != null)

    private fun elementMatrix(
        node: SvgNode, style: SvgStyle, parent: Matrix, viewport: SvgViewport,
        shape: SvgGeometry?, text: List<SvgTextRun>?, elementViewport: RectF?,
    ): Matrix {
        if (!hasTransform(node, style)) return parent
        val transform = style["transform"] ?: nodeAttr(node, "transform")
        if (transform != null && isSvgTransformReference(transform)) {
            val root = constrainedRootMatrix ?: run {
                val rootNode = document.root
                viewportMatrix(rootViewportRect, viewBox(rootNode, rootViewportRect), viewportAspectRatio(rootNode, rootViewportRect))
                    .also { constrainedRootMatrix = it }
            }
            val offset = svgTransformReference(transform)
            return Matrix(root).apply {
                preTranslate(offset.x, offset.y)
                useTranslation(null, node, style, viewport)?.let(::preConcat)
            }
        }
        val local = drawingTransform(node, style, viewport) { stroked ->
            transformBox(node, style, viewport, shape, text, elementViewport, stroked)
        } ?: return parent
        return Matrix(parent).apply { preConcat(local) }
    }

    private fun hitTestTree(
        node: SvgNode, matrix: Matrix, viewport: SvgViewport, inherited: SvgStyle?, viewportOverride: RectF?,
        useRoot: Boolean, chain: List<SvgNode>, inheritedHref: String?, x: Float, y: Float, retarget: Boolean,
    ): SvgHitResult? {
        if (node.name in nonDrawing && viewportOverride == null || !passesFontConditions(node)) return null
        return visit<SvgHitResult?>(node, active, null) {
            val style = stylesFor(node).resolve(node, inherited, useRoot)
            if (style["display"] == "none") return@visit null
            if ((node.name == "svg" || node.name == "symbol") && viewBox(node, viewportOverride)?.isEmpty == true) return@visit null
            val elementViewport = if (node.name == "foreignObject") {
                foreignObjectRect(node, style, viewport) ?: return@visit null
            } else viewportOverride
            val shape = geometry(node, style, viewport)
            val text = if (node.name in textBlocks) text(node, style, viewport) else null
            val nodeMatrix = elementMatrix(node, style, matrix, viewport, shape, text, elementViewport)
            val clipValue = if (style.hasEffectsOrClip) style["clip-path"] else null
            if (clipValue != null && clipValue != "none") {
                val server = paintServer(clipValue, style, "clip-path")?.takeIf { it.name == "clipPath" }
                val clip = resolveClip(clipValue, server, style, viewport) { stroked ->
                    localBounds(node, style, viewport, shape, text, elementViewport, strokeBox = stroked)
                }
                if (clip != null) {
                    val point = localPoint(nodeMatrix, x, y) ?: return@visit null
                    if (!clipContains(clip, point[0], point[1], nodeMatrix)) return@visit null
                }
            }
            // Retarget a shadow instance to its <use>, but preserve any enclosed hyperlink.
            val linkHref = if (node.name == "a") nodeAttr(node, "href")?.takeIf(String::isNotEmpty) ?: inheritedHref else inheritedHref
            fun here() = if (retarget) chain else listOf(node) + chain
            fun children(childMatrix: Matrix, childViewport: SvgViewport): SvgHitResult? {
                val parents = here()
                val ordered = hitTestOrder(node, style)
                for (i in ordered.indices.reversed()) {
                    val hit = hitTestTree(ordered[i], childMatrix, childViewport, style, null, false, parents, linkHref, x, y, retarget)
                    if (hit != null) return hit
                }
                return null
            }
            val childHit = when (node.name) {
                "svg", "symbol" -> {
                    val rect = viewportOverride ?: viewport(node, style, viewport)
                    if (rect.isEmpty) return@visit null
                    if (style["overflow"] != "visible") {
                        val clip = viewportClip(rect, style, viewport)
                        val pt = localPoint(nodeMatrix, x, y) ?: return@visit null
                        if (!clip.covers(pt[0], pt[1])) return@visit null
                    }
                    val box = viewBox(node, viewportOverride)
                    val inner = Matrix(nodeMatrix).apply {
                        preConcat(viewportMatrix(rect, box, viewportAspectRatio(node, viewportOverride)))
                        activeView(node, viewportOverride)?.transform?.let(::preConcat)
                    }
                    children(inner, innerViewport(rect, box, viewport))
                }
                "switch" -> switchChild(node)?.let {
                    hitTestTree(it, nodeMatrix, viewport, style, null, false, here(), linkHref, x, y, retarget)
                }
                "a", "g" -> children(nodeMatrix, viewport)
                "use" -> uri(node)?.let { target ->
                    val targetViewport = useViewport(node, style, target, viewport)
                    hitTestTree(target, nodeMatrix, viewport, style, targetViewport, true, here(), linkHref, x, y, true)
                }
                else -> null
            }
            if (childHit != null) return@visit childHit
            val events = style.pointerEvents()
            if (text != null) {
                val point = localPoint(nodeMatrix, x, y) ?: return@visit null
                val owner = textHitOwner(text, point[0], point[1]) ?: return@visit null
                if (owner === node) return@visit SvgHitResult.of(here(), linkHref)
                // Walk only the hit character's ancestors, never an unrelated sibling link.
                val links = (stylesFor(node).sourceDocument ?: document).nodeIndex.links
                val content = if (retarget) null else ArrayList<SvgNode>()
                var href: String? = null
                var child: SvgNode? = owner
                while (child != null && child !== node) {
                    if (child.name == "a" && href == null) href = nodeAttr(child, "href")?.takeIf(String::isNotEmpty)
                    content?.add(child)
                    child = links[child]?.parent
                }
                return@visit SvgHitResult.of(if (content == null) chain else content + here(), href ?: linkHref)
            }
            if (events == "none" || !hitsElement(node, style, viewport, nodeMatrix, shape, text, elementViewport, events, x, y)) {
                return@visit null
            }
            SvgHitResult.of(here(), linkHref)
        }
    }

    // One renderer answers one point query. Siblings without a transform share their parent's matrix.
    private var hitMatrix: Matrix? = null
    private var hitPoint: FloatArray? = null

    private fun localPoint(matrix: Matrix, x: Float, y: Float): FloatArray? {
        if (matrix === hitMatrix) return hitPoint
        val inverse = Matrix()
        if (!matrix.invert(inverse)) return null
        hitMatrix = matrix
        return floatArrayOf(x, y).also(inverse::mapPoints).also { hitPoint = it }
    }

    private fun RectF.covers(x: Float, y: Float) = !isEmpty && x >= left && x <= right && y >= top && y <= bottom

    private fun clipContains(clip: SvgClip, x: Float, y: Float, matrix: Matrix): Boolean {
        if (clip is SvgClip.Outline) return clip.path.contains(x, y, matrix)
        if (clip !is SvgClip.Coverage || !clip.bounds.covers(x, y)) return false
        // Bitmap-only glyphs have coverage but no vector outline. Sample just the queried pixel.
        val pixel = allocate(1, 1)
        try {
            val canvas = Canvas(pixel)
            canvas.translate(0.5f - x, 0.5f - y)
            clip.draw(canvas)
            val argb = IntArray(1)
            pixel.getPixels(argb, 0, 1, 0, 0, 1, 1)
            return Color.alpha(argb[0]) != 0
        } finally {
            pixel.recycle()
        }
    }

    private fun visitTextTargets(runs: List<SvgTextRun>, box: (SvgTextPointerBox) -> Unit, character: (SvgTextRun) -> Unit) {
        for (run in runs) {
            val cells = run.characterCells ?: continue
            cells.pointerBox?.include(cells, run.textClip)
        }
        for (run in runs) {
            val cells = run.characterCells ?: continue
            cells.pointerBox?.visit(cells, box)
            val events = run.style.pointerEvents()
            if (events != "bounding-box" && run.allowsPointer(events)) character(run)
        }
    }

    private fun textHitOwner(runs: List<SvgTextRun>, x: Float, y: Float): SvgNode? {
        var hit: SvgNode? = null
        visitTextTargets(runs, { box ->
            if (box.bounds.covers(x, y) && box.clip?.contains(x, y) != false) hit = box.owner
        }) { run ->
            if (run.containsCharacter(x, y)) hit = run.owner
        }
        return hit
    }

    private fun SvgTextRun.allowsPointer(events: String): Boolean {
        if (events == "none") return false
        if ((events.startsWith("visible") || events == "auto") && !style["visibility"].equals("visible", true)) return false
        return events !in paintedPointerEvents || !style["fill"].equals("none", true) || !style["stroke"].equals("none", true)
    }

    private fun hitTestOrder(node: SvgNode, style: SvgStyle): List<SvgNode> {
        if (node.children.size < 2 || !stylesFor(node).hasStackLevels) return node.children
        return node.children.mapNotNull { child ->
            if (child.name in nonDrawing) null
            else child to (stylesFor(child).resolve(child, style)["z-index"]?.toIntOrNull() ?: 0)
        }.sortedBy { it.second }.map { it.first }
    }

    // SVG 2 §15.6: `pointer-events` selects which painted or unpainted regions receive pointer input.
    private fun hitsElement(
        node: SvgNode, style: SvgStyle, viewport: SvgViewport, matrix: Matrix,
        shape: SvgGeometry?, text: List<SvgTextRun>?, elementViewport: RectF?, pointerEvents: String, x: Float, y: Float,
    ): Boolean {
        if (shape == null && text == null && node.name != "image" && node.name != "foreignObject" && pointerEvents != "bounding-box") return false
        val point = localPoint(matrix, x, y) ?: return false
        val px = point[0]
        val py = point[1]
        if (pointerEvents == "bounding-box") {
            return localBounds(node, style, viewport, shape, text, elementViewport)?.covers(px, py) == true
        }
        if ((pointerEvents == "auto" || pointerEvents.startsWith("visible")) && !style["visibility"].equals("visible", true)) return false
        if (node.name == "image") return imageRect(node, style, viewport)?.covers(px, py) == true
        if (node.name == "foreignObject") return elementViewport?.covers(px, py) == true
        if (shape == null || shape.isEmpty && shape.stroke == null) return false
        val painted = pointerEvents in paintedPointerEvents
        val testFill = pointerEvents != "stroke" && pointerEvents != "visiblestroke" && (!painted || !style["fill"].equals("none", true))
        if (testFill && (shape !is SvgCachedStaticShape || shape.mayContain(px, py))) {
            if (shape !is SvgCachedStaticShape) {
                val rule = fillType(style["fill-rule"])
                if (shape.path.fillType != rule) shape.path.fillType = rule
            }
            if (shape.path.contains(px, py, matrix)) return true
        }
        if (pointerEvents == "fill" || pointerEvents == "visiblefill" || painted && style["stroke"].equals("none", true)) return false
        val width = strokeWidth(style, viewport)
        if (width <= 0f) return false
        return withScratchPaint(antiAlias = false) { paint ->
            configureStrokeGeometry(paint, style, width)
            val unscaled = style["vector-effect"] == "non-scaling-stroke"
            val stroke = shape.stroke
            if (stroke != null && stroke.needsOutline(null)) {
                val outline = stroke.outline(paint, style["stroke-linejoin"], null, matrix, unscaled)
                budget.remaining -= outline.expansionCost
                require(budget.remaining >= 0) { "SVG stroke expansion exceeds limits" }
                if (unscaled) outline.path.contains(x, y) else outline.path.contains(px, py, matrix)
            } else if (unscaled) {
                val transformed = Path()
                shape.path.transform(matrix, transformed)
                transformed.strokeOutline(paint).contains(x, y)
            } else {
                val bounds = expandStrokeBounds(shape.boundsIn(null), style, viewport, includeUnpainted = true)
                (bounds == null || bounds.covers(px, py)) && shape.path.strokeOutline(paint).contains(px, py, matrix)
            }
        }
    }

    private fun measureElementInTree(
        node: SvgNode,
        target: SvgNode,
        matrix: Matrix,
        currentViewport: SvgViewport,
        inherited: SvgStyle?,
        viewportOverride: RectF? = null,
        useRoot: Boolean = false,
        template: SvgUseShadow? = null,
    ): SvgRect? {
        if (node.name in nonDrawing && viewportOverride == null) return null
        if (!passesFontConditions(node)) return null
        return visit(node, active, null) {
            val style = stylesFor(node).resolve(node, inherited, useRoot, template)
            if (style["display"] == "none") return@visit null
            if ((node.name == "svg" || node.name == "symbol") && viewBox(node, viewportOverride)?.isEmpty == true) return@visit null
            val elementViewport = if (node.name == "foreignObject") {
                foreignObjectRect(node, style, currentViewport) ?: return@visit null
            } else viewportOverride
            val isTarget = node === target
            val shape = if (isTarget) geometry(node, style, currentViewport) else null
            val textChild = !isTarget && target.inTextSubtree && node.name in textBlocks &&
                textAncestor(target, node) { it === node } != null
            val text = if ((isTarget || textChild) && node.name in textBlocks) text(node, style, currentViewport) else null
            val nodeMatrix = elementMatrix(node, style, matrix, currentViewport, shape, text, elementViewport)
            if (isTarget || textChild) {
                val mapped = if (textChild) {
                    textBounds(text.orEmpty(), toSpace = nodeMatrix, root = node, descendant = target)
                } else localBounds(node, style, currentViewport, shape, text, elementViewport, toSpace = nodeMatrix) ?: return@visit null
                if (mapped === noBounds) return@visit null
                if (!mapped.left.isFinite() || !mapped.top.isFinite() ||
                    !mapped.right.isFinite() || !mapped.bottom.isFinite()
                ) return@visit null
                return@visit SvgRect(mapped.left, mapped.top, mapped.width(), mapped.height())
            }
            when (node.name) {
                "svg", "symbol" -> {
                    val vp = viewportOverride ?: viewport(node, style, currentViewport)
                    if (vp.isEmpty) return@visit null
                    val box = viewBox(node, viewportOverride)
                    val innerMatrix = Matrix(nodeMatrix).apply {
                        preConcat(viewportMatrix(vp, box, viewportAspectRatio(node, viewportOverride)))
                        activeView(node, viewportOverride)?.transform?.let(::preConcat)
                    }
                    val innerVp = innerViewport(vp, box, currentViewport)
                    for (child in node.children) {
                        measureElementInTree(child, target, innerMatrix, innerVp, style)?.let { return@visit it }
                    }
                }
                "switch" -> {
                    switchChild(node)?.let {
                        return@visit measureElementInTree(it, target, nodeMatrix, currentViewport, style)
                    }
                }
                "a", "g" -> {
                    for (child in node.children) {
                        measureElementInTree(child, target, nodeMatrix, currentViewport, style, template = template)?.let { return@visit it }
                    }
                }
            }
            null
        }
    }

    private fun applyTransformReference(drawing: SvgDrawing, offset: SvgPoint): Boolean {
        val root = constrainedRootMatrix ?: run {
            val node = document.root
            viewportMatrix(rootViewportRect, viewBox(node, rootViewportRect), viewportAspectRatio(node, rootViewportRect))
                .apply { postConcat(rootRasterMatrix) }
                .also { constrainedRootMatrix = it }
        }
        // Use the root frame directly, including when the parent transform is singular.
        val localToDevice = Matrix(root).apply { preTranslate(offset.x, offset.y) }
        val deviceToRoot = drawing.deviceToRoot
        if (deviceToRoot != null) {
            val rootToDevice = Matrix()
            if (!deviceToRoot.invert(rootToDevice)) return false
            localToDevice.postConcat(rootToDevice)
        }
        drawing.canvas.setMatrix(localToDevice)
        return true
    }

    fun intrinsicViewport(): SvgViewport = svgIntrinsicViewport(
        definition(document.root), nodeAttr(document.root, "viewBox"), input, view, renderDpi,
    )

    fun documentRootViewport(viewport: SvgViewport): SvgViewport {
        val node = document.root
        val viewBox = nodeAttr(node, "viewBox")
        require(input != SvgInput.Readme || viewBox == null || readViewBox(viewBox) != null) { "Invalid SVG root viewBox" }
        val style = definition(node)
        val width = imageDimension(style, "width", viewport.width, viewport) ?: viewport.width
        val height = imageDimension(style, "height", viewport.height, viewport) ?: viewport.height
        return viewport.userCoordinates(width, height)
    }

    private fun stylesFor(node: SvgNode): SvgStyles = importedStyles?.get(node) ?: styles
    private fun definition(node: SvgNode): SvgStyle = stylesFor(node).resolve(node)

    private var plainInk: String? = null
    private var plainColor = 0
    private var plainDarkMode = false

    private fun styleColor(
        style: SvgStyle, property: String, value: String? = style[property], currentStyle: SvgStyle = style,
    ): Int? {
        val ink = value?.trim() ?: return null
        if (ink == plainInk && style.darkMode == plainDarkMode) return plainColor
        val contextual = ink.contains("currentColor", ignoreCase = true)
        val currentColor = if (property != "color" && contextual) {
            styleColor(currentStyle, "color") ?: Color.BLACK
        } else Color.BLACK
        val fallback = svgColor(ink, currentColor, darkMode = style.darkMode) ?: return null
        val suffix = svgIccSuffixStart(ink)
        if (suffix < 0) {
            // Inherited colors recur across a run. Contextual values and ICC profiles
            // depend on more than their spelling and the current color scheme.
            if (!contextual) {
                plainInk = ink
                plainColor = fallback
                plainDarkMode = style.darkMode
            }
            return fallback
        }
        val alternate = SvgIccColor.parse(ink, suffix) ?: return fallback
        val color = when (val profile = namedIccProfile(alternate.name, style.referenceOrigin(property)?.document)) {
            SvgSourceProfile.Srgb -> alternate.srgb()
            is SvgIccProfile -> profile.toSrgb(alternate.components, alternate.count)
            null -> null
        } ?: return fallback
        return (fallback and 0xff000000.toInt()) or (color and 0x00ffffff)
    }

    private fun namedIccProfile(name: String, origin: SvgDocument?): SvgSourceProfile? {
        if (name.equals("sRGB", ignoreCase = true)) return SvgSourceProfile.Srgb
        val owner = if (origin == null) styles else stylesFor(origin.root)
        val css = owner.cssIccProfile(name)
        if (css?.srgb == true) return SvgSourceProfile.Srgb
        return css?.let(::iccProfile) ?: owner.elementIccProfile(name)?.let(::iccProfile)
    }

    private fun iccProfile(profile: SvgColorProfile): SvgIccProfile? {
        val href = profile.href ?: return null
        if (profile in namedIccProfiles) return namedIccProfiles[profile]
        val source = stylesFor(profile.node).sourceDocument
        val transform = iccProfile(href, profile.intent, source, profile.node.xmlBase, profile.stylesheetUri)
        if (namedIccProfiles.size < SVG_MAX_ICC_PROFILES) namedIccProfiles[profile] = transform
        return transform
    }

    private fun iccProfile(
        href: String, intent: SvgIccIntent, source: SvgDocument?, xmlBase: SvgXmlBase?, baseUri: String?,
    ): SvgIccProfile? {
        val path = resourcePath(href, source, xmlBase, baseUri) ?: return null
        if (!canLoadResource(path, source)) return null
        val key = IccProfileKey(path, intent)
        if (key in iccProfiles) return iccProfiles[key]
        if (iccProfiles.size >= SVG_MAX_ICC_PROFILES) return null
        val profile = resource(path, svgIccMimeTypes)?.let { SvgIccProfile.parse(it.bytes, intent) }
        iccProfiles[key] = profile
        return profile
    }

    private fun rasterProfile(style: SvgStyle): SvgSourceProfile? {
        val value = style["color-profile"] ?: return null
        if (value.equals("auto", ignoreCase = true)) return null
        val origin = style.referenceOrigin("color-profile")
        val href = svgUrlHref(value) ?: return namedIccProfile(value, origin?.document)
        return iccProfile(href, SvgIccIntent.Relative, origin?.document, origin?.xmlBase, origin?.stylesheetUri)
    }

    private fun uri(node: SvgNode): SvgNode? {
        val href = nodeAttr(node, "href") ?: return null
        val use = node.name == "use"
        return resolveReference(href, stylesFor(node).sourceDocument, node.xmlBase, allowRoot = use, allowData = !use)
    }

    private fun paintServer(value: String?, style: SvgStyle, property: String): SvgNode? {
        val href = svgUrlHref(value) ?: return null
        return resolvePaintReference(href, style, property)?.takeUnless { it.inTextSubtree && it.name != "filter" }
    }

    private fun resolvePaintReference(href: String, style: SvgStyle, property: String?): SvgNode? {
        val origin = property?.let(style::referenceOrigin)
        // CSS fragment URLs identify local definitions even when a stylesheet has its own base.
        return resolveReference(href, origin?.document, origin?.xmlBase, baseUri = origin?.stylesheetUri, localFragment = true)
    }

    private fun resolveReference(
        href: String, source: SvgDocument?, xmlBase: SvgXmlBase? = null, allowRoot: Boolean = false,
        baseUri: String? = null, localFragment: Boolean = false, allowData: Boolean = true,
    ): SvgNode? = lookupReference(href, source, xmlBase, allowRoot, baseUri, localFragment, allowData) { owner, id ->
        if (id == null) owner.root else owner.ids[id]
    }

    private inline fun <T> lookupReference(
        href: String, source: SvgDocument?, xmlBase: SvgXmlBase?, allowRoot: Boolean = false,
        baseUri: String? = null, localFragment: Boolean = false, allowData: Boolean = true,
        lookup: (SvgDocument, String?) -> T?,
    ): T? {
        val fragment = href.indexOf('#')
        if ((fragment < 0 && !allowRoot) || href.isBlank()) return null
        val id = if (fragment >= 0) svgHref(href.substring(fragment)) ?: return null else null
        val owner = source ?: document
        if (fragment == 0 && (localFragment || xmlBase == null)) return lookup(owner, id)
        require(--budget.remaining >= 0) { "SVG reference work exceeds limits" }
        val path = if (fragment == 0) resolveBase(xmlBase, source) ?: return null
            else resourcePath(href, source, xmlBase, baseUri) ?: return null
        if (!allowData && path.startsWith("data:", ignoreCase = true)) return null
        if (source != null && path == importedDocuments[source]) return lookup(owner, id)
        if (!canLoadResource(path, source)) return null
        val payload = resource(path, svgDocumentMimeTypes)?.bytes ?: return null
        val target = resourceDocument(path, payload) ?: return null
        if (target !in importedDocuments) {
            val owners = importedStyles ?: HashMap<SvgNode, SvgStyles>().also { importedStyles = it }
            val externalStyles = SvgStyles(
                target.root, mediaViewport = mediaViewport, darkMode = darkMode, inheritedFonts = fonts,
                defaultFontFamily = defaultFontFamily, loadWebFont = ::loadWebFont,
                detachedSubtrees = target.detachedSubtrees, ownerDocument = target,
            )
            if (externalStyles.hasColorInterpolationDeclarations) hasExternalColorInterpolation = true
            externalStyles.registerExternal(target, owners)
            importedDocuments[target] = path
        }
        return lookup(target, id)
    }

    private fun resolveBase(xmlBase: SvgXmlBase?, source: SvgDocument?): String? {
        if (xmlBase == null) return source?.let { importedDocuments[it] }?.takeUnless { it.startsWith("data:", true) }
        if (xmlBase in resolvedBases) return resolvedBases[xmlBase]
        val parent = resolveBase(xmlBase.parent, source)
        return resolveSvgResourceUri(xmlBase.value, parent).also { resolvedBases[xmlBase] = it }
    }

    private fun resourcePath(href: String, source: SvgDocument?, xmlBase: SvgXmlBase?, baseUri: String? = null): String? {
        if (href.startsWith("data:", ignoreCase = true)) return href.substringBefore('#')
        return resolveSvgResourceUri(href, baseUri ?: resolveBase(xmlBase, source))
    }

    private fun canLoadResource(path: String, source: SvgDocument?): Boolean {
        if (input == SvgInput.Readme) return false
        return path.startsWith("data:", ignoreCase = true) || imageResolver != null &&
            (source == null || importedDocuments[source]?.startsWith("data:", true) == false)
    }

    private fun resource(path: String, acceptedTypes: Set<String>): SvgImageResource? {
        val cache = budget.resources
        if (path in cache) return cache[path]?.takeIf { it.mediaType in acceptedTypes }
        if (cache.size >= SVG_MAX_RESOURCE_LOADS || budget.remainingResourceBytes <= 0) return null
        val resource = if (path.startsWith("data:", ignoreCase = true)) {
            val comma = path.indexOf(',')
            if (comma < 0) null else {
                val prefix = path.substring(5, comma)
                val mime = prefix.substringBefore(';').lowercase()
                if (mime !in acceptedTypes) return null
                dataResource(path, comma, prefix, mime)
            }
        } else imageResolver?.resolve(path)?.let {
            val mime = it.mediaType.trim().lowercase()
            if (mime == it.mediaType) it else SvgImageResource(mime, it.bytes)
        }
        val accepted = resource?.takeIf {
            it.mediaType in svgResourceMimeTypes && it.bytes.isNotEmpty() && it.bytes.size <= budget.remainingResourceBytes
        }
        if (accepted != null) budget.remainingResourceBytes -= accepted.bytes.size
        cache[path] = accepted
        return accepted?.takeIf { it.mediaType in acceptedTypes }
    }

    private fun dataResource(path: String, comma: Int, prefix: String, mime: String): SvgImageResource? {
        if (path.length > budget.remainingResourceBytes.toLong() * 4 + comma + 1) return null
        val payload = try {
            decodeSvgData(path.substring(comma + 1), base64 = prefix.endsWith(";base64", ignoreCase = true))
        } catch (_: IllegalArgumentException) {
            return null
        }
        return SvgImageResource(mime, payload)
    }

    private fun resourceDocument(path: String, payload: ByteArray): SvgDocument? {
        val cache = budget.resourceDocuments
        if (path in cache) return cache[path]
        val imported = try {
            val xml = svgXmlBytes(payload, budget.remainingSvgXmlBytes) { bytes ->
                require(bytes <= budget.remainingSvgXmlBytes) { "SVG resource XML exceeds limits" }
                budget.remainingSvgXmlBytes -= bytes
            }
            val expandedLimit = minOf(maxBytes.toLong(), xml.size.toLong() + budget.remainingSvgXmlBytes).toInt()
            parseSvg(xml, SvgInput.Default, expandedLimit, chargeExpandedBytes = { expandedBytes ->
                val extra = (expandedBytes - xml.size).coerceAtLeast(0)
                require(extra <= budget.remainingSvgXmlBytes) { "SVG resource XML exceeds limits" }
                budget.remainingSvgXmlBytes -= extra
            })
        } catch (_: IllegalArgumentException) {
            null
        }
        cache[path] = imported
        return imported
    }

    private inline fun <T> visit(node: SvgNode, nodes: MutableSet<SvgNode>, cycle: T, block: () -> T): T {
        require(--budget.remaining >= 0 && nodes.size < SVG_MAX_REFERENCE_DEPTH) { "SVG expansion exceeds limits" }
        if (!nodes.add(node)) return cycle
        return try {
            block()
        } finally {
            nodes.remove(node)
        }
    }

    private fun draw(
        node: SvgNode, drawing: SvgDrawing, inherited: SvgStyle?, viewportOverride: RectF? = null, useRoot: Boolean = false,
        resolved: SvgStyle? = null, glyphInstance: Boolean = false, template: SvgUseShadow? = null,
        hasCanvasBackground: Boolean = false,
    ) {
        if (!glyphInstance && node.name in nonDrawing && viewportOverride == null) return
        if (!passesFontConditions(node)) return
        visit(node, active, Unit) {
            val style = resolved ?: stylesFor(node).resolve(node, inherited, useRoot, template)
            val alpha = opacity(style["opacity"])
            val blend = svgBlendMode(style["mix-blend-mode"])
            // SVG 2 §3.10: a fragment blends on a transparent backdrop. Only a root
            // bitmap without a painted CSS canvas background already provides one.
            val isolate = style["isolation"].equals("isolate", ignoreCase = true) ||
                node.name == "svg" && (drawing.target == null || node !== document.root || hasCanvasBackground) &&
                    stylesFor(node).hasBlendModes
            if (style["display"] == "none" || alpha == 0f) return@visit
            if ((node.name == "svg" || node.name == "symbol") && viewBox(node, viewportOverride)?.isEmpty == true) return@visit
            val elementViewport = if (node.name == "foreignObject") {
                foreignObjectRect(node, style, drawing.viewport) ?: return@visit
            } else viewportOverride
            val canvas = drawing.canvas
            val markers = style.hasMarkers
            val shape = geometry(node, style, drawing.viewport, markers)
            val text = if (node.name in textBlocks) text(node, style, drawing.viewport) else null
            val hasAnyTransform = hasTransform(node, style)
            val transformRef = if (hasAnyTransform) {
                (style["transform"] ?: nodeAttr(node, "transform"))?.takeIf(::isSvgTransformReference)
            } else null
            val nodeMatrix = if (hasAnyTransform && transformRef == null) {
                drawingTransform(node, style, drawing.viewport) { stroked ->
                    transformBox(node, style, drawing.viewport, shape, text, elementViewport, stroked)
                }
            } else null
            val needsSave = transformRef != null || nodeMatrix != null
            val savedCount = if (needsSave) canvas.save() else -1
            try {
                if (transformRef != null) {
                    if (!applyTransformReference(drawing, svgTransformReference(transformRef))) return@visit
                    useTranslation(null, node, style, drawing.viewport)?.let(canvas::concat)
                } else if (nodeMatrix != null) {
                    canvas.concat(nodeMatrix)
                }
                val hasEffectsOrClip = style.hasEffectsOrClip
                if (shape != null && !hasEffectsOrClip && alpha == 1f && blend == null && !isolate) {
                    // No group operation is needed. Keep the ordinary paint order,
                    // marker context and linear-light paint compositing in drawContent.
                    drawContent(node, style, drawing, shape, text, elementViewport)
                    return@visit
                }
                val clipValue = if (hasEffectsOrClip) style["clip-path"] else null
                val clip = if (clipValue != null && clipValue != "none") {
                    paintServer(clipValue, style, "clip-path")?.takeIf { it.name == "clipPath" }
                } else null
                val maskDefinition = if (hasEffectsOrClip) svgMaskLayers(style) else null
                val maskBorder = if (hasEffectsOrClip) svgMaskBorder(style) else null
                val filterDeclaration = if (hasEffectsOrClip) style["filter"] else null
                val filterNode = if (filterDeclaration != null && filterDeclaration != "none") {
                    cssFilters(filterDeclaration, style, drawing.viewport)
                } else null
                // Filter Effects 1 §3: any filter declaration other than none creates an isolated stacking context.
                val hasNoOpFilterIsolation = filterNode != null && filterNode.isEmpty() && !filterDeclaration.equals("none", ignoreCase = true)
                val activeFilterNodes = filterNode?.takeIf { it.isNotEmpty() }
                val bounds = if (clip?.get("clipPathUnits") == "objectBoundingBox" || maskDefinition != null || maskBorder != null || activeFilterNodes != null) {
                    localBounds(node, style, drawing.viewport, shape, text, elementViewport)
                } else null
                val mask = if ((maskDefinition != null || maskBorder != null) && bounds != null) {
                    resolveMask(maskDefinition.orEmpty(), maskBorder, style, bounds, drawing.viewport, canvas) {
                        localBounds(node, style, drawing.viewport, shape, text, elementViewport, strokeBox = true) ?: bounds
                    }
                } else null
                val filter = if (activeFilterNodes != null && bounds != null) {
                    filterStages(activeFilterNodes, style, bounds, drawing.viewport) {
                        localBounds(node, style, drawing.viewport, shape, text, elementViewport, painted = true, includeEffects = false)
                            ?: RectF(drawing.canvas.clipBounds).apply { union(bounds) }
                    }
                } else null
                val clipGeometry = resolveClip(clipValue, clip, style, drawing.viewport) { stroked ->
                    if (!stroked && bounds != null) bounds
                    else localBounds(node, style, drawing.viewport, shape, text, elementViewport, strokeBox = stroked)
                }
                val trackChildren = shape == null && text == null && (node.children.isNotEmpty() || node.name == "use")
                val hasEffects = mask != null || filter != null
                val isolateEffective = isolate || hasNoOpFilterIsolation
                val grouped = alpha < 1f || blend != null || isolateEffective || maskBorder != null && mask == null
                val linear = style.isLinearColorInterpolation &&
                    (node.name == "image" || grouped || hasEffects || clipGeometry is SvgClip.Coverage)
                if (drawing.target != null && (linear || trackColorLayers && (grouped || clipGeometry is SvgClip.Coverage))) {
                    val region = filter?.last()?.region ?: mask?.region ?: localBounds(
                        node, style, drawing.viewport, shape, text, elementViewport, painted = true, includeEffects = false,
                    )
                    drawTrackedLayer(drawing, alpha, blend, region, linear = linear) { target ->
                        fun content() {
                            if (hasEffects && bounds != null) drawEffects(target, style, bounds, mask, filter) {
                                drawContent(node, style, it, shape, text, elementViewport)
                            } else drawContent(node, style, target, shape, text, elementViewport)
                        }
                        if (clipGeometry is SvgClip.Coverage) {
                            content()
                            chargePixels(target.canvas.width, target.canvas.height)
                            val clipLayer = target.canvas.saveLayer(null, intersectPaint)
                            try {
                                clipGeometry.draw(target.canvas)
                            } finally {
                                target.canvas.restoreToCount(clipLayer)
                            }
                        } else withClip(target.canvas, clipGeometry, ::content)
                    }
                    return@visit
                }
                withDrawingClip(drawing, clipGeometry, trackChildren, blend) { clippedDrawing, blendInContent ->
                    val blend = blendInContent
                    val canvas = clippedDrawing.canvas
                    // A shape with a single paint and no effects can apply opacity directly to that paint.
                    val singlePaint = alpha < 1f && shape != null && !markers && mask == null && filter == null &&
                        blend == null && !isolateEffective && (style["fill"] == "none" || style["stroke"] == "none")
                    if (clippedDrawing.background != null && shape == null && text == null && mask == null && filter == null &&
                        (alpha < 1f || blend != null || isolateEffective)
                    ) {
                        drawTrackedLayer(clippedDrawing, alpha, blend, localBounds(node, style, drawing.viewport, shape, text, elementViewport, painted = true)) { target ->
                            drawContent(node, style, target, shape, text, elementViewport)
                        }
                        return@withDrawingClip
                    }
                    val runEffects = (mask != null || filter != null) && bounds != null
                    val layer = if (!runEffects && (blend != null || isolateEffective || alpha < 1f && !singlePaint || maskBorder != null && mask == null)) {
                        val region = localBounds(node, style, drawing.viewport, shape, text, elementViewport, painted = true)
                        saveOpacityLayer(canvas, alpha, region, blend)
                    } else null
                    try {
                        if (runEffects) {
                            drawEffects(
                                drawing = clippedDrawing,
                                style = style,
                                bounds = bounds,
                                mask = mask,
                                filter = filter,
                                alpha = alpha,
                                blend = blend,
                                paintedBounds = {
                                    localBounds(node, style, drawing.viewport, shape, text, elementViewport, painted = true, includeEffects = false)
                                },
                            ) { target ->
                                drawContent(node, style, target, shape, text, elementViewport)
                            }
                        } else {
                            drawContent(node, style, clippedDrawing, shape, text, elementViewport, if (singlePaint) alpha else 1f)
                        }
                    } finally {
                        if (layer != null) canvas.restoreToCount(layer)
                    }
                }
            } finally {
                if (needsSave) canvas.restoreToCount(savedCount)
            }
        }
    }

    private inline fun drawTrackedLayer(
        drawing: SvgDrawing,
        alpha: Float,
        blend: BlendMode?,
        bounds: RectF?,
        compositeClip: Path? = null,
        linear: Boolean = false,
        draw: (SvgDrawing) -> Unit,
    ) {
        val matrix = Matrix()
        val clip = deviceLayerBounds(drawing.canvas, matrix, bounds)
        if (clip.isEmpty) return
        val bitmap = allocate(clip.width().toInt(), clip.height().toInt())
        try {
            val canvas = Canvas(bitmap)
            canvas.translate(-clip.left, -clip.top)
            canvas.concat(matrix)
            val deviceToRoot = Matrix().apply {
                setTranslate(clip.left, clip.top)
                drawing.deviceToRoot?.let(::postConcat)
            }
            val background = bitmap.takeIf { drawing.background != null }
            draw(SvgDrawing(canvas, drawing.viewport, deviceToRoot, background,
                backgroundUnderlay = drawing.takeIf { background != null }, target = bitmap,
                collectLinks = drawing.collectLinks))
            if (linear) {
                val target = checkNotNull(drawing.target)
                val width = bitmap.width
                val height = bitmap.height
                val stripHeight = minOf(64, height)
                val sourceStrip = IntArray(width * stripHeight)
                val backdropStrip = IntArray(width * stripHeight)
                val left = clip.left.toInt()
                val top = clip.top.toInt()
                chargePixels(width, height)
                var y = 0
                while (y < height) {
                    val rows = minOf(stripHeight, height - y)
                    bitmap.getPixels(sourceStrip, 0, width, 0, y, width, rows)
                    target.getPixels(backdropStrip, 0, width, left, top + y, width, rows)
                    compositeLinearRgb(sourceStrip, backdropStrip, alpha, blend, width * rows)
                    bitmap.setPixels(sourceStrip, 0, width, 0, y, width, rows)
                    y += rows
                }
            }
            drawing.canvas.saved {
                if (compositeClip != null && !drawing.canvas.clipPath(compositeClip)) return@saved
                drawing.canvas.setMatrix(null)
                if (linear) {
                    drawing.canvas.drawBitmap(bitmap, clip.left, clip.top, replacePaint)
                } else {
                    val paint = Paint().apply {
                        this.alpha = (alpha * 255).roundToInt()
                        blendMode = blend
                    }
                    try {
                        drawing.canvas.drawBitmap(bitmap, clip.left, clip.top, paint)
                    } finally {
                        paint.close()
                    }
                }
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun drawContent(
        node: SvgNode,
        style: SvgStyle,
        drawing: SvgDrawing,
        shape: SvgGeometry?,
        text: List<SvgTextRun>?,
        viewportOverride: RectF?,
        shapeOpacity: Float = 1f,
        backgroundEstablished: Boolean = false,
    ) {
        if (!backgroundEstablished && shape == null && text == null && (node !== document.root || drawing.background == null)) {
            val value = style["enable-background"]
            if (value != null && value != "accumulate") {
                val coordinates = svgBackgroundCoordinates(value)
                if (coordinates != null) {
                    val matrix = Matrix()
                    val region = deviceLayerBounds(drawing.canvas, matrix, null)
                    if (region.isEmpty) return
                    val bitmap = allocate(region.width().toInt(), region.height().toInt())
                    try {
                        val canvas = Canvas(bitmap)
                        canvas.translate(-region.left, -region.top)
                        canvas.concat(matrix)
                        val deviceToRoot = Matrix().apply {
                            setTranslate(region.left, region.top)
                            drawing.deviceToRoot?.let(::postConcat)
                        }
                        val capture = coordinates.takeIf { it.isNotEmpty() }?.let {
                            Path().apply {
                                addRect(it[0], it[1], it[0] + it[2], it[1] + it[3], Path.Direction.CW)
                                transform(Matrix().also(canvas::getMatrix))
                            }
                        }
                        val target = SvgDrawing(canvas, drawing.viewport, deviceToRoot, bitmap, capture, collectLinks = drawing.collectLinks)
                        drawContent(node, style, target, shape, text, viewportOverride, shapeOpacity, backgroundEstablished = true)
                        drawing.canvas.saved {
                            drawing.canvas.setMatrix(null)
                            drawing.canvas.drawBitmap(bitmap, region.left, region.top, bitmapPaint)
                        }
                    } finally {
                        bitmap.recycle()
                    }
                    return
                }
            }
        }
        val visible = style["visibility"] != "hidden" && style["visibility"] != "collapse"
        when {
            shape != null -> if (visible) {
                paintPath(drawing, shape.path, style, initialBounds = null, elementOpacity = shapeOpacity, shape = shape)
            }
            text != null -> {
                if (drawing.collectLinks && hasRootRasterInverse) recordTextLinks(node, text, drawing)
                drawText(drawing, text)
            }
            else -> when (node.name) {
                "svg", "symbol" -> {
                    val viewport = viewportOverride ?: viewport(node, style, drawing.viewport)
                    if (viewport.isEmpty) return
                    val box = viewBox(node, viewportOverride)
                    drawing.canvas.saved {
                        if (style["overflow"] != "visible") drawing.canvas.clipRect(viewportClip(viewport, style, drawing.viewport))
                        if (visible && node.name == "svg") drawViewportFill(drawing.canvas, viewport, style)
                        val aspect = viewportAspectRatio(node, viewportOverride)
                        if (box != null && aspect?.align == SvgViewportAlignment.None && imageDepth > 0) {
                            mapImageViewport(drawing.canvas, viewport, box)
                        } else drawing.canvas.concat(viewportMatrix(viewport, box, aspect))
                        activeView(node, viewportOverride)?.transform?.let(drawing.canvas::concat)
                        val inner = SvgDrawing(drawing.canvas, innerViewport(viewport, box, drawing.viewport), drawing.deviceToRoot,
                            drawing.background, drawing.backgroundBounds, drawing.backgroundUnderlay, drawing.target,
                            collectLinks = drawing.collectLinks)
                        drawChildren(node, style, inner)
                    }
                }
                "use" -> {
                    val target = uri(node) ?: return
                    val viewport = useViewport(node, style, target, drawing.viewport)
                    withContextPaint(style, drawing, { childBounds(target, style, drawing.viewport, viewport, useRoot = true) ?: noBounds }) {
                        draw(target, drawing, style, viewport, useRoot = true)
                    }
                }
                "image" -> if (visible) drawImage(node, style, drawing)
                "foreignObject" -> drawForeignObject(node, style, drawing, requireNotNull(viewportOverride))
                "switch" -> switchChild(node)?.let { draw(it, drawing, style) }
                "a" -> {
                    recordLinkRegion(node, style, drawing, visible)
                    drawChildren(node, style, drawing)
                }
                "g", "marker", "pattern", "mask", "glyph", "missing-glyph" -> drawChildren(node, style, drawing)
            }
        }
    }

    private inline fun textAncestor(owner: SvgNode?, root: SvgNode, matches: (SvgNode) -> Boolean): SvgNode? {
        var current = owner
        val links = (stylesFor(root).sourceDocument ?: document).nodeIndex.links
        while (current != null) {
            if (matches(current)) return current
            if (current === root) break
            current = links[current]?.parent
        }
        return null
    }

    private fun recordTextLinks(node: SvgNode, runs: List<SvgTextRun>, drawing: SvgDrawing) {
        if (runs.none { it.owner != null && it.owner !== node }) return
        var toLayout: Matrix? = null
        fun record(owner: SvgNode?, box: SvgTextPointerBox?, run: SvgTextRun?) {
            if (owner == null || owner === node) return
            val link = textAncestor(owner, node) { it.name == "a" } ?: return
            val href = nodeAttr(link, "href")?.takeIf(String::isNotEmpty) ?: return
            val matrix = toLayout ?: drawing.toRoot().apply { postConcat(rootRasterInverse) }.also { toLayout = it }
            if (box != null) box.linkBounds(matrix)?.let { addLinkBounds(link, href, it) }
            else run?.characterCells?.linkBounds(matrix, run.textClip) { addLinkBounds(link, href, it) }
        }
        visitTextTargets(runs, { record(it.owner, it, null) }, { record(it.owner, null, it) })
    }

    private fun SvgTextPointerBox.linkBounds(toSpace: Matrix?): RectF? {
        val result = RectF(bounds)
        if (clip?.intersect(result) == false) return null
        toSpace?.mapRect(result)
        return result
    }

    private fun recordLinkRegion(node: SvgNode, style: SvgStyle, drawing: SvgDrawing, visible: Boolean) {
        if (!drawing.collectLinks || !hasRootRasterInverse) return
        val href = nodeAttr(node, "href")?.takeIf(String::isNotEmpty) ?: return
        val pointerEvents = style.pointerEvents()
        if (pointerEvents == "none") return
        val requiresVisible = pointerEvents == "auto" || pointerEvents.startsWith("visible")
        if (requiresVisible && !visible) return
        val toLayout = drawing.toRoot().apply { postConcat(rootRasterInverse) }
        val bounds = localBounds(node, style, drawing.viewport, toSpace = toLayout.takeUnless { it.isIdentity }, clipText = true) ?: return
        addLinkBounds(node, href, bounds)
    }

    private fun addLinkBounds(node: SvgNode, href: String, mapped: RectF) {
        if (mapped.isEmpty || !mapped.left.isFinite() || !mapped.top.isFinite() ||
            !mapped.right.isFinite() || !mapped.bottom.isFinite()
        ) return
        val baseUri = resolveBase(node.xmlBase, stylesFor(node).sourceDocument)
        val regions = linkRegions ?: ArrayList<SvgLinkRegion>().also { linkRegions = it }
        if (regions.size < SVG_MAX_WORK) {
            regions.add(
                SvgLinkRegion(
                    href = href,
                    bounds = SvgRect(mapped.left, mapped.top, mapped.width(), mapped.height()),
                    baseUri = baseUri,
                ),
            )
        }
    }

    private fun drawChildren(node: SvgNode, style: SvgStyle, drawing: SvgDrawing, template: SvgUseShadow? = null) {
        if (frame != null && node === document.root && style.parent == null && style.useShadow == null && template == null &&
            drawing.target == null && drawing.canvas.supportsDisplayLists && !styles.hasStackLevels &&
            !style.hasEffectsOrClip && !style.hasActiveMotionPath() && !isAnimatedNode(node, style) &&
            (document.smilPlan.isAnimated || styles.hasCssAnimations)
        ) {
            drawAnimatedChildren(frame, node.children, style, drawing)
            return
        }
        if (node.children.size < 2 || !stylesFor(node).hasStackLevels) {
            for (child in node.children) draw(child, drawing, style, template = template)
            return
        }
        // Stable sibling order for equal stack levels. Selector matching keeps document order.
        val children = node.children.mapNotNull { child ->
            if (child.name in nonDrawing || !passesFontConditions(child)) null
            else child to stylesFor(child).resolve(child, style, template = template)
        }.sortedBy { (_, childStyle) -> childStyle["z-index"]?.toIntOrNull() ?: 0 }
        for ((child, childStyle) in children) draw(child, drawing, style, resolved = childStyle)
    }

    private fun isAnimatedNode(node: SvgNode, style: SvgStyle): Boolean =
        node in document.animationTargets || styles.hasCssAnimations &&
            style["animation-name"]?.let { !it.equals("none", ignoreCase = true) } == true

    // Only self-contained solid geometry is independent of referenced resources, links and other frames.
    private fun isStaticGeometry(node: SvgNode, parent: SvgStyle): Boolean {
        if (node.name !in cacheableGeometry || node in document.animationTargets ||
            node["requiredFonts"] != null || node["systemLanguage"] != null
        ) return false
        val style = styles.resolve(node, parent)
        if (isAnimatedNode(node, style) || style.hasMarkers || style.hasEffectsOrClip || style.hasActiveMotionPath() ||
            style["mix-blend-mode"] != "normal" || style["enable-background"] != "accumulate" ||
            svgPaintUrl(style["fill"]) != null || svgPaintUrl(style["stroke"]) != null
        ) return false
        return node.name != "g" || node.children.all { isStaticGeometry(it, style) }
    }

    private fun replayStaticRun(list: SvgDisplayList, canvas: Canvas, transform: RecordedTransform?): Boolean {
        // drawInto keeps the exact target clip live. Only undo a CTM actually baked into the run.
        if (transform == null) return list.replayInViewport(canvas)
        var replayed = false
        canvas.saved {
            canvas.setMatrix(null)
            replayed = list.replayInViewport(canvas)
        }
        return replayed
    }

    // Record complete adjacent runs in output coordinates; keep the live root clip and sibling order on replay.
    private fun drawAnimatedChildren(frame: SvgStaticFrame, children: List<SvgNode>, parent: SvgStyle, drawing: SvgDrawing) {
        val canvas = drawing.canvas
        var transform: Matrix? = null
        var recordedTransform: RecordedTransform? = null
        var index = 0
        var runs = 0
        while (index < children.size) {
            val first = children[index]
            if (runs >= 3 || first.name !in cacheableGeometry || first in document.animationTargets) {
                draw(first, drawing, parent)
                index++
                continue
            }
            val matrix = transform ?: Matrix().also {
                canvas.getMatrix(it)
                transform = it
                if (!it.isIdentity) recordedTransform = RecordedTransform(it)
            }
            val cached = frame.cache.tryReplayRun(frame, first, recordedTransform, budget.remaining, budget.remainingPixels) {
                replayStaticRun(it, canvas, recordedTransform)
            }
            if (cached != null) {
                budget.remaining -= cached.work
                budget.remainingPixels -= cached.layerPixels
                index = cached.nextChild
                runs++
                continue
            }
            var end = index
            while (end < children.size && isStaticGeometry(children[end], parent)) end++
            if (end == index || end == index + 1 && first.name != "g" && first.name != "path") {
                draw(first, drawing, parent)
                index++
                continue
            }
            val work = budget.remaining
            val pixels = budget.remainingPixels
            val key = frame.key(first, recordedTransform)
            val start = index
            val limit = end
            val recorded = recordSvgDisplayList(frame.canvas, frame.width, frame.height) { target ->
                target.concat(matrix)
                val layer = SvgDrawing(target, drawing.viewport)
                for (i in start until limit) draw(children[i], layer, parent)
            }
            var replayed = false
            if (recorded != null) {
                try {
                    replayed = replayStaticRun(recorded, canvas, recordedTransform)
                    if (replayed) {
                        frame.cache.put(CachedDisplayList(key, recorded, emptyList(), end,
                            work - budget.remaining, pixels - budget.remainingPixels))
                    }
                } finally {
                    if (!replayed) recorded.dispose()
                }
            }
            if (!replayed) for (i in index until end) draw(children[i], drawing, parent)
            index = end
            runs++
        }
    }

    private fun switchChild(node: SvgNode): SvgNode? =
        node.children.firstOrNull { it.name !in nonDrawing && passesFontConditions(it) }

    private fun trackTextRuns(runs: List<SvgTextRun>): List<SvgTextRun> {
        if (runs.isNotEmpty()) {
            (openTextRuns ?: ArrayList<SvgTextRun>().also { openTextRuns = it }).addAll(runs)
        }
        return runs
    }

    private fun text(node: SvgNode, style: SvgStyle, viewport: SvgViewport, forClip: Boolean = false): List<SvgTextRun> =
        trackTextRuns(svgText(node, style, viewport, stylesFor(node), fontTarget = ::textFontTarget, textForId = ::referencedText, forClip = forClip) { reference ->
            uri(reference)?.let { target ->
                val targetStyle = definition(target)
                svgShape(target, viewport, value = targetStyle::get, smilSample = smilSample)?.let { geometry ->
                    val path = geometry.path
                    drawingTransform(target, targetStyle, viewport) { stroked ->
                        if (stroked) strokeReferenceBounds(geometry, targetStyle, viewport, budget) else path.svgBounds()
                    }?.let(path::transform)
                    SvgTextPath(path, targetStyle.authorPathLength(), geometry.singleClosedSubpath)
                }
            }
        })

    private fun passesFontConditions(node: SvgNode): Boolean = when {
        !node.hasConditions -> true
        node["requiredFonts"] == null -> node.passesRenderingConditions(fonts)
        else -> stylesFor(node).passesFontConditions(node, ::textFontTarget)
    }

    private fun loadWebFont(source: SvgFontSource, stylesheetUri: String?, weight: Int, italic: Boolean): SvgResolvedFont? {
        val origin = source.origin
        val owner = origin?.let { stylesFor(it).sourceDocument }
        val path = resourcePath(source.href, owner, origin?.xmlBase, stylesheetUri) ?: return null
        if (!canLoadResource(path, owner)) return null
        val cache = budget.webFontBytes
        if (path !in cache) {
            val bytes = resource(path, svgWebFontMimeTypes)?.bytes ?: return null
            cache[path] = svgWebFontBytes(bytes, budget.remainingWebFontBytes) { budget.remainingWebFontBytes -= it }
        }
        val decoded = cache[path] ?: return null
        if (decoded.nativeSize > budget.remainingNativeWebFontBytes) return null
        budget.remainingNativeWebFontBytes -= decoded.nativeSize
        return svgLoadFont(decoded.bytes, weight, italic)
    }

    private fun textFontTarget(href: String, origin: SvgNode, stylesheetUri: String?): SvgFontTarget? {
        val target = resolveReference(href, stylesFor(origin).sourceDocument, origin.xmlBase,
            allowRoot = true, baseUri = stylesheetUri, localFragment = origin.name == "svg") ?: return null
        return SvgFontTarget(target, stylesFor(target))
    }

    private fun referencedText(reference: SvgNode): String? {
        val href = reference["href"] ?: return null
        return lookupReference(href, stylesFor(reference).sourceDocument, reference.xmlBase) { owner, id ->
            id?.let(owner::textById)
        }
    }

    // Only read-only consumers share cached paths. References and clips transform their paths in place.
    private fun geometry(node: SvgNode, style: SvgStyle, viewport: SvgViewport, markers: Boolean = false): SvgGeometry? =
        svgShape(node, viewport, markers, style::get, fillType(style["fill-rule"]),
            (stylesFor(node).sourceDocument ?: document).staticPathCache, smilSample)

    // An element's local transform reference box is independent of its ancestors'
    // transforms. The final bounds are not: evaluate geometry in the requested space.
    private data class TransformBoxKey(
        val node: SvgNode, val shadow: SvgUseShadow?, val viewport: SvgViewport, val stroke: Boolean,
    )

    private val transformBoxes by lazy { HashMap<TransformBoxKey, RectF?>() }

    private fun transformBox(
        node: SvgNode, style: SvgStyle, viewport: SvgViewport, shape: SvgGeometry?, text: List<SvgTextRun>?,
        override: RectF?, stroke: Boolean,
    ): RectF? {
        if (node.name == "foreignObject" && override != null) return override
        if (shape != null || text != null || node.children.isEmpty() && node.name != "use") {
            return localBounds(node, style, viewport, shape, text, override, strokeBox = stroke)
        }
        // Per renderer (one sample). The host chain distinguishes inherited styles
        // and viewport overrides of separate <use> instances of the same definition.
        val key = TransformBoxKey(node, style.useShadow, viewport, stroke)
        if (key in transformBoxes) return transformBoxes[key]
        return localBounds(node, style, viewport, shape, text, override, strokeBox = stroke).also {
            transformBoxes[key] = it
        }
    }

    private fun localBounds(
        node: SvgNode,
        style: SvgStyle,
        viewport: SvgViewport,
        shape: SvgGeometry? = geometry(node, style, viewport),
        text: List<SvgTextRun>? = if (node.name in textBlocks) text(node, style, viewport) else null,
        viewportOverride: RectF? = null,
        painted: Boolean = false,
        includeEffects: Boolean = true,
        strokeBox: Boolean = false,
        toSpace: Matrix? = null,
        clipText: Boolean = false,
    ): RectF? {
        val elementViewport = if (node.name == "svg" || node.name == "symbol") viewportOverride ?: viewport(node, style, viewport) else null
        val box = if (elementViewport != null) viewBox(node, viewportOverride) else null
        if (elementViewport?.isEmpty == true || box?.isEmpty == true) return noBounds
        if (painted && includeEffects) {
            val filter = filterList(style, viewport)
            val mask = svgMaskLayers(style)
            val maskBorder = svgMaskBorder(style)
            if (filter != null || mask != null || maskBorder != null) {
                val bounds = localBounds(node, style, viewport, shape, text, viewportOverride) ?: return null
                if (filter != null) {
                    val stages = filterStages(filter, style, bounds, viewport) {
                        localBounds(node, style, viewport, shape, text, viewportOverride, painted = true, includeEffects = false)
                            ?: return null
                    }
                    if (stages != null) return stages.last().region
                }
                if (mask != null || maskBorder != null) {
                    if (mask?.any { it.clip == "no-clip" } == true) return null
                    resolveMask(mask.orEmpty(), maskBorder, style, bounds, viewport, null) {
                        localBounds(node, style, viewport, shape, text, viewportOverride, strokeBox = true) ?: bounds
                    }?.region?.let { return it }
                }
            }
        }
        if (shape != null) {
            if (shape.isEmpty) return noBounds
            if (strokeBox) return strokeReferenceBounds(shape, style, viewport, budget, toSpace)
            if (painted && markerProperties.any { paintServer(style[it], style, it)?.name == "marker" }) return null
            val bounds = shape.boundsIn(toSpace)
            return if (painted) expandStrokeBounds(bounds, style, viewport) else bounds
        }
        if (text != null) {
            if (text.isEmpty()) return noBounds
            return if (painted) paintedTextBounds(text, viewport)
            else textBounds(text, if (strokeBox) viewport else null, toSpace, clipText = clipText)
        }
        if (node.name == "image") {
            val rect = imageRect(node, style, viewport) ?: return noBounds
            if (!painted) {
                toSpace?.mapRect(rect)
                return rect
            }
            return if (style["overflow"] == "visible") null else viewportClip(rect, style, viewport).takeUnless(RectF::isEmpty) ?: noBounds
        }
        if (node.name == "foreignObject") {
            val rect = viewportOverride ?: foreignObjectRect(node, style, viewport) ?: return noBounds
            // The object bounding box is the positioning rectangle, even if descendants overflow it.
            if (!painted) {
                toSpace?.mapRect(rect)
                return rect
            }
            return if (style["overflow"] == "visible") null else viewportClip(rect, style, viewport).takeUnless(RectF::isEmpty) ?: noBounds
        }
        if (node.name == "use") {
            val target = uri(node) ?: return noBounds
            return childBounds(target, style, viewport, useViewport(node, style, target, viewport),
                painted = painted, useRoot = true, strokeBox = strokeBox, toSpace = toSpace, clipText = clipText)
        }
        var bounds: RectF? = null
        val inner = if (elementViewport != null) innerViewport(elementViewport, box, viewport) else viewport
        // SVG 2 §8.10: union the geometry in the requested coordinate system. Mapping
        // an already axis-aligned box loses the extrema under rotation or skew.
        val contentMatrix = if (painted || elementViewport == null) toSpace else {
            val mapping = viewportMatrix(elementViewport, box, viewportAspectRatio(node, viewportOverride))
            activeView(node, viewportOverride)?.transform?.let(mapping::preConcat)
            toSpace.composeLocal(mapping)
        }
        val children = if (node.name == "switch") listOfNotNull(switchChild(node)) else node.children
        for (child in children) {
            val childBounds = childBounds(child, style, inner, painted = painted, strokeBox = strokeBox,
                toSpace = contentMatrix, clipText = clipText) ?: return null
            if (childBounds === noBounds) continue
            val accumulated = bounds
            if (accumulated == null) bounds = childBounds
            else accumulated.set(
                minOf(accumulated.left, childBounds.left), minOf(accumulated.top, childBounds.top),
                maxOf(accumulated.right, childBounds.right), maxOf(accumulated.bottom, childBounds.bottom),
            )
        }
        val viewportFill = elementViewport?.takeIf { painted && node.name == "svg" && viewportFillColor(style) != null }
        val result = bounds ?: return viewportFill ?: noBounds
        if (painted && elementViewport != null) viewportMatrix(elementViewport, box, viewportAspectRatio(node, viewportOverride)).mapRect(result)
        viewportFill?.let(result::union)
        return result
    }

    private fun childBounds(
        node: SvgNode, inherited: SvgStyle, viewport: SvgViewport, override: RectF? = null, painted: Boolean = false,
        useRoot: Boolean = false, strokeBox: Boolean = false, toSpace: Matrix? = null, clipText: Boolean = false,
    ): RectF? {
        if (node.name in nonDrawing && override == null) return noBounds
        if (!passesFontConditions(node)) return noBounds
        return visit<RectF?>(node, linked, noBounds) {
            val style = stylesFor(node).resolve(node, inherited, useRoot)
            if (style["display"] == "none") return@visit noBounds
            val transformed = hasTransform(node, style)
            // Its position in parent space depends on the live transform, which may be singular.
            if (transformed && isSvgTransformReference(style["transform"] ?: nodeAttr(node, "transform"))) return@visit null
            val shape = geometry(node, style, viewport)
            val text = if (node.name in textBlocks) text(node, style, viewport) else null
            val local = if (transformed) drawingTransform(node, style, viewport) { stroked ->
                transformBox(node, style, viewport, shape, text, override, stroked)
            } else null
            if (!painted) {
                return@visit localBounds(node, style, viewport, shape, text, override,
                    strokeBox = strokeBox, toSpace = toSpace.composeLocal(local), clipText = clipText)
            }
            // Effect surfaces need a conservative allocation including filter/marker overflow.
            val bounds = localBounds(node, style, viewport, shape, text, override, painted = true)
            if (bounds != null && bounds !== noBounds) local?.mapRect(bounds)
            bounds
        }
    }

    // SVG 2 §8.10: geometry uses the full glyph cells, not the ink or native drawing bounds.
    private fun textBounds(
        runs: List<SvgTextRun>, strokeViewport: SvgViewport? = null, toSpace: Matrix? = null, clipText: Boolean = false,
        root: SvgNode? = null, descendant: SvgNode? = null,
    ): RectF {
        var bounds = noBounds
        fun include(cell: RectF) {
            if (bounds === noBounds) bounds = RectF(cell) else bounds.includeTextBounds(cell)
        }
        if (clipText) {
            visitTextTargets(runs, { it.linkBounds(toSpace)?.let(::include) }) { run ->
                run.characterCells?.linkBounds(toSpace, run.textClip, ::include)
            }
            return bounds
        }
        for (run in runs) {
            if (root != null && textAncestor(run.owner, root) { it === descendant } == null) continue
            val style = run.style
            // CSS Masking Appendix B: geometry includes transparent strokes, but not stroke:none.
            if (strokeViewport != null && style["stroke"] != "none") {
                val expanded = RectF(run.cellBounds ?: continue)
                expandStrokeBounds(expanded, style, strokeViewport, includeUnpainted = true)
                toSpace?.mapRect(expanded)
                include(expanded)
            } else if (toSpace == null) run.cellBounds?.let(::include)
            else run.characterCells?.mappedBounds(toSpace, ::include)
        }
        return bounds
    }

    private fun textInkBounds(runs: List<SvgTextRun>, viewport: SvgViewport): RectF {
        val bounds = RectF()
        val runBounds = RectF()
        for (run in runs) {
            run.path.svgBounds(runBounds)
            bounds.union(runBounds)
            run.positionedGlyphBounds?.let(bounds::union)
            run.colorGlyphBounds?.let(bounds::union)
            run.fontGraphics?.let { glyphBounds(it, run.style, viewport, painted = false)?.let(bounds::union) }
        }
        return bounds
    }

    private fun drawText(drawing: SvgDrawing, runs: List<SvgTextRun>) {
        var cachedBounds: RectF? = null
        val bounds = { cachedBounds ?: textBounds(runs).also { cachedBounds = it } }
        val canvas = drawing.canvas
        if (runs.none { it.opacityGroups.isNotEmpty() }) {
            for (run in runs) paintTextRun(drawing, run, bounds)
            return
        }
        if (drawing.target != null && trackColorLayers) {
            drawTextLayers(drawing, runs, bounds, 0, runs.size, 0)
            return
        }

        val groupBounds = HashMap<SvgTextOpacityGroup, RectF?>()
        for (run in runs) {
            if (run.opacityGroups.isEmpty() || run.opacityGroups.any { it.alpha == 0f }) continue
            val ink = paintedTextRunBounds(run, drawing.viewport)
            for (group in run.opacityGroups) {
                if (ink == null) groupBounds[group] = null
                else if (!groupBounds.containsKey(group)) groupBounds[group] = RectF(ink)
                else groupBounds[group]?.union(ink)
            }
        }

        val initial = canvas.saveCount
        var openGroups = emptyList<SvgTextOpacityGroup>()
        val layers = ArrayList<Int>()
        try {
            for (run in runs) {
                val groups = run.opacityGroups
                if (groups.any { it.alpha == 0f }) continue
                var shared = 0
                while (shared < openGroups.size && shared < groups.size && openGroups[shared] === groups[shared]) shared++
                while (layers.size > shared) canvas.restoreToCount(layers.removeAt(layers.lastIndex))
                for (index in shared until groups.size) {
                    val group = groups[index]
                    layers.add(saveOpacityLayer(canvas, group.alpha, groupBounds[group]))
                }
                openGroups = groups
                paintTextRun(drawing, run, bounds)
            }
        } finally {
            canvas.restoreToCount(initial)
        }
    }

    private fun drawTextLayers(drawing: SvgDrawing, runs: List<SvgTextRun>, paintBounds: () -> RectF, start: Int, end: Int, depth: Int) {
        var index = start
        while (index < end) {
            val run = runs[index]
            val group = run.opacityGroups.getOrNull(depth)
            if (group == null) {
                paintTextRun(drawing, run, paintBounds)
                index++
                continue
            }
            var next = index + 1
            while (next < end && runs[next].opacityGroups.getOrNull(depth) === group) next++
            if (group.alpha > 0f) {
                val bounds = RectF()
                var knownBounds = true
                for (item in index until next) {
                    val ink = paintedTextRunBounds(runs[item], drawing.viewport)
                    if (ink == null) {
                        knownBounds = false
                        break
                    }
                    bounds.union(ink)
                }
                drawTrackedLayer(drawing, group.alpha, null, bounds.takeIf { knownBounds }, linear = group.linear) { target ->
                    drawTextLayers(target, runs, paintBounds, index, next, depth + 1)
                }
            }
            index = next
        }
    }

    private fun paintTextRun(drawing: SvgDrawing, run: SvgTextRun, bounds: () -> RectF) {
        val graphics = run.fontGraphics
        val clip = run.textClip
        if (graphics == null && clip == null) {
            paintPath(drawing, run.path, run.style, initialBounds = null, boundsProvider = bounds, textRun = run)
            return
        }
        drawing.canvas.saved {
            clip?.apply(drawing.canvas)
            if (graphics == null) paintPath(drawing, run.path, run.style, initialBounds = null, boundsProvider = bounds, textRun = run)
            else {
                val font = glyphFontStyle(graphics, run.style)
                if (font["display"] != "none") {
                    drawing.canvas.concat(graphics.transform)
                    val inner = SvgDrawing(drawing.canvas, glyphViewport(graphics, drawing.viewport), drawing.deviceToRoot,
                        drawing.background, drawing.backgroundBounds, drawing.backgroundUnderlay, drawing.target)
                    val alpha = opacity(font["opacity"])
                    if (alpha > 0f) {
                        if (alpha < 1f && inner.target != null && trackColorLayers) {
                            val linear = font["color-interpolation"].equals("linearRGB", ignoreCase = true)
                            drawTrackedLayer(inner, alpha, null, null, linear = linear) {
                                draw(graphics.glyph.node, it, font, glyphInstance = true)
                            }
                        } else {
                            if (alpha < 1f) saveOpacityLayer(drawing.canvas, alpha, null)
                            draw(graphics.glyph.node, inner, font, glyphInstance = true)
                        }
                    }
                }
            }
        }
    }

    private fun glyphFontStyle(graphics: SvgFontGraphics, textStyle: SvgStyle): SvgStyle {
        val font = graphics.glyph.font.node
        return stylesFor(font).resolve(font, textStyle)
    }

    private fun glyphViewport(graphics: SvgFontGraphics, viewport: SvgViewport): SvgViewport =
        viewport.userCoordinates(graphics.glyph.font.units, graphics.glyph.font.units)

    private fun glyphBounds(graphics: SvgFontGraphics, textStyle: SvgStyle, viewport: SvgViewport, painted: Boolean): RectF? {
        val glyph = graphics.glyph.node
        return visit<RectF?>(glyph, linked, noBounds) {
            val font = glyphFontStyle(graphics, textStyle)
            val style = stylesFor(glyph).resolve(glyph, font)
            if (font["display"] == "none" || style["display"] == "none") return@visit noBounds
            val inner = glyphViewport(graphics, viewport)
            val bounds = localBounds(glyph, style, inner, painted = painted) ?: return@visit null
            if (bounds === noBounds) return@visit noBounds
            drawingTransform(glyph, style, inner) { bounds }?.mapRect(bounds)
            graphics.transform.mapRect(bounds)
            bounds
        }
    }

    private fun paintedTextBounds(runs: List<SvgTextRun>, viewport: SvgViewport): RectF? {
        val bounds = RectF()
        for (run in runs) bounds.union(paintedTextRunBounds(run, viewport) ?: return null)
        return bounds
    }

    private fun paintedTextRunBounds(run: SvgTextRun, viewport: SvgViewport): RectF? {
        run.fontGraphics?.let { return glyphBounds(it, run.style, viewport, painted = true) }
        val bounds = run.path.svgBounds()
        run.positionedGlyphBounds?.let(bounds::union)
        val ink = expandStrokeBounds(bounds, run.style, viewport) ?: return null
        run.colorGlyphBounds?.let(ink::union)
        return ink
    }

    private fun expandStrokeBounds(bounds: RectF, style: SvgStyle, viewport: SvgViewport, includeUnpainted: Boolean = false): RectF? {
        if (!includeUnpainted && (style["stroke"] == "none" || opacity(style["stroke-opacity"]) == 0f)) return bounds
        val width = strokeWidth(style, viewport)
        if (width <= 0f) return bounds
        if (style["vector-effect"] == "non-scaling-stroke") return null
        val miter = when (style["stroke-linejoin"]) {
            "arcs" -> return null // A curved join can turn away from the bisector before clipping.
            "miter-clip" -> hypot(strokeMiter(style), 1f)
            "miter" -> strokeMiter(style)
            else -> 1f
        }
        val cap = if (style["stroke-linecap"] == "square") 1.414214f else 1f
        val outset = width * 0.5f * maxOf(miter, cap)
        bounds.inset(-outset, -outset)
        return bounds
    }

    private fun paintPath(
        drawing: SvgDrawing, path: Path, style: SvgStyle, initialBounds: RectF?,
        elementOpacity: Float = 1f, textRun: SvgTextRun? = null,
        shape: SvgGeometry? = null,
        boundsProvider: (() -> RectF)? = null,
    ) {
        // SVG 2 §11.9: fill-rule does not apply to text.
        if (shape !is SvgCachedStaticShape) {
            val desiredFill = if (textRun == null) fillType(style["fill-rule"]) else Path.FillType.WINDING
            if (path.fillType != desiredFill) path.fillType = desiredFill
        }
        val canvas = drawing.canvas
        val rendering = when {
            shape != null -> style["shape-rendering"]
            textRun != null -> style["text-rendering"]
            else -> null
        }
        val antiAlias = rendering != "crispedges" && rendering != "optimizespeed"
        val linear = drawing.target != null && style.isLinearColorInterpolation
        var cachedBounds: RectF? = initialBounds
        fun lazyBounds(): RectF = cachedBounds ?: (boundsProvider?.invoke() ?: shape?.boundsIn(null) ?: path.svgBounds())
            .also { cachedBounds = it }

        withScratchPaint(antiAlias) { paint ->
            fun fill() {
                val fillValue = style["fill"] ?: "black"
                if (fillValue == "none") return
                if (configurePaint(paint, fillValue, style, "fill-opacity", ::lazyBounds, drawing, elementOpacity)) {
                    paint.style = Paint.Style.FILL
                    val region = if (linear) {
                        if (textRun != null) paintedTextRunBounds(textRun, drawing.viewport) else lazyBounds()
                    } else null
                    paintInto(drawing, linear, region) { target ->
                        if (textRun == null) {
                            if (shape?.isEmpty ?: path.isEmpty) return@paintInto
                            target.canvas.drawPath(path, paint)
                        } else textRun.drawFill(target.canvas, paint) { alpha, ink -> saveOpacityLayer(target.canvas, alpha, ink) }
                    }
                }
            }
            fun stroke() {
                val strokeValue = style["stroke"]
                if (strokeValue == null || strokeValue == "none") return
                val width = strokeWidth(style, drawing.viewport)
                if (width <= 0 || !configurePaint(paint, strokeValue, style, "stroke-opacity", ::lazyBounds, drawing, elementOpacity)) return
                configureStrokeGeometry(paint, style, width)
                val unscaled = style["vector-effect"] == "non-scaling-stroke"
                val authorLength = if (shape == null) null else style.authorPathLength()
                val dashPath = if (unscaled && authorLength != null && authorLength > 0.0 && !path.isEmpty) {
                    strokeHostMatrix(drawing)?.let { host ->
                        val inverse = Matrix()
                        if (!host.invert(inverse)) null else {
                            val toHost = Matrix().also(canvas::getMatrix).apply { postConcat(inverse) }
                            Path().also { path.transform(toHost, it) }
                        }
                    } ?: path
                } else path
                val dash = if (style["stroke-dasharray"] == "none") null else svgStrokeDash(
                    style, drawing.viewport, fontSize(style), dashPath, authorLength,
                )
                val geometry = shape?.stroke
                if (geometry != null && geometry.needsOutline(dash)) {
                    val transform = Matrix().also(canvas::getMatrix)
                    val inverse = if (unscaled) {
                        val host = strokeHostMatrix(drawing) ?: return
                        val toHost = Matrix()
                        if (!host.invert(toHost)) return
                        transform.postConcat(toHost)
                        Matrix().also { if (!transform.invert(it)) return }
                    } else null
                    val outline = geometry.outline(paint, style["stroke-linejoin"], dash, transform, unscaled)
                    budget.remaining -= outline.expansionCost
                    require(budget.remaining >= 0) { "SVG stroke expansion exceeds limits" }
                    if (inverse != null) outline.path.transform(inverse)
                    paint.style = Paint.Style.FILL
                    paintInto(drawing, linear, if (linear) outline.path.svgBounds() else null) { it.canvas.drawPath(outline.path, paint) }
                    return
                }
                if (dash != null) {
                    if (dash.infiniteGap) return
                    paint.pathEffect = DashPathEffect(dash.intervals, dash.phase)
                }
                val strokeBounds = when {
                    !linear || unscaled -> null
                    textRun != null -> paintedTextRunBounds(textRun, drawing.viewport)
                    else -> RectF().also { path.computeStrokeBounds(paint, it) }
                }
                paintInto(drawing, linear, strokeBounds) { target ->
                    if (!path.isEmpty) {
                        if (unscaled) strokeHostMatrix(target)?.let { drawUnscaledStroke(target.canvas, path, paint, it) }
                        else target.canvas.drawPath(path, paint)
                    }
                    textRun?.drawPositionedGlyphs(target.canvas, paint)
                }
                paint.pathEffect = null
            }
            val paintOrder = style["paint-order"]
            val phases = if (paintOrder == null || paintOrder == "normal") null else svgPaintOrder(paintOrder)
            if (phases == null) {
                fill()
                stroke()
                if (shape != null && style.hasMarkers) drawMarkers(drawing, shape, style)
            } else for (phase in phases) {
                when (phase) {
                    SvgPaintPhase.Fill -> fill()
                    SvgPaintPhase.Stroke -> stroke()
                    SvgPaintPhase.Markers -> if (shape != null && style.hasMarkers) drawMarkers(drawing, shape, style)
                }
            }
        }
    }

    private inline fun paintInto(drawing: SvgDrawing, linear: Boolean, bounds: RectF?, draw: (SvgDrawing) -> Unit) {
        if (linear) drawTrackedLayer(drawing, 1f, null, bounds, linear = true, draw = draw)
        else draw(drawing)
    }

    private fun configurePaint(
        paint: Paint,
        value: String?,
        style: SvgStyle,
        alphaProperty: String,
        bounds: () -> RectF,
        drawing: SvgDrawing,
        elementOpacity: Float,
    ): Boolean {
        val alpha = opacity(style[alphaProperty]) * elementOpacity
        if (alpha == 0f || value == null) return false
        var ink: String = value
        var contextProperty: String? = null
        var context = contextPaint
        var source: ContextPaint? = null
        while (true) {
            val property = when {
                ink.equals("context-fill", ignoreCase = true) -> "fill"
                ink.equals("context-stroke", ignoreCase = true) -> "stroke"
                else -> break
            }
            source = context ?: return false
            ink = source.style[property] ?: return false
            contextProperty = property
            context = source.parent
        }
        val owner = source?.style ?: style
        val property = contextProperty ?: if (alphaProperty == "fill-opacity") "fill" else "stroke"
        val url = svgPaintUrl(ink)
        val server = url?.let {
            resolvePaintReference(it.href, owner, property)?.takeUnless { node -> node.inTextSubtree }
        }
        val paintDrawing = source?.drawing ?: drawing
        val shader = when (server?.name) {
            "linearGradient", "radialGradient" -> svgGradient(
                server, source?.bounds ?: bounds(), paintDrawing.viewport, ::uri,
                { node, parent, shadow -> stylesFor(node).resolve(node, parent, template = shadow) }, ::styleColor,
                attrOf = ::nodeAttr,
                smilSample = smilSample,
            )
            // A referenced pattern is outside the marker or use subtree. Its tile
            // must not capture that subtree's context in the shared pattern cache.
            "pattern" -> withContextPaint(null) {
                pattern(server, source?.bounds ?: bounds(), paintDrawing, source?.toDevice)
            }
            else -> null
        }
        if (shader != null && source != null) {
            val inverse = Matrix()
            if (!drawing.toRoot().invert(inverse)) return false
            val transform = Matrix()
            shader.getLocalMatrix(transform)
            transform.postConcat(source.toRoot)
            transform.postConcat(inverse)
            shader.setLocalMatrix(transform)
        }
        paint.shader = shader
        val color = when {
            shader != null -> Color.BLACK
            server?.name == "solidColor" -> {
                val solid = definition(server)
                val solidInk = styleColor(solid, "solid-color", currentStyle = solid) ?: return false
                withAlpha(solidInk, opacity(solid["solid-opacity"]))
            }
            else -> styleColor(owner, property, url?.fallback ?: ink, currentStyle = style) ?: return false
        }
        val argb = withAlpha(color, alpha)
        paint.color = argb
        return Color.alpha(argb) > 0
    }

    private fun pattern(
        node: SvgNode, bounds: RectF, drawing: SvgDrawing, contextToDevice: Matrix?,
    ): Shader? = visit(node, linked, null as Shader?) {
        val chain = ArrayList<SvgNode>()
        var next: SvgNode? = node
        while (next != null && next.name == "pattern" && next !in chain) {
            require(chain.size < SVG_MAX_REFERENCE_DEPTH)
            chain.add(next)
            next = uri(next)
        }
        if (next != null && next in chain) return@visit null
        fun attr(key: String): String? = chain.firstNotNullOfOrNull { nodeAttr(it, key) }
        val box = readViewBox(attr("viewBox"))
        if (box?.isEmpty == true) return@visit solidGradient(Color.TRANSPARENT)
        val objectUnits = attr("patternUnits")?.trim() != "userSpaceOnUse"
        val objectContent = box == null && attr("patternContentUnits")?.trim() == "objectBoundingBox"
        if ((objectUnits || objectContent) && bounds.isEmpty) return@visit null
        val reference = drawing.viewport
        val units = if (objectUnits) reference.userCoordinates(1f, 1f) else reference
        val style = definition(node)
        val value = style.declaredTransform() ?: chain.firstNotNullOfOrNull {
            if (it === node) null else templatePaintTransform(it, ::nodeAttr)
        }
        val transform = svgPaintServerTransform(value, style, units) ?: return@visit null
        val font = fontSize(style)
        fun length(name: String, extent: Float): Float {
            // SVG 2 §14.1.1, §14.3.1: use the first template defining the attribute,
            // but pace in the referencing pattern's effective coordinate system.
            val coordinate = chain.firstNotNullOfOrNull { template ->
                val raw = nodeAttr(template, name) ?: return@firstNotNullOfOrNull null
                smilSample.sampleFor(template)?.paintCoordinate(name, style, units) ?: raw
            }
            return svgLength(coordinate, extent, fontSize = font, viewport = units)
        }
        val left = length("x", units.width)
        val top = length("y", units.height)
        val width = length("width", units.width)
        val height = length("height", units.height)
        if (width <= 0f || height <= 0f) return@visit solidGradient(Color.TRANSPARENT)
        val contents = chain.firstOrNull(SvgNode::hasPaintTemplateContent)
            ?: return@visit solidGradient(Color.TRANSPARENT)
        val region = RectF(left, top, left + width, top + height)
        if (region.isEmpty) return@visit null
        // SVG 2 §14.3.1: patternTransform acts in the tile's own units, before the bounding-box mapping.
        if (objectUnits) transform.postConcat(boundsMatrix(bounds))
        val viewport = when {
            box != null -> reference.userCoordinates(box.width(), box.height(), box.left, box.top)
            objectContent -> reference.userCoordinates(1f, 1f)
            else -> reference
        }
        val contentScaleX = when {
            box != null || objectUnits == objectContent -> 1f
            objectUnits -> 1f / bounds.width()
            else -> bounds.width()
        }
        val contentScaleY = when {
            box != null || objectUnits == objectContent -> 1f
            objectUnits -> 1f / bounds.height()
            else -> bounds.height()
        }
        val (pixelWidth, pixelHeight) = surfaceSize(drawing.canvas, region, transform, contextToDevice)
        val key = PatternTileKey(
            node, region, viewport, pixelWidth, pixelHeight,
            contentScaleX, contentScaleY,
        )
        val bitmap = patternTiles[key] ?: run {
            val tile = surface(region, pixelWidth, pixelHeight)
            var rendered = false
            try {
                val canvas = tile.canvas
                if (box != null) {
                    canvas.concat(viewportMatrix(region, box, SvgAspectRatio.parse(attr("preserveAspectRatio"))))
                } else {
                    canvas.translate(left, top)
                    if (contentScaleX != 1f || contentScaleY != 1f) canvas.scale(contentScaleX, contentScaleY)
                }
                val shadow = if (contents === node) null else SvgUseShadow(contents, style.language, childrenOnly = true)
                drawChildren(contents, style, SvgDrawing(canvas, viewport, target = tile.bitmap), shadow)
                rendered = true
                if (patternTiles.size >= MAX_PATTERN_TILE_CACHE) {
                    val iterator = patternTiles.values.iterator()
                    val eldest = iterator.next()
                    iterator.remove()
                    eldest.recycle()
                }
                patternTiles[key] = tile.bitmap
                tile.bitmap
            } finally {
                if (!rendered) tile.bitmap.recycle()
            }
        }
        BitmapShader(bitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply {
            val matrix = Matrix(transform)
            matrix.preTranslate(left, top)
            matrix.preScale(width / bitmap.width, height / bitmap.height)
            setLocalMatrix(matrix)
        }
    }

    private fun strokeHostMatrix(drawing: SvgDrawing): Matrix? {
        val host = Matrix(rootRasterMatrix)
        drawing.deviceToRoot?.let {
            val inverse = Matrix()
            if (!it.invert(inverse)) return null
            host.postConcat(inverse)
        }
        return host
    }

    private class MarkerHost(private val toDevice: Matrix, private val toHost: Matrix) {
        private val position = FloatArray(2)
        private val directions = FloatArray(4)

        fun place(canvas: Canvas, vertex: SvgMarkerVertex, fixed: Float?): Float {
            position[0] = vertex.x
            position[1] = vertex.y
            toHost.mapPoints(position)
            canvas.setMatrix(toDevice)
            canvas.translate(position[0], position[1])
            return vertex.hostAngle(toHost, directions, fixed)
        }
    }

    private fun drawMarkers(drawing: SvgDrawing, shape: SvgGeometry, style: SvgStyle) {
        if (shape.markers.isEmpty()) return
        val start = paintServer(style["marker-start"], style, "marker-start")
        val mid = if (shape.markers.size > 2) paintServer(style["marker-mid"], style, "marker-mid") else null
        val end = paintServer(style["marker-end"], style, "marker-end")
        if (start == null && mid == null && end == null) return
        val canvas = drawing.canvas
        val hostMatrix = if (style["vector-effect"] == "non-scaling-stroke") strokeHostMatrix(drawing) else null
        val host = hostMatrix?.let {
            val inverse = Matrix()
            if (!it.invert(inverse)) return@let null
            MarkerHost(it, Matrix().also(canvas::getMatrix).apply { postConcat(inverse) })
        }
        // Resolve each marker's viewport once, even on paths with many vertices.
        fun prepare(target: SvgNode?): ((SvgMarkerVertex) -> Unit)? {
            if (target == null || target.name != "marker") return null
            val markerStyle = definition(target)
            val userUnits = nodeAttr(target, "markerUnits") == "userSpaceOnUse"
            val stroke = if (userUnits) 1f else strokeWidth(style, drawing.viewport)
            val size = fontSize(markerStyle)
            val width = svgGeometrySize(nodeAttr(target, "markerWidth"), drawing.viewport.width, 3f, size, drawing.viewport)
            val height = svgGeometrySize(nodeAttr(target, "markerHeight"), drawing.viewport.height, 3f, size, drawing.viewport)
            if (stroke <= 0f || width <= 0f || height <= 0f) return null
            val viewport = RectF(0f, 0f, width, height)
            val box = readViewBox(nodeAttr(target, "viewBox"))
            if (box?.isEmpty == true) return null
            val matrix = viewportMatrix(viewport, box, SvgAspectRatio.parse(nodeAttr(target, "preserveAspectRatio")))
            val inner = innerViewport(viewport, box, drawing.viewport)
            val reference = floatArrayOf(
                viewportReference(nodeAttr(target, "refX"), inner, size, horizontal = true, default = 0f),
                viewportReference(nodeAttr(target, "refY"), inner, size, horizontal = false, default = 0f),
            )
            matrix.mapPoints(reference)
            val clip = when (markerStyle["overflow"]) {
                "visible", "auto" -> null
                else -> {
                    val area = viewportClip(viewport, markerStyle, drawing.viewport)
                    val inverse = Matrix()
                    if (area.isEmpty || !matrix.invert(inverse)) return null
                    inverse.mapRect(area)
                    val ink = localBounds(target, markerStyle, inner, painted = true, includeEffects = false)
                    // A coincident clip edge would multiply the marker's own antialiasing coverage.
                    if (ink != null && ink.left >= area.left && ink.top >= area.top &&
                        ink.right <= area.right && ink.bottom <= area.bottom
                    ) null else Path().apply {
                        addRect(area.left, area.top, area.right, area.bottom, Path.Direction.CW)
                    }
                }
            }
            matrix.postTranslate(-reference[0], -reference[1])
            val orient = nodeAttr(target, "orient")?.trim()
            val fixed = when (orient) {
                "auto", "auto-start-reverse" -> null
                else -> orient?.let(::svgAngleDegrees)?.toFloat() ?: 0f
            }
            val contents = SvgDrawing(canvas, inner, drawing.deviceToRoot,
                drawing.background, drawing.backgroundBounds, drawing.backgroundUnderlay, drawing.target)
            return { vertex ->
                visit(target, active, Unit) {
                    canvas.saved {
                        val angle = if (host != null && !userUnits) {
                            host.place(canvas, vertex, fixed)
                        } else {
                            canvas.translate(vertex.x, vertex.y)
                            fixed ?: vertex.angle
                        }
                        val reverse = orient == "auto-start-reverse" && vertex.kind == SvgMarkerKind.Start
                        canvas.rotate(if (reverse) angle + 180f else angle)
                        canvas.scale(stroke, stroke)
                        canvas.concat(matrix)
                        if (clip == null || canvas.clipPath(clip)) drawChildren(target, markerStyle, contents)
                    }
                }
            }
        }
        val drawStart = prepare(start)
        val drawMid = if (mid === start) drawStart else prepare(mid)
        val drawEnd = when (end) {
            start -> drawStart
            mid -> drawMid
            else -> prepare(end)
        }
        withContextPaint(style, drawing, { shape.path.svgBounds() }) {
            drawStart?.invoke(shape.markers.first())
            if (drawMid != null) {
                for (index in 1 until shape.markers.lastIndex) drawMid(shape.markers[index])
            }
            drawEnd?.invoke(shape.markers.last())
        }
    }

    private inline fun withDrawingClip(
        drawing: SvgDrawing, clip: SvgClip?, trackChildren: Boolean, blend: BlendMode?, draw: (SvgDrawing, BlendMode?) -> Unit,
    ) {
        if (clip == null || drawing.background == null || !trackChildren) {
            withClip(drawing.canvas, clip) { draw(drawing, blend) }
            return
        }
        if (clip is SvgClip.Outline) {
            if (!clip.path.isEmpty) drawTrackedLayer(drawing, 1f, blend, null, compositeClip = clip.path) { draw(it, null) }
            return
        }
        val coverage = clip as SvgClip.Coverage
        // Filters inside the clip can move earlier paint into the glyph coverage.
        if (coverage.bounds.isEmpty) return
        drawTrackedLayer(drawing, 1f, blend, null) { target ->
            draw(target, null)
            chargePixels(target.canvas.width, target.canvas.height)
            val mask = target.canvas.saveLayer(null, intersectPaint)
            try {
                coverage.draw(target.canvas)
            } finally {
                target.canvas.restoreToCount(mask)
            }
        }
    }

    private inline fun withClip(canvas: Canvas, clip: SvgClip?, draw: () -> Unit) {
        when (clip) {
            null -> draw()
            is SvgClip.Outline -> canvas.saved { if (canvas.clipPath(clip.path)) draw() }
            is SvgClip.Coverage -> {
                val matrix = Matrix()
                val region = deviceLayerBounds(canvas, matrix, clip.bounds)
                if (region.isEmpty) return
                chargePixels(region.width().toInt(), region.height().toInt(), layers = 2)
                canvas.saved {
                    clipToDeviceBounds(canvas, matrix, region.left, region.top, region.right, region.bottom)
                    val source = canvas.saveLayer(null, null)
                    try {
                        draw()
                        // Composite the glyph alpha once, over the entire clipped group.
                        val mask = canvas.saveLayer(null, intersectPaint)
                        try {
                            clip.draw(canvas)
                        } finally {
                            canvas.restoreToCount(mask)
                        }
                    } finally {
                        canvas.restoreToCount(source)
                    }
                }
            }
        }
    }

    private fun resolveClip(
        value: String?, server: SvgNode?, style: SvgStyle, viewport: SvgViewport, bounds: (Boolean) -> RectF?,
    ): SvgClip? {
        if (value == null || value == "none") return null
        if (server != null) {
            val box = if (nodeAttr(server, "clipPathUnits") == "objectBoundingBox") bounds(false) else null
            return clipReference(server, viewport, box)
        }
        val basic = SvgClipShape.parse(value) ?: return null
        budget.remaining -= basic.work
        require(budget.remaining >= 0) { "SVG expansion exceeds limits" }
        return SvgClip.Outline(basic.outline(viewport, fontSize(style), style, bounds))
    }

    private fun clipReference(node: SvgNode, viewport: SvgViewport, bounds: RectF?): SvgClip? {
        if (nodeAttr(node, "clipPathUnits") != "objectBoundingBox") return clipGeometry(node, definition(node), viewport)
        // SVG 2 §8.11: a zero-dimensional object box disables the effect, not the element.
        if (bounds == null || bounds.isEmpty) return null
        return clipGeometry(node, definition(node), viewport, contentBounds = bounds)
    }

    private fun clipGeometry(node: SvgNode, style: SvgStyle, viewport: SvgViewport, contentBounds: RectF? = null): SvgClip =
        visit<SvgClip>(node, linked, SvgClip.Outline(Path())) {
        if (node.name != "clipPath" && style["display"] == "none" || node.name == "foreignObject") return@visit SvgClip.Outline(Path())
        if (node.name != "clipPath" && !passesFontConditions(node)) return@visit SvgClip.Outline(Path())
        val contentViewport = if (contentBounds != null) viewport.userCoordinates(1f, 1f) else viewport
        val shape = svgShape(node, contentViewport, value = style::get, smilSample = smilSample)
        val rawGeometry = when {
            shape != null -> SvgClip.Outline(when (style["visibility"]) {
                "hidden", "collapse" -> Path()
                else -> shape.path.apply { fillType = fillType(style["clip-rule"]) }
            })
            node.name in textBlocks -> clipText(text(node, style, contentViewport, forClip = true), contentViewport)
            node.name == "use" -> {
                val target = uri(node) ?: return@visit SvgClip.Outline(Path())
                clipGeometry(target, stylesFor(target).resolve(target, style, useRoot = true), contentViewport)
            }
            node.name == "switch" -> switchChild(node)?.let { clipGeometry(it, stylesFor(it).resolve(it, style), contentViewport) }
                ?: SvgClip.Outline(Path())
            node.name == "clipPath" -> clipChildren(node, style, contentViewport)
            else -> SvgClip.Outline(Path())
        }
        val clipValue = style["clip-path"]
        val clipServer = paintServer(clipValue, style, "clip-path")?.takeIf { it.name == "clipPath" }
        val basicNested = if (clipServer != null) null else SvgClipShape.parse(clipValue)?.let { basic ->
            budget.remaining -= basic.work
            require(budget.remaining >= 0) { "SVG expansion exceeds limits" }
            SvgClip.Outline(basic.outline(contentViewport, fontSize(style), style) { stroked ->
                // Descendant clips do not change the reference box of their container.
                if (node.name in textBlocks) rawGeometry.bounds
                else localBounds(node, style, contentViewport, shape, strokeBox = stroked)
            })
        }
        val shaped = if (basicNested == null) rawGeometry else intersectClips(rawGeometry, basicNested)
        val geometry = if (contentBounds != null) transformClip(shaped, boundsMatrix(contentBounds)) else shaped
        val nested = clipServer?.let { clipReference(it, viewport, geometry.bounds) }
        val clipped = if (nested == null) geometry else intersectClips(geometry, nested)
        val transform = drawingTransform(node, style, viewport) { stroked ->
            if (stroked) expandStrokeBounds(RectF(geometry.bounds), style, viewport) else geometry.bounds
        }
        if (transform == null) clipped else transformClip(clipped, transform)
    }

    private fun clipChildren(node: SvgNode, style: SvgStyle, viewport: SvgViewport): SvgClip {
        val outline = Path()
        var coverage: MutableList<SvgClip.Coverage>? = null
        for (child in node.children) {
            if (child.name in nonDrawing) continue
            when (val geometry = clipGeometry(child, stylesFor(child).resolve(child, style), viewport)) {
                is SvgClip.Outline -> outline.op(geometry.path, Path.Op.UNION)
                is SvgClip.Coverage -> {
                    val parts = coverage ?: ArrayList<SvgClip.Coverage>().also { coverage = it }
                    parts.add(geometry)
                }
            }
        }
        val parts = coverage ?: return SvgClip.Outline(outline)
        val bounds = outline.svgBounds()
        for (part in parts) bounds.union(part.bounds)
        return SvgClip.Coverage(bounds) { canvas ->
            if (!outline.isEmpty) canvas.drawPath(outline, clipPaint)
            for (part in parts) part.draw(canvas)
        }
    }

    private fun clipText(runs: List<SvgTextRun>, viewport: SvgViewport): SvgClip {
        val outline = Path()
        var coverage: MutableList<SvgClip.Coverage>? = null
        for (run in runs) {
            val graphics = run.fontGraphics
            if (graphics != null) {
                val glyph = graphics.glyph.node
                val font = glyphFontStyle(graphics, run.style)
                if (font["display"] == "none") continue
                val style = stylesFor(glyph).resolve(glyph, font)
                val part = transformClip(clipGeometry(glyph, style, glyphViewport(graphics, viewport)), graphics.transform)
                when (part) {
                    is SvgClip.Outline -> {
                        run.textClip?.intersect(part.path, part.bounds)
                        outline.op(part.path, Path.Op.UNION)
                    }
                    is SvgClip.Coverage -> {
                        val clip = run.textClip
                        val parts = coverage ?: ArrayList<SvgClip.Coverage>().also { coverage = it }
                        parts.add(if (clip == null) part else SvgClip.Coverage(part.bounds) { canvas ->
                            canvas.saved {
                                clip.apply(canvas)
                                part.draw(canvas)
                            }
                        })
                    }
                }
            } else {
                run.path.fillType = fillType(run.style["clip-rule"])
                run.textClip?.intersect(run.path, run.path.svgBounds())
                outline.op(run.path, Path.Op.UNION)
            }
        }
        if (coverage == null && runs.none { it.positionedGlyphBounds != null || it.colorGlyphBounds != null }) return SvgClip.Outline(outline)
        val parts = coverage.orEmpty()
        return SvgClip.Coverage(textInkBounds(runs, viewport)) { canvas ->
            if (!outline.isEmpty) canvas.drawPath(outline, clipPaint)
            for (part in parts) part.draw(canvas)
            for (run in runs) {
                val clip = run.textClip
                if (clip == null) {
                    run.drawPositionedGlyphs(canvas, clipPaint)
                    run.drawColorGlyphs(canvas, 255)
                } else canvas.saved {
                    clip.apply(canvas)
                    run.drawPositionedGlyphs(canvas, clipPaint)
                    run.drawColorGlyphs(canvas, 255)
                }
            }
        }
    }

    private fun transformClip(clip: SvgClip, transform: Matrix): SvgClip = when (clip) {
        is SvgClip.Outline -> clip.apply { path.transform(transform) }
        is SvgClip.Coverage -> SvgClip.Coverage(RectF(clip.bounds).apply { transform.mapRect(this) }) { canvas ->
            canvas.saved {
                canvas.concat(transform)
                clip.draw(canvas)
            }
        }
    }

    private fun intersectClips(geometry: SvgClip, clip: SvgClip): SvgClip {
        if (geometry is SvgClip.Outline && clip is SvgClip.Outline) {
            geometry.path.op(clip.path, Path.Op.INTERSECT)
            return geometry
        }
        val bounds = RectF(geometry.bounds)
        if (!bounds.intersect(clip.bounds)) return SvgClip.Outline(Path())
        return SvgClip.Coverage(bounds) { canvas ->
            withClip(canvas, clip) {
                when (geometry) {
                    is SvgClip.Outline -> canvas.drawPath(geometry.path, clipPaint)
                    is SvgClip.Coverage -> geometry.draw(canvas)
                }
            }
        }
    }

    private fun effectApplies(node: SvgNode, bounds: RectF, units: String, contentUnits: String): Boolean =
        !bounds.isEmpty || nodeAttr(node, units) == "userSpaceOnUse" && nodeAttr(node, contentUnits) != "objectBoundingBox"

    private fun drawEffects(
        drawing: SvgDrawing,
        style: SvgStyle,
        bounds: RectF,
        mask: Mask?,
        filter: List<FilterStage>?,
        alpha: Float = 1f,
        blend: BlendMode? = null,
        paintedBounds: (() -> RectF?)? = null,
        drawSource: (SvgDrawing) -> Unit,
    ) {
        require(++budget.effectDepth <= 8) { "SVG effect nesting exceeds limits" }
        try {
            var region = filter?.first()?.region ?: mask?.region
                ?: paintedBounds?.invoke() ?: RectF(drawing.canvas.clipBounds)
            if (region.isEmpty) return
            // A native saveLayer has no readable backdrop for linear-light descendants.
            if (mask == null && drawing.background == null && !trackColorLayers &&
                filter?.singleOrNull()?.node?.isIdentityGaussianFilter() == true
            ) {
                val canvas = drawing.canvas
                canvas.saved {
                    canvas.clipRect(region)
                    val layer = saveOpacityLayer(canvas, alpha, region, blend)
                    try {
                        drawSource(drawing)
                    } finally {
                        canvas.restoreToCount(layer)
                    }
                }
                return
            }
            if (filter?.size == 1) {
                val support = filter[0].node?.singleGaussianBlurSupport(bounds.width(), bounds.height())
                if (support != null) {
                    val tightened = tightenGaussianFilterRegion(drawing.canvas, region, support, paintedBounds?.invoke())
                    if (tightened != null) {
                        if (tightened.isEmpty) return
                        region = tightened
                    }
                }
            }
            if (drawing.canvas.supportsDirectFilters && !softwareFiltering && mask == null &&
                drawing.background == null && filter?.size == 1 && filter[0].node?.get("filterRes") == null
            ) {
                val stage = filter[0]
                val reference = stage.node
                val directDrawn = if (reference == null) {
                    tryDrawWithPlatformCssFilter(
                        canvas = drawing.canvas,
                        region = region,
                        functions = stage.functions,
                        alpha = alpha,
                        blend = blend,
                        budget = budget.filterWork,
                    ) { targetCanvas, deviceToParent ->
                        val mappedToRoot = if (deviceToParent == null) drawing.deviceToRoot else Matrix(deviceToParent).apply {
                            drawing.deviceToRoot?.let(::postConcat)
                        }
                        drawSource(SvgDrawing(targetCanvas, drawing.viewport, mappedToRoot, collectLinks = drawing.collectLinks))
                    }
                } else {
                    val matrix = Matrix().also(drawing.canvas::getMatrix)
                    val axes = floatArrayOf(1f, 0f, 0f, 1f)
                    matrix.mapVectors(axes)
                    val scaleX = hypot(axes[0], axes[1])
                    val scaleY = hypot(axes[2], axes[3])
                    val objectUnits = reference["primitiveUnits"] == "objectBoundingBox"
                    val primitiveX = if (objectUnits) bounds.width() else 1f
                    val primitiveY = if (objectUnits) bounds.height() else 1f
                    val primitiveZ = if (objectUnits) hypot(bounds.width(), bounds.height()) * 0.70710677f else 1f
                    // Filter Effects §9.4: include every device pixel intersecting the filter
                    // region. The buffer origin and the primitive coordinates must move together.
                    val values = FloatArray(9)
                    val aligned = isAxisAlignedPositiveScale(matrix, values)
                    val mapped = if (aligned) RectF(region).also(matrix::mapRect) else null
                    val left = mapped?.let { floor(it.left) } ?: 0f
                    val top = mapped?.let { floor(it.top) } ?: 0f
                    val deviceW = if (mapped == null) ceil(region.width() * scaleX).toInt() else (ceil(mapped.right) - left).toInt()
                    val deviceH = if (mapped == null) ceil(region.height() * scaleY).toInt() else (ceil(mapped.bottom) - top).toInt()
                    val originX = (if (objectUnits) bounds.left else 0f) * scaleX +
                        (if (aligned) values[2] - left else -region.left * scaleX)
                    val originY = (if (objectUnits) bounds.top else 0f) * scaleY +
                        (if (aligned) values[5] - top else -region.top * scaleY)
                    mapped?.offset(-left, -top)
                    val compiled = if (scaleX.isFinite() && scaleY.isFinite() && scaleX > 0f && scaleY > 0f &&
                        deviceW > 0 && deviceH > 0
                    ) {
                        compilePlatformSvgFilter(
                            filter = reference,
                            surfaceWidth = deviceW,
                            surfaceHeight = deviceH,
                            unitX = (scaleX * primitiveX).toDouble(),
                            unitY = (scaleY * primitiveY).toDouble(),
                            originX = originX.toDouble(),
                            originY = originY.toDouble(),
                            relativeWidth = if (objectUnits) 1f else drawing.viewport.width,
                            relativeHeight = if (objectUnits) 1f else drawing.viewport.height,
                            surfaceScaleX = scaleX.toDouble(),
                            surfaceScaleY = scaleY.toDouble(),
                            zScale = primitiveZ.toDouble(),
                            viewport = drawing.viewport,
                            styleOf = ::definition,
                            colorFor = ::styleColor,
                            sampleClip = mapped?.sampleClip(deviceW, deviceH),
                            filterBounds = mapped,
                        )
                    } else null
                    compiled != null && tryDrawWithPlatformSvgFilter(
                        canvas = drawing.canvas,
                        region = region,
                        graph = compiled,
                        scaleX = scaleX,
                        scaleY = scaleY,
                        alpha = alpha,
                        blend = blend,
                        budget = budget.filterWork,
                    ) { targetCanvas, deviceToParent ->
                        val mappedToRoot = if (deviceToParent == null) drawing.deviceToRoot else Matrix(deviceToParent).apply {
                            drawing.deviceToRoot?.let(::postConcat)
                        }
                        drawSource(SvgDrawing(targetCanvas, drawing.viewport, mappedToRoot, collectLinks = drawing.collectLinks))
                    }
                }
                if (directDrawn) return
            }
            val sourceMatrix = Matrix()
            // A mask needs coverage at the destination pixels. A filter can require its own sampling grid.
            val deviceRegion = if (filter == null) deviceLayerBounds(drawing.canvas, sourceMatrix, region) else null
            var source = if (deviceRegion != null) {
                if (deviceRegion.isEmpty) return
                surface(deviceRegion, deviceRegion.width().toInt(), deviceRegion.height().toInt()).also {
                    it.canvas.concat(sourceMatrix)
                }
            } else {
                filterSurface(drawing.canvas, region, filter?.first()?.node) ?: return
            }
            if (filter != null) region = source.region
            var result = source.bitmap
            try {
                source.canvas.getMatrix(sourceMatrix)
                val sourceToRoot = Matrix()
                if (!sourceMatrix.invert(sourceToRoot)) return
                sourceToRoot.postConcat(drawing.toRoot())
                val underlay = drawing.takeIf { it.background != null }
                drawSource(SvgDrawing(source.canvas, drawing.viewport, sourceToRoot,
                    background = if (underlay != null) source.bitmap else null, backgroundUnderlay = underlay, target = source.bitmap,
                    collectLinks = drawing.collectLinks))
                for ((index, stage) in filter.orEmpty().withIndex()) {
                    if (index > 0) {
                        val next = filterSurface(drawing.canvas, stage.region, stage.node) ?: return
                        try {
                            next.canvas.drawBitmap(result, null, region, bitmapPaint)
                        } catch (failure: Throwable) {
                            next.bitmap.recycle()
                            throw failure
                        }
                        if (result !== source.bitmap) result.recycle()
                        source.bitmap.recycle()
                        source = next
                        region = next.region
                        result = next.bitmap
                    }
                    val reference = stage.node
                    if (reference == null) {
                        result = svgFilterFunctions(
                            stage.functions, source.bitmap, source.scaleX, source.scaleY, budget.filterWork,
                            softwareFiltering = softwareFiltering,
                        )
                        continue
                    }
                    val objectUnits = reference["primitiveUnits"] == "objectBoundingBox"
                    val primitiveX = if (objectUnits) bounds.width() else 1f
                    val primitiveY = if (objectUnits) bounds.height() else 1f
                    val primitiveZ = if (objectUnits) hypot(bounds.width(), bounds.height()) * 0.70710677f else 1f
                    result = svgFilter(
                        reference, source.bitmap, source.scaleX * primitiveX, source.scaleY * primitiveY,
                        styleOf = ::definition,
                        budget = budget.filterWork,
                        colorFor = ::styleColor,
                        primitiveOriginX = ((if (objectUnits) bounds.left else 0f) - region.left) * source.scaleX,
                        primitiveOriginY = ((if (objectUnits) bounds.top else 0f) - region.top) * source.scaleY,
                        relativeWidth = if (objectUnits) 1f else drawing.viewport.width,
                        relativeHeight = if (objectUnits) 1f else drawing.viewport.height,
                        surfaceScaleX = source.scaleX,
                        surfaceScaleY = source.scaleY,
                        primitiveZScale = primitiveZ,
                        viewport = drawing.viewport,
                        imageFor = { node, pixels -> filterImage(node, pixels, source, drawing.viewport, bounds, objectUnits) },
                        backgroundFor = {
                            drawing.background?.let {
                                val matrix = drawing.toRoot()
                                val inverse = Matrix()
                                if (!matrix.invert(inverse)) return@let null
                                val input = surface(region, source.bitmap.width, source.bitmap.height)
                                try {
                                    input.canvas.concat(inverse)
                                    drawBackdrop(input.canvas, drawing)
                                    input.bitmap
                                } catch (failure: Throwable) {
                                    input.bitmap.recycle()
                                    throw failure
                                }
                            }
                        },
                        paintFor = { stroke ->
                            val property = if (stroke) "stroke" else "fill"
                            withScratchPaint(antiAlias = true) { paint ->
                                if (!configurePaint(paint, style[property], style, "$property-opacity", { bounds }, drawing, 1f)) {
                                    return@withScratchPaint null
                                }
                                val input = surface(region, source.bitmap.width, source.bitmap.height)
                                try {
                                    paint.style = Paint.Style.FILL
                                    input.canvas.drawRect(region.left, region.top, region.right, region.bottom, paint)
                                    input.bitmap
                                } catch (failure: Throwable) {
                                    input.bitmap.recycle()
                                    throw failure
                                }
                            }
                        },
                        softwareFiltering = softwareFiltering,
                        sampleClip = source.sampleClip,
                        filterBounds = source.filterBounds,
                    )
                }
                if (mask != null) {
                    source.canvas.getMatrix(sourceMatrix)
                    applyMask(result, sourceMatrix, mask, bounds, drawing.viewport, style)
                }
                val ownedCompositePaint = if (alpha < 1f || blend != null) {
                    Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                        this.alpha = (alpha * 255).roundToInt()
                        blendMode = blend
                    }
                } else null
                val compositePaint = ownedCompositePaint ?: bitmapPaint
                val canvas = drawing.canvas
                try {
                    if (deviceRegion == null) {
                        canvas.drawBitmap(result, null, region, compositePaint)
                    } else canvas.saved {
                        canvas.setMatrix(null)
                        canvas.drawBitmap(result, deviceRegion.left, deviceRegion.top, compositePaint)
                    }
                } finally {
                    ownedCompositePaint?.close()
                }
            } finally {
                if (result !== source.bitmap) result.recycle()
                source.bitmap.recycle()
            }
        } finally {
            budget.effectDepth--
        }
    }

    private fun tightenGaussianFilterRegion(
        canvas: Canvas,
        region: RectF,
        support: Pair<Float, Float>,
        painted: RectF?,
    ): RectF? {
        if (painted == null) return null
        if (painted.isEmpty) return RectF()
        val matrix = Matrix().also(canvas::getMatrix)
        val axes = floatArrayOf(1f, 0f, 0f, 1f)
        matrix.mapVectors(axes)
        val scaleX = hypot(axes[0].toDouble(), axes[1].toDouble())
        val scaleY = hypot(axes[2].toDouble(), axes[3].toDouble())
        if (!scaleX.isFinite() || !scaleY.isFinite() || scaleX <= 0.0 || scaleY <= 0.0) return null
        val marginX = support.first + (3.0 / scaleX).toFloat()
        val marginY = support.second + (3.0 / scaleY).toFloat()
        val inverse = if (axes[1] == 0f && axes[2] == 0f && axes[0] != 0f && axes[3] != 0f) {
            Matrix().takeIf { matrix.invert(it) }
        } else null
        fun snapToDevicePixels(rect: RectF) {
            if (inverse == null) return
            val device = RectF(rect).also(matrix::mapRect)
            device.set(floor(device.left), floor(device.top), ceil(device.right), ceil(device.bottom))
            inverse.mapRect(device)
            rect.set(device.left, device.top, device.right, device.bottom)
        }
        val tightened = RectF(
            painted.left - marginX,
            painted.top - marginY,
            painted.right + marginX,
            painted.bottom + marginY,
        ).also(::snapToDevicePixels)
        if (!tightened.intersect(region)) return RectF()
        val visible = RectF(canvas.clipBounds)
        if (visible.isEmpty) return RectF()
        visible.inset(-marginX, -marginY)
        snapToDevicePixels(visible)
        if (!tightened.intersect(visible)) return RectF()
        return tightened
    }

    private fun filterSurface(canvas: Canvas, region: RectF, node: SvgNode?): Surface? {
        if (region.isEmpty) return null
        if (node == null) return surface(canvas, region)
        val value = node["filterRes"] ?: return filterGrid(canvas, region)
        val resolution = try {
            svgNumbers(value)
        } catch (_: IllegalArgumentException) {
            return null
        }
        if (resolution.size !in 1..2 || resolution.any { it < 0f }) return null
        val width = resolution[0].toInt()
        val height = resolution.getOrElse(1) { resolution[0] }.toInt()
        if (width == 0 || height == 0) return null
        val scale = minOf(1.0, rasterSide.toDouble() / maxOf(width, height))
        return boundedFilterSurface(region, (width * scale).roundToInt().coerceAtLeast(1), (height * scale).roundToInt().coerceAtLeast(1))
    }

    private fun boundedFilterSurface(region: RectF, width: Int, height: Int): Surface {
        val area = width.toLong() * height
        if (area <= MAX_FILTER_PIXELS) return surface(region, width, height)
        val scale = sqrt(MAX_FILTER_PIXELS.toDouble() / area)
        val w = (width * scale).toInt().coerceIn(1, MAX_FILTER_PIXELS.toInt())
        val h = (height * scale).toInt().coerceIn(1, (MAX_FILTER_PIXELS / w).toInt())
        return surface(region, w, h)
    }

    // Filter Effects §9.4: an offscreen may have a fractional filter origin. Allocate its
    // complete pixel envelope, but apply the hard clip to sample centers at every stage.
    private fun filterGrid(canvas: Canvas, region: RectF): Surface {
        val matrix = Matrix().also(canvas::getMatrix)
        fun fitRegion(): Surface {
            val (width, height) = surfaceSize(canvas, region)
            return boundedFilterSurface(region, width, height)
        }
        if (!isAxisAlignedPositiveScale(matrix)) return fitRegion()
        val mapped = RectF(region).also(matrix::mapRect)
        val left = floor(mapped.left)
        val top = floor(mapped.top)
        val right = ceil(mapped.right)
        val bottom = ceil(mapped.bottom)
        val width = (right - left).toInt()
        val height = (bottom - top).toInt()
        if (width !in 1..rasterSide || height !in 1..rasterSide || width.toLong() * height > MAX_FILTER_PIXELS) return fitRegion()
        if (left == mapped.left && top == mapped.top && right == mapped.right && bottom == mapped.bottom) {
            return surface(region, width, height)
        }
        val inverse = Matrix()
        if (!matrix.invert(inverse)) return fitRegion()
        val grid = RectF(left, top, right, bottom).also(inverse::mapRect)
        if (grid.isEmpty) return fitRegion()
        mapped.offset(-left, -top)
        return surface(grid, width, height, mapped)
    }

    // The allocated pixel envelope is not the convolution domain or the tile period.
    private fun RectF.sampleClip(width: Int, height: Int): Rect? {
        val x0 = ceil(left - .5f).toInt()
        val y0 = ceil(top - .5f).toInt()
        val x1 = ceil(right - .5f).toInt()
        val y1 = ceil(bottom - .5f).toInt()
        if (x0 == 0 && y0 == 0 && x1 == width && y1 == height) return null
        return Rect(x0, y0, x1, y1)
    }

    private class FilterStage(
        val region: RectF, val node: SvgNode? = null, val functions: List<CssFilter.Function> = emptyList(),
    )

    private fun filterList(style: SvgStyle, viewport: SvgViewport): List<CssFilter>? =
        style["filter"]?.let { cssFilters(it, style, viewport) }?.takeIf { it.isNotEmpty() }

    // A reference starts a fresh SVG graph with its own region, sampling and SourceGraphic.
    // Consecutive CSS functions share the expanded painted area and one high-precision graph.
    private inline fun filterStages(
        filters: List<CssFilter>, style: SvgStyle, bounds: RectF, viewport: SvgViewport, painted: () -> RectF,
    ): List<FilterStage>? {
        val stages = ArrayList<FilterStage>()
        var index = 0
        while (index < filters.size) {
            when (val filter = filters[index++]) {
                is CssFilter.Reference -> {
                    val node = paintServer(filter.value, style, "filter")?.takeIf { it.name == "filter" } ?: return null
                    val reference = filterDefinition(node)
                    if (!effectApplies(reference, bounds, "filterUnits", "primitiveUnits")) continue
                    stages.add(FilterStage(effectRegion(reference, bounds, viewport, "filterUnits"), reference))
                }
                is CssFilter.Function -> {
                    val region = RectF(stages.lastOrNull()?.region ?: painted())
                    val functions = arrayListOf(filter)
                    while (index < filters.size) {
                        val next = filters[index] as? CssFilter.Function ?: break
                        functions.add(next)
                        index++
                    }
                    for (function in functions) expandFilterRegion(region, function)
                    stages.add(FilterStage(region, functions = functions))
                }
            }
        }
        return stages.takeIf { it.isNotEmpty() }
    }

    private fun filterDefinition(node: SvgNode): SvgNode {
        var target = uri(node)?.takeIf { it.name == "filter" }
        val baseAttrs = smilSample.xmlAttributesFor(node)
        val hasChildOverrides = !smilSample.isEmpty && node.children.any { smilSample.xmlAttributesFor(it) != null }
        if (target == null && baseAttrs == null && !hasChildOverrides) return node
        val attributes = LinkedHashMap(node.attributes)
        if (baseAttrs != null) attributes.putAll(baseAttrs)
        var children = node.children.takeIf { list -> list.any { filterPrimitiveArity(it.name) != null } }
        val visited = HashSet<SvgNode>().apply { add(node) }
        while (target != null && visited.add(target)) {
            require(visited.size <= SVG_MAX_REFERENCE_DEPTH) { "SVG filter inheritance exceeds limits" }
            for ((name, value) in target.attributes) if (name !in attributes) attributes[name] = value
            smilSample.xmlAttributesFor(target)?.forEach { (name, value) -> if (name !in attributes) attributes[name] = value }
            if (children == null) children = target.children.takeIf { list -> list.any { filterPrimitiveArity(it.name) != null } }
            target = uri(target)?.takeIf { it.name == "filter" } ?: break
        }
        val mappedChildren = children.orEmpty().map { prim ->
            val primOverrides = smilSample.xmlAttributesFor(prim)
            if (primOverrides == null) prim
            else SvgNode(prim.name, LinkedHashMap(prim.attributes).apply { putAll(primOverrides) }, prim.children, prim.text, prim.inTextSubtree, prim.xmlBase, prim.isXhtml, prim.namespace, prim.originalAttributes)
        }
        return SvgNode(node.name, attributes, mappedChildren)
    }

    private fun effectRegion(node: SvgNode, bounds: RectF, viewport: SvgViewport, units: String): RectF {
        val user = nodeAttr(node, units) == "userSpaceOnUse"
        val font = fontSize(definition(node))
        val x = coordinate(nodeAttr(node, "x") ?: "-10%", bounds.left, bounds.width(), viewport.width, user, font, viewport)
        val y = coordinate(nodeAttr(node, "y") ?: "-10%", bounds.top, bounds.height(), viewport.height, user, font, viewport)
        return RectF(
            x, y,
            x + size(nodeAttr(node, "width") ?: "120%", bounds.width(), viewport.width, user, font, viewport),
            y + size(nodeAttr(node, "height") ?: "120%", bounds.height(), viewport.height, user, font, viewport),
        )
    }

    // A null region imposes no additional limit on the painted bounds; an empty one hides them.
    private class Mask(val layers: List<MaskSource>, val border: BorderMask?, val region: RectF?)

    private class BorderMask(
        val image: EmbeddedImage?, val gradient: MaskGradient?, val size: SvgViewport,
        val patches: List<MaskBorderPatch>, val mode: String, val area: RectF,
    )

    private class MaskSource(
        val layer: SvgMaskLayer, val node: SvgNode?, val href: String?, val origin: RectF, val clip: RectF?,
    )

    private fun resolveMask(
        layers: List<SvgMaskLayer>, border: SvgMaskBorder?, style: SvgStyle, bounds: RectF, viewport: SvgViewport, canvas: Canvas?,
        strokeBounds: () -> RectF,
    ): Mask? {
        var region: RectF? = RectF()
        val stroke by lazy(strokeBounds)
        fun box(name: String): RectF = when (name) {
            "view-box" -> RectF(viewport.left, viewport.top, viewport.left + viewport.width, viewport.top + viewport.height)
            "border-box", "stroke-box" -> stroke
            "no-clip" -> RectF(requireNotNull(canvas).clipBounds)
            else -> bounds
        }
        val sources = layers.mapNotNull { layer ->
            require(--budget.remaining >= 0) { "SVG mask layers exceed limits" }
            val href = svgUrlHref(layer.image)
            val reference = href != null && '#' in href
            val node = if (reference) paintServer(layer.image, style, "mask-image")?.takeIf { it.name == "mask" } else null
            // SVG mask elements define their own region and content coordinates, independent of CSS image layout.
            val source = when {
                node != null && effectApplies(node, bounds, "maskUnits", "maskContentUnits") -> {
                    // CSS Masking §9.1: only a specified region establishes a clip. The
                    // -10% / 120% defaults fill in missing attributes of a partial region.
                    val clip = if (nodeAttr(node, "x") == null && nodeAttr(node, "y") == null &&
                        nodeAttr(node, "width") == null && nodeAttr(node, "height") == null
                    ) null else effectRegion(node, bounds, viewport, "maskUnits")
                    MaskSource(layer, node, null, bounds, clip)
                }
                node != null && layers.size == 1 -> return@mapNotNull null
                reference || layer.image.equals("none", true) -> MaskSource(layer, null, null, bounds, noBounds)
                else -> MaskSource(layer, null, href, box(layer.origin), box(layer.clip))
            }
            if (source.clip == null) region = null
            else if (!source.clip.isEmpty) region?.union(source.clip)
            source
        }
        val borderMask = border?.let { resolveMaskBorder(it, style, stroke, viewport) }
        if (borderMask != null) {
            val current = region
            if (current == null || sources.isEmpty()) region = RectF(borderMask.area)
            else if (!current.intersect(borderMask.area)) current.setEmpty()
        }
        return if (sources.isEmpty() && borderMask == null) null else Mask(sources, borderMask, region)
    }

    private fun resolveMaskBorder(border: SvgMaskBorder, style: SvgStyle, stroke: RectF, viewport: SvgViewport): BorderMask? {
        val origin = style.referenceOrigin("mask-border-source")
        val href = svgUrlHref(border.source)
        val image = if (href != null) loadImage(href, origin?.document, origin?.xmlBase, origin?.stylesheetUri) ?: return null else null
        val gradient = if (image == null) maskGradient(border.source) ?: return null else null
        val font = fontSize(style)
        val area = border.area(stroke, font, viewport)
        val dimensions = image?.dimensions
        val size = dimensions?.resolve(null, null, area.width(), area.height()) ?: SvgViewport(area.width(), area.height())
        if (size.width <= 0f || size.height <= 0f || !size.width.isFinite() || !size.height.isFinite()) return null
        val patches = border.patches(area, size.width, size.height, dimensions?.width != null, dimensions?.height != null, font, viewport)
        return BorderMask(image, gradient, size, patches, border.mode, area)
    }

    private fun applyMask(bitmap: Bitmap, toDevice: Matrix, mask: Mask, bounds: RectF, viewport: SvgViewport, style: SvgStyle) {
        val layers = mask.layers
        val width = bitmap.width
        val height = bitmap.height
        if (layers.size == 1) {
            val source = layers.first()
            val raster = SvgMaskRaster(allocate(width, height), source.layer.mode, source.layer.composite)
            try {
                drawMaskLayer(raster, source, toDevice, bounds, viewport, style)
                when {
                    !raster.luminance -> Canvas(bitmap).drawBitmap(raster.bitmap, 0f, 0f, intersectPaint)
                    raster.linear -> SvgMaskPixels(width, height, streaming = false).composite(bitmap, listOf(raster))
                    else -> Canvas(bitmap).drawLuminanceMask(raster.bitmap)
                }
            } finally {
                raster.bitmap.recycle()
            }
        } else if (layers.isNotEmpty()) {
            // Charge the same intermediate plane regardless of backend or batching.
            chargePixels(width, height)
            val area = width.toLong() * height
            require(area <= Int.MAX_VALUE) { "SVG mask exceeds size limits" }
            // Streaming holds a bitmap and a full float plane. Bound the extra retained
            // pixels beyond those two surfaces as well as the depth of the shader tree.
            val extraPixels = area * (layers.size - 2)
            val stream = layers.size > MAX_MASK_SHADER_INPUTS || extraPixels > budget.availableMaskBatchPixels
            val buffer = if (stream) SvgMaskPixels(width, height, streaming = true) else null
            val batch = ArrayList<SvgMaskRaster>(if (stream) 1 else layers.size)
            if (!stream) budget.availableMaskBatchPixels -= extraPixels
            try {
                for (index in layers.indices.reversed()) {
                    val source = layers[index]
                    val raster = SvgMaskRaster(allocate(width, height), source.layer.mode, source.layer.composite)
                    batch.add(raster)
                    drawMaskLayer(raster, source, toDevice, bounds, viewport, style)
                    if (buffer != null) {
                        buffer.composite(bitmap, batch, first = index == layers.lastIndex, last = index == 0)
                        batch.clear()
                        raster.bitmap.recycle()
                    }
                }
                if (!stream) compositeMasks(bitmap, batch)
            } finally {
                if (!stream) budget.availableMaskBatchPixels += extraPixels
                for (layer in batch) layer.bitmap.recycle()
            }
        }
        mask.border?.let { applyMaskBorder(bitmap, toDevice, it, viewport, style) }
    }

    private fun drawMaskLayer(
        raster: SvgMaskRaster, source: MaskSource, toDevice: Matrix, bounds: RectF, viewport: SvgViewport, style: SvgStyle,
    ) {
        if (source.clip?.isEmpty == true) return
        val canvas = Canvas(raster.bitmap)
        canvas.concat(toDevice)
        if (source.clip != null) canvas.clipRect(source.clip)
        val node = source.node
        if (node == null) {
            drawMaskImage(source, canvas, viewport, style)
            return
        }
        visit(node, active, Unit) {
            val objectUnits = nodeAttr(node, "maskContentUnits") == "objectBoundingBox"
            if (objectUnits) canvas.concat(boundsMatrix(bounds))
            val definition = definition(node)
            if (source.layer.mode == "match-source") raster.luminance = definition["mask-type"] != "alpha"
            raster.linear = raster.luminance && definition["color-interpolation"].equals("linearRGB", ignoreCase = true)
            // CSS Masking §9.1: opacity, filter and display do not apply to the mask
            // element itself. Its children still paint with their own computed styles.
            drawChildren(node, definition, SvgDrawing(canvas,
                if (objectUnits) viewport.userCoordinates(1f, 1f) else viewport, target = raster.bitmap))
        }
    }

    private fun applyMaskBorder(bitmap: Bitmap, matrix: Matrix, border: BorderMask, viewport: SvgViewport, style: SvgStyle) {
        // CSS Masking §8.1: the border and regular mask affect the source independently.
        val mask = allocate(bitmap.width, bitmap.height)
        try {
            val canvas = Canvas(mask)
            canvas.concat(matrix)
            val font = fontSize(style)
            for (patch in border.patches) {
                val source = patch.source
                if (source == null) {
                    val clip = patch.clip
                    withScratchPaint(antiAlias = false) { paint ->
                        paint.style = Paint.Style.FILL
                        paint.color = Color.rgb(255, 255, 255)
                        canvas.drawRect(clip.left, clip.top, clip.right, clip.bottom, paint)
                    }
                    continue
                }
                val tile = patch.tile ?: continue
                drawTiles(tile, patch.clip, canvas) { target, rect ->
                    val sx = rect.width() / source.width()
                    val sy = rect.height() / source.height()
                    target.saved {
                        target.clipRect(rect)
                        target.translate(rect.left - source.left * sx, rect.top - source.top * sy)
                        target.scale(sx, sy)
                        val full = RectF(0f, 0f, border.size.width, border.size.height)
                        val image = border.image
                        if (image != null) drawEmbedded(image, full, target, style)
                        else border.gradient?.draw(target, full, viewport, font, style, ::allocate)
                    }
                }
            }
            val target = Canvas(bitmap)
            if (border.mode == "luminance") target.drawLuminanceMask(mask)
            else target.drawBitmap(mask, 0f, 0f, intersectPaint)
        } finally {
            mask.recycle()
        }
    }

    private fun drawMaskImage(source: MaskSource, canvas: Canvas, viewport: SvgViewport, style: SvgStyle) {
        val href = source.href
        val origin = style.referenceOrigin("mask-image")
        val image = if (href != null) loadImage(href, origin?.document, origin?.xmlBase, origin?.stylesheetUri) ?: return else null
        val gradient = if (image == null) maskGradient(source.layer.image) ?: return else null
        drawImageTiles(image, gradient, source.origin, requireNotNull(source.clip), source.layer.position, source.layer.size,
            source.layer.repeat, canvas, viewport, style)
    }

    private fun drawImageTiles(
        image: EmbeddedImage?, gradient: MaskGradient?, area: RectF, clipBounds: RectF,
        position: String, size: String, repeat: String, canvas: Canvas, viewport: SvgViewport, style: SvgStyle,
    ) {
        val font = fontSize(style)
        val tile = maskTile(position, size, repeat, area, font, viewport, image?.dimensions?.ratio) { width, height ->
            image?.dimensions?.resolve(width, height, area.width(), area.height())
                ?: SvgViewport(width ?: area.width(), height ?: area.height())
        } ?: return
        drawTiles(tile, clipBounds, canvas) { target, rect ->
            if (image != null) drawEmbedded(image, rect, target, style, clip = rect)
            else gradient?.draw(target, rect, viewport, font, style, ::allocate)
        }
    }

    private inline fun drawTiles(tile: MaskTile, clipBounds: RectF, canvas: Canvas, paint: (Canvas, RectF) -> Unit) {
        val rect = tile.rect
        val clip = RectF(clipBounds)
        if (tile.stepX == 0f && !clip.intersect(rect.left, clip.top, rect.right, clip.bottom)) return
        if (tile.stepY == 0f && !clip.intersect(clip.left, rect.top, clip.right, rect.bottom)) return
        if (rect.left <= clip.left && rect.top <= clip.top && rect.right >= clip.right && rect.bottom >= clip.bottom) {
            if (rect == clip) paint(canvas, rect) else canvas.saved {
                canvas.clipRect(clip)
                paint(canvas, rect)
            }
            return
        }
        // Rasterize one period, including any space gutter. Even a subpixel tile costs one draw.
        val period = RectF(0f, 0f, maxOf(tile.stepX, rect.width()), maxOf(tile.stepY, rect.height()))
        val cell = surface(canvas, period)
        try {
            paint(cell.canvas, RectF(0f, 0f, rect.width(), rect.height()))
            val shader = BitmapShader(cell.bitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
            shader.setLocalMatrix(Matrix().apply {
                preTranslate(rect.left, rect.top)
                preScale(period.width() / cell.bitmap.width, period.height() / cell.bitmap.height)
            })
            val path = Path().apply { addRect(clip.left, clip.top, clip.right, clip.bottom, Path.Direction.CW) }
            withScratchPaint(antiAlias = false) { paint ->
                paint.style = Paint.Style.FILL
                paint.alpha = 255
                paint.shader = shader
                canvas.drawPath(path, paint)
            }
        } finally {
            cell.bitmap.recycle()
        }
    }

    private fun foreignObjectRect(node: SvgNode, style: SvgStyle, viewport: SvgViewport): RectF? {
        val width = imageDimension(style, "width", viewport.width, viewport) ?: return null
        val height = imageDimension(style, "height", viewport.height, viewport) ?: return null
        val left = x(node, style, "x", viewport)
        val top = y(node, style, "y", viewport)
        val right = left + width
        val bottom = top + height
        require(right.isFinite() && bottom.isFinite()) { "Invalid foreignObject geometry" }
        return RectF(left, top, right, bottom).takeUnless(RectF::isEmpty)
    }

    private fun drawForeignObject(node: SvgNode, style: SvgStyle, drawing: SvgDrawing, rect: RectF) {
        val canvas = drawing.canvas
        val viewport = drawing.viewport.userCoordinates(rect.width(), rect.height())
        val inner = SvgDrawing(canvas, viewport, drawing.deviceToRoot, drawing.background, drawing.backgroundBounds,
            drawing.backgroundUnderlay, drawing.target)
        val owner = stylesFor(node)
        canvas.saved {
            if (style["overflow"] != "visible") canvas.clipRect(viewportClip(rect, style, drawing.viewport))
            canvas.translate(rect.left, rect.top)
            SvgForeignContent(
                canvas, viewport, owner,
                charge = { work ->
                    budget.remaining -= work
                    require(budget.remaining >= 0) { "SVG expansion exceeds limits" }
                },
                shapeText = { textNode, textStyle, layout ->
                    trackTextRuns(svgText(textNode, textStyle, viewport, owner, inlineLayout = layout) { null })
                },
                drawText = { runs -> drawText(inner, runs) },
                image = { child, childStyle, width, height -> foreignImage(child, childStyle, width, height, inner) },
                background = { rect, area, css, backgroundStyle, gradient, position, size, repeat ->
                    val href = svgUrlHref(css)
                    val origin = backgroundStyle.referenceOrigin("background-image")
                    val image = href?.let { loadImage(it, origin?.document, origin?.xmlBase, origin?.stylesheetUri) }
                    if (image != null || gradient != null) drawImageTiles(
                        image, gradient, area, rect, position, size, repeat, canvas, viewport, backgroundStyle,
                    )
                },
                opacityLayer = { alpha, bounds -> saveOpacityLayer(canvas, alpha, bounds) },
            ).draw(node, style)
        }
    }

    private fun foreignImage(node: SvgNode, style: SvgStyle, width: Float?, height: Float?, drawing: SvgDrawing): SvgForeignImage? {
        if (node.isXhtml) {
            val href = node["src"]?.takeIf(String::isNotEmpty) ?: return null
            val image = loadImage(href, stylesFor(node).sourceDocument, node.xmlBase) ?: return null
            val size = image.dimensions.resolve(width, height, 300f, 150f)
            return SvgForeignImage(size) { rect ->
                val fitted = imageObjectRect(image, rect, style, drawing.viewport)
                drawEmbedded(image, fitted, drawing.canvas, style, clip = rect)
            }
        }
        val box = readViewBox(node["viewBox"])?.takeUnless(RectF::isEmpty)
        val dimensions = EmbeddedImageSize(null, null, box?.let { it.width() / it.height() })
        return SvgForeignImage(dimensions.resolve(width, height, 300f, 150f)) { rect ->
            draw(node, drawing, null, viewportOverride = rect, resolved = style)
        }
    }

    private fun drawImage(node: SvgNode, style: SvgStyle, drawing: SvgDrawing) {
        val rect = imageRect(node, style, drawing.viewport) ?: return
        val href = node["href"] ?: return
        val clip = if (style["overflow"] == "visible") null else viewportClip(rect, style, drawing.viewport)
        val canvas = drawing.canvas
        canvas.saved {
            if (clip != null) canvas.clipRect(clip)
            drawViewportFill(canvas, rect, style)
            val image = loadImage(href, stylesFor(node).sourceDocument, node.xmlBase, rasterStyle = style) ?: return@saved
            val fitted = imageObjectRect(image, rect, style, drawing.viewport)
            drawSvgImage(image, fitted, node, canvas, style)
        }
    }

    private fun imageObjectRect(image: EmbeddedImage, rect: RectF, style: SvgStyle, viewport: SvgViewport): RectF =
        image.dimensions.objectRect(rect, CssObjectFit.parse(style["object-fit"]) ?: CssObjectFit.Fill,
            style["object-position"], fontSize(style), viewport)

    private fun viewportFillColor(style: SvgStyle): Int? {
        val color = styleColor(style, "viewport-fill") ?: return null
        return withAlpha(color, opacity(style["viewport-fill-opacity"])).takeUnless { Color.alpha(it) == 0 }
    }

    private fun drawViewportFill(canvas: Canvas, rect: RectF, style: SvgStyle) {
        val ink = viewportFillColor(style) ?: return
        viewportPaint.color = ink
        canvas.drawRect(rect.left, rect.top, rect.right, rect.bottom, viewportPaint)
    }

    private fun imageRect(node: SvgNode, style: SvgStyle, viewport: SvgViewport): RectF? {
        val width = imageDimension(style, "width", viewport.width, viewport)
        val height = imageDimension(style, "height", viewport.height, viewport)
        if (width != null && width <= 0f || height != null && height <= 0f) return null
        val left = x(node, style, "x", viewport)
        val top = y(node, style, "y", viewport)
        if (width != null && height != null) return RectF(left, top, left + width, top + height).takeUnless(RectF::isEmpty)
        val href = nodeAttr(node, "href") ?: return null
        val image = loadImage(href, stylesFor(node).sourceDocument, node.xmlBase, rasterStyle = style) ?: return null
        val size = image.dimensions.resolve(width, height, 300f, 150f)
        require(size.width.isFinite() && size.height.isFinite()) { "Invalid SVG image size" }
        return RectF(left, top, left + size.width, top + size.height).takeUnless(RectF::isEmpty)
    }

    private fun filterImage(
        node: SvgNode,
        rect: Rect,
        source: Surface,
        viewport: SvgViewport,
        bounds: RectF,
        objectUnits: Boolean,
    ): Bitmap? {
        val href = nodeAttr(node, "href") ?: return null
        val nodeStyle = definition(node)
        val target = if ('#' in href && !href.startsWith("data:", ignoreCase = true)) uri(node) else null
        val embedded = if (target == null) {
            loadImage(href, stylesFor(node).sourceDocument, node.xmlBase, rasterStyle = nodeStyle) ?: return null
        } else null
        val bitmap = allocate(source.bitmap.width, source.bitmap.height)
        var drawn = false
        try {
            val canvas = Canvas(bitmap)
            canvas.clipRect(rect)
            val matrix = Matrix()
            source.canvas.getMatrix(matrix)
            if (target != null) {
                canvas.concat(matrix)
                if (objectUnits) canvas.concat(boundsMatrix(bounds))
                val targetViewport = if (objectUnits) viewport.userCoordinates(1f, 1f) else viewport
                draw(target, SvgDrawing(canvas, targetViewport, target = bitmap), null)
            } else if (embedded != null) {
                val inverse = Matrix()
                if (matrix.invert(inverse)) {
                    val userRect = RectF(rect)
                    inverse.mapRect(userRect)
                    canvas.concat(matrix)
                    drawSvgImage(embedded, userRect, node, canvas, nodeStyle)
                } else {
                    drawSvgImage(embedded, RectF(rect), node, canvas, nodeStyle)
                }
            }
            drawn = true
            return bitmap
        } finally {
            if (!drawn) bitmap.recycle()
        }
    }

    private fun drawSvgImage(image: EmbeddedImage, rect: RectF, node: SvgNode, canvas: Canvas, style: SvgStyle) {
        val specified = SvgAspectRatio.parse(nodeAttr(node, "preserveAspectRatio"), allowDefer = true) ?: SvgAspectRatio.Default
        val aspect = if (image is EmbeddedImage.Vector && specified.defer) image.renderer.rootAspectRatio() ?: specified else specified
        val renderingRect = image.dimensions.svgImageRect(rect, aspect)
        drawEmbedded(image, renderingRect, canvas, style, stretchImage = true)
    }

    private fun drawEmbedded(
        image: EmbeddedImage, rect: RectF, canvas: Canvas, style: SvgStyle, clip: RectF? = null, stretchImage: Boolean = false,
    ) {
        if (rect.isEmpty || !rect.left.isFinite() || !rect.top.isFinite() || !rect.right.isFinite() || !rect.bottom.isFinite()) return
        canvas.saved {
            if (clip != null) canvas.clipRect(clip)
            when (image) {
                is EmbeddedImage.Raster -> {
                    val paint = when (style["image-rendering"]) {
                        "pixelated", "crisp-edges", "optimizespeed" -> nearestBitmapPaint
                        "high-quality" -> highQualityBitmapPaint
                        else -> bitmapPaint
                    }
                    canvas.drawBitmap(image.raster.bitmap, null, rect, paint)
                }
                is EmbeddedImage.Vector -> {
                    canvas.translate(rect.left, rect.top)
                    val viewport = SvgViewport(rect.width(), rect.height())
                    val renderer = image.renderer
                    if (renderer.trackColorLayers || renderer.styles.hasMediaQueries) {
                        drawTrackedLayer(SvgDrawing(canvas, viewport), 1f, null, null) { target ->
                            renderer.drawRoot(target.canvas, viewport, target.target, stretchImage)
                        }
                    } else renderer.drawRoot(canvas, viewport, stretchImage = stretchImage)
                }
            }
        }
    }

    private fun loadImage(
        href: String, source: SvgDocument?, xmlBase: SvgXmlBase?, baseUri: String? = null, rasterStyle: SvgStyle? = null,
    ): EmbeddedImage? {
        val path = resourcePath(href, source, xmlBase, baseUri) ?: return null
        if (!canLoadResource(path, source)) return null
        val resource = resource(path, svgImageMimeTypes) ?: return null
        if (resource.mediaType != SVG_MIME_TYPE) {
            val profile = rasterStyle?.let(::rasterProfile)
            if (profile != null) {
                val samples = budget.rasterSamples
                if (path !in samples) samples[path] = svgRasterSamples(resource.bytes, resource.mediaType)
                val raster = samples[path]
                val compatible = when (profile) {
                    SvgSourceProfile.Srgb -> raster?.channels == 1 || raster?.channels == 3
                    is SvgIccProfile -> profile.rasterChannels != 0 && profile.rasterChannels == raster?.channels
                }
                val jpegProfile = if (raster?.channels == 4) (profile as? SvgIccProfile)?.jpegProfile else null
                val absoluteCmyk = (profile as? SvgIccProfile)?.takeIf { raster?.channels == 4 && it.requiresAbsoluteCmykSamples }
                if (raster != null && compatible && (raster.channels != 4 || jpegProfile != null || absoluteCmyk != null) &&
                    (profile is SvgIccProfile || raster.bytes !== resource.bytes)
                ) {
                    val key = ProfiledImageKey(path, profile)
                    val cache = profiledImages ?: HashMap<ProfiledImageKey, EmbeddedImage.Raster?>().also { profiledImages = it }
                    if (key !in cache) {
                        cache[key] = when {
                            absoluteCmyk != null -> decodeAbsoluteCmykJpeg(raster.bytes, absoluteCmyk, rasterSide,
                                chargeSource = { pixels ->
                                    if (pixels > budget.remainingCmykSourcePixels) false else {
                                        budget.remainingCmykSourcePixels -= pixels
                                        true
                                    }
                                }, chargePixels = { w, h -> chargePixels(w, h) },
                            )?.let(EmbeddedImage::Raster)
                            jpegProfile != null -> jpegWithProfile(raster.bytes, jpegProfile)?.let { decodeRaster(it, resource.mediaType) }
                            else -> decodeRaster(raster.bytes, resource.mediaType, (profile as? SvgIccProfile)?.rasterTransform())
                        }
                    }
                    cache[key]?.let { return it }
                    if (raster.channels != 4 && raster.bytes === resource.bytes) return null
                }
            }
            if (path in loadedImages) return loadedImages[path]
            return decodeRaster(resource.bytes, resource.mediaType).also { loadedImages[path] = it }
        }
        if (imageDepth >= 8) return null
        val fragment = href.substringAfter('#', "").takeIf(String::isNotEmpty)
        val key = if (fragment == null) path else "$path#$fragment"
        if (key in loadedImages) return loadedImages[key]
        val target = resourceDocument(path, resource.bytes) ?: return null
        require(--budget.remaining >= 0) { "SVG image reference work exceeds limits" }
        return decodeVector(target, fragment).also { loadedImages[key] = it }
    }

    private fun decodeVector(document: SvgDocument, fragment: String?): EmbeddedImage.Vector? = try {
        val view = fragment?.let(document::resolveView)
        val box = view?.box ?: document.root["viewBox"]?.let { svgViewBox(it) }
        if (box?.isEmpty == true) null else embeddedVector(document, view, box)
    } catch (_: IllegalArgumentException) {
        // An invalid image document or fragment does not invalidate the containing SVG.
        null
    }

    private fun embeddedVector(document: SvgDocument, view: SvgView?, box: RectF?): EmbeddedImage.Vector {
        // SVG images are processed in secure static mode, including when the outer SVG has external resolvers.
        val renderer = SvgRenderer(document, rasterSide, maxBytes, budget, imageDepth + 1, view,
            darkMode = darkMode, defaultFontFamily = defaultFontFamily)
        val style = renderer.definition(document.root)
        val width = imageDimension(style, "width", Float.NaN)
        val height = imageDimension(style, "height", Float.NaN)
        val ratio = if (width != null && height != null && width > 0f && height > 0f) width / height
            else box?.let { it.width() / it.height() }
        return EmbeddedImage.Vector(renderer, EmbeddedImageSize(width, height, ratio))
    }

    private fun decodeRaster(payload: ByteArray, mime: String, transform: ((Int) -> Int)? = null): EmbeddedImage.Raster? =
        decodeSvgRaster(payload, mime, rasterSide, transform = transform,
            chargePixels = { width, height -> chargePixels(width, height) },
            chargeInflatedBytes = { bytes ->
                require(bytes <= budget.remainingInflatedPngBytes) { "SVG PNG decode work budget exceeded" }
                budget.remainingInflatedPngBytes -= bytes
            },
        )?.let(EmbeddedImage::Raster)

    // SVG WG 2026-10-20 and 2026-10-30 (#1224): synthesize in image context only,
    // resolving each specified axis against the image viewport and filling in a missing axis with 100%.
    private fun synthesizedImageViewBox(root: SvgNode, viewport: SvgViewport): RectF? {
        val style = definition(root)
        val width = imageDimension(style, "width", viewport.width, viewport) ?: viewport.width
        val height = imageDimension(style, "height", viewport.height, viewport) ?: viewport.height
        if (width <= 0f || height <= 0f || width == viewport.width && height == viewport.height) return null
        return RectF(0f, 0f, width, height)
    }

    private val parsedViewBoxes by lazy { HashMap<String, RectF?>() }
    private val simpleTransformCache = HashMap<String, Matrix>()

    private fun readViewBox(value: String?): RectF? {
        if (value == null) return null
        if (value !in parsedViewBoxes) parsedViewBoxes[value] = svgViewBox(value, strictSyntax = input == SvgInput.Readme)
        return parsedViewBoxes[value]
    }

    private fun activeView(node: SvgNode, viewportOverride: RectF?): SvgView? =
        view?.takeIf { node === document.root && viewportOverride === rootViewportRect }

    private fun viewBox(node: SvgNode, viewportOverride: RectF?): RectF? =
        activeView(node, viewportOverride)?.box ?: readViewBox(nodeAttr(node, "viewBox"))
            ?: imageViewBox?.takeIf { node === document.root && viewportOverride === rootViewportRect }

    private fun rootAspectRatio(): SvgAspectRatio? =
        view?.aspectRatio ?: SvgAspectRatio.parse(nodeAttr(document.root, "preserveAspectRatio"))

    private fun viewportAspectRatio(node: SvgNode, viewportOverride: RectF?): SvgAspectRatio? {
        // SVG 2 §12.3 overrides the inner aspect ratio for SVG <image>; CSS images keep it.
        if (stretchImageViewBox && node === document.root && viewportOverride === rootViewportRect) return SvgAspectRatio.Stretch
        return activeView(node, viewportOverride)?.aspectRatio ?: SvgAspectRatio.parse(nodeAttr(node, "preserveAspectRatio"))
    }

    private fun viewport(node: SvgNode, style: SvgStyle, relative: SvgViewport): RectF {
        val left = x(node, style, "x", relative)
        val top = y(node, style, "y", relative)
        val size = fontSize(style)
        val width = svgGeometrySize(nodeAttr(node, "width"), relative.width, relative.width, size, relative)
        val height = svgGeometrySize(nodeAttr(node, "height"), relative.height, relative.height, size, relative)
        return RectF(left, top, left + width, top + height)
    }

    private fun useViewport(node: SvgNode, style: SvgStyle, target: SvgNode, relative: SvgViewport): RectF? {
        if (target.name != "svg" && target.name != "symbol") return null
        // In a nested SVG viewport these are XML attributes, not CSS sizing properties.
        val size = fontSize(style)
        val instanceStyle = stylesFor(target).resolve(target, style, useRoot = true)
        val instanceSize = fontSize(instanceStyle)
        val width = svgGeometrySize(nodeAttr(node, "width"), relative.width, Float.NaN, size, relative).let {
            if (it.isNaN()) svgGeometrySize(nodeAttr(target, "width"), relative.width, relative.width, instanceSize, relative) else it
        }
        val height = svgGeometrySize(nodeAttr(node, "height"), relative.height, Float.NaN, size, relative).let {
            if (it.isNaN()) svgGeometrySize(nodeAttr(target, "height"), relative.height, relative.height, instanceSize, relative) else it
        }
        val left = x(target, instanceStyle, "x", relative)
        val top = y(target, instanceStyle, "y", relative)
        val rect = RectF(left, top, left + width, top + height)
        if (target.name != "symbol") return rect
        val refX = nodeAttr(target, "refX")
        val refY = nodeAttr(target, "refY")
        if (rect.isEmpty || refX == null && refY == null) return rect
        val box = readViewBox(nodeAttr(target, "viewBox"))
        if (box?.isEmpty == true) return rect
        val inner = innerViewport(rect, box, relative)
        val anchorX = viewportReference(refX, inner, instanceSize, horizontal = true, default = Float.NaN)
        val anchorY = viewportReference(refY, inner, instanceSize, horizontal = false, default = Float.NaN)
        val anchor = floatArrayOf(if (anchorX.isNaN()) 0f else anchorX, if (anchorY.isNaN()) 0f else anchorY)
        viewportMatrix(rect, box, SvgAspectRatio.parse(nodeAttr(target, "preserveAspectRatio"))).mapPoints(anchor)
        rect.offset(if (anchorX.isNaN()) 0f else left - anchor[0], if (anchorY.isNaN()) 0f else top - anchor[1])
        return rect
    }

    private fun resolveOffsetPathReference(url: String, style: SvgStyle, viewport: SvgViewport): ResolvedMotionPath? {
        val target = paintServer(url, style, "offset-path") ?: return null
        if (!motionPathRefs.add(target)) return null
        return try {
            val targetStyle = definition(target)
            val geometry = svgShape(target, viewport, value = targetStyle::get, smilSample = smilSample) ?: return null
            val path = geometry.path
            drawingTransform(target, targetStyle, viewport) { stroked ->
                if (stroked) strokeReferenceBounds(geometry, targetStyle, viewport, budget) else path.svgBounds()
            }?.let(path::transform)
            ResolvedMotionPath(path, geometry.singleClosedSubpath, targetStyle.authorPathLength())
        } finally {
            motionPathRefs.remove(target)
        }
    }

    private fun drawingTransform(node: SvgNode, style: SvgStyle, viewport: SvgViewport, bounds: (Boolean) -> RectF?): Matrix? {
        val base = elementTransform(
            node = node,
            style = style,
            viewport = viewport,
            shapeResolver = if (style.hasActiveMotionPath()) { url -> resolveOffsetPathReference(url, style, viewport) } else null,
            xmlTransform = nodeAttr(node, "transform"),
            simpleTransformCache = simpleTransformCache,
            bounds = bounds,
        )
        val smilSupplemental = smilSample.supplementalTransform(node)
        val smilMotion = smilSample.motionMatrix(node)
        val needsMutate = smilMotion != null || smilSupplemental != null || node.name == "use"
        var combined = if (base != null && needsMutate) Matrix(base) else base
        if (smilMotion != null) {
            combined = (combined ?: Matrix()).apply { preConcat(smilMotion) }
        }
        if (smilSupplemental != null) {
            combined = (combined ?: Matrix()).apply { preConcat(smilSupplemental) }
        }
        return useTranslation(combined, node, style, viewport)
    }

    // SVG 2 §5.5.2: the supplemental transform also applies to effects on the host.
    private fun useTranslation(matrix: Matrix?, node: SvgNode, style: SvgStyle, viewport: SvgViewport): Matrix? {
        if (node.name != "use") return matrix
        val dx = x(node, style, "x", viewport)
        val dy = y(node, style, "y", viewport)
        if (dx == 0f && dy == 0f) return matrix
        return (matrix ?: Matrix()).apply { preTranslate(dx, dy) }
    }

    private fun x(node: SvgNode, style: SvgStyle, key: String, viewport: SvgViewport, default: Float = 0f): Float =
        svgLength(style[key] ?: nodeAttr(node, key), viewport.width, default, fontSize(style), viewport)

    private fun y(node: SvgNode, style: SvgStyle, key: String, viewport: SvgViewport, default: Float = 0f): Float =
        svgLength(style[key] ?: nodeAttr(node, key), viewport.height, default, fontSize(style), viewport)

    private class Surface(
        val bitmap: Bitmap, val canvas: Canvas, val scaleX: Float, val scaleY: Float,
        val region: RectF, val sampleClip: Rect?, val filterBounds: RectF?,
    )

    private data class PatternTileKey(
        val node: SvgNode,
        val region: RectF,
        val viewport: SvgViewport,
        val pixelWidth: Int,
        val pixelHeight: Int,
        val contentScaleX: Float,
        val contentScaleY: Float,
    )

    private fun surface(target: Canvas, region: RectF): Surface {
        val (width, height) = surfaceSize(target, region)
        return surface(region, width, height)
    }

    private fun surfaceSize(
        target: Canvas, region: RectF, extraTransform: Matrix? = null, contextToDevice: Matrix? = null,
    ): Pair<Int, Int> {
        require(!region.isEmpty && region.width().isFinite() && region.height().isFinite())
        val transform = if (contextToDevice == null) Matrix().also(target::getMatrix) else Matrix(contextToDevice)
        if (extraTransform != null) transform.preConcat(extraTransform)
        val axes = floatArrayOf(region.width(), 0f, 0f, region.height())
        transform.mapVectors(axes)
        val desiredWidth = hypot(axes[0].toDouble(), axes[1].toDouble())
        val desiredHeight = hypot(axes[2].toDouble(), axes[3].toDouble())
        require(desiredWidth.isFinite() && desiredHeight.isFinite())
        val reduction = minOf(1.0, rasterSide / maxOf(desiredWidth, desiredHeight))
        val width = ceil(desiredWidth * reduction).toInt().coerceIn(1, rasterSide)
        val height = ceil(desiredHeight * reduction).toInt().coerceIn(1, rasterSide)
        return width to height
    }

    private fun surface(region: RectF, width: Int, height: Int, filterBounds: RectF? = null): Surface {
        val sampleClip = filterBounds?.sampleClip(width, height)
        val bitmap = allocate(width, height)
        val scaleX = width / region.width()
        val scaleY = height / region.height()
        val canvas = Canvas(bitmap)
        if (sampleClip != null) canvas.clipRect(sampleClip)
        canvas.scale(scaleX, scaleY)
        canvas.translate(-region.left, -region.top)
        return Surface(bitmap, canvas, scaleX, scaleY, region, sampleClip, filterBounds)
    }

    private fun allocate(width: Int, height: Int): Bitmap {
        chargePixels(width, height)
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    }

    private fun drawBackdrop(canvas: Canvas, drawing: SvgDrawing) {
        drawing.backgroundUnderlay?.let { drawBackdrop(canvas, it) }
        val bitmap = drawing.background ?: return
        canvas.saved {
            drawing.deviceToRoot?.let(canvas::concat)
            drawing.backgroundBounds?.let { if (!canvas.clipPath(it)) return@saved }
            chargePixels(bitmap.width, bitmap.height)
            canvas.drawMutableBitmap(bitmap, bitmapPaint)
        }
    }

    private fun saveOpacityLayer(canvas: Canvas, alpha: Float, paintedBounds: RectF?, blend: BlendMode? = null): Int {
        val matrix = Matrix()
        val clip = deviceLayerBounds(canvas, matrix, paintedBounds)
        chargePixels(clip.width().toInt(), clip.height().toInt())
        val count = canvas.save()
        clipToDeviceBounds(canvas, matrix, clip.left, clip.top, clip.right, clip.bottom)
        if (!clip.isEmpty) {
            val opacity = (alpha * 255).roundToInt()
            if (blend == null) canvas.saveLayerAlpha(null, opacity)
            else {
                val paint = Paint().apply {
                    this.alpha = opacity
                    blendMode = blend
                }
                try {
                    canvas.saveLayer(null, paint)
                } finally {
                    paint.close()
                }
            }
        }
        return count
    }

    private fun deviceLayerBounds(canvas: Canvas, matrix: Matrix, paintedBounds: RectF?): RectF {
        canvas.getMatrix(matrix)
        val clip = RectF(canvas.clipBounds)
        matrix.mapRect(clip)
        if (paintedBounds != null) {
            val deviceBounds = RectF(paintedBounds)
            matrix.mapRect(deviceBounds)
            // Include the antialiased pixels next to the outline.
            deviceBounds.inset(-1f, -1f)
            if (!clip.intersect(deviceBounds)) clip.setEmpty()
        }
        if (!clip.intersect(0f, 0f, canvas.width.toFloat(), canvas.height.toFloat())) clip.setEmpty()
        clip.set(floor(clip.left), floor(clip.top), ceil(clip.right), ceil(clip.bottom))
        return clip
    }

    private fun chargePixels(width: Int, height: Int, layers: Int = 1) {
        budget.remainingPixels -= width.toLong() * height * layers
        require(budget.remainingPixels >= 0) { "SVG intermediate bitmap budget exceeded" }
    }
}

private data class IccProfileKey(val path: String, val intent: SvgIccIntent)
private data class ProfiledImageKey(val path: String, val profile: SvgSourceProfile)

private sealed interface EmbeddedImage {
    val dimensions: EmbeddedImageSize

    class Raster(val raster: DecodedSvgRaster) : EmbeddedImage {
        override val dimensions = EmbeddedImageSize(raster.width.toFloat(), raster.height.toFloat(), raster.width.toFloat() / raster.height)
    }

    class Vector(val renderer: SvgRenderer, override val dimensions: EmbeddedImageSize) : EmbeddedImage
}

internal val nonDrawing = svgFontDefinitionElements + smilAnimationElements + setOf(
    "#text", "defs", "title", "desc", "metadata", "style", "link", "linearGradient", "radialGradient", "stop", "symbol",
    "clipPath", "mask", "filter", "pattern", "marker", "view", "solidColor", "tbreak",
)
private val cacheableGeometry = setOf("g", "path", "polygon", "polyline", "line", "rect", "circle", "ellipse")
private val paintedPointerEvents = setOf("visiblepainted", "painted", "auto")
private val textBlocks = setOf("text", "textArea")
private val markerProperties = listOf("marker-start", "marker-mid", "marker-end")

private fun viewportClip(viewport: RectF, style: SvgStyle, cssViewport: SvgViewport): RectF {
    val edges = parseCssClipRect(style["clip"]) ?: return viewport
    val size = fontSize(style)
    fun offset(token: String, auto: Float): Float =
        if (token.equals("auto", ignoreCase = true)) auto else svgLength(token, 0f, Float.NaN, fontSize = size, viewport = cssViewport)
    val top = viewport.top + offset(edges[0], 0f)
    val right = viewport.left + offset(edges[1], viewport.width())
    val bottom = viewport.top + offset(edges[2], viewport.height())
    val left = viewport.left + offset(edges[3], 0f)
    if (!left.isFinite() || !top.isFinite() || !right.isFinite() || !bottom.isFinite()) return viewport
    if (left >= right || top >= bottom) return RectF()
    val clip = RectF(left, top, right, bottom)
    return if (clip.intersect(viewport)) clip else RectF()
}

private fun drawUnscaledStroke(canvas: Canvas, path: Path, paint: Paint, host: Matrix) {
    val inverse = Matrix()
    if (!host.invert(inverse)) return
    val matrix = Matrix().also(canvas::getMatrix).apply { postConcat(inverse) }
    val transformed = Path()
    path.transform(matrix, transformed)
    val shader = paint.shader
    val shaderMatrix = shader?.let { Matrix().also(it::getLocalMatrix) }
    if (shaderMatrix != null) {
        val transformedShader = Matrix(shaderMatrix)
        transformedShader.postConcat(matrix)
        shader.setLocalMatrix(transformedShader)
    }
    try {
        canvas.saved {
            canvas.setMatrix(host)
            canvas.drawPath(transformed, paint)
        }
    } finally {
        if (shaderMatrix != null) shader.setLocalMatrix(shaderMatrix)
    }
}

private fun clipToDeviceBounds(canvas: Canvas, matrix: Matrix, left: Float, top: Float, right: Float, bottom: Float) {
    canvas.setMatrix(null)
    canvas.clipRect(left, top, right, bottom)
    canvas.setMatrix(matrix)
}

private fun strokeWidth(style: SvgStyle, viewport: SvgViewport): Float =
    svgLength(style["stroke-width"], viewport.diagonal, 1f, fontSize(style), viewport)

private fun strokeMiter(style: SvgStyle): Float = svgLength(style["stroke-miterlimit"], 1f, 4f).coerceAtLeast(1f)

private fun Matrix?.composeLocal(local: Matrix?): Matrix? = when {
    this == null -> local
    local == null -> this
    else -> Matrix(this).apply { preConcat(local) }
}

private val SvgGeometry.isEmpty: Boolean get() = if (this is SvgCachedStaticShape) empty else path.isEmpty

private fun SvgGeometry.boundsIn(toSpace: Matrix?): RectF = path.boundsIn(toSpace, this as? SvgCachedStaticShape)

private fun Path.boundsIn(toSpace: Matrix?, cached: SvgCachedStaticShape? = null): RectF {
    if (toSpace == null) return cached?.localBounds() ?: svgBounds()
    val m = FloatArray(9).also(toSpace::getValues)
    if (m[6] == 0f && m[7] == 0f && (m[1] == 0f && m[3] == 0f || m[0] == 0f && m[4] == 0f)) {
        return (cached?.localBounds() ?: svgBounds()).also(toSpace::mapRect)
    }
    val mapped = Path()
    transform(toSpace, mapped)
    return mapped.svgBounds()
}

private fun strokeReferenceBounds(
    shape: SvgGeometry, style: SvgStyle, viewport: SvgViewport, budget: SvgBudget, toSpace: Matrix? = null,
): RectF {
    val path = shape.path
    val bounds = shape.boundsIn(toSpace)
    val width = strokeWidth(style, viewport)
    if (width <= 0f || style["stroke"] == "none") return bounds
    val paint = Paint()
    try {
        configureStrokeGeometry(paint, style, width)
        val geometry = shape.stroke
        if (geometry != null && geometry.needsOutline(null)) {
            val expanded = geometry.outline(paint, style["stroke-linejoin"], null, Matrix(), false)
            budget.remaining -= expanded.expansionCost
            require(budget.remaining >= 0) { "SVG stroke outline exceeds limits" }
            bounds.union(expanded.path.boundsIn(toSpace))
        } else if (toSpace != null) {
            bounds.union(path.strokeOutline(paint).boundsIn(toSpace))
        } else {
            val outline = RectF()
            path.computeStrokeBounds(paint, outline)
            bounds.union(outline)
        }
    } finally {
        paint.close()
    }
    return bounds
}

private fun configureStrokeGeometry(paint: Paint, style: SvgStyle, width: Float) {
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = width
    paint.strokeCap = when (style["stroke-linecap"]) {
        "round" -> Paint.Cap.ROUND
        "square" -> Paint.Cap.SQUARE
        else -> Paint.Cap.BUTT
    }
    paint.strokeJoin = when (style["stroke-linejoin"]) {
        "round" -> Paint.Join.ROUND
        "bevel" -> Paint.Join.BEVEL
        else -> Paint.Join.MITER
    }
    paint.strokeMiter = strokeMiter(style)
}


private inline fun Canvas.saved(block: () -> Unit) {
    val count = save()
    try {
        block()
    } finally {
        restoreToCount(count)
    }
}

internal fun Path.svgBounds(): RectF = RectF().also { svgBounds(it) }

private fun Path.svgBounds(result: RectF) = computeBounds(result, true)


private fun fontSize(style: SvgStyle): Float = svgLength(style["font-size"], 16f, 16f)
private fun SvgStyle.pointerEvents(): String = when (val value = this["pointer-events"]) {
    null, "visiblePainted" -> "visiblepainted"
    else -> value.lowercase()
}
private fun opacity(value: String?): Float = when (value) {
    null, "1" -> 1f
    "0" -> 0f
    else -> svgLength(value, 1f, 1f).coerceIn(0f, 1f)
}
private fun withAlpha(color: Int, alpha: Float): Int = (color and 0x00ffffff) or ((Color.alpha(color) * alpha).roundToInt() shl 24)

private fun fillType(value: String?): Path.FillType = if (value == "evenodd") Path.FillType.EVEN_ODD else Path.FillType.WINDING

private fun size(
    value: String?, extent: Float, viewport: Float, userSpace: Boolean, fontSize: Float = 16f, units: SvgViewport? = null,
): Float = if (userSpace) svgLength(value, viewport, fontSize = fontSize, viewport = units) else svgLength(value, 1f) * extent

private fun coordinate(
    value: String?, origin: Float, extent: Float, viewport: Float, userSpace: Boolean, fontSize: Float = 16f, units: SvgViewport? = null,
): Float = if (userSpace) svgLength(value, viewport, fontSize = fontSize, viewport = units) else origin + svgLength(value, 1f) * extent

private fun boundsMatrix(bounds: RectF): Matrix = Matrix().apply {
    setScale(bounds.width(), bounds.height())
    postTranslate(bounds.left, bounds.top)
}

private fun innerViewport(rect: RectF, box: RectF?, initial: SvgViewport): SvgViewport =
    initial.userCoordinates(box?.width() ?: rect.width(), box?.height() ?: rect.height(), box?.left ?: 0f, box?.top ?: 0f)

private fun viewportReference(value: String?, viewport: SvgViewport, fontSize: Float, horizontal: Boolean, default: Float): Float {
    val origin = if (horizontal) viewport.left else viewport.top
    val extent = if (horizontal) viewport.width else viewport.height
    return when (val keyword = value?.trim()) {
        "center" -> origin + extent * 0.5f
        "left", "right" -> if (!horizontal) default else if (keyword == "left") origin else origin + extent
        "top", "bottom" -> if (horizontal) default else if (keyword == "top") origin else origin + extent
        else -> svgLength(value, extent, default, fontSize, viewport)
    }
}

// SVG 2 §12.3: the host has already fitted the image and clipped its positioning area.
// Map the actual viewport edges before dividing by the inner viewBox. Multiplying two
// rounded scales can leave an edge just short of the very clip it should coincide with.
private fun mapImageViewport(canvas: Canvas, viewport: RectF, box: RectF) {
    val parent = Matrix().also(canvas::getMatrix)
    if (isAxisAlignedPositiveScale(parent)) {
        // Use the same Float32 coordinates as the canvas clip, including on JS where
        // arithmetic on scalar Floats is otherwise evaluated as JavaScript Numbers.
        val corners = floatArrayOf(viewport.left, viewport.top, viewport.right, viewport.bottom)
        parent.mapPoints(corners)
        val mapped = RectF(corners[0], corners[1], corners[2], corners[3])
        if (!mapped.isEmpty && mapped.width().isFinite() && mapped.height().isFinite()) {
            canvas.setMatrix(viewportMatrix(mapped, box, SvgAspectRatio.Stretch))
            return
        }
    }
    canvas.concat(viewportMatrix(viewport, box, SvgAspectRatio.Stretch))
}

private fun viewportMatrix(rect: RectF, box: RectF?, preserve: SvgAspectRatio?): Matrix = Matrix().apply {
    if (box == null) {
        setTranslate(rect.left, rect.top)
        return@apply
    }
    val aspect = preserve ?: SvgAspectRatio.Default
    val width = rect.right.toDouble() - rect.left
    val height = rect.bottom.toDouble() - rect.top
    val boxWidth = box.right.toDouble() - box.left
    val boxHeight = box.bottom.toDouble() - box.top
    val sx = width / boxWidth
    val sy = height / boxHeight
    if (aspect.align == SvgViewportAlignment.None) {
        setScale(sx.toFloat(), sy.toFloat())
        postTranslate((rect.left - box.left * sx).toFloat(), (rect.top - box.top * sy).toFloat())
        return@apply
    }
    val scale = if (aspect.slice) maxOf(sx, sy) else minOf(sx, sy)
    setScale(scale.toFloat(), scale.toFloat())
    postTranslate((rect.left + (width - boxWidth * scale) * aspect.align.x - box.left * scale).toFloat(),
        (rect.top + (height - boxHeight * scale) * aspect.align.y - box.top * scale).toFloat())
}

private fun SvgStyle.authorPathLength(): Double? {
    val value = get("path-length") ?: return null
    return (value.toDoubleOrNull() ?: svgLength(value, 0f, Float.NaN).toDouble())
        .takeIf { it.isFinite() && it >= 0.0 }
}
