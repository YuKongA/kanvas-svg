package io.github.yukonga.kanvassvg

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.toArgb
import kotlin.math.roundToInt

/** A clickable `<a>` link region in CSS layout coordinates of the rendered SVG. */
public class SvgLinkRegion(
    public val href: String,
    public val bounds: SvgRect,
    public val baseUri: String? = null,
) {
    /** Returns true when `(x, y)` in layout coordinates lies within this link's bounding box. */
    public fun contains(x: Float, y: Float): Boolean =
        bounds.width > 0f && bounds.height > 0f &&
            x >= bounds.minX && x <= bounds.minX + bounds.width &&
            y >= bounds.minY && y <= bounds.minY + bounds.height

    override fun equals(other: Any?): Boolean =
        this === other || other is SvgLinkRegion &&
            href == other.href && bounds == other.bounds && baseUri == other.baseUri

    override fun hashCode(): Int {
        var result = href.hashCode()
        result = 31 * result + bounds.hashCode()
        result = 31 * result + (baseUri?.hashCode() ?: 0)
        return result
    }

    override fun toString(): String = "SvgLinkRegion(href=$href, bounds=$bounds, baseUri=$baseUri)"

    public companion object {
        /**
         * Returns the topmost clickable `<a>` region in [regions] containing `(x, y)`, or null.
         * Useful for hit-testing the link list returned by [ParsedSvgDocument.drawResult] and [DrawScope.drawSvg].
         */
        public fun hitTest(regions: List<SvgLinkRegion>, x: Float, y: Float): SvgLinkRegion? =
            regions.lastOrNull { it.contains(x, y) }
    }
}

/** Rendered pixels, CSS layout dimensions, and clickable `<a>` link regions in layout coordinates. */
public class SvgImageRaster internal constructor(
    public val bitmap: ImageBitmap,
    public val width: Int,
    public val height: Int,
    public val linkRegions: List<SvgLinkRegion> = emptyList(),
) {
    /** Returns the topmost clickable `<a>` region containing `(x, y)` in CSS layout coordinates, or null. */
    public fun hitTest(x: Float, y: Float): SvgLinkRegion? = SvgLinkRegion.hitTest(linkRegions, x, y)
}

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

/** Exception thrown by [SvgResult.getOrThrow] when an SVG operation fails. */
public class SvgException(
    public val reason: SvgFailureReason,
    message: String? = null,
) : IllegalStateException(
    if (message.isNullOrEmpty()) "SVG operation failed ($reason)" else "SVG operation failed ($reason): $message",
)

/** Outcome of parsing, measuring, rasterizing, or drawing an SVG document. */
public sealed interface SvgResult<out T> {
    /** True when this result is [Success]. */
    public val isSuccess: Boolean

    /** True when this result is [Failure]. */
    public val isFailure: Boolean

    /** Returns the value for [Success], or null for [Failure]. */
    public fun getOrNull(): T?

    /** Returns this instance as [Failure], or null for [Success]. */
    public fun failureOrNull(): Failure?

    /** Returns the value for [Success], or throws [SvgException] for [Failure]. */
    public fun getOrThrow(): T

    public class Success<out T>(public val value: T) : SvgResult<T> {
        override val isSuccess: Boolean get() = true
        override val isFailure: Boolean get() = false
        override fun getOrNull(): T = value
        override fun failureOrNull(): Failure? = null
        override fun getOrThrow(): T = value

        override fun equals(other: Any?): Boolean =
            this === other || other is Success<*> && value == other.value

        override fun hashCode(): Int = value?.hashCode() ?: 0

        override fun toString(): String = "Success(value=$value)"
    }

    public class Failure(
        public val reason: SvgFailureReason,
        public val message: String? = null,
    ) : SvgResult<Nothing> {
        override val isSuccess: Boolean get() = false
        override val isFailure: Boolean get() = true
        override fun getOrNull(): Nothing? = null
        override fun failureOrNull(): Failure = this
        override fun getOrThrow(): Nothing = throw SvgException(reason, message)

        override fun equals(other: Any?): Boolean =
            this === other || other is Failure && reason == other.reason && message == other.message

        override fun hashCode(): Int = 31 * reason.hashCode() + (message?.hashCode() ?: 0)

        override fun toString(): String = "Failure(reason=$reason, message=$message)"
    }
}

/** Transforms the encapsulated value of [SvgResult.Success] while preserving [SvgResult.Failure]. */
public inline fun <T, R> SvgResult<T>.map(transform: (T) -> R): SvgResult<R> = when (this) {
    is SvgResult.Success -> SvgResult.Success(transform(value))
    is SvgResult.Failure -> this
}

