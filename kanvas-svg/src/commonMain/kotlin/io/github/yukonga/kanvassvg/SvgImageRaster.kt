package io.github.yukonga.kanvassvg

import androidx.compose.ui.graphics.ImageBitmap

/** Rendered pixels and layout dimensions in CSS pixels. */
public class SvgImageRaster internal constructor(
    public val bitmap: ImageBitmap,
    public val width: Int,
    public val height: Int,
)

/** Positive layout dimensions in CSS pixels. */
public class SvgSize(public val width: Int, public val height: Int) {
    init {
        require(width > 0 && height > 0) { "SVG size dimensions must be positive: ${width}x$height" }
    }

    override fun equals(other: Any?): Boolean =
        this === other || other is SvgSize && width == other.width && height == other.height

    override fun hashCode(): Int = 31 * width + height

    override fun toString(): String = "SvgSize(width=$width, height=$height)"
}

/** A rectangle in SVG user-space coordinates, such as a root `viewBox`. */
public class SvgRect(
    public val minX: Float,
    public val minY: Float,
    public val width: Float,
    public val height: Float,
) {
    override fun equals(other: Any?): Boolean =
        this === other || other is SvgRect &&
            minX == other.minX && minY == other.minY && width == other.width && height == other.height

    override fun hashCode(): Int {
        var result = minX.hashCode()
        result = 31 * result + minY.hashCode()
        result = 31 * result + width.hashCode()
        result = 31 * result + height.hashCode()
        return result
    }

    override fun toString(): String = "SvgRect(minX=$minX, minY=$minY, width=$width, height=$height)"
}

/** Category of failure returned by [parseSvgDocumentResult], [ParsedSvgDocument.renderResult], and [renderSvgImageResult]. */
public enum class SvgFailureReason {
    /** Encoded input bytes or inflated XML/SVGZ exceeded [SvgParseOptions.maxBytes]. */
    InputLimitExceeded,

    /** XML, SVGZ stream, entities, or root structure is malformed or disallowed in the selected [SvgInput] mode. */
    InvalidInput,

    /** Element count, nesting depth, or document complexity limit was exceeded during parsing. */
    ComplexityLimitExceeded,

    /** Render options (such as viewport exceeding [SvgRenderOptions.maxLayoutSide] or oversized fragment) were invalid. */
    InvalidOptions,

    /** Layout dimensions exceeded [SvgRenderOptions.maxLayoutSide], or rendering work/pixel budgets were exceeded. */
    RenderLimitExceeded,

    /** Rendering failed due to an invalid fragment, transform, or runtime geometry error. */
    RenderError,
}

/** Outcome of parsing or rasterizing an SVG document. */
public sealed interface SvgResult<out T> {
    /** Returns the value for [Success], or null for [Failure]. */
    public fun getOrNull(): T?

    public class Success<out T>(public val value: T) : SvgResult<T> {
        override fun getOrNull(): T = value

        override fun equals(other: Any?): Boolean =
            this === other || other is Success<*> && value == other.value

        override fun hashCode(): Int = value?.hashCode() ?: 0

        override fun toString(): String = "Success(value=$value)"
    }

    public class Failure(
        public val reason: SvgFailureReason,
        public val message: String? = null,
    ) : SvgResult<Nothing> {
        override fun getOrNull(): Nothing? = null

        override fun equals(other: Any?): Boolean =
            this === other || other is Failure && reason == other.reason && message == other.message

        override fun hashCode(): Int = 31 * reason.hashCode() + (message?.hashCode() ?: 0)

        override fun toString(): String = "Failure(reason=$reason, message=$message)"
    }
}

/**
 * Encoded resource bytes and their MIME type, such as `image/png`, `image/svg+xml`, or `application/vnd.iccprofile`.
 * Callers must not mutate [bytes] after returning the resource to the renderer.
 */
public class SvgImageResource(public val mediaType: String, public val bytes: ByteArray)

/** Supplies images, SVG definitions, ICC color profiles, and CSS font resources from caller-approved sources. KanvasSVG performs no file or network I/O. */
public fun interface SvgImageResolver {
    /** Receives the reference resolved against its base URI, with the fragment stripped. Return null if unavailable. */
    public fun resolve(href: String): SvgImageResource?
}

/** Supplies external CSS stylesheets referenced by `<?xml-stylesheet?>`, `<link>`, or `@import`. KanvasSVG performs no file or network I/O. */
public fun interface SvgStyleSheetLoader {
    /** Receives the resolved stylesheet reference. Nested imports are relative to their referring stylesheet. Return null if unavailable. */
    public fun load(href: String): String?
}

