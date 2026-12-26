package io.github.yukonga.kanvassvg

import io.github.yukonga.kanvassvg.graphics.BlendMode
import io.github.yukonga.kanvassvg.graphics.Color
import io.github.yukonga.kanvassvg.graphics.ComposeShader
import io.github.yukonga.kanvassvg.graphics.LinearGradient
import io.github.yukonga.kanvassvg.graphics.Matrix
import io.github.yukonga.kanvassvg.graphics.RadialGradient
import io.github.yukonga.kanvassvg.graphics.RectF
import io.github.yukonga.kanvassvg.graphics.Shader
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt

private val cssObjectStyles = mapOf("object-fit" to "fill", "object-position" to "50% 50%")

private val initialStyles = mapOf(
    "alignment-baseline" to "auto", "baseline-shift" to "baseline", "clip" to "auto",
    "clip-path" to "none", "clip-rule" to "nonzero", "color" to "black",
    "color-interpolation" to "sRGB", "color-interpolation-filters" to "linearRGB", "color-profile" to "auto",
    "color-rendering" to "auto", "cursor" to "auto", "direction" to "ltr", "display" to "inline",
    "z-index" to "auto",
    "dominant-baseline" to "auto", "enable-background" to "accumulate", "fill" to "black",
    "fill-opacity" to "1", "fill-rule" to "nonzero", "filter" to "none", "flood-color" to "black",
    "flood-opacity" to "1", "font-family" to "sans-serif", "font-feature-settings" to "normal",
    "font-kerning" to "auto", "font-size" to "16", "font-size-adjust" to "none",
    "font-stretch" to "normal", "font-style" to "normal", "font-variant" to "normal", "font-variant-caps" to "normal",
    "font-variant-ligatures" to "normal", "font-variant-numeric" to "normal", "font-variant-position" to "normal",
    "font-variant-east-asian" to "normal", "font-variation-settings" to "normal",
    "font-weight" to "400",
    "glyph-orientation-horizontal" to "0deg", "glyph-orientation-vertical" to "auto", "image-rendering" to "auto",
    "isolation" to "auto", "kerning" to "auto", "letter-spacing" to "normal", "lighting-color" to "white",
    "line-height" to "normal", "line-increment" to "auto", "text-align" to "start", "display-align" to "auto",
    "inline-size" to "auto",
    "marker-end" to "none", "marker-mid" to "none", "marker-start" to "none",
    "mask-image" to "none", "mask-mode" to "match-source", "mask-composite" to "add",
    "mask-position" to "0% 0%", "mask-size" to "auto", "mask-repeat" to "repeat",
    "mask-origin" to "border-box", "mask-clip" to "border-box",
    "mask-type" to "luminance", "mix-blend-mode" to "normal", "opacity" to "1", "overflow" to "visible",
    "paint-order" to "normal", "pointer-events" to "visiblePainted", "shape-rendering" to "auto",
    "path-length" to "none",
    "solid-color" to "black", "solid-opacity" to "1", "stop-color" to "black", "stop-opacity" to "1",
    "stroke" to "none", "stroke-dasharray" to "none", "stroke-dashoffset" to "0", "stroke-linecap" to "butt",
    "stroke-linejoin" to "miter", "stroke-miterlimit" to "4", "stroke-opacity" to "1", "stroke-width" to "1",
    "text-anchor" to "start", "text-decoration" to "none", "text-decoration-style" to "solid",
    "text-decoration-color" to "currentcolor", "text-decoration-thickness" to "auto", "text-underline-offset" to "auto",
    "text-rendering" to "auto", "text-transform" to "none", "tab-size" to "8",
    "translate" to "none", "rotate" to "none", "scale" to "none", "transform" to "none",
    "text-indent" to "0", "text-overflow" to null,
    "transform-box" to "view-box", "transform-origin" to null, "unicode-bidi" to "normal",
    "vector-effect" to "none", "visibility" to "visible", "word-spacing" to "normal",
    "viewport-fill" to "none", "viewport-fill-opacity" to "1",
    "white-space-collapse" to "collapse", "text-wrap-mode" to "wrap",
    "line-break" to "auto",
    "word-break" to "normal",
    "overflow-wrap" to "normal",
    "writing-mode" to "lr-tb", "xml:space" to "default",
    "text-orientation" to "mixed",
    "x" to "0", "y" to "0", "width" to "auto", "height" to "auto", "cx" to "0", "cy" to "0",
    "r" to "0", "rx" to null, "ry" to null, "x1" to "0", "y1" to "0", "x2" to "0", "y2" to "0",
    "d" to null, "points" to null,
) + xhtmlInitialStyles + cssObjectStyles + maskBorderDefaults

private val nonInheritedStyles = setOf(
    "alignment-baseline", "baseline-shift", "clip", "clip-path", "display", "enable-background", "filter",
    "flood-color", "flood-opacity", "isolation", "lighting-color", "mask-type", "mix-blend-mode", "opacity",
    "mask-image", "mask-mode", "mask-composite", "mask-position", "mask-size", "mask-repeat", "mask-origin", "mask-clip",
    "overflow", "solid-color", "solid-opacity", "stop-color", "stop-opacity", "text-decoration",
    "translate", "rotate", "scale", "transform",
    "text-decoration-style", "text-decoration-color", "text-decoration-thickness",
    "inline-size",
    "path-length",
    "text-overflow",
    "transform-box", "transform-origin", "unicode-bidi", "vector-effect", "z-index",
    "viewport-fill", "viewport-fill-opacity",
    "x", "y", "width", "height", "cx", "cy", "r", "rx", "ry", "x1", "y1", "x2", "y2", "d", "points",
) + (xhtmlInitialStyles.keys - setOf("border-collapse", "caption-side")) + cssObjectStyles.keys + maskBorderDefaults.keys

internal class SvgReferenceOrigin(val document: SvgDocument?, val xmlBase: SvgXmlBase?, val stylesheetUri: String? = null)

internal class SvgStyle internal constructor(
    private val values: Map<String, String?>,
    private val parent: SvgStyle?,
    val language: String? = parent?.language,
    private val customProperties: Map<String, String?> = emptyMap(),
    internal val useShadow: SvgUseShadow? = parent?.useShadow,
    private val referenceOrigins: Map<String, SvgReferenceOrigin> = emptyMap(),
    internal val darkMode: Boolean = parent?.darkMode ?: false,
) {
    val rootFontSize: Float = parent?.rootFontSize ?: (values["font-size"]?.toFloatOrNull() ?: 16f)
    // A paint inherited through <use> keeps the URI context of its original declaration.
    fun referenceOrigin(property: String): SvgReferenceOrigin? = referenceOrigins[property]
        ?: if (property !in nonInheritedStyles && values[property] == null) parent?.referenceOrigin(property) else null

    operator fun get(property: String): String? = values[property]
        ?: (if (property in nonInheritedStyles) null else parent?.get(property))
        ?: initialStyles[property]

    fun hasDeclared(property: String): Boolean = values[property] != null ||
        (property !in nonInheritedStyles && parent?.hasDeclared(property) == true)

    fun declaredTransform(): String? = values["transform"]

    fun customProperty(name: String): String? {
        var style: SvgStyle? = this
        while (style != null) {
            if (name in style.customProperties) return style.customProperties[name]
            style = style.parent
        }
        return null
    }

    fun allowsSoftTextWrapWith(other: SvgStyle): Boolean {
        var left: SvgStyle? = this
        var right: SvgStyle? = other
        while (left !== right) {
            left = if (left == null) other else left.parent
            right = if (right == null) this else right.parent
        }
        return left?.allowsSoftTextWrap() ?: true
    }

    fun hasWhiteSpaceCollapseDeclaration(): Boolean =
        values["white-space-collapse"] != null || parent?.hasWhiteSpaceCollapseDeclaration() == true
}