/** Performs [action] on the encapsulated value when this result is [SvgResult.Success], returning the receiver. */
public inline fun <T> SvgResult<T>.onSuccess(action: (T) -> Unit): SvgResult<T> = when (this) {
    is SvgResult.Success -> {
        action(value)
        this
    }
    is SvgResult.Failure -> this
}

/** Performs [action] on the failure details when this result is [SvgResult.Failure], returning the receiver. */
public inline fun <T> SvgResult<T>.onFailure(action: (SvgResult.Failure) -> Unit): SvgResult<T> = when (this) {
    is SvgResult.Success -> this
    is SvgResult.Failure -> {
        action(this)
        this
    }
}

/** Returns the encapsulated value if [SvgResult.Success], or the result of [onFailure] if [SvgResult.Failure]. */
public inline fun <T> SvgResult<T>.getOrElse(onFailure: (SvgResult.Failure) -> T): T = when (this) {
    is SvgResult.Success -> value
    is SvgResult.Failure -> onFailure(this)
}

/** Caching policy for GPU/native display lists recorded by [ParsedSvgDocument.drawResult] and [ParsedSvgDocument.draw]. */
public enum class SvgDisplayListCachePolicy {
    /** Reuses and stores recorded display lists automatically when no external resource callbacks are invoked. */
    Auto,

    /**
     * Reuses and stores recorded display lists even when external resource callbacks are invoked.
     * Cache entries are keyed by [SvgRenderOptions] equality (including callback references); call
     * [ParsedSvgDocument.clearCache] if external resources change behind the same callback instance.
     */
    Always,