/** Options controlling SVG/SVGZ parsing and structural safety limits. */
public class SvgParseOptions private constructor(
    public val input: SvgInput,
    public val maxBytes: Int,
    public val maxElements: Int,
    public val maxDepth: Int,
) {
    /** Creates a mutable [Builder] pre-populated with this instance's values. */
    public fun newBuilder(): Builder = Builder(this)

    override fun equals(other: Any?): Boolean =
        this === other || other is SvgParseOptions &&
            input == other.input && maxBytes == other.maxBytes &&
            maxElements == other.maxElements && maxDepth == other.maxDepth

    override fun hashCode(): Int {
        var result = input.hashCode()
        result = 31 * result + maxBytes
        result = 31 * result + maxElements
        result = 31 * result + maxDepth
        return result
    }

    override fun toString(): String =
        "SvgParseOptions(input=$input, maxBytes=$maxBytes, maxElements=$maxElements, maxDepth=$maxDepth)"

    public class Builder() {
        public var input: SvgInput = SvgInput.Static
        public var maxBytes: Int = DEFAULT_MAX_BYTES
        public var maxElements: Int = DEFAULT_MAX_ELEMENTS
        public var maxDepth: Int = DEFAULT_MAX_DEPTH

        internal constructor(source: SvgParseOptions) : this() {
            input = source.input
            maxBytes = source.maxBytes
            maxElements = source.maxElements
            maxDepth = source.maxDepth
        }

        public fun build(): SvgParseOptions {
            require(maxBytes > 0) { "maxBytes must be positive: $maxBytes" }
            require(maxElements > 0) { "maxElements must be positive: $maxElements" }
            require(maxDepth > 0) { "maxDepth must be positive: $maxDepth" }
            return SvgParseOptions(input, maxBytes, maxElements, maxDepth)
        }
    }

    public companion object {
        public const val DEFAULT_MAX_BYTES: Int = 2 * 1024 * 1024
        public const val DEFAULT_MAX_ELEMENTS: Int = 2_048
        public const val DEFAULT_MAX_DEPTH: Int = 24
        public val Default: SvgParseOptions = Builder().build()
    }
}

/** Builds [SvgParseOptions] using a DSL block. */
public inline fun SvgParseOptions(block: SvgParseOptions.Builder.() -> Unit): SvgParseOptions =
    SvgParseOptions.Builder().apply(block).build()