internal class SvgStyles(
    private val root: SvgNode,
    private val target: SvgNode? = null,
    private var mediaViewport: SvgViewport? = null,
    private val darkMode: Boolean = false,
    private val styleSheets: SvgStyleSheets? = null,
    private val inheritedFonts: SvgFontResources? = null,
    private val defaultFontFamily: String? = null,
    private val loadWebFont: ((SvgFontSource, String?, Int, Boolean) -> SvgResolvedFont?)? = null,
) {
    var sourceDocument: SvgDocument? = null
        private set

    fun registerExternal(document: SvgDocument, owners: MutableMap<SvgNode, SvgStyles>) {
        sourceDocument = document
        owners[document.root] = this
        for (node in links.keys) owners[node] = this
    }

    private val links = HashMap<SvgNode, NodeLinks>()
    private val documentStyles = HashMap<SvgNode, SvgStyle>()
    private val inlineDeclarations = HashMap<SvgNode, List<Declaration>>()
    private val tagRules = HashMap<String, MutableList<StyleRule>>()
    private val classRules = HashMap<String, MutableList<StyleRule>>()
    private val idRules = HashMap<String, MutableList<StyleRule>>()
    private val otherRules = ArrayList<StyleRule>()
    private val firstLetterRules = ArrayList<StyleRule>()
    private val rollbackProperties = HashSet<String>()
    private val variableBudget = CssVariableBudget()
    private var selectorWork = SVG_MAX_WORK * 256
    internal var hasMediaQueries: Boolean = false
        private set
    var hasColorInterpolationDeclarations = false
        private set
    private var nextRule = 0
    private val cssFontFaces = ArrayList<SvgFontFace>()
    val documentFonts by lazy { SvgDocumentFonts(root, cssFontFaces) }
    val fonts: SvgFontResources?

    fun updateViewport(viewport: SvgViewport) {
        if (mediaViewport != viewport) {
            mediaViewport = viewport
            documentStyles.clear()
        }
    }

    fun closeFonts() {
        if (fonts !== inheritedFonts) fonts?.close()
    }
    private val styleSheetPass = styleSheets?.newPass()
    private val cssLayers = CssLayer()
    private var elementIccProfiles: HashMap<String, SvgColorProfile>? = null
    private var cssIccProfiles: HashMap<String, SvgColorProfile>? = null

    fun elementIccProfile(name: String): SvgColorProfile? = elementIccProfiles?.get(name)
    fun cssIccProfile(name: String): SvgColorProfile? = cssIccProfiles?.get(name)

    init {
        if (styleSheetPass != null) {
            styleSheets?.links?.forEach { readStyleSheet(it, null) }
        }
        index(root)
        styleSheets?.additionalCss?.let { readRules(it) }
        cssLayers.assignOrder(FIRST_CSS_LAYER)
        fonts = if (loadWebFont != null && cssFontFaces.any { it.webSources.isNotEmpty() }) {
            SvgFontResources(inheritedFonts) { family, weight, italic ->
                documentFonts.webFont(family, weight, italic) { source, base -> loadWebFont.invoke(source, base, weight, italic) }
            }
        } else inheritedFonts
    }

    fun resolve(node: SvgNode, parent: SvgStyle? = null, useRoot: Boolean = false, template: SvgUseShadow? = null): SvgStyle {
        if (parent != null) {
            if (!useRoot && template == null && parent.useShadow == null && links[node]?.parent?.let(documentStyles::get) === parent) {
                return documentStyles.getOrPut(node) { compute(node, parent, null) }
            }
            val shadow = if (useRoot) SvgUseShadow(node, parent.language) else template ?: parent.useShadow
            return compute(node, parent, shadow)
        }
        return documentStyles.getOrPut(node) {
            compute(node, links[node]?.parent?.let { resolve(it) }, null)
        }
    }

    val hasFirstLetterRules: Boolean get() = firstLetterRules.isNotEmpty()

    fun firstLetter(node: SvgNode, parent: SvgStyle): SvgStyle? {
        val cascade = StyleCascade(rollbackProperties)
        for (rule in firstLetterRules) {
            if (!matches(rule.selector, node, parent.useShadow)) continue
            spendSelectorWork(rule.declarations.size)
            for (declaration in rule.declarations) {
                if (declaration.property in firstLetterProperties || declaration.property.startsWith("--")) {
                    cascade.apply(declaration, rule.selector.specificity, rule.order, rule.layerOrder, rule.base)
                }
            }
        }
        return if (cascade.winners.isEmpty()) null else computedStyle(cascade, parent, parent.language, uaDefaults = null, xmlBase = node.xmlBase)
    }

    var hasStackLevels = false
        private set
    var hasExternalNodeReferences = false
        private set

    private fun index(node: SvgNode) {
        if (!hasColorInterpolationDeclarations) {
            val inline = node["style"]
            hasColorInterpolationDeclarations = node["color-interpolation"] != null || inline != null &&
                (inline.contains("color-interpolation", ignoreCase = true) || '\\' in inline &&
                    inlineDeclarationsFor(node).any { it.property == "color-interpolation" })
        }
        if (!hasExternalNodeReferences && node.name != "image") {
            val href = node["href"]
            if (href != null && (!href.startsWith('#') || node.xmlBase != null)) {
                hasExternalNodeReferences = true
            }
        }
        if (node.name == "color-profile") {
            svgIccProfileName(node["name"])?.let { name ->
                val profiles = elementIccProfiles ?: HashMap<String, SvgColorProfile>().also { elementIccProfiles = it }
                profiles[name] = SvgColorProfile(node, node["href"], SvgIccIntent.parse(node["rendering-intent"]))
            }
        }
        if (node["z-index"] != null || node["style"]?.contains("z-index", ignoreCase = true) == true) hasStackLevels = true
        if (styleSheetPass != null && node.isXhtml && node.name == "link" && isCssMimeType(node["type"])) {
            val href = node["href"]?.takeIf(String::isNotBlank)
            val relation = node["rel"]?.lowercase()?.split(cssWhitespace).orEmpty()
            if (href != null && "stylesheet" in relation && "alternate" !in relation && node["disabled"] == null
            ) {
                readStyleSheet(SvgStyleSheetLink(href, node["media"]?.takeIf(String::isNotBlank)), inlineSheetUri(node.xmlBase))
            }
        }
        if (node.name == "style" && isCssMimeType(node["type"])) {
            val media = node["media"]
            if (media.isNullOrBlank() || matchesMedia(withoutCssComments(media, separateTokens = true))) {
                readRules(buildString {
                    append(node.text)
                    for (child in node.children) if (child.name == "#text") append(child.text)
                }, xmlBase = node.xmlBase, origin = node)
            }
        }
        var previous: SvgNode? = null
        var position = 0
        val last = node.children.lastOrNull { it.name != "#text" }
        for (child in node.children) {
            val element = child.name != "#text"
            links[child] = NodeLinks(node, previous, child === last, if (element) ++position else 0)
            if (element) {
                index(child)
                previous = child
            }
        }
    }

    private fun isCssMimeType(type: String?): Boolean {
        val mime = type?.substringBefore(';')?.trim()
        return mime.isNullOrEmpty() || mime.equals("text/css", ignoreCase = true)
    }

    private fun readStyleSheet(link: SvgStyleSheetLink, base: String?) {
        val pass = styleSheetPass ?: return
        if (link.media != null && !matchesMedia(withoutCssComments(link.media, separateTokens = true))) return
        pass.read(link.href, base) { css, href -> readRules(css, href) }
    }

    private fun readRules(
        css: String, href: String? = null, xmlBase: SvgXmlBase? = null, origin: SvgNode = root, importedLayer: CssLayer = cssLayers,
    ) {
        val ruleBase = SvgStyleBase(xmlBase, href)
        val cursor = CssCursor(css)
        if (cursor.peek() == '\ufeff') cursor.take()
        val namespaces = HashMap<String, String>()
        val selectorContext = SelectorContext(namespaces = namespaces)
        val groups = ArrayList<CssLayer>()
        var layer = importedLayer
        var preamble = SheetPreamble.Start
        while (true) {
            cursor.skipSpaceAndComments()
            if (cursor.ended) break
            if (groups.isEmpty() && (cursor.takeLiteral("<!--") || cursor.takeLiteral("-->"))) continue
            val raw = cursor.until("{;}")
            val delimiter = cursor.take()
            if (delimiter == '}') {
                if (groups.isNotEmpty()) layer = groups.removeAt(groups.lastIndex)
                else preamble = SheetPreamble.Body
                continue
            }
            val prelude = CssCursor(raw)
            val atRule = prelude.peek() == '@'
            val name = if (atRule) {
                prelude.take()
                prelude.ident()?.lowercase()
            } else null
            if (delimiter != '{') {
                if (!atRule || delimiter != ';') continue
                when (name) {
                    "import" -> if (preamble <= SheetPreamble.Imports && groups.isEmpty()) {
                        val rule = parseCssImport(prelude, raw) ?: continue
                        preamble = SheetPreamble.Imports
                        readImport(rule, href ?: inlineSheetUri(xmlBase), layer)
                    }
                    "namespace" -> if (preamble <= SheetPreamble.Namespaces && groups.isEmpty()) {
                        val (prefix, uri) = parseCssNamespace(prelude) ?: continue
                        namespaces[prefix] = uri
                        preamble = SheetPreamble.Namespaces
                    }
                    "layer" -> {
                        val names = parseCssLayerNames(prelude) ?: continue
                        for (path in names) layer.declare(path)
                        if (preamble != SheetPreamble.Start) preamble = SheetPreamble.Body
                    }
                }
                continue
            }
            val layerPath = if (name == "layer") parseCssLayerBlock(prelude) else null
            if (!atRule || layerPath != null || name in preambleEndingRules) preamble = SheetPreamble.Body
            // Enter active groups without copying their bodies. A new stylesheet has its own preamble and namespaces.
            if (atRule && groups.size < MAX_SELECTOR_NESTING) {
                val activeLayer = when (name) {
                    "layer" -> layerPath?.let(layer::declare)
                    "media", "supports" -> {
                        prelude.skipSpaceAndComments()
                        val condition = withoutCssComments(raw.substring(prelude.position), separateTokens = true).trim()
                        val applies = if (name == "media") condition.isEmpty() || matchesMedia(condition)
                        else condition.isNotEmpty() && matchesSupports(condition, namespaces)
                        layer.takeIf { applies }
                    }
                    else -> null
                }
                if (activeLayer != null) {
                    groups.add(layer)
                    layer = activeLayer
                    continue
                }
            }
            val body = cursor.until("}")
            cursor.take()
            if (atRule) {
                prelude.skipSpaceAndComments()
                if (prelude.ended) when (name) {
                    "font-face" -> if (cssFontFaces.size < SVG_MAX_WORK) {
                        parseSvgCssFontFace(withoutCssComments(body, separateTokens = true), href, origin)?.let(cssFontFaces::add)
                    }
                    "color-profile" -> readColorProfileRule(body, origin, href)
                }
                continue
            }
            val ruleLayer = layer.takeUnless { it === cssLayers }
            if ('{' in body) {
                readNestedStyleRule(raw.trim(), body, selectorContext, ruleBase, layer, namespaces, depth = 0)
                continue
            }
            val selectors = parseSelectorList(prelude, selectorContext) ?: continue
            if (!prelude.ended) continue
            val declarations = parseDeclarations(body, ::spendSelectorWork)
            if (declarations.isEmpty()) continue
            val order = nextRule++
            for (declaration in declarations) if (declaration.mayRevertLayer) rollbackProperties.add(declaration.property)
            for (selector in selectors) addRule(StyleRule(selector, declarations, order, ruleBase, ruleLayer))
        }
    }

    // CSS Nesting Level 1: supports direct declarations, nested selectors (& / implicit descendant / relative combinators),
    // and nested @media / @supports / @layer blocks inside style rules.
    private fun readNestedStyleRule(
        parentRaw: String,
        body: String,
        selectorContext: SelectorContext,
        ruleBase: SvgStyleBase?,
        layer: CssLayer,
        namespaces: Map<String, String>,
        depth: Int,
    ) {
        if (depth >= MAX_SELECTOR_NESTING || parentRaw.length > MAX_NESTED_SELECTOR_LENGTH) return
        spendSelectorWork(1)
        val parentCursor = CssCursor(parentRaw)
        val parentSelectors = parseSelectorList(parentCursor, selectorContext)?.takeIf { parentCursor.ended } ?: return
        val ruleLayer = layer.takeUnless { it === cssLayers }
        val directDeclarations = StringBuilder()
        fun flushDirectDeclarations() {
            if (directDeclarations.isEmpty()) return
            val declarations = parseDeclarations(directDeclarations.toString(), ::spendSelectorWork)
            directDeclarations.setLength(0)
            if (declarations.isEmpty()) return
            val order = nextRule++
            for (declaration in declarations) if (declaration.mayRevertLayer) rollbackProperties.add(declaration.property)
            for (selector in parentSelectors) addRule(StyleRule(selector, declarations, order, ruleBase, ruleLayer))
        }
        val cursor = CssCursor(body)
        while (!cursor.ended) {
            cursor.skipSpaceAndComments()
            if (cursor.ended) break
            val segment = cursor.until("{;}")
            val delimiter = cursor.take()
            when (delimiter) {
                ';', null -> {
                    if (segment.isNotBlank()) directDeclarations.append(segment).append(';')
                }
                '}' -> break
                '{' -> {
                    val nestedBody = cursor.until("}")
                    cursor.take()
                    flushDirectDeclarations()
                    val nestedPrelude = CssCursor(segment)
                    nestedPrelude.skipSpaceAndComments()
                    if (nestedPrelude.peek() == '@') {
                        nestedPrelude.take()
                        val atName = nestedPrelude.ident()?.lowercase()
                        nestedPrelude.skipSpaceAndComments()
                        val condition = withoutCssComments(segment.substring(nestedPrelude.position), separateTokens = true).trim()
                        val nestedLayer = when (atName) {
                            "media" -> layer.takeIf { condition.isEmpty() || matchesMedia(condition) }
                            "supports" -> layer.takeIf { condition.isNotEmpty() && matchesSupports(condition, namespaces) }
                            "layer" -> parseCssLayerBlock(CssCursor(condition))?.let(layer::declare)
                            else -> null
                        }
                        if (nestedLayer != null) {
                            readNestedStyleRule(parentRaw, nestedBody, selectorContext, ruleBase, nestedLayer, namespaces, depth + 1)
                        }
                    } else {
                        val combined = combineNestedSelector(parentRaw, segment)
                        if (combined.isNotEmpty()) {
                            readNestedStyleRule(combined, nestedBody, selectorContext, ruleBase, layer, namespaces, depth + 1)
                        }
                    }
                }
            }
        }
        flushDirectDeclarations()
    }

    private fun combineNestedSelector(parentRaw: String, nestedRaw: String): String {
        val parentWrapped = ":is($parentRaw)"
        val cursor = CssCursor(nestedRaw)
        val result = StringBuilder()
        while (!cursor.ended) {
            val part = withoutCssComments(cursor.until(","), separateTokens = true).trim()
            cursor.take()
            if (part.isEmpty()) continue
            if (result.isNotEmpty()) result.append(", ")
            if ('&' in part) {
                var start = 0
                while (start < part.length) {
                    val amp = part.indexOf('&', start)
                    if (amp < 0) {
                        result.append(part, start, part.length)
                        break
                    }
                    result.append(part, start, amp)
                    if (result.length + parentWrapped.length > MAX_NESTED_SELECTOR_LENGTH) return ""
                    result.append(parentWrapped)
                    start = amp + 1
                }
            } else {
                if (result.length + parentWrapped.length + 1 + part.length > MAX_NESTED_SELECTOR_LENGTH) return ""
                result.append(parentWrapped).append(' ').append(part)
            }
            if (result.length > MAX_NESTED_SELECTOR_LENGTH) return ""
        }
        return result.toString()
    }

    private fun readImport(rule: CssImport, base: String?, parent: CssLayer) {
        val supports = rule.supports?.let { withoutCssComments(it, separateTokens = true).trim() }
        if (supports != null && !supportsCssFeature(null, supports, emptyMap()) && !matchesSupports(supports, emptyMap())) return
        if (rule.media != null && !matchesMedia(withoutCssComments(rule.media, separateTokens = true).trim())) return
        val layer = if (rule.layer == null) parent else parent.declare(rule.layer) ?: return
        styleSheetPass?.read(rule.href, base) { css, href -> readRules(css, href, importedLayer = layer) }
    }

    private fun readColorProfileRule(body: String, origin: SvgNode, stylesheetUri: String?) {
        val cursor = CssCursor(body)
        var name: String? = null
        var intent: String? = null
        var source = "sRGB"
        while (!cursor.ended) {
            val descriptor = withoutCssComments(cursor.until(":;"), separateTokens = true).trim().lowercase()
            if (cursor.take() != ':') continue
            val value = withoutCssComments(cursor.until(";"), separateTokens = true).trim()
            cursor.take()
            when (descriptor) {
                "name" -> name = svgIccProfileName(value)
                "src" -> source = value
                "rendering-intent" -> intent = value
            }
        }
        val profileName = name ?: return
        val src = CssCursor(source)
        if (source.startsWith("local(", ignoreCase = true)) {
            src.until(" \t\r\n\u000c")
            src.skipSpace()
        }
        val remote = source.substring(src.position)
        val srgb = remote.equals("sRGB", ignoreCase = true)
        val href = svgUrlHref(remote)
        if (!srgb && href == null && !src.ended) return
        val profiles = cssIccProfiles ?: HashMap<String, SvgColorProfile>().also { cssIccProfiles = it }
        profiles[profileName] = SvgColorProfile(origin, href, SvgIccIntent.parse(intent), stylesheetUri, srgb)
    }

    private fun inlineSheetUri(base: SvgXmlBase?): String? =
        base?.let { resolveSvgResourceUri(it.value, inlineSheetUri(it.parent)) }

    private fun matchesMedia(source: String): Boolean {
        hasMediaQueries = true
        return matchesCssMedia(source, mediaViewport, darkMode)
    }

    private fun matchesSupports(condition: String, namespaces: Map<String, String>): Boolean =
        matchesCssSupports(condition) { function, value -> supportsCssFeature(function, value, namespaces) }

    private fun addRule(rule: StyleRule) {
        if (rule.declarations.any { it.property == "color-interpolation" }) hasColorInterpolationDeclarations = true
        if (rule.declarations.any { it.property == "z-index" }) hasStackLevels = true
        val subject = rule.selector.compounds.last()
        if (subject.firstLetter) {
            firstLetterRules.add(rule)
            return
        }
        val id = subject.ids.firstOrNull()
        val className = subject.classes.firstOrNull()
        when {
            id != null -> idRules.getOrPut(id, ::ArrayList).add(rule)
            className != null -> classRules.getOrPut(className, ::ArrayList).add(rule)
            subject.tag != null -> tagRules.getOrPut(subject.tag, ::ArrayList).add(rule)
            else -> otherRules.add(rule)
        }
    }

    private fun inlineDeclarationsFor(node: SvgNode): List<Declaration> {
        val raw = node["style"] ?: return emptyList()
        return inlineDeclarations.getOrPut(node) { parseDeclarations(raw, ::spendSelectorWork) }
    }

    private fun compute(node: SvgNode, parent: SvgStyle?, shadow: SvgUseShadow?): SvgStyle {
        if (node.name == "#text") return SvgStyle(emptyMap(), parent, useShadow = shadow)
        val language = node.declaredLanguage() ?: parent?.language
        val inline = inlineDeclarationsFor(node)
        var inlineRollback: MutableSet<String>? = null
        for (declaration in inline) {
            if (!declaration.mayRevertLayer) continue
            val properties = inlineRollback ?: HashSet<String>().also { inlineRollback = it }
            properties.add(declaration.property)
        }
        val cascade = StyleCascade(rollbackProperties, inlineRollback.orEmpty())
        var uaDefaults: MutableMap<String, String>? = null
        fun applyUa(declaration: Declaration, order: Int) {
            cascade.apply(declaration, 0L, order, UA_STYLE)
            val map = uaDefaults ?: HashMap<String, String>().also { uaDefaults = it }
            map[declaration.property] = declaration.value
        }
        fun apply(declaration: Declaration, layer: Int, order: Int) =
            cascade.apply(declaration, 0L, order, layer)
        if (node === root && parent == null && defaultFontFamily != null) {
            applyUa(Declaration("font-family", defaultFontFamily), 0)
        }
        val clipsViewport = node.name in clippedViewportElements &&
            (node.name != "svg" || links[node] != null || shadow?.root === node)
        if (clipsViewport) {
            applyUa(Declaration("overflow", "hidden"), 0)
        }
        if (node.isXhtml) {
            for (declaration in xhtmlDefaultDeclarations[node.name].orEmpty()) applyUa(declaration, 0)
            if (node["hidden"] != null) applyUa(Declaration("display", "none"), 1)
            node["dir"]?.lowercase()?.takeIf { it == "rtl" || it == "ltr" }?.let {
                apply(Declaration("direction", it), PRESENTATION_STYLE, 0)
            }
            val dimensions = when (node.name) {
                "img", "table", "td", "th" -> xhtmlSizeHints
                "col", "colgroup" -> xhtmlWidthHint
                "tr" -> xhtmlHeightHint
                else -> emptyList()
            }
            for (property in dimensions) {
                val value = node[property] ?: continue
                val number = if (node.name == "img") value else value.removeSuffix("%")
                if (number.toFloatOrNull()?.let { it.isFinite() && it >= 0f } == true) apply(Declaration(property, value), PRESENTATION_STYLE, 0)
            }
        } else {
            // CSS Transforms §6.1: the paint-server aliases participate in the transform cascade.
            node.paintTransformAttribute()?.let { value ->
                for (declaration in styleDeclarations("transform", value, presentation = true)) apply(declaration, PRESENTATION_STYLE, 0)
            }
            for (property in presentationShorthands) {
                node[property]?.let { value ->
                    for (declaration in styleDeclarations(property, value, presentation = true)) apply(declaration, PRESENTATION_STYLE, 0)
                }
            }
            for ((property, value) in node.attributes) {
                // SVG 2 §6.6 exposes only the text-decoration shorthand as a presentation attribute.
                // CSS Transforms 2 individual properties (translate/rotate/scale) are CSS-only and collide with SVG attributes.
                if (property in initialStyles && property !in xhtmlInitialStyles && property !in cssObjectStyles &&
                    property !in cssFontSettingProperties && property !in cssOnlyTransformProperties &&
                    property != "text-decoration-style" && property != "text-decoration-color" &&
                    property != "text-decoration-thickness" && property != "text-underline-offset" && property != "font-variant-caps" &&
                    property != "text-transform" && property != "tab-size"
                ) {
                    for (declaration in styleDeclarations(property, value, presentation = true)) apply(declaration, PRESENTATION_STYLE, 1)
                }
            }
        }
        fun applyRules(rules: List<StyleRule>?) {
            if (rules == null) return
            for (rule in rules) {
                if (matches(rule.selector, node, shadow)) {
                    spendSelectorWork(rule.declarations.size)
                    for (declaration in rule.declarations) {
                        cascade.apply(declaration, rule.selector.specificity, rule.order, rule.layerOrder, rule.base)
                    }
                }
            }
        }
        applyRules(otherRules)
        applyRules(tagRules[node.name])
        (node["id"] ?: node["xml:id"])?.let { applyRules(idRules[it]) }
        if (classRules.isNotEmpty()) {
            node["class"]?.let { classes ->
                var index = 0
                val length = classes.length
                while (index < length) {
                    while (index < length && classes[index].cssSpace()) index++
                    val start = index
                    while (index < length && !classes[index].cssSpace()) index++
                    if (index > start) applyRules(classRules[classes.substring(start, index)])
                }
            }
        }
        spendSelectorWork(inline.size)
        for (declaration in inline) apply(declaration, INLINE_STYLE, 0)
        // SVG 2 §5.4.2 gives the instantiated symbol an overriding UA display of inline.
        if (node.name == "symbol" && shadow?.root === node) cascade.winners.remove("display")
        return computedStyle(cascade, parent, language, uaDefaults, shadow, node.xmlBase)
    }

    private fun computedStyle(
        cascade: StyleCascade, parent: SvgStyle?, language: String?, uaDefaults: Map<String, String>?,
        shadow: SvgUseShadow? = parent?.useShadow, xmlBase: SvgXmlBase? = null,
    ): SvgStyle {
        if (cascade.winners.isEmpty()) return SvgStyle(emptyMap(), parent, language, useShadow = shadow, darkMode = darkMode)
        val customProperties = computeCustomProperties(cascade, parent, variableBudget)
        var substituted: MutableMap<PendingStyleValue, Map<String, String>?>? = null
        fun specified(winner: CascadedValue): String {
            val declaration = winner.declaration
            val pending = declaration.pending ?: return declaration.value
            val cache = substituted ?: HashMap<PendingStyleValue, Map<String, String>?>().also { substituted = it }
            if (pending !in cache) {
                val value = pending.value.substitute(variableBudget) { name ->
                    if (name in customProperties) customProperties[name] else parent?.customProperty(name)
                }
                cache[pending] = value?.let {
                    validatedStyleDeclarations(pending.name, it.trim(), declaration.important, pending.presentation, substituted = true)
                        .associate { resolved -> resolved.property to resolved.value }
                }
            }
            return cache[pending]?.get(declaration.property) ?: "unset"
        }
        fun computed(property: String, rawValue: String, fontSize: String? = null): String? {
            val value = rawValue.trim()
            return when (cssWideKeyword(value)) {
                "inherit" -> parent?.get(property) ?: initialStyles[property]
                "initial" -> initialStyles[property]
                "unset", "revert" -> {
                    val ua = if (value.equals("revert", true)) uaDefaults?.get(property) else null
                    ua ?: (if (property in nonInheritedStyles) null else parent?.get(property)) ?: initialStyles[property]
                }
                else -> when (property) {
                    "color" -> if (value.equals("currentColor", true)) parent?.get(property) ?: "black" else value
                    "font-size" -> computeFontSize(value, parent, mediaViewport)
                    "font-weight" -> computeFontWeight(value, parent)
                    "line-height" -> when {
                        value.equals("normal", true) -> "normal"
                        value.toFloatOrNull() != null -> value
                        else -> {
                            val size = svgLength(fontSize ?: parent?.get("font-size"), 16f, 16f)
                            val remViewport = SvgViewport(
                                mediaViewport?.cssWidth ?: 0f,
                                mediaViewport?.cssHeight ?: 0f,
                                rootFontSize = parent?.rootFontSize ?: size,
                            )
                            if (value.endsWith(')')) svgMathLineHeight(value, size, remViewport)
                            else "${svgLength(value, size, fontSize = size, viewport = remViewport)}px"
                        }
                    }
                    "inline-size", "path-length", "letter-spacing", "word-spacing", "kerning", "stroke-width", "stroke-dashoffset", "text-indent" ->
                        computeFontRelativeLength(value, fontSize ?: parent?.get("font-size"), parent?.rootFontSize, mediaViewport)
                    "tab-size" -> if (cssNumericValue(value) != null) value else {
                        val computedLength = computeFontRelativeLength(value, fontSize ?: parent?.get("font-size"), parent?.rootFontSize, mediaViewport)
                        if (computedLength === value) value else "${computedLength}px"
                    }
                    "stroke-dasharray" -> fontRelativeDashLength.replace(value) { token ->
                        computeFontRelativeLength(token.value, fontSize ?: parent?.get("font-size"), parent?.rootFontSize, mediaViewport)
                    }
                    "display", "visibility", "overflow", "fill-rule", "clip-rule", "stroke-linecap", "stroke-linejoin",
                    "shape-rendering", "image-rendering", "text-rendering",
                    "font-style", "font-variant", "font-stretch", "font-kerning", "text-anchor", "text-decoration", "dominant-baseline",
                    "text-decoration-style", "alignment-baseline", "baseline-shift", "paint-order", "vector-effect", "mask-type", "direction", "unicode-bidi",
                    "line-break", "overflow-wrap", "word-break", "writing-mode", "text-orientation", "enable-background",
                    "text-overflow", "white-space-collapse", "text-wrap-mode", "line-increment", "text-align", "display-align",
                    "text-transform", "font-variant-caps" -> value.lowercase()
                    else -> value
                }
            }
        }
        val fontSize = cascade.winners["font-size"]?.let { winner ->
            cascade.resolve(winner, ::specified) { _, raw -> computed("font-size", raw) }
        }
        val values = HashMap<String, String?>()
        if (fontSize != null) values["font-size"] = fontSize
        var referenceOrigins: MutableMap<String, SvgReferenceOrigin>? = null
        for ((property, winner) in cascade.winners) {
            if (property == "font-size" || property.startsWith("--")) continue
            cascade.resolve(winner, ::specified) { resolved, raw ->
                val value = computed(property, raw, fontSize)
                values[property] = value
                if (value == null) return@resolve
                val iccColor = (property in colorProperties || property == "fill" || property == "stroke" || property == "viewport-fill") &&
                    svgIccSuffixStart(value) >= 0
                if (!iccColor && property != "color-profile" && !value.contains("url(", ignoreCase = true)) return@resolve
                val keyword = cssWideKeyword(raw.trim())
                val inherited = keyword == "inherit" || (keyword == "unset" || keyword == "revert") && property !in nonInheritedStyles ||
                    property == "color" && raw.equals("currentColor", ignoreCase = true)
                val origin = if (inherited) parent?.referenceOrigin(property) else {
                    val base = resolved.base
                    SvgReferenceOrigin(sourceDocument, if (base == null) xmlBase else base.xmlBase, base?.stylesheetUri)
                }
                if (origin != null) {
                    val origins = referenceOrigins ?: HashMap<String, SvgReferenceOrigin>().also { referenceOrigins = it }
                    origins[property] = origin
                }
            }
        }
        return SvgStyle(values, parent, language, customProperties, shadow, referenceOrigins.orEmpty(), darkMode)
    }

    private val filteredSiblingPositions = HashMap<Pseudo.FilteredPosition, MutableMap<SvgNode, Map<SvgNode, Int>>>()
    // Reuse positions across hosts with the same selector context and retain only one shadow result per parent.
    private val shadowFilteredSiblingPositions = HashMap<Pseudo.FilteredPosition, MutableMap<SvgNode, ShadowSiblingPositions>>()

    private fun matchesFilteredPosition(
        pseudo: Pseudo.FilteredPosition, node: SvgNode, parent: SvgNode?, shadow: SvgUseShadow?,
    ): Boolean {
        if (parent == null) return pseudo.formula.matches(1) && pseudo.selectors.any { matches(it, node, shadow) }
        val positions = if (shadow == null) {
            filteredSiblingPositions.getOrPut(pseudo, ::HashMap).getOrPut(parent) {
                filteredPositions(pseudo, parent, null)
            }
        } else {
            val byParent = shadowFilteredSiblingPositions.getOrPut(pseudo, ::HashMap)
            val cached = byParent[parent]
            if (cached != null && cached.shadow == shadow) cached.positions
            else filteredPositions(pseudo, parent, shadow).also { byParent[parent] = ShadowSiblingPositions(shadow, it) }
        }
        return pseudo.formula.matches(positions[node] ?: return false)
    }

    private fun filteredPositions(pseudo: Pseudo.FilteredPosition, parent: SvgNode, shadow: SvgUseShadow?): Map<SvgNode, Int> {
        val siblings = parent.children
        val indices = if (pseudo.fromEnd) siblings.indices.reversed() else siblings.indices
        val positions = HashMap<SvgNode, Int>()
        for (index in indices) {
            val sibling = siblings[index]
            if (sibling.name != "#text" && pseudo.selectors.any { matches(it, sibling, shadow) }) {
                positions[sibling] = positions.size + 1
            }
        }
        return positions
    }

    private fun matches(selector: Selector, node: SvgNode, shadow: SvgUseShadow?): Boolean {
        var part = selector.compounds.lastIndex
        if (!matches(selector.compounds[part], node, shadow)) return false
        if (part == 0) return true
        var current: SvgNode? = node
        while (part > 0) {
            val combinator = selector.combinators[part - 1]
            if (combinator == Combinator.Descendant || combinator == Combinator.Sibling) break
            current = related(requireNotNull(current), combinator, shadow) ?: return false
            if (!matches(selector.compounds[--part], current, shadow)) return false
        }
        if (part == 0) return true
        var candidates: Collection<SvgNode> = listOf(requireNotNull(current))
        while (part > 0) {
            val combinator = selector.combinators[part - 1]
            val compound = selector.compounds[--part]
            val next = matchingRelatives(candidates, combinator, shadow) {
                val matched = matches(compound, it, shadow)
                if (matched && part == 0) return true
                matched
            }
            if (next.isEmpty()) return false
            candidates = next
        }
        return false
    }

    private inline fun matchingRelatives(
        candidates: Collection<SvgNode>, combinator: Combinator, shadow: SvgUseShadow?,
        next: MutableSet<SvgNode> = LinkedHashSet(), accept: (SvgNode) -> Boolean,
    ): Set<SvgNode> {
        val repeated = combinator == Combinator.Descendant || combinator == Combinator.Sibling
        val visited = if (repeated && candidates.size > 1) HashSet<SvgNode>() else null
        for (candidate in candidates) {
            var relative = related(candidate, combinator, shadow)
            while (relative != null && (visited == null || visited.add(relative))) {
                if (accept(relative)) next.add(relative)
                relative = if (repeated) related(relative, combinator, shadow) else null
            }
        }
        return next
    }

    // Work backwards from the subjects once per scope, so a general sibling search does not
    // rescan the remaining siblings for every possible anchor. Keep only the latest use scope.
    private fun hasAnchors(pseudo: Pseudo.Has, shadow: SvgUseShadow?): Set<SvgNode> {
        if (pseudo.shadow == shadow) pseudo.anchors?.let { return it }
        val anchors = HashSet<SvgNode>()
        for (branch in pseudo.branches) {
            val selector = branch.selector
            val subject = selector.compounds.last()
            val subjects = ArrayList<SvgNode>()
            fun collect(parent: SvgNode) {
                for (child in parent.children) {
                    if (child.name == "#text") continue
                    if (matches(subject, child, shadow)) subjects.add(child)
                    if (child.children.isNotEmpty()) collect(child)
                }
            }
            collect(shadow?.root ?: root)
            var candidates: Collection<SvgNode> = subjects
            for (part in selector.combinators.indices.reversed()) {
                if (candidates.isEmpty()) break
                candidates = matchingRelatives(candidates, selector.combinators[part], shadow) {
                    matches(selector.compounds[part], it, shadow)
                }
            }
            matchingRelatives(candidates, branch.leading, shadow, anchors) { true }
        }
        pseudo.shadow = shadow
        pseudo.anchors = anchors
        return anchors
    }

    private fun selectorLinks(node: SvgNode, shadow: SvgUseShadow?): NodeLinks? =
        if (node === shadow?.root) null else links[node]

    private fun selectorParent(link: NodeLinks?, shadow: SvgUseShadow?): SvgNode? =
        link?.parent?.takeUnless { shadow?.childrenOnly == true && it === shadow.root }

    private fun related(node: SvgNode, combinator: Combinator, shadow: SvgUseShadow?): SvgNode? {
        val link = selectorLinks(node, shadow) ?: return null
        return when (combinator) {
            Combinator.Child, Combinator.Descendant -> selectorParent(link, shadow)
            Combinator.Adjacent, Combinator.Sibling -> link.previous
        }
    }

    private fun spendSelectorWork(amount: Int) {
        selectorWork -= amount
        require(selectorWork >= 0) { "SVG selector evaluation exceeds limits" }
    }

    private fun matches(compound: Compound, node: SvgNode, shadow: SvgUseShadow?): Boolean {
        spendSelectorWork(1)
        if (compound.tag != null && compound.tag != node.name) return false
        if (compound.namespace != null && compound.namespace != node.namespace) return false
        spendSelectorWork(compound.ids.size + compound.classes.size + compound.attributes.size + compound.pseudos.size)
        val nodeId = node["id"] ?: node["xml:id"]
        for (id in compound.ids) if (id != nodeId) return false
        for (className in compound.classes) {
            val classes = node["class"] ?: return false
            spendSelectorWork(classes.length)
            if (!cssContainsWord(classes, className)) return false
        }
        for (attribute in compound.attributes) if (!matches(attribute, node)) return false
        for (pseudo in compound.pseudos) {
            val link = selectorLinks(node, shadow)
            val matches = when (pseudo) {
                Pseudo.Root -> shadow == null && link == null
                Pseudo.Target -> shadow == null && node === target
                Pseudo.FirstChild -> link?.previous == null
                Pseudo.LastChild -> link?.last != false
                Pseudo.OnlyChild -> link == null || link.last && link.previous == null
                Pseudo.Empty -> node.children.isEmpty() && node.text.isEmpty()
                Pseudo.AnyLink -> node.name == "a" && (node["href"] != null || node["xlink:href"] != null)
                Pseudo.Scope -> link == null
                is Pseudo.Dir -> {
                    var ancestor: SvgNode? = node
                    var dir: String? = null
                    while (ancestor != null && dir == null) {
                        dir = (ancestor["dir"] ?: ancestor["direction"])?.trim()?.lowercase()?.takeIf { it == "ltr" || it == "rtl" }
                        ancestor = selectorParent(selectorLinks(ancestor, shadow), shadow)
                    }
                    (dir ?: "ltr") == pseudo.direction
                }
                is Pseudo.NthChild -> pseudo.matches(link?.position ?: 1)
                is Pseudo.SiblingPosition -> {
                    val siblings = link?.parent?.children
                    if (siblings != null) spendSelectorWork(siblings.size)
                    pseudo.matches(node, siblings)
                }
                is Pseudo.FilteredPosition -> matchesFilteredPosition(pseudo, node, link?.parent, shadow)
                is Pseudo.Language -> {
                    var ancestor: SvgNode? = node
                    var language: String? = null
                    while (ancestor != null && language == null) {
                        language = ancestor.declaredLanguage()
                        ancestor = selectorParent(selectorLinks(ancestor, shadow), shadow)
                    }
                    pseudo.matches((language ?: shadow?.hostLanguage).orEmpty())
                }
                is Pseudo.Has -> node in hasAnchors(pseudo, shadow)
                is Pseudo.Not -> pseudo.selectors.none { matches(it, node, shadow) }
                is Pseudo.Alternatives -> pseudo.selectors.any { matches(it, node, shadow) }
            }
            if (!matches) return false
        }
        return true
    }

    private fun matches(selector: AttributeSelector, node: SvgNode): Boolean {
        fun accepts(value: String): Boolean {
            if (selector.operator.isNotEmpty()) spendSelectorWork(value.length)
            return selector.matches(value)
        }
        val original = node.originalAttributes
        if (original == null) {
            if (!selector.namespace.isNullOrEmpty()) return false
            return node[selector.name]?.let(::accepts) == true
        }
        spendSelectorWork(original.size)
        return original.any { attribute ->
            attribute.name == selector.name && (selector.namespace == null || selector.namespace == attribute.namespace) &&
                accepts(attribute.value)
        }
    }
}