    /** Bypasses display-list cache lookup and storage for this draw call. */
    Disabled,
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
        public var input: SvgInput = SvgInput.Default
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
    public val currentColor: ComposeColor,
    public val renderDpi: Float,
    public val viewBox: SvgRect?,
    public val preserveAspectRatio: String?,
    public val targetId: String?,
    public val softwareFiltering: Boolean,
    public val displayListCachePolicy: SvgDisplayListCachePolicy,
    public val sampleTimeMillis: Long,
    public val cssVariables: Map<String, String>,
    public val interactionState: SvgInteractionState?,
) {
    /** Creates a mutable [Builder] pre-populated with this instance's values. */
    public fun newBuilder(): Builder = Builder(this)

    override fun equals(other: Any?): Boolean =
        this === other || other is SvgRenderOptions &&
            sampleTimeMillis == other.sampleTimeMillis && interactionState === other.interactionState &&
            samePresentation(other)

    // Only proven static runs in a non-interactive frame may compare without the sample.
    internal fun samePresentation(other: SvgRenderOptions): Boolean =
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
            defaultFontFamily == other.defaultFontFamily &&
            currentColor == other.currentColor &&
            renderDpi == other.renderDpi &&
            viewBox == other.viewBox &&
            preserveAspectRatio == other.preserveAspectRatio &&
            targetId == other.targetId &&
            softwareFiltering == other.softwareFiltering &&
            displayListCachePolicy == other.displayListCachePolicy &&
            cssVariables == other.cssVariables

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
        result = 31 * result + currentColor.hashCode()
        result = 31 * result + renderDpi.hashCode()
        result = 31 * result + (viewBox?.hashCode() ?: 0)
        result = 31 * result + (preserveAspectRatio?.hashCode() ?: 0)
        result = 31 * result + (targetId?.hashCode() ?: 0)
        result = 31 * result + softwareFiltering.hashCode()
        result = 31 * result + displayListCachePolicy.hashCode()
        result = 31 * result + sampleTimeMillis.hashCode()
        result = 31 * result + cssVariables.hashCode()
        result = 31 * result + (interactionState?.hashCode() ?: 0)
        return result
    }

    override fun toString(): String =
        "SvgRenderOptions(viewport=$viewport, maxLayoutSide=$maxLayoutSide, maxRasterSide=$maxRasterSide, " +
            "maxRasterScale=$maxRasterScale, darkMode=$darkMode, fragment=$fragment, " +
            "defaultFontFamily=$defaultFontFamily, currentColor=$currentColor, renderDpi=$renderDpi, viewBox=$viewBox, " +
            "preserveAspectRatio=$preserveAspectRatio, targetId=$targetId, " +
            "softwareFiltering=$softwareFiltering, displayListCachePolicy=$displayListCachePolicy, " +
            "sampleTimeMillis=$sampleTimeMillis, cssVariables=$cssVariables, interactionState=$interactionState)"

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

        /** Supplies external images, SVG definitions, ICC profiles, and CSS web fonts in [SvgInput.Default] mode. */
        public var imageResolver: SvgImageResolver? = null

        /** Supplies OpenType/TrueType font bytes by family name in [SvgInput.Default] mode. */
        public var fontResolver: SvgFontResolver? = null

        /** Supplies external CSS stylesheets in [SvgInput.Default] mode. */
        public var styleSheetLoader: SvgStyleSheetLoader? = null

        /** CSS appended to the root document's author stylesheets in [SvgInput.Default] mode. */
        public var additionalCss: String? = null

        /** Font family inherited by the root document when it supplies none. Use `serif` for the AndroidSVG default. */
        public var defaultFontFamily: String? = null

        /**
         * Default root CSS `color` inherited by `currentColor` references when the SVG does not specify `color`.
         * Applies in both [SvgInput.Default] and [SvgInput.Readme] modes; leave [ComposeColor.Unspecified] for standard CSS defaults.
         */
        public var currentColor: ComposeColor = ComposeColor.Unspecified

        /** Dots-per-inch factor used to convert physical CSS units (`in`, `cm`, `mm`, `q`, `pt`, `pc`). Defaults to 96 DPI. */
        public var renderDpi: Float = DEFAULT_RENDER_DPI

        /** Optional override for the root `<svg>` `viewBox`. Ignored when [fragment] selects a `<view>` or `svgView(viewBox(...))`. */
        public var viewBox: SvgRect? = null

        /** Optional override for the root `<svg>` `preserveAspectRatio` (e.g. `"xMidYMid meet"` or `"none"`). */
        public var preserveAspectRatio: String? = null

        /** Optional element ID treated as matching the CSS `:target` pseudo-class independently of [fragment]. */
        public var targetId: String? = null

        /** Forces deterministic CPU software filtering instead of GPU or native filter pipelines. */
        public var softwareFiltering: Boolean = false

        /** Controls GPU/native display-list caching during [ParsedSvgDocument.drawResult] and [ParsedSvgDocument.draw]. */
        public var displayListCachePolicy: SvgDisplayListCachePolicy = SvgDisplayListCachePolicy.Auto

        /** Non-negative document timeline timestamp in milliseconds sampled for declarative SMIL and CSS animations. */
        public var sampleTimeMillis: Long = 0L

        /**
         * Root CSS custom properties (`--*`) injected on the root `<svg>` element in [SvgInput.Default] mode.
         * Keys must start with `"--"` and have length at least 3.
         */
        public var cssVariables: Map<String, String> = emptyMap()

        /**
         * Pointer, event-trigger, and CSS transition state from [SvgAnimationController.interactionState].
         * Applies `:hover`/`:active` selectors, SMIL event timing, and running transitions in [SvgInput.Default] mode.
         */
        public var interactionState: SvgInteractionState? = null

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
            currentColor = source.currentColor
            renderDpi = source.renderDpi
            viewBox = source.viewBox
            preserveAspectRatio = source.preserveAspectRatio
            targetId = source.targetId
            softwareFiltering = source.softwareFiltering
            displayListCachePolicy = source.displayListCachePolicy
            sampleTimeMillis = source.sampleTimeMillis
            cssVariables = source.cssVariables
            interactionState = source.interactionState
        }

        public fun build(): SvgRenderOptions {
            require(maxLayoutSide > 0) { "maxLayoutSide must be positive: $maxLayoutSide" }
            require(maxRasterSide > 0) { "maxRasterSide must be positive: $maxRasterSide" }
            require(maxRasterScale.isFinite() && maxRasterScale > 0f) {
                "maxRasterScale must be finite and positive: $maxRasterScale"
            }
            require(renderDpi.isFinite() && renderDpi > 0f) {
                "renderDpi must be finite and positive: $renderDpi"
            }
            require(sampleTimeMillis >= 0L) {
                "sampleTimeMillis must be non-negative: $sampleTimeMillis"
            }
            val copiedVars = if (cssVariables.isEmpty()) emptyMap() else {
                var totalBytes = 0
                val result = LinkedHashMap<String, String>(cssVariables.size)
                for ((rawKey, value) in cssVariables) {
                    val key = rawKey.trim()
                    require(isValidCssCustomPropertyName(key)) {
                        "Invalid CSS custom property name '$rawKey' (must match --<ident>)"
                    }
                    require(value.length <= 65_536) {
                        "CSS custom property '$key' value exceeds 65536 characters"
                    }
                    totalBytes += key.length + value.length
                    require(totalBytes <= MAX_CSS_VARIABLES_TOTAL_CHARS) {
                        "cssVariables total size exceeds $MAX_CSS_VARIABLES_TOTAL_CHARS characters"
                    }
                    result[key] = value
                }
                result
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
                currentColor = currentColor,
                renderDpi = renderDpi,
                viewBox = viewBox,
                preserveAspectRatio = preserveAspectRatio,
                targetId = targetId,
                softwareFiltering = softwareFiltering,
                displayListCachePolicy = displayListCachePolicy,
                sampleTimeMillis = sampleTimeMillis,
                cssVariables = copiedVars,
                interactionState = interactionState,
            )
        }
    }

    public companion object {
        public const val DEFAULT_MAX_LAYOUT_SIDE: Int = 4096
        public const val DEFAULT_MAX_RASTER_SIDE: Int = 2048
        public const val DEFAULT_MAX_RASTER_SCALE: Float = 2f
        public const val DEFAULT_RENDER_DPI: Float = 96f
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
    private val metrics by lazy { measureSvgDocument(this) }
    private val displayListCache = SvgDisplayListCache()
    internal val displayListCacheHits: Int get() = displayListCache.hitCount

    /** Intrinsic layout width in CSS pixels derived from the root `<svg>` element and inline styles. */
    public val intrinsicWidth: Float get() = metrics.intrinsicWidth

    /** Intrinsic layout height in CSS pixels derived from the root `<svg>` element and inline styles. */
    public val intrinsicHeight: Float get() = metrics.intrinsicHeight

    /** Valid root `viewBox` rectangle, or null if absent or invalid. */
    public val viewBox: SvgRect? get() = metrics.viewBox

    /** Text content of the first direct `<title>` child of the root `<svg>`, or null if absent. */
    public val title: String? get() = metrics.title

    /** Text content of the first direct `<desc>` child of the root `<svg>`, or null if absent. */
    public val description: String? get() = metrics.description

    /** The `version` attribute on the root `<svg>` element, or null if absent. */
    public val svgVersion: String? get() = metrics.svgVersion

    /** IDs of all `<view>` elements declared in this SVG document. */
    public val viewIds: Set<String> get() = metrics.viewIds

    /** IDs of all elements indexed in the root SVG document, in document order. */
    public val elementIds: Set<String> get() = metrics.elementIds

    /** True when this document declares at least one active declarative SMIL or CSS `@keyframes` animation. */
    public val isAnimated: Boolean get() = metrics.isAnimated

    /**
     * Total finite duration of declarative animations in milliseconds:
     * - `0L` when [isAnimated] is `false`,
     * - a positive duration in milliseconds when all animations terminate at a finite timestamp,
     * - `null` when any animation repeats indefinitely (`indefinite` / `infinite`) or waits for interactive events.
     */
    public val animationDurationMillis: Long? get() = metrics.animationDurationMillis

    /**
     * Estimates the initial animation duration with [options] applied, using the same
     * zero and indefinite values as [animationDurationMillis]. May load external CSS.
     * A running controller can discover later changes to referenced styles.
     */
    public fun animationDurationMillis(options: SvgRenderOptions): Long? {
        val defaultDuration = animationDurationMillis
        if (input == SvgInput.Readme || !options.mayChangeSvgSelectors()) return defaultDuration
        val smil = document.smilPlan.durationMillis ?: return null
        return try {
            val state = options.interactionState ?: SvgInteractionState.Empty
            val styles = SvgInteractionStyles(this, options, options.sampleTimeMillis, state).current
            val css = resolveCssDuration(this, options, styles, styles.cssAnimationSummary().second)
            combinedAnimationEnd(smil, css)
        } catch (_: IllegalArgumentException) {
            defaultDuration
        }
    }

    /**
     * True when pointer input can change rendering: `:hover`/`:active` selectors or SMIL event timing
     * (such as `begin="button.click"`). Drive these with [SvgAnimationController].
     */
    public val isInteractive: Boolean get() = metrics.isInteractive

    internal val svgDocument: SvgDocument get() = document
    internal val cssDurationMillis: Long? get() = metrics.cssDurationMillis
    internal val dynamicCssReferences: Boolean get() = metrics.dynamicCssReferences
    internal val input: SvgInput get() = parseOptions.input
    internal val maxBytes: Int get() = parseOptions.maxBytes

    /**
     * Returns the topmost element at ([x], [y]) in CSS layout coordinates, following SVG 2 §15.6 `pointer-events`
     * rules for fill, stroke, visibility, and bounding boxes. Returns [SvgResult.Success] with null when nothing is hit.
     * Hits inside a `<use>` instance report the `<use>` element. Clip paths restrict hits; masks and dash gaps do not.
     */
    public fun hitTestResult(
        x: Float,
        y: Float,
        options: SvgRenderOptions = SvgRenderOptions.Default,
    ): SvgResult<SvgHitResult?> = withScopedResources(options) { viewport, fonts ->
        hitTestSvgResult(
            document, x, y, parseOptions.maxBytes, parseOptions.input, options, viewport, fonts,
            options.currentColor.toCssColorString(),
        )
    }

    /** Convenience overload of [hitTestResult] returning the hit element or null when nothing is hit or on failure. */
    public fun hitTest(x: Float, y: Float, options: SvgRenderOptions = SvgRenderOptions.Default): SvgHitResult? =
        hitTestResult(x, y, options).getOrNull()

    /** Returns true when the root SVG document contains an element with [id]. */
    public fun hasElement(id: String): Boolean = id in document.ids

    /**
     * Releases all cached GPU/native display lists (`Skia Picture` / Android `RenderNode`) held by this document.
     * Subsequent [drawResult] or [draw] calls will re-record on demand.
     */
    public fun clearCache() {
        displayListCache.clear()
        document.clearCaches()
    }

    private inline fun <T> withScopedResources(
        options: SvgRenderOptions,
        block: (viewport: SvgViewport?, fonts: SvgFontResources?) -> SvgResult<T>,
    ): SvgResult<T> {
        val size = options.viewport
        val viewport = if (size == null) null else {
            if (size.width > options.maxLayoutSide || size.height > options.maxLayoutSide) {
                return SvgResult.Failure(
                    SvgFailureReason.InvalidOptions,
                    "Viewport ${size.width}x${size.height} exceeds maxLayoutSide ${options.maxLayoutSide}",
                )
            }
            SvgViewport(size.width.toFloat(), size.height.toFloat(), dpi = options.renderDpi)
        }
        val fonts = if (parseOptions.input == SvgInput.Default) {
            options.fontResolver?.let { SvgFontResources(it, parseOptions.maxBytes) }
        } else null
        return try {
            block(viewport, fonts)
        } finally {
            fonts?.close()
        }
    }

    /**
     * Computes the final CSS pixel layout dimensions for [options] without allocating a bitmap or drawing.
     * Takes `viewport`, `fragment`, `viewBox`, `preserveAspectRatio`, `targetId`, `renderDpi`, and stylesheets into account.
     */
    public fun measureLayoutSizeResult(options: SvgRenderOptions = SvgRenderOptions.Default): SvgResult<SvgSize> =
        measurePreciseLayoutSizeResult(options).map { SvgSize(it.width.roundToInt(), it.height.roundToInt()) }

    /** Returns the CSS layout dimensions before rounding, for computing constrained output scales. */
    public fun measurePreciseLayoutSizeResult(options: SvgRenderOptions = SvgRenderOptions.Default): SvgResult<Size> =
        withScopedResources(options) { viewport, fonts ->
            measureSvgLayoutSizeResult(
                document = document,
                maxBytes = parseOptions.maxBytes,
                maxSide = options.maxLayoutSide,
                rasterSide = options.maxRasterSide,
                input = parseOptions.input,
                fragment = options.fragment,
                documentViewport = viewport,
                imageResolver = options.imageResolver,
                darkMode = options.darkMode,
                fonts = fonts,
                styleSheetLoader = options.styleSheetLoader?.let { loader -> loader::load },
                additionalCss = options.additionalCss,
                defaultFontFamily = options.defaultFontFamily,
                defaultColor = options.currentColor.toCssColorString(),
                renderDpi = options.renderDpi,
                viewBoxOverride = options.viewBox,
                preserveAspectRatioOverride = options.preserveAspectRatio,
                targetId = options.targetId,
                softwareFiltering = options.softwareFiltering,
                sampleTimeMillis = options.sampleTimeMillis,
                cssVariables = options.cssVariables,
                interaction = options.interactionState,
            )
        }

    /** Returns the unrounded CSS layout dimensions or null on failure. */
    public fun measurePreciseLayoutSize(options: SvgRenderOptions = SvgRenderOptions.Default): Size? =
        measurePreciseLayoutSizeResult(options).getOrNull()

    /** Convenience overload of [measureLayoutSizeResult] returning the measured [SvgSize] or null on failure. */
    public fun measureLayoutSize(options: SvgRenderOptions = SvgRenderOptions.Default): SvgSize? =
        measureLayoutSizeResult(options).getOrNull()

    /**
     * Computes the rendered bounding box of the element identified by [id] in CSS layout coordinates
     * (`0..layoutWidth`, `0..layoutHeight`) without allocating a bitmap or drawing.
     * Returns [SvgResult.Success] with `null` when [id] is absent or has no rendered geometry
     * (for example, inside `<defs>`, `display="none"`, an inactive `<switch>` branch, or empty geometry).
     */
    public fun measureElementBoundsResult(
        id: String,
        options: SvgRenderOptions = SvgRenderOptions.Default,
    ): SvgResult<SvgRect?> = withScopedResources(options) { viewport, fonts ->
        measureSvgElementBoundsResult(
            document = document,
            id = id,
            maxBytes = parseOptions.maxBytes,
            maxSide = options.maxLayoutSide,
            rasterSide = options.maxRasterSide,
            input = parseOptions.input,
            fragment = options.fragment,
            documentViewport = viewport,
            imageResolver = options.imageResolver,
            darkMode = options.darkMode,
            fonts = fonts,
            styleSheetLoader = options.styleSheetLoader?.let { loader -> loader::load },
            additionalCss = options.additionalCss,
            defaultFontFamily = options.defaultFontFamily,
            defaultColor = options.currentColor.toCssColorString(),
            renderDpi = options.renderDpi,
            viewBoxOverride = options.viewBox,
            preserveAspectRatioOverride = options.preserveAspectRatio,
            targetId = options.targetId,
            softwareFiltering = options.softwareFiltering,
            sampleTimeMillis = options.sampleTimeMillis,
            cssVariables = options.cssVariables,
            interaction = options.interactionState,
        )
    }

    /** Convenience overload of [measureElementBoundsResult] returning the measured [SvgRect] or null when absent or on failure. */
    public fun measureElementBounds(
        id: String,
        options: SvgRenderOptions = SvgRenderOptions.Default,
    ): SvgRect? = measureElementBoundsResult(id, options).getOrNull()

    /**
     * Renders a new bitmap using [options], returning a detailed [SvgResult].
     * Resource callbacks, budgets, and styling state are scoped to this call.
     * In [SvgInput.Readme] mode, external resource callbacks and additional CSS are ignored.
     */
    public fun renderResult(options: SvgRenderOptions = SvgRenderOptions.Default): SvgResult<SvgImageRaster> =
        renderWithScale(options, null)

    /**
     * Chooses a scale from the unrounded CSS layout size before allocating the bitmap.
     * Layout and drawing share one resource sample. [rasterScale] must return a positive
     * finite multiplier. The raster limits in [options] still apply.
     */
    public fun renderResult(
        options: SvgRenderOptions = SvgRenderOptions.Default,
        rasterScale: (Size) -> Float,
    ): SvgResult<SvgImageRaster> = renderWithScale(options, rasterScale)

    private fun renderWithScale(
        options: SvgRenderOptions,
        rasterScale: ((Size) -> Float)?,
    ): SvgResult<SvgImageRaster> =
        withScopedResources(options) { viewport, fonts ->
            renderSvgRasterResult(
                document = document,
                maxBytes = parseOptions.maxBytes,
                maxSide = options.maxLayoutSide,
                rasterSide = options.maxRasterSide,
                input = parseOptions.input,
                fragment = options.fragment,
                maxRasterScale = options.maxRasterScale,
                rasterScale = rasterScale,
                documentViewport = viewport,
                imageResolver = options.imageResolver,
                darkMode = options.darkMode,
                fonts = fonts,
                styleSheetLoader = options.styleSheetLoader?.let { loader -> loader::load },
                additionalCss = options.additionalCss,
                defaultFontFamily = options.defaultFontFamily,
                defaultColor = options.currentColor.toCssColorString(),
                renderDpi = options.renderDpi,
                viewBoxOverride = options.viewBox,
                preserveAspectRatioOverride = options.preserveAspectRatio,
                targetId = options.targetId,
                softwareFiltering = options.softwareFiltering,
                sampleTimeMillis = options.sampleTimeMillis,
                cssVariables = options.cssVariables,
                interaction = options.interactionState,
            )
        }

    /** Convenience overload of [renderResult] returning the rendered [SvgImageRaster] or null on failure. */
    public fun render(options: SvgRenderOptions = SvgRenderOptions.Default): SvgImageRaster? =
        renderResult(options).getOrNull()

    /** Renders at a scale chosen from the CSS layout size, returning null on failure. */
    public fun render(
        options: SvgRenderOptions = SvgRenderOptions.Default,
        rasterScale: (Size) -> Float,
    ): SvgImageRaster? = renderResult(options, rasterScale).getOrNull()

    /**
     * Draws this SVG directly onto a Compose [ComposeCanvas] within [size], keeping vector paths,
     * gradients, clips, text, and eligible filters on the active GPU/native canvas pipeline
     * where possible. Linear-light compositing may need an intermediate bitmap for the SVG backdrop.
     *
     * Returns clickable `<a>` link regions in the caller's coordinate space (`0..size.width`, `0..size.height`).
     */
    public fun drawResult(
        canvas: ComposeCanvas,
        size: Size,
        options: SvgRenderOptions = SvgRenderOptions.Default,
    ): SvgResult<List<SvgLinkRegion>> {
        val explicitViewport = options.viewport
        if (explicitViewport != null &&
            (explicitViewport.width > options.maxLayoutSide || explicitViewport.height > options.maxLayoutSide)
        ) {
            return SvgResult.Failure(
                SvgFailureReason.InvalidOptions,
                "Viewport ${explicitViewport.width}x${explicitViewport.height} exceeds maxLayoutSide ${options.maxLayoutSide}",
            )
        }
        val cachePolicy = options.displayListCachePolicy
        val interacting = cachePolicy == SvgDisplayListCachePolicy.Auto && options.interactionState?.hasActiveInteraction == true
        val skipAutoDynamicFrame = cachePolicy == SvgDisplayListCachePolicy.Auto &&
            (interacting || options.sampleTimeMillis != 0L && (isAnimated || options.mayChangeSvgSelectors()))
        val useCache = cachePolicy != SvgDisplayListCachePolicy.Disabled && !skipAutoDynamicFrame
        val width = size.width
        val height = size.height
        if (useCache && width.isFinite() && height.isFinite() && width > 0f && height > 0f) {
            displayListCache.tryReplayDocument(options, canvas, width, height)?.let { return it }
        }
        return drawFrame(
            canvas, size, options,
            cacheKey = if (useCache) DisplayListCacheKey(options, width.toBits(), height.toBits()) else null,
            allowStaticRuns = skipAutoDynamicFrame && !interacting,
        )
    }

    private fun drawFrame(
        canvas: ComposeCanvas,
        size: Size,
        options: SvgRenderOptions,
        cacheKey: DisplayListCacheKey?,
        allowStaticRuns: Boolean,
    ): SvgResult<List<SvgLinkRegion>> {
        val viewport = options.viewport?.let { SvgViewport(it.width.toFloat(), it.height.toFloat(), dpi = options.renderDpi) }
        val hasCallbacks = options.imageResolver != null || options.fontResolver != null || options.styleSheetLoader != null
        val imageResolver: SvgImageResolver?
        val fontResolver: SvgFontResolver?
        val styleSheetLoader: ((String) -> String?)?
        val canCache: (() -> Boolean)?
        if (cacheKey != null && options.displayListCachePolicy == SvgDisplayListCachePolicy.Auto && hasCallbacks) {
            var usedExternalCallbacks = false
            imageResolver = options.imageResolver?.let { resolver ->
                SvgImageResolver { href ->
                    usedExternalCallbacks = true
                    resolver.resolve(href)
                }
            }
            fontResolver = options.fontResolver?.let { resolver ->
                SvgFontResolver { family, weight, italic ->
                    usedExternalCallbacks = true
                    resolver.resolve(family, weight, italic)
                }
            }
            styleSheetLoader = options.styleSheetLoader?.let { loader ->
                { href ->
                    usedExternalCallbacks = true
                    loader.load(href)
                }
            }
            canCache = { !usedExternalCallbacks }
        } else {
            imageResolver = options.imageResolver
            fontResolver = options.fontResolver
            styleSheetLoader = options.styleSheetLoader?.let { it::load }
            canCache = null
        }
        val fonts = if (parseOptions.input == SvgInput.Default) {
            fontResolver?.let { SvgFontResources(it, parseOptions.maxBytes) }
        } else null
        return try {
            drawSvgToCanvasResult(
                document = document,
                composeCanvas = canvas,
                targetWidth = size.width,
                targetHeight = size.height,
                maxBytes = parseOptions.maxBytes,
                maxSide = options.maxLayoutSide,
                rasterSide = options.maxRasterSide,
                input = parseOptions.input,
                fragment = options.fragment,
                documentViewport = viewport,
                imageResolver = imageResolver,
                darkMode = options.darkMode,
                fonts = fonts,
                styleSheetLoader = styleSheetLoader,
                additionalCss = options.additionalCss,
                defaultFontFamily = options.defaultFontFamily,
                defaultColor = options.currentColor.toCssColorString(),
                renderDpi = options.renderDpi,
                viewBoxOverride = options.viewBox,
                preserveAspectRatioOverride = options.preserveAspectRatio,
                targetId = options.targetId,
                softwareFiltering = options.softwareFiltering,
                sampleTimeMillis = options.sampleTimeMillis,
                cssVariables = options.cssVariables,
                interaction = options.interactionState,
                frame = if (allowStaticRuns && !hasCallbacks) {
                    SvgStaticFrame(canvas, displayListCache, options, size.width, size.height)
                } else null,
                cache = if (cacheKey != null) displayListCache else null,
                cacheKey = cacheKey,
                canCache = canCache,
            )
        } finally {
            fonts?.close()
        }
    }

    /** Convenience overload of [drawResult] returning clickable `<a>` link regions or null on failure. */
    public fun draw(
        canvas: ComposeCanvas,
        size: Size,
        options: SvgRenderOptions = SvgRenderOptions.Default,
    ): List<SvgLinkRegion>? = drawResult(canvas, size, options).getOrNull()
}