/** Caller-supplied options and external resource callbacks for a single SVG rasterization. */
public class SvgRenderOptions private constructor(
    public val viewport: SvgSize?,
    public val maxLayoutSide: Int,
    public val maxRasterSide: Int,
    public val maxRasterScale: Float,
    public val darkMode: Boolean,
    public val fragment: String?,
    public val imageResolver: SvgImageResolver?,
    public val fontResolver: SvgFontResolver?,
    public val styleSheetLoader: SvgStyleSheetLoader?,
    public val additionalCss: String?,
    public val defaultFontFamily: String?,
) {
    /** Creates a mutable [Builder] pre-populated with this instance's values. */
    public fun newBuilder(): Builder = Builder(this)

    override fun equals(other: Any?): Boolean =
        this === other || other is SvgRenderOptions &&
            viewport == other.viewport &&
            maxLayoutSide == other.maxLayoutSide &&
            maxRasterSide == other.maxRasterSide &&
            maxRasterScale == other.maxRasterScale &&
            darkMode == other.darkMode &&
            fragment == other.fragment &&
            imageResolver == other.imageResolver &&
            fontResolver == other.fontResolver &&
            styleSheetLoader == other.styleSheetLoader &&
            additionalCss == other.additionalCss &&
            defaultFontFamily == other.defaultFontFamily

    override fun hashCode(): Int {
        var result = viewport.hashCode()
        result = 31 * result + maxLayoutSide
        result = 31 * result + maxRasterSide
        result = 31 * result + maxRasterScale.hashCode()
        result = 31 * result + darkMode.hashCode()
        result = 31 * result + fragment.hashCode()
        result = 31 * result + imageResolver.hashCode()
        result = 31 * result + fontResolver.hashCode()
        result = 31 * result + styleSheetLoader.hashCode()
        result = 31 * result + additionalCss.hashCode()
        result = 31 * result + defaultFontFamily.hashCode()
        return result
    }

    override fun toString(): String =
        "SvgRenderOptions(viewport=$viewport, maxLayoutSide=$maxLayoutSide, maxRasterSide=$maxRasterSide, " +
            "maxRasterScale=$maxRasterScale, darkMode=$darkMode, fragment=$fragment, " +
            "defaultFontFamily=$defaultFontFamily)"

    public class Builder() {
        /** Explicit CSS layout viewport. Percentages and media queries use this viewport when set. */
        public var viewport: SvgSize? = null

        /** Maximum allowed CSS layout width or height. */
        public var maxLayoutSide: Int = DEFAULT_MAX_LAYOUT_SIDE

        /** Maximum allowed longest side of the output bitmap in pixels. */
        public var maxRasterSide: Int = DEFAULT_MAX_RASTER_SIDE

        /** Maximum pixel density multiplier over CSS layout dimensions (clamped by [maxRasterSide]). */
        public var maxRasterScale: Float = DEFAULT_MAX_RASTER_SCALE

        /** Preferred color scheme for CSS `prefers-color-scheme` media queries. */
        public var darkMode: Boolean = false

        /** Optional fragment ID or `svgView(...)` expression selecting the rendered view. */
        public var fragment: String? = null

        /** Supplies external images, SVG definitions, ICC profiles, and CSS web fonts in [SvgInput.Static] mode. */
        public var imageResolver: SvgImageResolver? = null

        /** Supplies OpenType/TrueType font bytes by family name in [SvgInput.Static] mode. */
        public var fontResolver: SvgFontResolver? = null

        /** Supplies external CSS stylesheets in [SvgInput.Static] mode. */
        public var styleSheetLoader: SvgStyleSheetLoader? = null

        /** CSS appended to the root document's author stylesheets in [SvgInput.Static] mode. */
        public var additionalCss: String? = null

        /** Font family inherited by the root document when it supplies none. Use `serif` for the AndroidSVG default. */
        public var defaultFontFamily: String? = null

        internal constructor(source: SvgRenderOptions) : this() {
            viewport = source.viewport
            maxLayoutSide = source.maxLayoutSide
            maxRasterSide = source.maxRasterSide
            maxRasterScale = source.maxRasterScale
            darkMode = source.darkMode
            fragment = source.fragment
            imageResolver = source.imageResolver
            fontResolver = source.fontResolver
            styleSheetLoader = source.styleSheetLoader
            additionalCss = source.additionalCss
            defaultFontFamily = source.defaultFontFamily
        }

        public fun build(): SvgRenderOptions {
            require(maxLayoutSide > 0) { "maxLayoutSide must be positive: $maxLayoutSide" }
            require(maxRasterSide > 0) { "maxRasterSide must be positive: $maxRasterSide" }
            require(maxRasterScale.isFinite() && maxRasterScale > 0f) {
                "maxRasterScale must be finite and positive: $maxRasterScale"
            }
            return SvgRenderOptions(
                viewport = viewport,
                maxLayoutSide = maxLayoutSide,
                maxRasterSide = maxRasterSide,
                maxRasterScale = maxRasterScale,
                darkMode = darkMode,
                fragment = fragment,
                imageResolver = imageResolver,
                fontResolver = fontResolver,
                styleSheetLoader = styleSheetLoader,
                additionalCss = additionalCss,
                defaultFontFamily = defaultFontFamily,
            )
        }
    }

    public companion object {
        public const val DEFAULT_MAX_LAYOUT_SIDE: Int = 4096
        public const val DEFAULT_MAX_RASTER_SIDE: Int = 2048
        public const val DEFAULT_MAX_RASTER_SCALE: Float = 2f
        public val Default: SvgRenderOptions = Builder().build()
    }
}

/** Builds [SvgRenderOptions] using a DSL block. */
public inline fun SvgRenderOptions(block: SvgRenderOptions.Builder.() -> Unit): SvgRenderOptions =
    SvgRenderOptions.Builder().apply(block).build()