private fun SvgNode.declaredLanguage(): String? = get("xml:lang") ?: get("lang")

// Paint servers use the same shadow model as <use>, but clone only the template's children.
internal data class SvgUseShadow(val root: SvgNode, val hostLanguage: String?, val childrenOnly: Boolean = false)

internal fun SvgNode.hasPaintTemplateContent(): Boolean = !inTextSubtree && children.any {
    !it.isXhtml && it.name !in paintTemplateExcludedContent
}

private val paintTemplateExcludedContent = setOf("#text", "desc", "title", "metadata")

private class ShadowSiblingPositions(val shadow: SvgUseShadow, val positions: Map<SvgNode, Int>)
private data class NodeLinks(val parent: SvgNode, val previous: SvgNode?, val last: Boolean, val position: Int)
private class SvgStyleBase(val xmlBase: SvgXmlBase?, val stylesheetUri: String?)
private class CascadedValue(
    val declaration: Declaration, val specificity: Long, val order: Int, val base: SvgStyleBase?, val layer: Int, val priority: Long,
) {
    fun canBeOverridden(specificity: Long, order: Int): Boolean =
        specificity > this.specificity || specificity == this.specificity && order >= this.order
}

private data class Declaration(
    val property: String, val value: String, val important: Boolean = false, val pending: PendingStyleValue? = null,
) {
    val mayRevertLayer: Boolean = pending != null || cssWideKeyword(value) == "revert-layer"
}
private class PendingStyleValue(val name: String, val value: CssVariableValue, val presentation: Boolean)

private class StyleCascade(
    private val rollbackProperties: Set<String>,
    private val inlineRollback: Set<String> = emptySet(),
) {
    val winners = HashMap<String, CascadedValue>()
    private var alternatives: MutableMap<String, MutableMap<Long, CascadedValue>>? = null

    fun apply(declaration: Declaration, specificity: Long, order: Int, layer: Int, base: SvgStyleBase? = null) {
        val property = declaration.property
        val priority = when {
            !declaration.important -> layer.toLong()
            layer == INLINE_STYLE -> IMPORTANT_STYLE
            else -> IMPORTANT_STYLE - layer
        }
        val old = winners[property]
        if (old == null || old.priority == priority) {
            if (old == null || old.canBeOverridden(specificity, order)) {
                winners[property] = CascadedValue(declaration, specificity, order, base, layer, priority)
            }
            return
        }
        // A single candidate per importance and layer suffices when a property can roll back.
        val retain = property in rollbackProperties || property in inlineRollback || declaration.mayRevertLayer ||
            old.declaration.mayRevertLayer
        if (priority > old.priority) {
            winners[property] = CascadedValue(declaration, specificity, order, base, layer, priority)
            if (retain) alternatives(property)[old.priority] = old
        } else if (retain) {
            val candidates = alternatives(property)
            if (candidates[priority]?.canBeOverridden(specificity, order) != false) {
                candidates[priority] = CascadedValue(declaration, specificity, order, base, layer, priority)
            }
        }
    }

    private fun alternatives(property: String): MutableMap<Long, CascadedValue> {
        val map = alternatives ?: HashMap<String, MutableMap<Long, CascadedValue>>().also { alternatives = it }
        return map.getOrPut(property, ::HashMap)
    }

    fun rollback(winner: CascadedValue): CascadeRollback =
        CascadeRollback(winner, alternatives?.get(winner.declaration.property)?.values.orEmpty())

    inline fun <T> resolve(
        winner: CascadedValue, specified: (CascadedValue) -> String, found: (CascadedValue, String) -> T,
    ): T? {
        val raw = specified(winner)
        if (cssWideKeyword(raw) != "revert-layer") return found(winner, raw)
        val rollback = rollback(winner)
        while (true) {
            val candidate = rollback.next() ?: return null
            val value = specified(candidate)
            if (cssWideKeyword(value) != "revert-layer") return found(candidate, value)
        }
    }
}

private class CascadeRollback(winner: CascadedValue, alternatives: Collection<CascadedValue>) {
    private val candidates = alternatives.sortedByDescending(CascadedValue::priority)
    private var index = 0
    private var beforeLayer = winner.layer
    private var normalOnly = winner.layer != INLINE_STYLE

    fun next(): CascadedValue? {
        while (index < candidates.size) {
            val candidate = candidates[index++]
            // An important rollback skips the interval down to its normal layer. Inline can expose stylesheet importance.
            if (candidate.layer >= beforeLayer || normalOnly && candidate.declaration.important) continue
            beforeLayer = candidate.layer
            normalOnly = true
            return candidate
        }
        return null
    }
}

private val cssFontSettingProperties = setOf(
    "font-variant-ligatures", "font-variant-numeric", "font-variant-position", "font-variant-east-asian",
    "font-feature-settings", "font-variation-settings",
)
private val firstLetterProperties = setOf(
    "font-family", "font-size", "font-size-adjust", "font-style", "font-variant", "font-weight", "font-stretch", "font-kerning",
    "color", "fill", "fill-opacity", "fill-rule", "stroke", "stroke-opacity", "stroke-width", "stroke-linecap",
    "stroke-linejoin", "stroke-miterlimit", "stroke-dasharray", "stroke-dashoffset", "paint-order", "opacity",
    "letter-spacing", "word-spacing", "kerning", "text-decoration", "text-decoration-style", "text-decoration-color",
    "line-height", "alignment-baseline", "baseline-shift",
) + cssFontSettingProperties
private enum class SheetPreamble { Start, Imports, Namespaces, Body }
private val preambleEndingRules = setOf("media", "supports", "font-face", "color-profile")
private data class StyleRule(
    val selector: Selector, val declarations: List<Declaration>, val order: Int, val base: SvgStyleBase?, val layer: CssLayer?,
) {
    val layerOrder: Int get() = layer?.order ?: UNLAYERED_STYLE
}
private data class Selector(val compounds: List<Compound>, val combinators: List<Combinator>, val specificity: Long)
private enum class Combinator { Descendant, Child, Adjacent, Sibling }
private class RelativeSelector(val leading: Combinator, val selector: Selector)

private data class Compound(
    val tag: String?,
    val namespace: String?,
    val hasTypeSelector: Boolean,
    val ids: List<String>,
    val classes: List<String>,
    val attributes: List<AttributeSelector>,
    val pseudos: List<Pseudo>,
    val firstLetter: Boolean,
)

private sealed interface Pseudo {
    data object Root : Pseudo
    data object Target : Pseudo
    data object FirstChild : Pseudo
    data object LastChild : Pseudo
    data object OnlyChild : Pseudo
    data object Empty : Pseudo
    data object AnyLink : Pseudo
    data object Scope : Pseudo
    data class Dir(val direction: String) : Pseudo

    data class Language(val ranges: List<List<String>>) : Pseudo {
        fun matches(language: String): Boolean {
            if (language.isEmpty()) return ranges.any { it.isEmpty() }
            if (!cssLanguageTag.matches(language)) return false
            val subtags = language.lowercase().split('-')
            return ranges.any { range ->
                if (range.isEmpty() || (range[0] != "*" && range[0] != subtags[0])) return@any false
                var index = 1
                for (part in 1 until range.size) {
                    val subtag = range[part]
                    if (subtag == "*") continue
                    while (index < subtags.size && subtags[index] != subtag) {
                        if (subtags[index].length == 1) return@any false
                        index++
                    }
                    if (index == subtags.size) return@any false
                    index++
                }
                true
            }
        }
    }

    data class NthChild(val step: Int, val offset: Int) : Pseudo {
        fun matches(position: Int): Boolean {
            if (step == 0) return position == offset
            val delta = position.toLong() - offset
            val nonNegativeIndex = if (step > 0) delta >= 0 else delta <= 0
            return nonNegativeIndex && delta % step == 0L
        }
    }