/**
 * Draws [document] directly into this [DrawScope] using its current [DrawScope.size],
 * executing directly on the active GPU/native Compose canvas.
 */
public fun DrawScope.drawSvg(
    document: ParsedSvgDocument,
    options: SvgRenderOptions = SvgRenderOptions.Default,
): SvgResult<List<SvgLinkRegion>> = document.drawResult(drawContext.canvas, size, options)

/**
 * Parses SVG, or SVGZ in [SvgInput.Default] mode, returning a detailed [SvgResult].
 * [SvgParseOptions.maxBytes] bounds both the encoded input and inflated XML and supplies the resource byte limits for each render.
 */
public fun parseSvgDocumentResult(
    bytes: ByteArray,
    options: SvgParseOptions = SvgParseOptions.Default,
): SvgResult<ParsedSvgDocument> = when (val parsed = parseSvgInputResult(bytes, options)) {
    is SvgResult.Success -> SvgResult.Success(ParsedSvgDocument(parsed.value, options))
    is SvgResult.Failure -> parsed
}

/**
 * Parses an SVG XML string, returning a detailed [SvgResult].
 * [SvgParseOptions.maxBytes] bounds the UTF-8 encoded size and entity expansion and supplies resource limits for each render.
 */
public fun parseSvgDocumentResult(
    svg: String,
    options: SvgParseOptions = SvgParseOptions.Default,
): SvgResult<ParsedSvgDocument> {
    if (svg.length > options.maxBytes) {
        return SvgResult.Failure(
            SvgFailureReason.InputLimitExceeded,
            "SVG input exceeds maxBytes (${options.maxBytes})",
        )
    }
    return parseSvgDocumentResult(svg.encodeToByteArray(), options)
}

