package io.github.yukonga.kanvassvg

import androidx.compose.ui.graphics.ImageBitmap

/** Rendered pixels and layout dimensions in CSS pixels. */
class SvgImageRaster internal constructor(val bitmap: ImageBitmap, val width: Int, val height: Int)

/** Encoded resource bytes and their MIME type, such as `image/png`, `image/svg+xml`, or `application/vnd.iccprofile`. */
class SvgImageResource(val mediaType: String, val bytes: ByteArray)

/** Supplies images, SVG definitions, ICC color profiles, and CSS font resources from caller-approved sources. KanvasSVG performs no file or network I/O. */
fun interface SvgImageResolver {
    /** Receives the reference resolved against its base URI, with the fragment stripped. Return null if unavailable. */
    fun resolve(href: String): SvgImageResource?
}

/** Caller-supplied options and resources for a static SVG render. */
class SvgRenderOptions(
    val viewportWidth: Int? = null,
    val viewportHeight: Int? = null,
    val darkMode: Boolean = false,
    val fragment: String? = null,
    val imageResolver: SvgImageResolver? = null,
    val fontResolver: SvgFontResolver? = null,
    /** Returns CSS for a caller-approved reference. Nested imports are relative to their referring stylesheet. */
    val styleSheetLoader: ((String) -> String?)? = null,
    /** CSS appended to the root document's author stylesheets. */
    val additionalCss: String? = null,
    /** Font family inherited by the document when it supplies none. Use `serif` for the AndroidSVG default. */
    val defaultFontFamily: String? = null,
)

/** An immutable parsed SVG that can be rasterized repeatedly without reparsing the root XML. */
class ParsedSvgDocument internal constructor(
    private val document: SvgDocument,
    private val maxBytes: Int,
    private val input: SvgInput,
) {
    /**
     * Renders a new bitmap. [maxSide] limits each layout dimension and [rasterSide] caps the longest bitmap side.
     * Viewport dimensions in [options] must be supplied as a pair. Resource callbacks and rendering state
     * are scoped to this call. For [SvgInput.Readme], external resource callbacks and additional CSS are ignored.
     * Returns null if the render options or output exceed the supported limits.
     */
    fun render(maxSide: Int, rasterSide: Int, options: SvgRenderOptions = SvgRenderOptions()): SvgImageRaster? {
        val width = options.viewportWidth
        val height = options.viewportHeight
        val viewport = if (width == null && height == null) null else {
            if (width == null || height == null || width !in 1..maxSide || height !in 1..maxSide) return null
            SvgViewport(width.toFloat(), height.toFloat())
        }
        val fonts = if (input == SvgInput.Static) options.fontResolver?.let { SvgFontResources(it, maxBytes) } else null
        return try {
            renderSvgRaster(
                document, maxBytes, maxSide, rasterSide, input, options.fragment,
                documentViewport = viewport, imageResolver = options.imageResolver, darkMode = options.darkMode,
                fonts = fonts, styleSheetLoader = options.styleSheetLoader, additionalCss = options.additionalCss,
                defaultFontFamily = options.defaultFontFamily,
            )
        } finally {
            fonts?.close()
        }
    }
}

/**
 * Parses SVG, or SVGZ in [SvgInput.Static] mode. [maxBytes] bounds both the encoded input and inflated XML
 * and supplies the resource byte limits for each subsequent render. Returns null for malformed or rejected input.
 */
fun parseSvgDocument(bytes: ByteArray, maxBytes: Int, input: SvgInput = SvgInput.Static): ParsedSvgDocument? =
    parseSvgInput(bytes, maxBytes, input)?.let { ParsedSvgDocument(it, maxBytes, input) }

/** Rasterizes static SVG or SVGZ using caller-supplied options. Viewport dimensions are supplied as a pair. */
fun renderSvgImage(
    bytes: ByteArray,
    maxBytes: Int,
    maxSide: Int,
    rasterSide: Int,
    options: SvgRenderOptions,
): SvgImageRaster? = parseSvgDocument(bytes, maxBytes)?.render(maxSide, rasterSide, options)

/**
 * Rasterizes an SVG into a Compose [ImageBitmap] synchronously. Call off the UI thread where
 * possible for expensive inputs. In a browser, call after Compose's graphics runtime is ready.
 *
 * [maxBytes] limits both the encoded input and the inflated SVGZ, [maxSide] limits each layout dimension, and [rasterSide]
 * caps the output bitmap's longest side. Returns null for malformed or rejected inputs.
 */
fun renderSvgImage(
    bytes: ByteArray,
    maxBytes: Int,
    maxSide: Int,
    rasterSide: Int,
    input: SvgInput = SvgInput.Static,
): SvgImageRaster? = renderSvgRaster(bytes, maxBytes, maxSide, rasterSide, input)

/** Rasterizes the document view selected by a fragment ID or `svgView(...)` expression. */
fun renderSvgImage(
    bytes: ByteArray,
    maxBytes: Int,
    maxSide: Int,
    rasterSide: Int,
    fragment: String,
    input: SvgInput = SvgInput.Static,
): SvgImageRaster? = renderSvgRaster(bytes, maxBytes, maxSide, rasterSide, input, fragment)

/**
 * Rasterizes static SVG with caller-supplied images, ICC color profiles, and external SVG definitions
 * referenced by values such as `<use href="icons.svg#home">` and `fill="url(colors.svg#gradient)"`.
 * Relative references use the referring document's URI and inherited `xml:base` attributes.
 * The resolver approves each external resource, including references from imported definitions.
 * SVGs loaded as images have isolated resources. [maxBytes] separately limits the root document,
 * the combined encoded resource bytes, and the combined decoded resource SVG XML bytes.
 * The resolver should bound its own reads.
 */
fun renderSvgImage(
    bytes: ByteArray,
    maxBytes: Int,
    maxSide: Int,
    rasterSide: Int,
    fragment: String? = null,
    imageResolver: SvgImageResolver,
): SvgImageRaster? = renderSvgRaster(bytes, maxBytes, maxSide, rasterSide, SvgInput.Static, fragment, imageResolver = imageResolver)

/**
 * Rasterizes static SVG in a caller-supplied layout viewport in CSS pixels. Percentages and
 * media queries use this viewport. [rasterSide] independently caps the bitmap's longest side.
 * Each viewport dimension must be in `1..maxSide`.
 */
fun renderSvgImage(
    bytes: ByteArray,
    maxBytes: Int,
    maxSide: Int,
    rasterSide: Int,
    viewportWidth: Int,
    viewportHeight: Int,
    darkMode: Boolean = false,
    fragment: String? = null,
    imageResolver: SvgImageResolver? = null,
): SvgImageRaster? {
    if (viewportWidth !in 1..maxSide || viewportHeight !in 1..maxSide) return null
    return renderSvgRaster(
        bytes, maxBytes, maxSide, rasterSide, SvgInput.Static, fragment,
        documentViewport = SvgViewport(viewportWidth.toFloat(), viewportHeight.toFloat()),
        imageResolver = imageResolver, darkMode = darkMode,
    )
}

/** Rasterizes static SVG with the caller's preferred color scheme for CSS media queries. */
fun renderSvgImage(
    bytes: ByteArray,
    maxBytes: Int,
    maxSide: Int,
    rasterSide: Int,
    darkMode: Boolean,
    fragment: String? = null,
    imageResolver: SvgImageResolver? = null,
): SvgImageRaster? = renderSvgRaster(
    bytes, maxBytes, maxSide, rasterSide, SvgInput.Static, fragment, imageResolver = imageResolver, darkMode = darkMode,
)