    data class SiblingPosition(val formula: NthChild, val byType: Boolean, val fromEnd: Boolean, val only: Boolean = false) : Pseudo {
        fun matches(node: SvgNode, siblings: List<SvgNode>?): Boolean {
            if (siblings == null) return formula.matches(1)
            var position = 0
            val indices = if (fromEnd) siblings.indices.reversed() else siblings.indices
            for (index in indices) {
                val sibling = siblings[index]
                if (sibling.name == "#text" || byType && (sibling.name != node.name || sibling.namespace != node.namespace)) continue
                position++
                if (only && sibling !== node) return false
                if (!only && sibling === node) return formula.matches(position)
            }
            return only && formula.matches(position)
        }
    }

    class FilteredPosition(val formula: NthChild, val fromEnd: Boolean, val selectors: List<Selector>) : Pseudo

    class Has(val branches: List<RelativeSelector>) : Pseudo {
        var shadow: SvgUseShadow? = null
        var anchors: Set<SvgNode>? = null
    }

    data class Not(val selectors: List<Selector>) : Pseudo
    data class Alternatives(val selectors: List<Selector>, val specificity: Long) : Pseudo
}

private data class AttributeSelector(
    val name: String, val namespace: String?, val operator: String, val value: String, val ignoreCase: Boolean,
) {
    fun matches(actual: String): Boolean = when (operator) {
        "" -> true
        "=" -> actual.equals(value, ignoreCase)
        "~=" -> cssContainsWord(actual, value, ignoreCase)
        "|=" -> actual.equals(value, ignoreCase) ||
            (actual.startsWith(value, ignoreCase) && actual.getOrNull(value.length) == '-')
        "^=" -> value.isNotEmpty() && actual.startsWith(value, ignoreCase)
        "$=" -> value.isNotEmpty() && actual.endsWith(value, ignoreCase)
        "*=" -> value.isNotEmpty() && actual.contains(value, ignoreCase)
        else -> false
    }
}

private const val UA_STYLE = 0
private const val PRESENTATION_STYLE = 1
private const val FIRST_CSS_LAYER = 2
private const val UNLAYERED_STYLE = Int.MAX_VALUE - 1
private const val INLINE_STYLE = Int.MAX_VALUE
private const val IMPORTANT_STYLE = 2L * Int.MAX_VALUE
private const val MAX_SELECTOR_NESTING = 48
private val markerProperties = listOf("marker-start", "marker-mid", "marker-end")
private val verticalAlignProperties = listOf("alignment-baseline", "baseline-shift", "vertical-align")
private val whiteSpaceProperties = listOf("white-space-collapse", "text-wrap-mode")
private val maskProperties = listOf(
    "mask-image", "mask-mode", "mask-composite", "mask-position", "mask-size", "mask-repeat", "mask-origin", "mask-clip",
)
private val maskShorthandProperties = maskProperties + maskBorderDefaults.keys
private val presentationShorthands = listOf("font", "white-space", "vertical-align", "pathLength", "mask")
private val clippedViewportElements = setOf("svg", "symbol", "image", "marker", "pattern", "foreignObject")
private val nthChildFormula = Regex("""([+-]?[0-9]*)n(?:[ \t\r\n\f]*([+-])[ \t\r\n\f]*([0-9]+))?""")
private val cssInteger = Regex("[+-]?[0-9]+")
private const val MAX_NESTED_SELECTOR_LENGTH = 4096
private val cssOnlyTransformProperties = setOf("translate", "rotate", "scale")
private val fontRelativeDashLength = Regex("""(?<![^\s,])[^\s,]+(?:em|ex|ch|cap|ic|lh|rlh|rem|rex|rch|rcap|ric)(?![^\s,])""", RegexOption.IGNORE_CASE)
private val importantSuffix = Regex("![ \\t\\r\\n\\u000c]*important\\s*$", RegexOption.IGNORE_CASE)
private val cssWhitespace = Regex("[ \\t\\r\\n\\u000c]+")
private val cssNumber = Regex("[+-]?(?:[0-9]*\\.[0-9]+|[0-9]+)(?:[eE][+-]?[0-9]+)?")

private fun Char.cssSpace() = this == ' ' || this == '\t' || this == '\r' || this == '\n' || this == '\u000c'
private fun Char.cssName() = this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9' || this == '-' || this == '_' || code >= 128

private fun cssContainsWord(text: String, word: String, ignoreCase: Boolean = false): Boolean {
    if (word.isEmpty() || word.any(Char::cssSpace)) return false
    var start = text.indexOf(word, ignoreCase = ignoreCase)
    while (start >= 0) {
        val end = start + word.length
        if ((start == 0 || text[start - 1].cssSpace()) && (end == text.length || text[end].cssSpace())) return true
        start = text.indexOf(word, start + 1, ignoreCase)
    }
    return false
}

private fun supportsCssFeature(function: String?, value: String, namespaces: Map<String, String>): Boolean {
    if (function == "selector") {
        val selector = CssCursor(value)
        return parseSelector(selector, SelectorContext(strict = true, namespaces = namespaces)) != null && selector.ended
    }
    if (function != null) return false
    val cursor = CssCursor(value)
    cursor.until(";")
    if (!cursor.ended) return false
    val declarations = parseDeclarations(value)
    return declarations.isNotEmpty() && declarations.all { declaration ->
        val property = declaration.property
        val raw = declaration.value
        when {
            declaration.pending != null || property.startsWith("--") || cssWideKeyword(raw) != null -> true
            property == "display" -> raw.lowercase() in supportedDisplayValues
            property == "paint-order" -> svgPaintOrder(raw) != null
            property == "vector-effect" -> raw.equals("none", true) || raw.equals("non-scaling-stroke", true)
            else -> validStyleValue(property, raw, substituted = true)
        }
    }
}

private val supportedDisplayValues = setOf(
    "inline", "inline-block", "block", "flow-root", "flex", "inline-flex", "grid", "inline-grid", "contents", "none",
)
private val xhtmlDefaultDeclarations by lazy { xhtmlDefaults.mapValues { (_, css) -> parseDeclarations(css) } }
private val xhtmlSizeHints = listOf("width", "height")
private val xhtmlWidthHint = listOf("width")
private val xhtmlHeightHint = listOf("height")

private fun withoutCssComments(css: String, separateTokens: Boolean = false): String {
    if (!css.contains("/*")) return css
    return buildString(css.length) {
        var quote: Char? = null
        var index = 0
        while (index < css.length) {
            val char = css[index++]
            if (char == '\\' && index < css.length) {
                append(char)
                append(css[index++])
                continue
            }
            if (quote == null && char == '/' && css.getOrNull(index) == '*') {
                val end = css.indexOf("*/", index + 1)
                if (end < 0) break
                if (separateTokens) {
                    val left = lastOrNull()
                    val right = css.getOrNull(end + 2)
                    if (left != null && right != null) append(cssTokenSeparator(left, right))
                }
                index = end + 2
                continue
            }
            if (char == quote) quote = null
            else if (quote == null && (char == '\'' || char == '"')) quote = char
            append(char)
        }
    }
}

internal class CssCursor(private val source: String) {
    private var index = 0
    val position: Int get() = index
    val ended: Boolean get() = index == source.length
    fun peek(offset: Int = 0): Char? = source.getOrNull(index + offset)
    fun take(): Char? = peek()?.also { index++ }
    fun skipSpace(): Boolean {
        val start = index
        while (peek()?.cssSpace() == true) index++
        return index > start
    }

    fun skipComments() {
        while (peek() == '/' && peek(1) == '*') {
            val end = source.indexOf("*/", index + 2)
            index = if (end < 0) source.length else end + 2
        }
    }

    fun skipSpaceAndComments(): Boolean {
        var hadSpace = skipSpace()
        while (peek() == '/' && peek(1) == '*') {
            skipComments()
            hadSpace = skipSpace() || hadSpace
        }
        return hadSpace
    }

    fun takeLiteral(literal: String): Boolean {
        if (!source.startsWith(literal, index)) return false
        index += literal.length
        return true
    }

    fun ident(): String? {
        val offset = if (peek() == '-') 1 else 0
        val start = peek(offset) ?: return null
        if (start != '\\' && (!start.cssName() || start in '0'..'9' || start == '-' && offset == 0)) return null
        return name()
    }

    fun takeIdent(expected: String, followedByParen: Boolean = false): Boolean {
        val start = index
        if (ident().equals(expected, ignoreCase = true) && (!followedByParen || peek() == '(')) return true
        index = start
        return false
    }

    fun until(delimiters: String): String {
        val start = index
        var quote: Char? = null
        var brackets = 0
        var parentheses = 0
        var braces = 0
        while (!ended) {
            val char = source[index]
            if (quote == null && brackets == 0 && parentheses == 0 && braces == 0 && char in delimiters) break
            index++
            if (quote == null && char == '/' && peek() == '*') {
                val end = source.indexOf("*/", index + 1)
                index = if (end < 0) source.length else end + 2
                continue
            }
            if (char == '\\') {
                if (!ended) index++
                continue
            }
            if (quote != null) {
                if (char == quote) quote = null
                continue
            }
            when (char) {
                '\'', '"' -> quote = char
                '[' -> brackets++
                ']' -> if (brackets > 0) brackets--
                '(' -> parentheses++
                ')' -> if (parentheses > 0) parentheses--
                '{' -> braces++
                '}' -> if (braces > 0) braces--
            }
        }
        return source.substring(start, index)
    }

    private fun appendEscape(output: StringBuilder): Boolean {
        val first = peek() ?: return false
        if (first == '\n' || first == '\r' || first == '\u000c') return false
        var codePoint = 0
        var digits = 0
        while (digits < 6) {
            val digit = peek()?.digitToIntOrNull(16) ?: break
            codePoint = codePoint * 16 + digit
            index++
            digits++
        }
        if (digits == 0) {
            output.append(first)
            index++
        } else {
            if (peek()?.cssSpace() == true) {
                if (take() == '\r' && peek() == '\n') index++
            }
            when (codePoint) {
                0, in 0xd800..0xdfff, !in 0..0x10ffff -> output.append('\ufffd')
                in 1..0xffff -> output.append(codePoint.toChar())
                else -> {
                    val supplementary = codePoint - 0x10000
                    output.append((0xd800 + (supplementary shr 10)).toChar())
                    output.append((0xdc00 + (supplementary and 0x3ff)).toChar())
                }
            }
        }
        return true
    }

    fun name(): String? {
        val start = index
        while (peek()?.cssName() == true) index++
        if (peek() != '\\') return source.substring(start, index).ifEmpty { null }
        val output = StringBuilder(source.substring(start, index))
        while (!ended) {
            val char = source[index]
            when {
                char.cssName() -> {
                    output.append(char)
                    index++
                }
                char == '\\' -> {
                    index++
                    if (!appendEscape(output)) return null
                }
                else -> break
            }
        }
        return output.toString().ifEmpty { null }
    }

    fun string(quote: Char): String? {
        val output = StringBuilder()
        while (!ended) {
            when (val char = take()) {
                quote -> return output.toString()
                '\\' -> {
                    when (peek()) {
                        '\n', '\u000c' -> take()
                        '\r' -> {
                            take()
                            if (peek() == '\n') take()
                        }
                        else -> if (!appendEscape(output)) return null
                    }
                }
                '\n', '\r', '\u000c', null -> return null
                else -> output.append(char)
            }
        }
        return null
    }

    fun url(): String? {
        skipSpace()
        val first = peek()
        val value = if (first == '\'' || first == '"') {
            take()
            string(first)
        } else {
            unquotedUrl()
        } ?: return null
        skipSpace()
        return value.takeIf { take() == ')' }
    }

    private fun unquotedUrl(): String? = buildString {
        while (true) {
            val char = peek() ?: return null
            if (char == ')' || char.cssSpace()) break
            take()
            when (char) {
                '\'', '"', '(', in '\u0000'..'\u001f', '\u007f' -> return null
                '\\' -> if (!appendEscape(this)) return null
                else -> append(char)
            }
        }
    }
}

private data class SelectorContext(
    val nesting: Int = 0,
    val inHas: Boolean = false,
    val strict: Boolean = false,
    val namespaces: Map<String, String> = emptyMap(),
    val ignoreSubjectDefault: Boolean = false,
) {
    fun nested(inHas: Boolean = this.inHas, ignoreSubjectDefault: Boolean = false) =
        copy(nesting = nesting + 1, inHas = inHas, ignoreSubjectDefault = ignoreSubjectDefault)
}

private fun explicitCombinator(cursor: CssCursor): Combinator? {
    val combinator = when (cursor.peek()) {
        '>' -> Combinator.Child
        '+' -> Combinator.Adjacent
        '~' -> Combinator.Sibling
        else -> return null
    }
    cursor.take()
    cursor.skipSpaceAndComments()
    return combinator
}

private fun parseSelector(cursor: CssCursor, context: SelectorContext): Selector? {
    val compounds = ArrayList<Compound>()
    val combinators = ArrayList<Combinator>()
    var specificity = 0L
    do {
        val compound = parseCompound(cursor, context) ?: return null
        val qualifiers = compound.classes.size + compound.attributes.size
        specificity += (compound.ids.size.toLong() shl 40) + (qualifiers.toLong() shl 20)
        for (pseudo in compound.pseudos) {
            specificity += when (pseudo) {
                is Pseudo.Has -> pseudo.branches.maxOf { it.selector.specificity }
                is Pseudo.Not -> pseudo.selectors.maxOf { it.specificity }
                is Pseudo.Alternatives -> pseudo.specificity
                is Pseudo.FilteredPosition -> (1L shl 20) + pseudo.selectors.maxOf { it.specificity }
                else -> 1L shl 20
            }
        }
        if (compound.tag != null) specificity++
        if (compound.firstLetter) specificity++
        val hadSpace = cursor.skipSpaceAndComments()
        val next = cursor.peek()
        val last = next == null || next == ',' || next == ')'
        val defaultNamespace = context.namespaces[""]
        compounds.add(if (!compound.hasTypeSelector && defaultNamespace != null && !(last && context.ignoreSubjectDefault)) {
            compound.copy(namespace = defaultNamespace)
        } else compound)
        if (last) break
        if (compound.firstLetter) return null
        val combinator = explicitCombinator(cursor) ?: if (hadSpace) Combinator.Descendant else return null
        combinators.add(combinator)
    } while (!cursor.ended)
    if (combinators.size != compounds.lastIndex) return null
    return Selector(compounds, combinators, specificity)
}

private fun parseCompound(cursor: CssCursor, context: SelectorContext): Compound? {
    val wildcard = cursor.peek() == '*'
    val start = cursor.position
    val first = if (wildcard) {
        cursor.take()
        null
    } else cursor.ident()
    if (!wildcard && first == null && cursor.position != start) return null
    cursor.skipComments()
    var tag = first
    var namespace = context.namespaces[""]
    var hasTypeSelector = wildcard || first != null
    if (cursor.peek() == '|') {
        cursor.take()
        namespace = when {
            wildcard -> null
            first == null -> ""
            else -> context.namespaces[first] ?: return null
        }
        cursor.skipComments()
        tag = if (cursor.peek() == '*') {
            cursor.take()
            null
        } else cursor.ident() ?: return null
        hasTypeSelector = true
    }
    val ids = ArrayList<String>()
    val classes = ArrayList<String>()
    val attributes = ArrayList<AttributeSelector>()
    val pseudos = ArrayList<Pseudo>()
    var firstLetter = false
    while (!cursor.ended) {
        cursor.skipComments()
        when (cursor.peek()) {
            '#' -> {
                cursor.take()
                ids.add(cursor.name() ?: return null)
            }
            '.' -> {
                cursor.take()
                cursor.skipComments()
                classes.add(cursor.ident() ?: return null)
            }
            '[' -> {
                cursor.take()
                attributes.add(parseAttributeSelector(cursor, context.namespaces) ?: return null)
            }
            ':' -> {
                cursor.take()
                cursor.skipComments()
                val pseudoElement = cursor.peek() == ':'
                if (pseudoElement) {
                    cursor.take()
                    cursor.skipComments()
                }
                val name = cursor.ident()?.lowercase() ?: return null
                if (name == "first-letter") {
                    if (context.nesting != 0) return null
                    firstLetter = true
                    break
                }
                if (pseudoElement) return null
                pseudos.add(parsePseudo(cursor, context, name) ?: return null)
            }
            else -> break
        }
    }
    if (!hasTypeSelector && ids.isEmpty() && classes.isEmpty() && attributes.isEmpty() && pseudos.isEmpty() && !firstLetter) return null
    return Compound(tag, namespace.takeIf { hasTypeSelector }, hasTypeSelector, ids, classes, attributes, pseudos, firstLetter)
}

private fun parsePseudo(cursor: CssCursor, context: SelectorContext, name: String): Pseudo? {
    val nesting = context.nesting
    return when (name) {
        "root" -> Pseudo.Root
        "target" -> Pseudo.Target
        "first-child" -> Pseudo.FirstChild
        "last-child" -> Pseudo.LastChild
        "only-child" -> Pseudo.OnlyChild
        "first-of-type" -> Pseudo.SiblingPosition(Pseudo.NthChild(0, 1), byType = true, fromEnd = false)
        "last-of-type" -> Pseudo.SiblingPosition(Pseudo.NthChild(0, 1), byType = true, fromEnd = true)
        "only-of-type" -> Pseudo.SiblingPosition(Pseudo.NthChild(0, 1), byType = true, fromEnd = false, only = true)
        "empty" -> Pseudo.Empty
        "any-link", "link" -> Pseudo.AnyLink
        "scope" -> Pseudo.Scope
        "dir" -> {
            if (cursor.take() != '(') return null
            cursor.skipSpaceAndComments()
            val dir = cursor.ident()?.lowercase() ?: return null
            cursor.skipSpaceAndComments()
            if (cursor.take() != ')' || (dir != "ltr" && dir != "rtl")) return null
            Pseudo.Dir(dir)
        }
        "lang" -> parseLanguagePseudo(cursor)
        "is", "where" -> parseAlternatives(cursor, context, zeroSpecificity = name == "where")
        "has" -> {
            if (context.inHas || nesting >= MAX_SELECTOR_NESTING || cursor.take() != '(') return null
            val branches = ArrayList<RelativeSelector>()
            val relative = context.nested(inHas = true)
            while (true) {
                cursor.skipSpaceAndComments()
                val leading = explicitCombinator(cursor) ?: Combinator.Descendant
                branches.add(RelativeSelector(leading, parseSelector(cursor, relative) ?: return null))
                when (cursor.take()) {
                    ')' -> break
                    ',' -> Unit
                    else -> return null
                }
            }
            Pseudo.Has(branches)
        }
        "nth-child", "nth-last-child", "nth-of-type", "nth-last-of-type" -> {
            if (cursor.take() != '(') return null
            val formula = cursor.until(")")
            if (cursor.take() != ')') return null
            val of = nthChildOf.find(formula)
            val position = parseNthChild(formula.substring(0, of?.range?.first ?: formula.length).trim(Char::cssSpace).lowercase())
                ?: return null
            val fromEnd = name.startsWith("nth-last-")
            if (of != null) {
                if (name.endsWith("of-type") || nesting >= MAX_SELECTOR_NESTING) return null
                val filter = CssCursor(formula.substring(of.range.last + 1))
                val selectors = parseSelectorList(filter, context.nested()) ?: return null
                if (!filter.ended) return null
                Pseudo.FilteredPosition(position, fromEnd, selectors)
            } else if (name == "nth-child") position else Pseudo.SiblingPosition(position, name.endsWith("of-type"), fromEnd)
        }
        "not" -> {
            if (nesting >= MAX_SELECTOR_NESTING || cursor.take() != '(') return null
            val selectors = parseSelectorList(cursor, context.nested(ignoreSubjectDefault = true)) ?: return null
            if (cursor.take() != ')') return null
            Pseudo.Not(selectors)
        }
        else -> null
    }
}