/** Convenience overload of [parseSvgDocumentResult] returning the parsed document or null for malformed or rejected input. */
public fun parseSvgDocument(
    bytes: ByteArray,
    options: SvgParseOptions = SvgParseOptions.Default,
): ParsedSvgDocument? = parseSvgDocumentResult(bytes, options).getOrNull()

/** Convenience overload of [parseSvgDocumentResult] accepting an SVG XML string and returning the parsed document or null. */
public fun parseSvgDocument(
    svg: String,
    options: SvgParseOptions = SvgParseOptions.Default,
): ParsedSvgDocument? = parseSvgDocumentResult(svg, options).getOrNull()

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

/**
 * Parses and rasterizes an SVG XML string into a Compose [ImageBitmap] synchronously, returning a detailed [SvgResult].
 * Call off the UI thread where possible for expensive inputs. In a browser, call after Compose's graphics runtime is ready.
 */
public fun renderSvgImageResult(
    svg: String,
    parseOptions: SvgParseOptions = SvgParseOptions.Default,
    renderOptions: SvgRenderOptions = SvgRenderOptions.Default,
): SvgResult<SvgImageRaster> = when (val parsed = parseSvgDocumentResult(svg, parseOptions)) {
    is SvgResult.Success -> parsed.value.renderResult(renderOptions)
    is SvgResult.Failure -> parsed
}