/** An immutable parsed SVG that can be inspected for intrinsic geometry and rasterized repeatedly without reparsing the root XML. */
public class ParsedSvgDocument internal constructor(
    private val document: SvgDocument,
    private val parseOptions: SvgParseOptions,
) {
    private val metrics by lazy { measureSvgDocument(document, parseOptions.input) }

    /** Intrinsic layout width in CSS pixels derived from the root `<svg>` element and inline styles. */
    public val intrinsicWidth: Float get() = metrics.intrinsicWidth

    /** Intrinsic layout height in CSS pixels derived from the root `<svg>` element and inline styles. */
    public val intrinsicHeight: Float get() = metrics.intrinsicHeight

    /** Valid root `viewBox` rectangle, or null if absent or invalid. */
    public val viewBox: SvgRect? get() = metrics.viewBox

    /**
     * Renders a new bitmap using [options], returning a detailed [SvgResult].
     * Resource callbacks, budgets, and styling state are scoped to this call.
     * In [SvgInput.Readme] mode, external resource callbacks and additional CSS are ignored.
     */
    public fun renderResult(options: SvgRenderOptions = SvgRenderOptions.Default): SvgResult<SvgImageRaster> {
        val size = options.viewport
        val viewport = if (size == null) null else {
            if (size.width > options.maxLayoutSide || size.height > options.maxLayoutSide) {
                return SvgResult.Failure(
                    SvgFailureReason.InvalidOptions,
                    "Viewport ${size.width}x${size.height} exceeds maxLayoutSide ${options.maxLayoutSide}",
                )
            }
            SvgViewport(size.width.toFloat(), size.height.toFloat())
        }
        val fonts = if (parseOptions.input == SvgInput.Static) {
            options.fontResolver?.let { SvgFontResources(it, parseOptions.maxBytes) }
        } else null
        return try {
            renderSvgRasterResult(
                document = document,
                maxBytes = parseOptions.maxBytes,
                maxSide = options.maxLayoutSide,
                rasterSide = options.maxRasterSide,
                input = parseOptions.input,
                fragment = options.fragment,
                maxRasterScale = options.maxRasterScale,
                documentViewport = viewport,
                imageResolver = options.imageResolver,
                darkMode = options.darkMode,
                fonts = fonts,
                styleSheetLoader = options.styleSheetLoader?.let { loader -> loader::load },
                additionalCss = options.additionalCss,
                defaultFontFamily = options.defaultFontFamily,
            )
        } finally {
            fonts?.close()
        }
    }

    /** Convenience overload of [renderResult] returning the rendered [SvgImageRaster] or null on failure. */
    public fun render(options: SvgRenderOptions = SvgRenderOptions.Default): SvgImageRaster? =
        renderResult(options).getOrNull()
}

/**
 * Parses SVG, or SVGZ in [SvgInput.Static] mode, returning a detailed [SvgResult].
 * [SvgParseOptions.maxBytes] bounds both the encoded input and inflated XML and supplies the resource byte limits for each render.
 */
public fun parseSvgDocumentResult(
    bytes: ByteArray,
    options: SvgParseOptions = SvgParseOptions.Default,
): SvgResult<ParsedSvgDocument> = when (val parsed = parseSvgInputResult(bytes, options)) {
    is SvgResult.Success -> SvgResult.Success(ParsedSvgDocument(parsed.value, options))
    is SvgResult.Failure -> parsed
}

/** Convenience overload of [parseSvgDocumentResult] returning the parsed document or null for malformed or rejected input. */
public fun parseSvgDocument(
    bytes: ByteArray,
    options: SvgParseOptions = SvgParseOptions.Default,
): ParsedSvgDocument? = parseSvgDocumentResult(bytes, options).getOrNull()

/**
 * Parses and rasterizes an SVG into a Compose [ImageBitmap] synchronously, returning a detailed [SvgResult].
 * Call off the UI thread where possible for expensive inputs. In a browser, call after Compose's graphics runtime is ready.
 */
public fun renderSvgImageResult(
    bytes: ByteArray,
    parseOptions: SvgParseOptions = SvgParseOptions.Default,
    renderOptions: SvgRenderOptions = SvgRenderOptions.Default,
): SvgResult<SvgImageRaster> = when (val parsed = parseSvgDocumentResult(bytes, parseOptions)) {
    is SvgResult.Success -> parsed.value.renderResult(renderOptions)
    is SvgResult.Failure -> parsed
}

/** Convenience overload of [renderSvgImageResult] returning the rendered [SvgImageRaster] or null on failure. */
public fun renderSvgImage(
    bytes: ByteArray,
    parseOptions: SvgParseOptions = SvgParseOptions.Default,
    renderOptions: SvgRenderOptions = SvgRenderOptions.Default,
): SvgImageRaster? = renderSvgImageResult(bytes, parseOptions, renderOptions).getOrNull()