private val nthChildOf = Regex("[ \\t\\r\\n\\f]+[oO][fF][ \\t\\r\\n\\f]+")

private fun parseAlternatives(cursor: CssCursor, context: SelectorContext, zeroSpecificity: Boolean): Pseudo.Alternatives? {
    if (context.nesting >= MAX_SELECTOR_NESTING || cursor.take() != '(') return null
    val selectors = ArrayList<Selector>()
    val nested = context.nested(ignoreSubjectDefault = true)
    while (true) {
        val branch = CssCursor(cursor.until(",)"))
        branch.skipSpaceAndComments()
        val selector = parseSelector(branch, nested)
        if (selector != null && branch.ended) selectors.add(selector)
        else if (context.strict) return null
        when (cursor.take()) {
            ')' -> return Pseudo.Alternatives(selectors, if (zeroSpecificity) 0 else selectors.maxOfOrNull { it.specificity } ?: 0)
            ',' -> Unit
            else -> return null
        }
    }
}

private val cssLanguageTag = Regex("[A-Za-z]{1,8}(?:-[A-Za-z0-9]{1,8})*")
private val cssLanguageRange = Regex("(?:[A-Za-z]{1,8}|\\*)(?:-(?:[A-Za-z0-9]{1,8}|\\*))*")

private fun parseLanguagePseudo(cursor: CssCursor): Pseudo.Language? {
    if (cursor.take() != '(') return null
    val ranges = ArrayList<List<String>>()
    do {
        cursor.skipSpaceAndComments()
        val quote = cursor.peek()
        val value = if (quote == '\'' || quote == '"') {
            cursor.take()
            cursor.string(quote)
        } else cursor.name()
        val range = value ?: return null
        if (range.isEmpty()) ranges.add(emptyList())
        else if (cssLanguageRange.matches(range)) ranges.add(range.lowercase().split('-'))
        cursor.skipSpaceAndComments()
        when (cursor.take()) {
            ')' -> return Pseudo.Language(ranges)
            ',' -> Unit
            else -> return null
        }
    } while (true)
}

private fun parseNthChild(value: String): Pseudo.NthChild? {
    when (value) {
        "odd" -> return Pseudo.NthChild(2, 1)
        "even" -> return Pseudo.NthChild(2, 0)
    }
    if (cssInteger.matches(value)) return Pseudo.NthChild(0, value.toIntOrNull() ?: return null)
    val formula = nthChildFormula.matchEntire(value) ?: return null
    val step = when (val coefficient = formula.groupValues[1]) {
        "", "+" -> 1
        "-" -> -1
        else -> coefficient.toIntOrNull() ?: return null
    }
    val offset = if (formula.groups[2] == null) 0 else {
        (formula.groupValues[2] + formula.groupValues[3]).toIntOrNull() ?: return null
    }
    return Pseudo.NthChild(step, offset)
}

private fun parseAttributeSelector(cursor: CssCursor, namespaces: Map<String, String>): AttributeSelector? {
    cursor.skipSpaceAndComments()
    val wildcard = cursor.peek() == '*'
    val first = if (wildcard) {
        cursor.take()
        null
    } else cursor.ident()
    cursor.skipComments()
    val namespace: String?
    val name: String
    if (cursor.peek() == '|' && cursor.peek(1) != '=') {
        cursor.take()
        namespace = when {
            wildcard -> null
            first == null -> ""
            else -> namespaces[first] ?: return null
        }
        cursor.skipComments()
        name = cursor.ident() ?: return null
    } else {
        namespace = ""
        name = first ?: return null
    }
    cursor.skipSpaceAndComments()
    val operator = when (val char = cursor.take()) {
        ']' -> return AttributeSelector(name, namespace, "", "", false)
        '=' -> "="
        '~', '|', '^', '$', '*' -> if (cursor.take() == '=') "$char=" else return null
        else -> return null
    }
    cursor.skipSpaceAndComments()
    val value = when (cursor.peek()) {
        '\'', '"' -> cursor.take()?.let(cursor::string)
        else -> cursor.ident()
    } ?: return null
    cursor.skipSpaceAndComments()
    val ignoreCase = if (cursor.peek() != ']') {
        when (cursor.take()?.lowercaseChar()) {
            'i' -> true
            's' -> false
            else -> return null
        }
    } else {
        false
    }
    cursor.skipSpaceAndComments()
    if (cursor.take() != ']') return null
    return AttributeSelector(name, namespace, operator, value, ignoreCase)
}

private fun parseSelectorList(cursor: CssCursor, context: SelectorContext): List<Selector>? {
    val selectors = ArrayList<Selector>()
    while (true) {
        cursor.skipSpaceAndComments()
        selectors.add(parseSelector(cursor, context) ?: return null)
        if (cursor.peek() != ',') return selectors
        cursor.take()
    }
}

private fun parseDeclarations(source: String, charge: (Int) -> Unit = {}): List<Declaration> {
    val cursor = CssCursor(source)
    var normal: LinkedHashMap<String, Declaration>? = null
    var importantMap: LinkedHashMap<String, Declaration>? = null
    while (!cursor.ended) {
        val property = CssCursor(withoutCssComments(cursor.until(":;"), separateTokens = true).trim())
        if (cursor.take() != ':') continue
        val rawValue = withoutCssComments(cursor.until(";"), separateTokens = true).trim()
        cursor.take()
        val name = property.name()?.takeIf { property.ended } ?: continue
        val important = if ('!' in rawValue) {
            importantSuffix.find(rawValue)?.takeUnless { suffix ->
                var index = suffix.range.first
                while (index > 0 && rawValue[index - 1] == '\\') index--
                (suffix.range.first - index) % 2 != 0
            }
        } else null
        val value = if (important != null) rawValue.substring(0, important.range.first).trimEnd() else rawValue
        val expanded = styleDeclarations(if (name.startsWith("--")) name else name.lowercase(), value, important != null)
        if (expanded.isEmpty()) continue
        charge(expanded.size)
        val target = if (important != null) {
            importantMap ?: LinkedHashMap<String, Declaration>().also { importantMap = it }
        } else {
            normal ?: LinkedHashMap<String, Declaration>().also { normal = it }
        }
        for (declaration in expanded) target[declaration.property] = declaration
    }
    val normalCount = normal?.size ?: 0
    val importantCount = importantMap?.size ?: 0
    if (normalCount == 0 && importantCount == 0) return emptyList()
    val declarations = ArrayList<Declaration>(normalCount + importantCount)
    normal?.values?.let(declarations::addAll)
    importantMap?.values?.let(declarations::addAll)
    return declarations
}

private fun styleDeclarations(
    name: String, rawValue: String, important: Boolean = false, presentation: Boolean = false,
): List<Declaration> {
    val custom = name.startsWith("--")
    val destinations = when (name) {
        "all" -> if (presentation) return emptyList() else allStyleProperties
        "marker" -> markerProperties
        "mask" -> maskShorthandProperties
        "mask-border" -> maskBorderDefaults.keys
        "font" -> fontShorthandProperties
        "font-width" -> if (presentation) return emptyList() else listOf("font-stretch")
        "font-variant" -> fontVariantProperties
        "white-space" -> whiteSpaceProperties
        "vertical-align" -> verticalAlignProperties
        "word-wrap" -> listOf("overflow-wrap")
        "text-decoration" -> decorationProperties
        "text-decoration-line" -> listOf("text-decoration")
        "pathLength" -> listOf("path-length")
        in xhtmlShorthands -> xhtmlShorthands.getValue(name)
        else -> {
            if (custom && name.length == 2 || !custom && (name !in initialStyles || name == "xml:space" && !presentation)) {
                return emptyList()
            }
            listOf(name)
        }
    }
    val value = if (presentation && name != "xml:space") withoutCssComments(rawValue, separateTokens = true).trim() else rawValue
    if (custom || name != "xml:space" && (value.contains("var(", ignoreCase = true) || '\\' in value)) {
        val parsed = CssVariableValue.parse(value) ?: return emptyList()
        if (parsed.hasReferences) {
            val pending = PendingStyleValue(name, parsed, presentation)
            return destinations.map { Declaration(it, value, important, pending) }
        }
    }
    return if (custom) listOf(Declaration(name, value, important))
    else validatedStyleDeclarations(name, value, important, presentation)
}

private fun validatedStyleDeclarations(
    name: String, rawValue: String, important: Boolean, presentation: Boolean, substituted: Boolean = false,
): List<Declaration> {
    val wide = cssWideKeyword(rawValue)
    val value = wide ?: rawValue
    when (name) {
        "all" -> return if (wide == null) emptyList() else allStyleProperties.map { Declaration(it, wide, important) }
        "marker" -> return if (validStyleValue("marker-start", value)) markerProperties.map { Declaration(it, value, important) }
        else emptyList()
        "mask" -> {
            cssWideKeyword(value)?.let { keyword -> return maskShorthandProperties.map { Declaration(it, keyword, important) } }
            val layers = svgMaskShorthand(value) ?: return emptyList()
            return maskProperties.map { property ->
                val initial = requireNotNull(initialStyles[property])
                Declaration(property, layers.joinToString(", ") { it[property] ?: initial }, important)
            } + maskBorderDefaults.map { (property, initial) -> Declaration(property, initial, important) }
        }
        "mask-border" -> {
            cssWideKeyword(value)?.let { keyword -> return maskBorderDefaults.keys.map { Declaration(it, keyword, important) } }
            val border = svgMaskBorderShorthand(value) ?: return emptyList()
            return maskBorderDefaults.map { (property, initial) -> Declaration(property, border[property] ?: initial, important) }
        }
        "font" -> return fontDeclarations(value, important).orEmpty()
        "font-variant" -> return fontVariantDeclarations(value, important)
        in xhtmlShorthands -> {
            val components = cssWideKeyword(value)?.let { keyword -> xhtmlShorthands.getValue(name).map { it to keyword } }
                ?: expandXhtmlShorthand(name, value) ?: return emptyList()
            return components.map { (property, component) -> Declaration(property, component, important) }
        }
        "white-space" -> return whiteSpaceDeclarations(value, important).orEmpty()
        "vertical-align" -> return verticalAlignDeclarations(value, important).orEmpty()
        "pathLength" -> return if (value.toDoubleOrNull()?.let { it.isFinite() && it >= 0.0 } == true) {
            listOf(Declaration("path-length", value, important))
        } else emptyList()
        "text-decoration" -> return textDecorationDeclarations(value, important).orEmpty()
        "text-decoration-line" -> {
            val lines = cssWideKeyword(value) ?: value.lowercase().split(cssWhitespace)
                .takeIf(::validDecorationLines)?.joinToString(" ") ?: return emptyList()
            return listOf(Declaration("text-decoration", lines, important))
        }
    }
    val property = when (name) {
        "word-wrap" -> "overflow-wrap"
        "font-width" -> "font-stretch"
        else -> name
    }
    if (!validStyleValue(property, value, substituted, presentation)) return emptyList()
    val converted = if (property == "d" && wide == null && (!presentation || substituted)) cssPath(value) ?: return emptyList() else value
    return listOf(Declaration(property, converted, important))
}

private fun computeCustomProperties(cascade: StyleCascade, parent: SvgStyle?, budget: CssVariableBudget): Map<String, String?> {
    var variables: MutableMap<String, CssCustomProperty>? = null
    for ((name, winner) in cascade.winners) {
        if (!name.startsWith("--")) continue
        val local = variables ?: HashMap<String, CssCustomProperty>().also { variables = it }
        val declaration = winner.declaration
        val revertLayer = if (declaration.mayRevertLayer) customPropertyRollback(cascade, winner) else null
        local[name] = CssCustomProperty(name, declaration.value, declaration.pending?.value, revertLayer)
    }
    val local = variables ?: return emptyMap()
    return resolveCssCustomProperties(local, budget) { parent?.customProperty(it) }
}

private fun customPropertyRollback(cascade: StyleCascade, winner: CascadedValue): () -> CssCustomPropertyValue? {
    var rollback: CascadeRollback? = null
    return {
        val candidates = rollback ?: cascade.rollback(winner).also { rollback = it }
        candidates.next()?.declaration?.let { CssCustomPropertyValue(it.value, it.pending?.value) }
    }
}


// The style map stores the line longhand under its historical internal key.
private val decorationProperties = listOf(
    "text-decoration", "text-decoration-style", "text-decoration-color", "text-decoration-thickness",
)
private val decorationLines = setOf("underline", "overline", "line-through", "blink")

private fun validDecorationLines(lines: List<String>): Boolean = lines == listOf("none") ||
    lines.all { it in decorationLines } && lines.toSet().size == lines.size

private fun textDecorationDeclarations(value: String, important: Boolean): List<Declaration>? {
    cssWideKeyword(value)?.let { keyword -> return decorationProperties.map { Declaration(it, keyword, important) } }
    val cursor = CssCursor(value)
    val lines = ArrayList<String>(4)
    var lineGroupEnded = false
    var lineStyle: String? = null
    var color: String? = null
    var thickness: String? = null
    while (!cursor.ended) {
        val token = cursor.until(" \t\r\n\u000c")
        val keyword = token.lowercase()
        when {
            keyword == "none" || keyword in decorationLines -> {
                if (lineGroupEnded || keyword in lines || "none" in lines || keyword == "none" && lines.isNotEmpty()) return null
                lines.add(keyword)
            }
            svgTextDecorationStyle(keyword) != null -> {
                if (lineStyle != null) return null
                lineStyle = keyword
                lineGroupEnded = lines.isNotEmpty()
            }
            thickness == null && validStyleValue("text-decoration-thickness", token) -> {
                thickness = token
                lineGroupEnded = lines.isNotEmpty()
            }
            color == null && svgColor(token) != null -> {
                color = token
                lineGroupEnded = lines.isNotEmpty()
            }
            else -> return null
        }
        cursor.skipSpace()
    }
    if (lines.isEmpty() && lineStyle == null && color == null && thickness == null) return null
    return listOf(
        Declaration("text-decoration", if (lines.isEmpty()) "none" else lines.joinToString(" "), important),
        Declaration("text-decoration-style", lineStyle ?: "solid", important),
        Declaration("text-decoration-color", color ?: "currentcolor", important),
        Declaration("text-decoration-thickness", thickness ?: "auto", important),
    )
}

private val fontShorthandProperties = listOf(
    "font-style", "font-variant", "font-variant-caps", "font-weight", "font-stretch", "font-size", "line-height", "font-family",
    "font-size-adjust", "font-kerning",
) + cssFontSettingProperties
private val fontVariantProperties = listOf(
    "font-variant", "font-variant-caps", "font-variant-ligatures", "font-variant-numeric",
    "font-variant-position", "font-variant-east-asian",
)

private fun fontVariantDeclarations(value: String, important: Boolean): List<Declaration> {
    cssWideKeyword(value)?.let { keyword -> return fontVariantProperties.map { Declaration(it, keyword, important) } }
    val legacy = Declaration("font-variant", value, important)
    val components = svgFontVariantComponents(value) ?: return listOf(legacy)
    return listOf(
        legacy,
        Declaration("font-variant-caps", components.caps, important),
        Declaration("font-variant-ligatures", components.ligatures, important),
        Declaration("font-variant-numeric", components.numeric, important),
        Declaration("font-variant-position", components.position, important),
        Declaration("font-variant-east-asian", components.eastAsian, important),
    )
}

private fun nextFontToken(source: String, start: Int): Pair<String, Int>? {
    var i = start
    while (i < source.length && source[i].isWhitespace()) i++
    if (i >= source.length || source[i] == '/') return null
    val tokenStart = i
    var depth = 0
    while (i < source.length) {
        val c = source[i]
        if (depth == 0 && (c.isWhitespace() || c == '/')) break
        when (c) {
            '(' -> depth++
            ')' -> if (--depth < 0) return null
        }
        i++
    }
    if (depth != 0 || i == tokenStart) return null
    return source.substring(tokenStart, i) to i
}

private val fontStretchKeywords = setOf(
    "ultra-condensed", "extra-condensed", "condensed", "semi-condensed",
    "semi-expanded", "expanded", "extra-expanded", "ultra-expanded",
)