/** Convenience overload of [renderSvgImageResult] returning the rendered [SvgImageRaster] or null on failure. */
public fun renderSvgImage(
    bytes: ByteArray,
    parseOptions: SvgParseOptions = SvgParseOptions.Default,
    renderOptions: SvgRenderOptions = SvgRenderOptions.Default,
): SvgImageRaster? = renderSvgImageResult(bytes, parseOptions, renderOptions).getOrNull()

/** Convenience overload of [renderSvgImageResult] accepting an SVG XML string and returning the rendered [SvgImageRaster] or null. */
public fun renderSvgImage(
    svg: String,
    parseOptions: SvgParseOptions = SvgParseOptions.Default,
    renderOptions: SvgRenderOptions = SvgRenderOptions.Default,
): SvgImageRaster? = renderSvgImageResult(svg, parseOptions, renderOptions).getOrNull()

internal fun ComposeColor.toCssColorString(): String? {
    if (!isSpecified) return null
    val argb = toArgb()
    val hex = "0123456789abcdef"
    val r = (argb ushr 16) and 0xff
    val g = (argb ushr 8) and 0xff
    val b = argb and 0xff
    val a = (argb ushr 24) and 0xff
    return buildString(9) {
        append('#')
        append(hex[r ushr 4])
        append(hex[r and 0xf])
        append(hex[g ushr 4])
        append(hex[g and 0xf])
        append(hex[b ushr 4])
        append(hex[b and 0xf])
        append(hex[a ushr 4])
        append(hex[a and 0xf])
    }
}

private const val MAX_CSS_VARIABLES_TOTAL_CHARS = 256 * 1024

private fun isValidCssCustomPropertyName(name: String): Boolean {
    if (!name.startsWith("--") || name.length < 3 || name.length > 1024) return false
    val cursor = CssCursor(name)
    return cursor.name() == name && cursor.ended
}