private fun fontDeclarations(value: String, important: Boolean): List<Declaration>? {
    cssWideKeyword(value)?.let { keyword ->
        return fontShorthandProperties.map { Declaration(it, keyword, important) }
    }
    val values = HashMap<String, String>()
    var position = 0
    var qualifiers = 0
    while (true) {
        val (rawToken, nextPos) = nextFontToken(value, position) ?: return null
        position = nextPos
        val word = rawToken.lowercase()
        val number = cssNumericValue(word)
        if (cssWideKeyword(word) != null) return null
        if ((number == null || number == 0.0) && validStyleValue("font-size", word)) {
            values["font-size"] = word
            break
        }
        if (++qualifiers > 4) return null
        val property = when {
            word == "normal" -> continue
            word == "italic" || word == "oblique" -> "font-style"
            word == "small-caps" -> {
                if (values.put("font-variant-caps", word) != null) return null
                "font-variant"
            }
            validStyleValue("font-weight", word) -> "font-weight"
            word in fontStretchKeywords -> "font-stretch"
            else -> return null
        }
        var propertyValue = word
        if (word == "oblique") {
            val angle = nextFontToken(value, position)
            if (angle != null) {
                val candidate = "$word ${angle.first.lowercase()}"
                if (cssNumericValue(angle.first) == null && validStyleValue("font-style", candidate)) {
                    propertyValue = candidate
                    position = angle.second
                }
            }
        }
        if (values.put(property, propertyValue) != null) return null
    }
    var family = value.substring(position).trimStart()
    if (family.startsWith('/')) {
        val lineHeight = family.substring(1).trimStart()
        val (height, heightEnd) = nextFontToken(lineHeight, 0) ?: return null
        if (!validStyleValue("line-height", height) || cssWideKeyword(height) != null) return null
        values["line-height"] = height
        family = lineHeight.substring(heightEnd).trimStart()
    }
    if (svgFontFamilies(family) == null) return null
    values["font-family"] = family
    return fontShorthandProperties.map { property ->
        Declaration(property, values[property] ?: checkNotNull(initialStyles[property]), important)
    }
}

internal class SvgFontFamily(val name: String, val quoted: Boolean)

internal fun svgFontFamilies(value: String): List<SvgFontFamily>? {
    val cursor = CssCursor(value)
    val families = ArrayList<SvgFontFamily>()
    do {
        cursor.skipSpace()
        val first = cursor.peek() ?: return null
        if (first == '\'' || first == '"') {
            cursor.take()
            families.add(SvgFontFamily(cursor.string(first) ?: return null, quoted = true))
            cursor.skipSpace()
        } else {
            val family = StringBuilder()
            do {
                val start = cursor.peek() ?: return null
                if (start in '0'..'9') return null
                val name = cursor.name() ?: return null
                if (cssWideKeyword(name) != null || name.equals("default", ignoreCase = true)) return null
                if (family.isNotEmpty()) family.append(' ')
                family.append(name)
            } while (cursor.skipSpace() && !cursor.ended && cursor.peek() != ',')
            families.add(SvgFontFamily(family.toString(), quoted = false))
        }
        if (cursor.ended) return families
    } while (cursor.take() == ',')
    return null
}

private val allStyleProperties by lazy { initialStyles.keys.filter { it != "direction" && it != "unicode-bidi" && it != "xml:space" } }
private val cssWideKeywords = setOf("inherit", "initial", "unset", "revert", "revert-layer")
private val fontSizeKeywords = setOf("xx-small", "x-small", "small", "medium", "large", "x-large", "xx-large", "xxx-large", "smaller", "larger")
private val opacityProperties = setOf(
    "opacity", "fill-opacity", "stroke-opacity", "stop-opacity", "flood-opacity", "solid-opacity", "viewport-fill-opacity",
)
private val colorProperties = setOf("color", "stop-color", "flood-color", "solid-color", "lighting-color")

private val svgBlendModes = (BlendMode.entries - setOf(BlendMode.SRC, BlendMode.SRC_OVER, BlendMode.DST_IN))
    .associateBy { it.name.lowercase().replace('_', '-') }

internal fun svgBlendMode(value: String?): BlendMode? = value?.lowercase()?.let(svgBlendModes::get)

private val alignmentBaselineValues = setOf(
    "baseline", "alphabetic", "central", "hanging", "ideographic", "mathematical", "middle", "text-top", "text-bottom",
)

private fun verticalAlignDeclarations(value: String, important: Boolean): List<Declaration>? {
    val trimmed = value.trim()
    cssWideKeyword(trimmed)?.let { keyword ->
        return verticalAlignProperties.map { Declaration(it, keyword, important) }
    }
    val keyword = trimmed.lowercase()
    if (keyword == "top" || keyword == "bottom") {
        return listOf(Declaration("vertical-align", keyword, important), Declaration("alignment-baseline", "baseline", important),
            Declaration("baseline-shift", "0", important))
    }
    var alignment: String? = null
    var shift: String? = null
    // Baseline source only affects boxes that establish their own inline formatting context.
    var hasSource = false
    for (token in trimmed.lowercase().split(cssWhitespace)) {
        when {
            token in alignmentBaselineValues && alignment == null -> alignment = token
            (token == "first" || token == "last") && !hasSource -> hasSource = true
            shift == null && (token == "sub" || token == "super" ||
                (cssNumericValue(token)?.let { it == 0.0 } ?: svgLength(token, 100f, Float.NaN, viewport = geometryValidationViewport).isFinite())
            ) -> shift = token
            else -> return null
        }
    }
    return listOf(
        Declaration("alignment-baseline", alignment ?: "baseline", important),
        Declaration("baseline-shift", shift ?: "0", important),
        Declaration("vertical-align", "auto", important),
    )
}

private val whiteSpaceCollapseValues = setOf("collapse", "discard", "preserve", "preserve-breaks", "preserve-spaces", "break-spaces")

private fun whiteSpaceDeclarations(value: String, important: Boolean): List<Declaration>? {
    var collapse: String? = null
    var wrap: String? = null
    when (val keyword = value.trim().lowercase()) {
        "normal" -> Unit
        "pre" -> {
            collapse = "preserve"
            wrap = "nowrap"
        }
        "pre-wrap" -> collapse = "preserve"
        "pre-line" -> collapse = "preserve-breaks"
        in cssWideKeywords -> {
            collapse = keyword
            wrap = keyword
        }
        else -> for (part in keyword.split(cssWhitespace)) {
            when {
                part in whiteSpaceCollapseValues && collapse == null -> collapse = part
                (part == "wrap" || part == "nowrap") && wrap == null -> wrap = part
                else -> return null
            }
        }
    }
    return listOf(
        Declaration("white-space-collapse", collapse ?: "collapse", important),
        Declaration("text-wrap-mode", wrap ?: "wrap", important),
    )
}

internal enum class SvgPaintPhase { Fill, Stroke, Markers }

internal fun svgPaintOrder(value: String): List<SvgPaintPhase>? {
    if (value.equals("normal", ignoreCase = true)) return SvgPaintPhase.entries
    val order = ArrayList<SvgPaintPhase>(3)
    for (token in value.trim().split(cssWhitespace)) {
        val phase = when (token.lowercase()) {
            "fill" -> SvgPaintPhase.Fill
            "stroke" -> SvgPaintPhase.Stroke
            "markers" -> SvgPaintPhase.Markers
            else -> return null
        }
        if (phase in order) return null
        order.add(phase)
    }
    for (phase in SvgPaintPhase.entries) if (phase !in order) order.add(phase)
    return order
}

internal fun cssWideKeyword(value: String): String? {
    val token = if ('\\' in value) {
        val cursor = CssCursor(value)
        cursor.ident()?.takeIf { cursor.ended } ?: return null
    } else value
    return if (token.length <= 12) token.lowercase().takeIf { it in cssWideKeywords } else null
}

internal fun svgBackgroundCoordinates(value: String): List<Float>? {
    if (value.equals("new", ignoreCase = true)) return emptyList()
    if (value.length <= 3 || !value.startsWith("new", ignoreCase = true) || !value[3].isWhitespace()) return null
    val coordinates = try {
        svgNumbers(value.substring(4))
    } catch (_: IllegalArgumentException) {
        return null
    }
    return coordinates.takeIf {
        it.size == 4 && it.all(Float::isFinite) && it[2] >= 0f && it[3] >= 0f &&
            (it[0] + it[2]).isFinite() && (it[1] + it[3]).isFinite()
    }
}

private fun validStyleValue(property: String, value: String, substituted: Boolean = false, presentation: Boolean = false): Boolean {
    if (value.isBlank()) return false
    if (cssWideKeyword(value) != null) return true
    val keyword = if (value.length <= 14) value.lowercase() else value
    return when (property) {
        "color-profile" -> keyword == "auto" || keyword == "srgb" ||
            svgIccProfileName(value) != null || svgUrlHref(value) != null
        "mask-type" -> keyword == "alpha" || keyword == "luminance"
        in maskProperties -> validSvgMaskValue(property, value)
        in maskBorderDefaults -> validSvgMaskBorderValue(property, value)
        in opacityProperties -> cssFraction(value) != null
        in colorProperties, "text-decoration-color" -> svgColor(value) != null
        "text-decoration-style" -> svgTextDecorationStyle(keyword) != null
        "text-decoration-thickness" -> keyword == "auto" || keyword == "from-font" ||
            validGeometryLength(value, nonNegative = true, cssUnits = true)
        "text-underline-offset" -> keyword == "auto" || validGeometryLength(value, nonNegative = false, cssUnits = true)
        "text-transform" -> keyword == "none" || keyword == "uppercase" || keyword == "lowercase" || keyword == "capitalize"
        "tab-size" -> cssNumericValue(value)?.let { it >= 0.0 && it.toFloat().isFinite() } == true ||
            ('%' !in value && validGeometryLength(value, nonNegative = true, cssUnits = true))
        "viewport-fill" -> keyword == "none" || svgColor(value) != null
        "fill", "stroke" -> keyword == "none" || keyword == "context-fill" || keyword == "context-stroke" ||
            (value.startsWith("url(", ignoreCase = true) && validSvgPaintUrl(value)) || svgColor(value) != null
        "display" -> keyword in validDisplayValues
        "marker-start", "marker-mid", "marker-end" -> keyword == "none" || svgUrlHref(value) != null
        "font-stretch" -> keyword == "normal" || keyword in fontStretchKeywords ||
            (value.endsWith('%') && cssNumericValue(value.dropLast(1))?.let { it > 0.0 } == true)
        "visibility" -> keyword == "visible" || keyword == "hidden" || keyword == "collapse"
        "overflow" -> keyword == "visible" || keyword == "hidden" || keyword == "scroll" || keyword == "auto" || keyword == "clip"
        "text-overflow" -> keyword == "clip" || keyword == "ellipsis"
        "line-break" -> when (keyword) {
            "auto", "loose", "normal", "strict", "anywhere" -> true
            else -> false
        }
        "overflow-wrap" -> keyword == "normal" || keyword == "anywhere" || keyword == "break-word"
        "word-break" -> keyword == "normal" || keyword == "keep-all" || keyword == "break-all" || keyword == "break-word"
        "writing-mode" -> when (keyword) {
            "horizontal-tb", "vertical-rl", "vertical-lr", "sideways-rl", "sideways-lr",
            "lr", "rl", "tb", "lr-tb", "rl-tb", "tb-rl" -> true
            else -> false
        }
        "text-orientation" -> keyword == "mixed" || keyword == "upright" || keyword == "sideways" || keyword == "sideways-right"
        "direction" -> keyword == "ltr" || keyword == "rtl"
        "unicode-bidi" -> when (keyword) {
            "normal", "embed", "isolate", "bidi-override", "isolate-override", "plaintext" -> true
            else -> false
        }
        "white-space-collapse" -> value.lowercase() in whiteSpaceCollapseValues
        "text-wrap-mode" -> keyword == "wrap" || keyword == "nowrap"
        "fill-rule", "clip-rule" -> keyword == "nonzero" || keyword == "evenodd"
        "clip" -> keyword == "auto" || parseCssClipRect(value, cssUnits = !presentation) != null
        "clip-path" -> validCssClipPath(value)
        "shape-rendering" -> keyword == "auto" || keyword == "crispedges" || keyword == "optimizespeed" ||
            value.equals("geometricPrecision", ignoreCase = true)
        "image-rendering" -> when (keyword) {
            "auto", "smooth", "high-quality", "pixelated", "crisp-edges", "optimizespeed" -> true
            else -> value.equals("optimizeQuality", ignoreCase = true)
        }
        "text-rendering" -> keyword == "auto" || keyword == "optimizespeed" ||
            keyword == "optimizelegibility" || keyword == "geometricprecision"
        "paint-order" -> svgPaintOrder(value) != null
        "color-interpolation", "color-interpolation-filters" -> keyword == "auto" || keyword == "srgb" || keyword == "linearrgb"
        "filter" -> cssFilters(value) != null
        "z-index" -> keyword == "auto" || value.toIntOrNull() != null
        "mix-blend-mode" -> keyword == "normal" || svgBlendMode(value) != null
        "isolation" -> keyword == "auto" || keyword == "isolate"
        // Keep the SVG Tiny reference extension's existing error handling at the point of use.
        "translate" -> validCssTranslate(value)
        "rotate" -> validCssRotate(value)
        "scale" -> validCssScale(value)
        "transform" -> isSvgTransformReference(value) || validSvgTransform(value)
        "transform-origin" -> svgTransformOrigin(value) != null
        "transform-box" -> when (keyword) {
            "content-box", "border-box", "fill-box", "stroke-box", "view-box" -> true
            else -> false
        }
        "vector-effect" -> keyword == "none" || keyword == "non-scaling-stroke"
        "width", "height", "rx", "ry" -> keyword == "auto" || validGeometryLength(value, nonNegative = true, cssUnits = substituted)
        "r" -> validGeometryLength(value, nonNegative = true, cssUnits = substituted)
        "x", "y", "cx", "cy", "x1", "y1", "x2", "y2" ->
            !substituted && '(' !in value || validGeometryLength(value, nonNegative = false, cssUnits = substituted)
        "stroke-width" -> validGeometryLength(value, nonNegative = true)
        "stroke-dasharray" -> keyword == "none" || validStrokeDashArray(value)
        "stroke-dashoffset" -> validGeometryLength(value, nonNegative = false)
        "stroke-linecap" -> keyword == "butt" || keyword == "round" || keyword == "square"
        "stroke-linejoin" -> keyword == "miter" || keyword == "round" || keyword == "bevel" ||
            keyword == "miter-clip" || keyword == "arcs"
        "stroke-miterlimit" -> cssNumericValue(value)?.let { it >= 1.0 } == true ||
            value.endsWith(')') && cssNumberMath(value)?.let { it >= 1.0 } == true
        "points" -> !substituted || try {
            svgNumbers(value).let { it.size % 2 == 0 && it.all(Float::isFinite) }
        } catch (_: IllegalArgumentException) {
            false
        }
        "font-size" -> keyword in fontSizeKeywords || svgLength(value, 1f, Float.NaN, viewport = geometryValidationViewport) >= 0f
        "font-size-adjust" -> keyword == "none" || svgFontSizeAdjust(value) != null
        "font-family" -> svgFontFamilies(value) != null
        "font-style" -> keyword == "normal" || keyword == "italic" || keyword == "oblique" ||
            keyword.split(cssWhitespace).let { parts ->
                parts.size == 2 && parts[0] == "oblique" && cssNumericValue(parts[1]) == null &&
                    cssAngleDegrees(parts[1], normalize = false)?.let { it in -90.0..90.0 } == true
            }
        "dominant-baseline" -> when (keyword) {
            "auto", "use-script", "no-change", "reset-size", "ideographic", "alphabetic", "hanging",
            "mathematical", "central", "middle", "text-before-edge", "text-after-edge", "text-top", "text-bottom" -> true
            else -> false
        }
        "alignment-baseline" -> keyword in alignmentBaselineValues || when (keyword) {
            "auto", "before-edge", "text-before-edge", "after-edge", "text-after-edge" -> true
            else -> false
        }
        "text-anchor" -> keyword == "start" || keyword == "middle" || keyword == "end"
        "text-indent" -> validGeometryLength(value, nonNegative = false, cssUnits = true)
        "text-align" -> validXhtmlStyleValue(property, value)
        "display-align" -> keyword == "auto" || keyword == "before" || keyword == "center" || keyword == "after"
        "line-increment" -> keyword == "auto" || cssNumericValue(value)?.let { it >= 0.0 && it.toFloat().isFinite() } == true
        "inline-size" -> keyword == "auto" || validGeometryLength(value, nonNegative = true)
        "path-length" -> keyword == "none" || !value.endsWith('%') &&
            (cssNumericValue(value)?.let { it == 0.0 } ?: (svgLength(value, 0f, Float.NaN, viewport = geometryValidationViewport) >= 0f))
        "line-height" -> when {
            keyword == "normal" -> true
            value.endsWith(')') -> svgLength(value, 100f, Float.NaN, viewport = geometryValidationViewport).isFinite()
            else -> svgLength(value, 100f, Float.NaN, viewport = geometryValidationViewport) >= 0f
        }
        "letter-spacing", "word-spacing" -> keyword == "normal" || svgLength(value, 100f, Float.NaN, viewport = geometryValidationViewport).isFinite()
        "font-kerning" -> keyword == "auto" || keyword == "normal" || keyword == "none"
        "font-variant-caps" -> svgCapsFeatures(value) != null
        "font-variant-ligatures" -> svgLigatureFeatures(value) != null
        "font-variant-numeric" -> svgNumericFeatures(value) != null
        "font-variant-position" -> svgPositionFeatures(value) != null
        "font-variant-east-asian" -> svgEastAsianFeatures(value) != null
        "font-feature-settings" -> svgOpenTypeFeatures(value) != null
        "font-variation-settings" -> svgFontVariations(value) != null
        "kerning" -> keyword == "auto" || keyword == "normal" || svgLength(value, 100f, Float.NaN, viewport = geometryValidationViewport).isFinite()
        "baseline-shift" -> keyword == "baseline" || keyword == "sub" || keyword == "super" ||
            svgLength(value, 100f, Float.NaN, viewport = geometryValidationViewport).isFinite()
        "enable-background" -> keyword == "accumulate" || svgBackgroundCoordinates(value) != null
        "font-weight" -> keyword == "normal" || keyword == "bold" || keyword == "bolder" || keyword == "lighter" ||
            cssNumericValue(value)?.let { it in 1.0..1000.0 } == true
        "object-fit" -> CssObjectFit.parse(value) != null
        "object-position" -> cssObjectPosition(value) != null
        in xhtmlInitialStyles -> validXhtmlStyleValue(property, value)
        else -> true
    }
}

// CSS Masking 1 Appendix A: clip: rect(<top>, <right>, <bottom>, <left>) accepts comma-separated
// or whitespace-separated offsets (not mixed), each <length> or auto, measured from the top-left edges.
internal fun parseCssClipRect(value: String?, cssUnits: Boolean = false): List<String>? {
    val trimmed = value?.trim() ?: return null
    if (!trimmed.startsWith("rect(", ignoreCase = true) || !trimmed.endsWith(')')) return null
    val body = trimmed.substring(5, trimmed.lastIndex).trim()
    if (body.isEmpty()) return null
    val parts = if (hasTopLevelChar(body, ',')) {
        val raw = splitTopLevel(body, ',', limit = 5) ?: return null
        if (raw.size != 4) return null
        raw
    } else {
        val raw = splitColorTokens(body, limit = 5) ?: return null
        if (raw.size != 4) return null
        raw
    }
    for (part in parts) {
        if (part.isEmpty()) return null
        if (part.equals("auto", ignoreCase = true)) continue
        if ('%' in part || !validGeometryLength(part, nonNegative = false, cssUnits = cssUnits)) return null
    }
    return parts
}

private fun cssPath(value: String): String? {
    if (cssWideKeyword(value) != null) return value
    if (value.equals("none", ignoreCase = true)) return ""
    if (!value.startsWith("path(", ignoreCase = true) || !value.endsWith(')')) return null
    val cursor = CssCursor(value.substring(5, value.lastIndex).trim())
    val quote = cursor.take() ?: return null
    if (quote != '\'' && quote != '"') return null
    val path = cursor.string(quote) ?: return null
    return path.takeIf { cursor.ended }
}

private val validDisplayValues = setOf(
    "none", "inline", "block", "inline-block", "contents", "flow-root",
    "flex", "inline-flex", "grid", "inline-grid",
    "table", "inline-table", "table-row-group", "table-header-group", "table-footer-group",
    "table-row", "table-column-group", "table-column", "table-cell", "table-caption",
    "list-item", "run-in",
)

private fun validSvgPaintUrl(value: String): Boolean {
    val paint = svgPaintUrl(value) ?: return false
    val fallback = paint.fallback
    if (fallback.isEmpty()) return true
    return fallback.equals("none", ignoreCase = true) || svgColor(fallback) != null
}

private fun computeFontSize(value: String, parent: SvgStyle?, mediaViewport: SvgViewport?): String {
    val inherited = parent?.get("font-size")?.toFloatOrNull() ?: 16f
    val remViewport = SvgViewport(
        mediaViewport?.cssWidth ?: 0f,
        mediaViewport?.cssHeight ?: 0f,
        rootFontSize = parent?.rootFontSize ?: 16f,
    )
    val size = when (value.lowercase()) {
        "xx-small" -> 9f
        "x-small" -> 10f
        "small" -> 13f
        "medium" -> 16f
        "large" -> 18f
        "x-large" -> 24f
        "xx-large" -> 32f
        "xxx-large" -> 48f
        "smaller" -> inherited / 1.2f
        "larger" -> inherited * 1.2f
        else -> svgLength(value, inherited, inherited, inherited, remViewport)
    }
    return (size.takeIf { it.isFinite() && it >= 0f } ?: inherited).toString()
}

private fun computeFontRelativeLength(value: String, fontSize: String?, rootFontSize: Float?, mediaViewport: SvgViewport?): String {
    val hasFontUnit = value.endsWith("em", true) || value.endsWith("ex", true) || value.endsWith("ch", true) ||
        value.endsWith("cap", true) || value.endsWith("ic", true) || value.endsWith("lh", true) ||
        (value.endsWith(')') && '%' !in value)
    if (!hasFontUnit) return value
    val size = fontSize?.toFloatOrNull() ?: 16f
    val viewport = SvgViewport(
        mediaViewport?.cssWidth ?: 0f,
        mediaViewport?.cssHeight ?: 0f,
        rootFontSize = rootFontSize ?: size,
    )
    val length = svgLength(value, size, Float.NaN, size, viewport)
    return if (length.isFinite()) length.toString() else value
}

private fun computeFontWeight(value: String, parent: SvgStyle?): String {
    val inherited = parent?.get("font-weight")?.toIntOrNull() ?: 400
    val weight = when (value.lowercase()) {
        "normal" -> 400
        "bold" -> 700
        "bolder" -> when {
            inherited < 350 -> 400
            inherited < 550 -> 700
            inherited < 900 -> 900
            else -> inherited
        }
        "lighter" -> when {
            inherited < 100 -> inherited
            inherited < 550 -> 100
            inherited < 750 -> 400
            else -> 700
        }
        else -> cssNumericValue(value)?.takeIf { it in 1.0..1000.0 }?.roundToInt() ?: inherited
    }
    return weight.toString()
}

// System color values use a deterministic light palette for bitmap output on every backend.
private val namedColors = """
    activeborder=b4b4b4 activecaption=99b4d1 appworkspace=ababab background=008080 buttonface=f0f0f0
    buttonhighlight=ffffff buttonshadow=a0a0a0 buttontext=000000 captiontext=000000 graytext=6d6d6d
    highlight=0078d7 highlighttext=ffffff inactiveborder=f4f7fc inactivecaption=bfcddb inactivecaptiontext=434e54
    infobackground=ffffe1 infotext=000000 menu=f0f0f0 menutext=000000 scrollbar=c8c8c8 threedface=f0f0f0
    threeddarkshadow=696969 threedhighlight=ffffff threedlightshadow=e3e3e3 threedshadow=a0a0a0
    window=ffffff windowframe=646464 windowtext=000000
    canvas=ffffff canvastext=000000 linktext=0000ee visitedtext=551a8b activetext=ff0000 buttonborder=767676
    field=ffffff fieldtext=000000 selecteditem=0078d7 selecteditemtext=ffffff mark=ffff00 marktext=000000
    accentcolor=0078d7 accentcolortext=ffffff
    aliceblue=f0f8ff antiquewhite=faebd7 aqua=00ffff aquamarine=7fffd4 azure=f0ffff beige=f5f5dc bisque=ffe4c4
    black=000000 blanchedalmond=ffebcd blue=0000ff blueviolet=8a2be2 brown=a52a2a burlywood=deb887 cadetblue=5f9ea0
    chartreuse=7fff00 chocolate=d2691e coral=ff7f50 cornflowerblue=6495ed cornsilk=fff8dc crimson=dc143c cyan=00ffff
    darkblue=00008b darkcyan=008b8b darkgoldenrod=b8860b darkgray=a9a9a9 darkgreen=006400 darkgrey=a9a9a9 darkkhaki=bdb76b
    darkmagenta=8b008b darkolivegreen=556b2f darkorange=ff8c00 darkorchid=9932cc darkred=8b0000 darksalmon=e9967a
    darkseagreen=8fbc8f darkslateblue=483d8b darkslategray=2f4f4f darkslategrey=2f4f4f darkturquoise=00ced1 darkviolet=9400d3
    deeppink=ff1493 deepskyblue=00bfff dimgray=696969 dimgrey=696969 dodgerblue=1e90ff firebrick=b22222 floralwhite=fffaf0
    forestgreen=228b22 fuchsia=ff00ff gainsboro=dcdcdc ghostwhite=f8f8ff gold=ffd700 goldenrod=daa520 gray=808080 green=008000
    greenyellow=adff2f grey=808080 honeydew=f0fff0 hotpink=ff69b4 indianred=cd5c5c indigo=4b0082 ivory=fffff0 khaki=f0e68c
    lavender=e6e6fa lavenderblush=fff0f5 lawngreen=7cfc00 lemonchiffon=fffacd lightblue=add8e6 lightcoral=f08080
    lightcyan=e0ffff lightgoldenrodyellow=fafad2 lightgray=d3d3d3 lightgreen=90ee90 lightgrey=d3d3d3 lightpink=ffb6c1
    lightsalmon=ffa07a lightseagreen=20b2aa lightskyblue=87cefa lightslategray=778899 lightslategrey=778899 lightsteelblue=b0c4de
    lightyellow=ffffe0 lime=00ff00 limegreen=32cd32 linen=faf0e6 magenta=ff00ff maroon=800000 mediumaquamarine=66cdaa
    mediumblue=0000cd mediumorchid=ba55d3 mediumpurple=9370db mediumseagreen=3cb371 mediumslateblue=7b68ee
    mediumspringgreen=00fa9a mediumturquoise=48d1cc mediumvioletred=c71585 midnightblue=191970 mintcream=f5fffa
    mistyrose=ffe4e1 moccasin=ffe4b5 navajowhite=ffdead navy=000080 oldlace=fdf5e6 olive=808000 olivedrab=6b8e23
    orange=ffa500 orangered=ff4500 orchid=da70d6 palegoldenrod=eee8aa palegreen=98fb98 paleturquoise=afeeee
    palevioletred=db7093 papayawhip=ffefd5 peachpuff=ffdab9 peru=cd853f pink=ffc0cb plum=dda0dd powderblue=b0e0e6
    purple=800080 rebeccapurple=663399 red=ff0000 rosybrown=bc8f8f royalblue=4169e1 saddlebrown=8b4513 salmon=fa8072
    sandybrown=f4a460 seagreen=2e8b57 seashell=fff5ee sienna=a0522d silver=c0c0c0 skyblue=87ceeb slateblue=6a5acd
    slategray=708090 slategrey=708090 snow=fffafa springgreen=00ff7f steelblue=4682b4 tan=d2b48c teal=008080 thistle=d8bfd8
    tomato=ff6347 turquoise=40e0d0 violet=ee82ee wheat=f5deb3 white=ffffff whitesmoke=f5f5f5 yellow=ffff00 yellowgreen=9acd32
""".trim().split(cssWhitespace).associate { entry ->
    val equals = entry.indexOf('=')
    entry.substring(0, equals) to (entry.substring(equals + 1).toInt(16) or (0xff shl 24))
}

private val darkSystemColors = mapOf(
    "canvas" to (0xff121212.toInt()),
    "canvastext" to (0xffffffff.toInt()),
    "field" to (0xff1e1e1e.toInt()),
    "fieldtext" to (0xffffffff.toInt()),
    "buttonface" to (0xff2b2b2b.toInt()),
    "buttontext" to (0xffffffff.toInt()),
    "buttonborder" to (0xff8e8e8e.toInt()),
    "linktext" to (0xff9e9eff.toInt()),
    "visitedtext" to (0xffd0adf0.toInt()),
    "activetext" to (0xffff6e6e.toInt()),
)

internal fun svgColor(value: String?, currentColor: Int = Color.BLACK, darkMode: Boolean = false): Int? {
    val color = value?.trim() ?: return null
    val alternate = svgIccSuffixStart(color)
    val fallback = if (alternate < 0) color else color.substring(0, alternate).trimEnd()
    return parseColor(fallback.lowercase(), currentColor, 0, darkMode)
}

internal fun svgStyleColor(style: SvgStyle, property: String): Int? {
    val value = style[property] ?: return null
    val current = if (property != "color" && value.contains("currentColor", ignoreCase = true)) {
        svgColor(style["color"], darkMode = style.darkMode)
    } else null
    return svgColor(value, current ?: Color.BLACK, darkMode = style.darkMode)
}

private fun parseColor(color: String, currentColor: Int, depth: Int, darkMode: Boolean): Int? {
    return when {
        color == "none" -> null
        color == "currentcolor" -> currentColor
        color == "transparent" -> Color.TRANSPARENT
        color.startsWith('#') -> cssHexColor(color.drop(1))
        color.startsWith("light-dark(") && color.endsWith(')') && depth < 16 -> {
            val cursor = CssCursor(color.substring(11, color.lastIndex))
            val lightRaw = cursor.until(",").trim()
            if (cursor.take() != ',') return null
            val darkRaw = cursor.until(",").trim()
            if (!cursor.ended) return null
            val light = parseColor(lightRaw, currentColor, depth + 1, darkMode = false) ?: return null
            val dark = parseColor(darkRaw, currentColor, depth + 1, darkMode = true) ?: return null
            if (darkMode) dark else light
        }
        color.startsWith("color-mix(") && color.endsWith(')') && depth < 16 -> {
            val cursor = CssCursor(color.substring(10, color.lastIndex))
            val method = cursor.until(",").trim().split(cssWhitespace)
            if (cursor.take() != ',' || method.first() != "in" || method.size != 2 && method.size != 4) return null
            val hue = method.getOrNull(2)
            if (hue != null && (method[3] != "hue" || hue !in hueMethods)) return null
            val first = mixStop(cursor.until(",").trim(), currentColor, depth + 1, darkMode) ?: return null
            if (cursor.take() != ',') return null
            val second = mixStop(cursor.until(",").trim(), currentColor, depth + 1, darkMode) ?: return null
            if (!cursor.ended) return null
            val left = first.second ?: (1.0 - (second.second ?: 0.5))
            svgMixColors(method[1], hue, first.first, second.first, left, second.second ?: (1.0 - left))
        }
        color.endsWith(')') -> cssFunctionalColor(color)
        darkMode && color in darkSystemColors -> darkSystemColors[color]
        else -> namedColors[color]
    }
}

private val hueMethods = setOf("shorter", "longer", "increasing", "decreasing")

private fun mixStop(value: String, currentColor: Int, depth: Int, darkMode: Boolean): Pair<Int, Double?>? {
    val cursor = CssCursor(value)
    val token = cursor.until(" \t\n\r\u000c")
    if (cursor.ended) return (parseColor(token, currentColor, depth, darkMode) ?: return null) to null
    val rest = value.substring(cursor.position).trim()
    fun percentAmount(raw: String): Double? = when {
        raw.endsWith(')') -> cssDimensionMath(raw) { v, u -> if (u == "%") v else null }?.takeIf { it in 0.0..100.0 }
        raw.endsWith('%') -> cssNumericValue(raw.dropLast(1))?.takeIf { it in 0.0..100.0 }
        else -> null
    }
    val firstAmount = percentAmount(token)
    val secondAmount = if (firstAmount == null) percentAmount(rest) else null
    val amount = firstAmount ?: secondAmount ?: return null
    val color = parseColor(if (firstAmount != null) rest else token, currentColor, depth, darkMode) ?: return null
    return color to amount / 100
}

private fun cssHexColor(hex: String): Int? {
    val value = hex.toLongOrNull(16)?.takeIf { hex.all { it in '0'..'9' || it in 'a'..'f' } } ?: return null
    fun nibble(shift: Int): Int = ((value.toInt() shr shift) and 0xf) * 17
    return when (hex.length) {
        3 -> Color.rgb(nibble(8), nibble(4), nibble(0))
        4 -> Color.argb(nibble(0), nibble(12), nibble(8), nibble(4))
        6 -> value.toInt() or (0xff shl 24)
        8 -> (value ushr 8).toInt() or (value.toInt() shl 24)
        else -> null
    }
}

private fun cssFunctionalColor(color: String): Int? {
    val opening = color.indexOf('(')
    if (opening < 0) return null
    val function = color.substring(0, opening)
    val rgb = function == "rgb" || function == "rgba"
    val hsl = function == "hsl" || function == "hsla"
    val predefined = function == "color"
    val oklab = function == "oklab" || function == "oklch"
    val lab = oklab || function == "lab" || function == "lch"
    if (!rgb && !hsl && !predefined && !lab && function != "hwb") return null
    val body = color.substring(opening + 1, color.lastIndex).trim()
    val legacy = hasTopLevelChar(body, ',')
    val channels: List<String>
    val alpha: Double
    if (legacy) {
        if (!rgb && !hsl) return null
        val values = splitTopLevel(body, ',', limit = 5) ?: return null
        if (values.size !in 3..4) return null
        channels = values
        alpha = if (values.size == 4) cssFraction(values[3]) ?: return null else 1.0
    } else {
        val slash = indexOfTopLevelChar(body, '/')
        val components = if (slash < 0) body else body.substring(0, slash).trimEnd()
        val count = if (predefined) 4 else 3
        channels = splitColorTokens(components, limit = count + 1) ?: return null
        if (channels.size != count) return null
        alpha = if (slash < 0) 1.0 else cssFraction(body.substring(slash + 1).trim(), allowNone = true) ?: return null
    }
    if (rgb) {
        if (legacy && (channels[0].endsWith('%') != channels[1].endsWith('%') ||
                channels[0].endsWith('%') != channels[2].endsWith('%'))
        ) return null
        val r = cssFraction(channels[0], 255.0, !legacy) ?: return null
        val g = cssFraction(channels[1], 255.0, !legacy) ?: return null
        val b = cssFraction(channels[2], 255.0, !legacy) ?: return null
        return Color.argb(cssByte(alpha), cssByte(r), cssByte(g), cssByte(b))
    }
    if (predefined) {
        val r = cssColorChannel(channels[1], 1.0) ?: return null
        val g = cssColorChannel(channels[2], 1.0) ?: return null
        val b = cssColorChannel(channels[3], 1.0) ?: return null
        return svgPredefinedColor(channels[0], r, g, b, alpha)
    }
    if (lab) {
        val polar = function.endsWith("lch")
        val lightness = cssColorChannel(channels[0], if (oklab) 1.0 else 100.0) ?: return null
        val range = if (oklab) 0.4 else if (polar) 150.0 else 125.0
        val first = cssColorChannel(channels[1], range) ?: return null
        val second = if (polar) cssHue(channels[2], true) ?: return null
            else cssColorChannel(channels[2], range) ?: return null
        return svgLabColor(lightness, first, second, alpha, oklab, polar)
    }
    val hue = cssHue(channels[0], !legacy) ?: return null
    if (function == "hwb") {
        val white = (cssColorChannel(channels[1], 100.0) ?: return null) / 100
        val black = (cssColorChannel(channels[2], 100.0) ?: return null) / 100
        val sum = white + black
        if (sum >= 1.0) {
            val gray = cssByte(white / sum)
            return Color.argb(cssByte(alpha), gray, gray, gray)
        }
        return cssHueColor(hue, 1.0 - sum, white, alpha)
    }
    val saturation = cssPercentage(channels[1], !legacy) ?: return null
    val lightness = cssPercentage(channels[2], !legacy) ?: return null
    val chroma = (1.0 - abs(2.0 * lightness - 1.0)) * saturation
    return cssHueColor(hue, chroma, lightness - chroma / 2, alpha)
}

internal fun cssHueColor(hue: Double, chroma: Double, base: Double, alpha: Double): Int {
    val sector = hue / 60.0
    val x = chroma * (1.0 - abs(sector % 2.0 - 1.0))
    val r = when (sector.toInt()) {
        0, 5 -> chroma
        1, 4 -> x
        else -> 0.0
    }
    val g = when (sector.toInt()) {
        1, 2 -> chroma
        0, 3 -> x
        else -> 0.0
    }
    val b = when (sector.toInt()) {
        3, 4 -> chroma
        2, 5 -> x
        else -> 0.0
    }
    return Color.argb(cssByte(alpha), cssByte(base + r), cssByte(base + g), cssByte(base + b))
}

private fun hasTopLevelChar(source: String, target: Char): Boolean = indexOfTopLevelChar(source, target) >= 0

private fun indexOfTopLevelChar(source: String, target: Char): Int {
    var depth = 0
    for (i in source.indices) {
        when (source[i]) {
            '(' -> depth++
            ')' -> if (depth > 0) depth--
            target -> if (depth == 0) return i
        }
    }
    return -1
}

private fun splitTopLevel(source: String, delimiter: Char, limit: Int): List<String>? {
    val result = ArrayList<String>(minOf(limit, 4))
    var start = 0
    var depth = 0
    for (i in source.indices) {
        when (source[i]) {
            '(' -> depth++
            ')' -> if (--depth < 0) return null
            delimiter -> if (depth == 0) {
                if (result.size >= limit) return null
                result.add(source.substring(start, i).trim())
                start = i + 1
            }
        }
    }
    if (depth != 0) return null
    result.add(source.substring(start).trim())
    return result
}

private fun splitColorTokens(source: String, limit: Int): List<String>? {
    val result = ArrayList<String>(minOf(limit, 4))
    var i = 0
    while (i < source.length) {
        while (i < source.length && source[i].cssSpace()) i++
        if (i >= source.length) break
        if (result.size >= limit) return null
        val start = i
        var depth = 0
        while (i < source.length) {
            val c = source[i]
            if (depth == 0 && c.cssSpace()) break
            when (c) {
                '(' -> depth++
                ')' -> if (--depth < 0) return null
            }
            i++
        }
        if (depth != 0) return null
        result.add(source.substring(start, i))
    }
    return result
}

private fun cssColorChannel(value: String, percentRange: Double): Double? = when {
    value == "none" -> 0.0
    value.endsWith(')') -> cssDimensionMath(value) { v, u -> if (u == "%") v / 100 * percentRange else null }
        ?: cssNumberMath(value)
    value.endsWith('%') -> cssNumericValue(value.dropLast(1))?.let { it / 100 * percentRange }?.takeIf(Double::isFinite)
    else -> cssNumericValue(value)
}

internal fun cssNumericValue(value: String): Double? =
    if (cssNumber.matches(value)) value.toDoubleOrNull()?.takeIf(Double::isFinite) else null

internal enum class SvgFontMetric { ExHeight, CapHeight, ChWidth, IcWidth, IcHeight }

internal data class SvgFontSizeAdjust(val metric: SvgFontMetric, val ratio: Double?) {
    fun usedSize(size: Float, measuredRatio: Float, maxSize: Float): Float {
        val target = ratio ?: return size
        if (target == 0.0) return 0f
        if (!measuredRatio.isFinite() || measuredRatio <= 0f) return size
        val used = size * (target / measuredRatio)
        require(used in 0.0..maxSize.toDouble()) { "Adjusted SVG font size exceeds its limit" }
        return used.toFloat()
    }
}

internal fun svgFontSizeAdjust(value: String?): SvgFontSizeAdjust? {
    if (value == null || value.equals("none", ignoreCase = true)) return null
    val parts = value.trim().split(cssWhitespace)
    val metric = when (parts.size) {
        1 -> SvgFontMetric.ExHeight
        2 -> when (parts[0].lowercase()) {
            "ex-height" -> SvgFontMetric.ExHeight
            "cap-height" -> SvgFontMetric.CapHeight
            "ch-width" -> SvgFontMetric.ChWidth
            "ic-width" -> SvgFontMetric.IcWidth
            "ic-height" -> SvgFontMetric.IcHeight
            else -> return null
        }
        else -> return null
    }
    val size = parts.last()
    if (size.equals("from-font", ignoreCase = true)) return SvgFontSizeAdjust(metric, null)
    val ratio = cssNumericValue(size)?.takeIf { it >= 0.0 } ?: return null
    return SvgFontSizeAdjust(metric, ratio)
}

private fun cssFraction(value: String, scale: Double = 1.0, allowNone: Boolean = false): Double? {
    if (allowNone && value == "none") return 0.0
    if (value.endsWith(')')) {
        val evaluated = cssDimensionMath(value) { v, u -> if (u == "%") v / 100.0 else null }
            ?: cssNumberMath(value)?.div(scale)
            ?: return null
        return evaluated.coerceIn(0.0, 1.0)
    }
    val percent = value.endsWith('%')
    val number = cssNumericValue(if (percent) value.dropLast(1) else value) ?: return null
    return (number / if (percent) 100.0 else scale).coerceIn(0.0, 1.0)
}

private fun cssPercentage(value: String, modern: Boolean): Double? =
    if (modern || value.endsWith('%')) cssFraction(value, scale = 100.0, allowNone = modern) else null

private fun cssHue(value: String, allowNone: Boolean): Double? {
    if (allowNone && value == "none") return 0.0
    return svgAngleDegrees(value)
}

internal fun SvgStyle.explicitObliqueSkew(): Float? {
    val style = get("font-style") ?: return null
    if (!style.startsWith("oblique") || style == "oblique") return null
    val angle = cssAngleDegrees(style.substring(7).trim(), normalize = false) ?: return null
    return -kotlin.math.tan(angle.coerceIn(-89.999, 89.999) * kotlin.math.PI / 180.0).toFloat()
}

internal fun svgAngleDegrees(value: String): Double? = cssAngleDegrees(value, normalize = true)

internal fun cssAngleDegrees(value: String, normalize: Boolean): Double? {
    if (value.endsWith(')')) {
        val raw = cssAngleMathDegrees(value) ?: return null
        if (!normalize) return raw
        val degrees = raw % 360.0
        return if (degrees < 0.0) degrees + 360.0 else degrees
    }
    val (number, period) = when {
        value.endsWith("turn") -> value.dropLast(4) to 1.0
        value.endsWith("grad") -> value.dropLast(4) to 400.0
        value.endsWith("rad") -> value.dropLast(3) to 2.0 * PI
        value.endsWith("deg") -> value.dropLast(3) to 360.0
        else -> value to 360.0
    }
    val raw = cssNumericValue(number) ?: return null
    if (!normalize) return raw / period * 360.0
    val degrees = raw % period / period * 360.0
    return if (degrees < 0.0) degrees + 360.0 else degrees
}

internal fun svgGradient(
    node: SvgNode,
    bounds: RectF,
    viewport: SvgViewport,
    find: (SvgNode) -> SvgNode?,
    styleOf: (SvgNode, SvgStyle?, SvgUseShadow?) -> SvgStyle,
    colorFor: (SvgStyle, String) -> Int?,
): Shader? {
    val style = styleOf(node, null, null)
    val gradient = gradientAttributes(node, style.declaredTransform(), find)
    val objectBounds = gradient.values["gradientUnits"]?.trim() != "userSpaceOnUse"
    if (objectBounds && bounds.isEmpty) return null
    val coordinates = if (objectBounds) viewport.userCoordinates(1f, 1f) else viewport
    val transform = svgPaintServerTransform(gradient.transform, style, coordinates) ?: return null
    val contents = gradient.contents ?: return solidGradient(Color.TRANSPARENT)
    val stops = contents.children.filter { it.name == "stop" && !it.isXhtml }
    if (stops.isEmpty()) return solidGradient(Color.TRANSPARENT)
    val shadow = if (contents === node) null else SvgUseShadow(contents, style.language, childrenOnly = true)
    val colors = IntArray(stops.size)
    val offsets = FloatArray(stops.size)
    var previous = 0f
    for ((index, stop) in stops.withIndex()) {
        val stopStyle = styleOf(stop, style, shadow)
        val stopColor = colorFor(stopStyle, "stop-color") ?: Color.BLACK
        val opacity = stopStyle["stop-opacity"]?.let { cssFraction(it) } ?: 1.0
        val alpha = (Color.alpha(stopColor) * opacity).roundToInt()
        colors[index] = (stopColor and 0xffffff) or (alpha shl 24)
        val offset = stop["offset"]?.let { cssFraction(it.trim()) }?.toFloat() ?: 0f
        previous = maxOf(previous, offset)
        offsets[index] = previous
    }
    val width = coordinates.width
    val height = coordinates.height
    val diagonal = if (objectBounds) 1f else viewport.diagonal
    val fontSize = svgLength(style["font-size"], 16f, 16f)
    fun length(name: String, relative: Float, default: Float = 0f): Float =
        svgLength(gradient.values[name], relative, default, fontSize, coordinates)

    val spread = when (gradient.values["spreadMethod"]?.trim()) {
        "repeat" -> Shader.TileMode.REPEAT
        "reflect" -> Shader.TileMode.MIRROR
        else -> Shader.TileMode.CLAMP
    }
    val linearRgb = style["color-interpolation"].equals("linearRGB", ignoreCase = true)
    val create: (IntArray, FloatArray, Int) -> Shader
    var tangentOutside = Color.TRANSPARENT
    if (node.name == "linearGradient") {
        val x1 = length("x1", width)
        val y1 = length("y1", height)
        val x2 = length("x2", width, width)
        val y2 = length("y2", height)
        if (x1 == x2 && y1 == y2) return solidGradient(colors.last())
        create = { ink, positions, _ -> LinearGradient(x1, y1, x2, y2, ink, positions, spread) }
    } else {
        val cx = length("cx", width, width / 2f)
        val cy = length("cy", height, height / 2f)
        val radius = length("r", diagonal, diagonal / 2f).let { if (it < 0f) diagonal / 2f else it }
        val focalRadius = length("fr", diagonal).coerceAtLeast(0f)
        val fx = length("fx", width, cx)
        val fy = length("fy", height, cy)
        // SVG 2 §14.2.3: r="0" fills with the last stop; identical non-zero circles paint nothing.
        if (radius == 0f) return solidGradient(colors.last())
        if (fx == cx && fy == cy && focalRadius == radius) return solidGradient(Color.TRANSPARENT)
        if (focalRadius == 0f && fx == cx && fy == cy) {
            create = { ink, positions, _ -> RadialGradient(cx, cy, radius, ink, positions, spread) }
        } else {
            val distance = hypot(fx.toDouble() - cx, fy.toDouble() - cy)
            val tangent = abs(distance + focalRadius - radius) <= maxOf(1e-5, radius * 1e-6)
            if (colors.size > 1 && focalRadius == 0f && tangent) {
                // SVG 2 §14.2.3.2: repeat and reflect ramps collapse to their weighted mean beyond the tangent.
                tangentOutside = when (spread) {
                    Shader.TileMode.REPEAT, Shader.TileMode.MIRROR -> averageGradientColor(colors, offsets, linearRgb)
                    Shader.TileMode.CLAMP -> colors.last()
                    else -> Color.TRANSPARENT
                }
            }
            create = { ink, positions, outside ->
                RadialGradient(fx, fy, focalRadius, cx, cy, radius, ink, positions, spread, outside)
            }
        }
    }
    if (colors.size == 1) return solidGradient(colors[0])
    val shader = gradientShader(colors, offsets, linearRgb, tangentOutside, create)
    if (objectBounds) {
        val box = Matrix()
        box.setScale(bounds.width(), bounds.height())
        box.postTranslate(bounds.left, bounds.top)
        transform.postConcat(box)
    }
    shader.setLocalMatrix(transform)
    return shader
}

private fun gradientShader(
    colors: IntArray,
    offsets: FloatArray,
    linearRgb: Boolean,
    outside: Int,
    create: (IntArray, FloatArray, Int) -> Shader,
): Shader {
    val first = colors[0]
    val differentColor = colors.any { (it xor first) and 0xffffff != 0 }
    if (!differentColor) return create(colors, offsets, outside)
    val differentAlpha = colors.any { (it xor first) ushr 24 != 0 }
    // Canvas interpolates premultiplied colors. SVG interpolates RGB and opacity independently.
    val alphaMask = 0xff shl 24
    val opacity = if (differentAlpha) create(IntArray(colors.size) { colors[it] and alphaMask }, offsets, outside and alphaMask) else null
    if (opacity != null) {
        for (index in colors.indices) colors[index] = colors[index] or alphaMask
    }
    val inkOutside = if (opacity != null && Color.alpha(outside) != 0) outside or alphaMask else outside
    val ink = if (linearRgb) linearRgbShader(colors, offsets) { ramp, positions -> create(ramp, positions, inkOutside) }
        else create(colors, offsets, inkOutside)
    return if (opacity == null) ink else ComposeShader(ink, opacity, BlendMode.DST_IN)
}

private fun averageGradientColor(colors: IntArray, offsets: FloatArray, linearRgb: Boolean): Int {
    fun average(shift: Int): Int {
        val linear = linearRgb && shift != 24
        fun component(color: Int): Double {
            val byte = (color ushr shift) and 255
            return if (linear) srgbToLinear(byte) else byte / 255.0
        }
        var previous = component(colors[0])
        var total = offsets[0] * previous
        for (index in 1..colors.lastIndex) {
            val next = component(colors[index])
            total += (offsets[index].toDouble() - offsets[index - 1]) * ((previous + next) * 0.5)
            previous = next
        }
        total += (1.0 - offsets.last()) * previous
        return if (linear) linearToSrgb(total) else cssByte(total)
    }
    return Color.argb(average(24), average(16), average(8), average(0))
}

private val linearRampSamples = floatArrayOf(1f / 64f, 1f / 32f, 1f / 16f, 1f / 8f, 1f / 4f, 0.5f, 0.75f, 0.875f, 0.9375f, 0.96875f, 0.984375f)

internal fun linearRgbShader(colors: IntArray, offsets: FloatArray, create: (IntArray, FloatArray) -> Shader): Shader {
    // Canvas interpolates in the destination color space. Sample the linear-light ramp in sRGB.
    var size = colors.size
    for (index in 1 until colors.size) {
        if (offsets[index] > offsets[index - 1] && colors[index] != colors[index - 1]) size += linearRampSamples.size
    }
    if (size == colors.size) return create(colors, offsets)
    val sampledColors = IntArray(size)
    val sampledOffsets = FloatArray(size)
    var position = 0
    for (index in colors.indices) {
        val color = colors[index]
        val offset = offsets[index]
        if (index > 0 && offsets[index - 1] < offset && colors[index - 1] != color) {
            val previous = colors[index - 1]
            val start = offsets[index - 1]
            val a0 = Color.alpha(previous) / 255.0
            val a1 = Color.alpha(color) / 255.0
            val r0 = srgbToLinear(Color.red(previous)) * a0
            val g0 = srgbToLinear(Color.green(previous)) * a0
            val b0 = srgbToLinear(Color.blue(previous)) * a0
            val dr = srgbToLinear(Color.red(color)) * a1 - r0
            val dg = srgbToLinear(Color.green(color)) * a1 - g0
            val db = srgbToLinear(Color.blue(color)) * a1 - b0
            val da = a1 - a0
            for (sample in linearRampSamples) {
                val alpha = a0 + da * sample
                sampledColors[position] = if (alpha <= 0.0) Color.TRANSPARENT else Color.argb(
                    cssByte(alpha),
                    linearToSrgb((r0 + dr * sample) / alpha),
                    linearToSrgb((g0 + dg * sample) / alpha),
                    linearToSrgb((b0 + db * sample) / alpha),
                )
                sampledOffsets[position++] = start + (offset - start) * sample
            }
        }
        sampledColors[position] = color
        sampledOffsets[position++] = offset
    }
    return create(sampledColors, sampledOffsets)
}

internal fun srgbToLinear(channel: Int): Double {
    val value = channel / 255.0
    return if (value <= 0.04045) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
}

private fun linearToSrgb(value: Double): Int =
    cssByte(if (value <= 0.0031308) value * 12.92 else 1.055 * value.pow(1.0 / 2.4) - 0.055)

private fun SvgNode.paintTransformAttribute(): String? = when (name) {
    "linearGradient", "radialGradient" -> this["gradientTransform"]
    "pattern" -> this["patternTransform"]
    else -> null
}

// SVG 2 §14.1.1 copies the template attribute, not the template's computed CSS property.
internal fun templatePaintTransform(node: SvgNode): String? = node.paintTransformAttribute()?.let {
    withoutCssComments(it, separateTokens = true).trim().takeIf(::validSvgTransform)
}

private data class GradientAttributes(val values: Map<String, String>, val contents: SvgNode?, val transform: String?)
private val sharedGradientAttributes = listOf("gradientUnits", "spreadMethod")
private val linearGradientAttributes = listOf("x1", "y1", "x2", "y2")
private val radialGradientAttributes = listOf("cx", "cy", "r", "fx", "fy", "fr")

private fun gradientAttributes(node: SvgNode, declaredTransform: String?, find: (SvgNode) -> SvgNode?): GradientAttributes {
    val values = HashMap<String, String>()
    var contents: SvgNode? = null
    var transform = declaredTransform
    val coordinates = if (node.name == "linearGradient") linearGradientAttributes else radialGradientAttributes
    val visited = HashSet<SvgNode>()
    var current: SvgNode? = node
    while (current != null && visited.size < SVG_MAX_REFERENCE_DEPTH && visited.add(current)) {
        if (transform == null && current !== node) transform = templatePaintTransform(current)
        for (name in sharedGradientAttributes) {
            if (name !in values) current[name]?.let { values[name] = it }
        }
        if (current.name == node.name) {
            for (name in coordinates) if (name !in values) current[name]?.let { values[name] = it }
        }
        if (contents == null && current.hasPaintTemplateContent()) contents = current
        val target = find(current)
        current = target?.takeIf { it.name == "linearGradient" || it.name == "radialGradient" }
    }
    return GradientAttributes(values, contents, transform)
}

internal fun solidGradient(color: Int): Shader = LinearGradient(0f, 0f, 1f, 0f, color, color, Shader.TileMode.CLAMP)
